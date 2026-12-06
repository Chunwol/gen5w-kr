"""Exercise real file-backed stock mappings without loading ARM code on x86.

The same inspect path will gate Android dlopen/patching. No OEM code is run.
"""
import ctypes as C
import mmap
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
if os.name == 'nt':
    script = '/mnt/' + ROOT.drive[0].lower() + ROOT.as_posix().split(':', 1)[1] + '/tests/portable_display_modules.py'
    sys.exit(subprocess.run(['wsl.exe', '-e', 'python3', script]).returncode)
from portable_display_stock import LIBS, sample


class Module(C.Structure):
    _fields_ = [('base', C.c_size_t), ('size', C.c_size_t),
                ('handle', C.c_void_p), ('profile', C.c_int),
                ('path', C.c_char * 512)]


class ModulesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory(prefix='gen5w-modules-')
        cls.so = Path(cls.temp.name) / 'modules.so'
        source = ROOT / 'tools/portable/dalvik/display'
        result = subprocess.run(['gcc', '-std=c99', '-shared', '-fPIC', '-O2',
            '-Wall', '-Wextra', '-Werror', str(source/'display_modules.c'),
            str(source/'display_stock.c'), str(source/'display_memory.c'),
            str(source/'display_install.c'), '-ldl', '-o', str(cls.so)],
            capture_output=True, text=True)
        if result.returncode:
            cls.temp.cleanup()
            raise AssertionError(result.stderr)
        cls.lib = C.CDLL(str(cls.so))
        cls.inspect = cls.lib.dp_module_inspect
        cls.inspect.argtypes = [C.c_int, C.POINTER(Module)]
        cls.inspect.restype = C.c_int
        cls.address = cls.lib.dp_module_address
        cls.address.argtypes = [C.POINTER(Module), C.c_size_t, C.c_size_t, C.c_int]
        cls.address.restype = C.c_void_p

    @classmethod
    def tearDownClass(cls):
        cls.temp.cleanup()

    def unchanged_failure(self, profile):
        out = Module()
        C.memset(C.byref(out), 0xa5, C.sizeof(out))
        before = bytes(out)
        self.assertEqual(self.inspect(profile, C.byref(out)), 0)
        self.assertEqual(bytes(out), before)

    def test_absent_unknown_and_null(self):
        for profile in (-1, 0, 1, 8, 9):
            self.unchanged_failure(profile)
        self.assertEqual(self.inspect(1, None), 0)

    def test_real_stock_mapped_text_identity_and_ambiguity(self):
        if not all(sample(name).is_file() for _, name in LIBS):
            self.skipTest('private stock files unavailable')
        for profile, name in LIBS:
            with self.subTest(name=name), tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / name
                shutil.copyfile(sample(name), path)
                with path.open('rb') as stream:
                    region = mmap.mmap(stream.fileno(), 0, flags=mmap.MAP_PRIVATE,
                                       prot=mmap.PROT_READ | mmap.PROT_WRITE | mmap.PROT_EXEC)
                    try:
                        self.unchanged_failure(profile)  # executable text may NOT be writable
                        base = C.addressof(C.c_char.from_buffer(region))
                        libc = C.CDLL(None)
                        libc.mprotect.argtypes = [C.c_void_p, C.c_size_t, C.c_int]
                        self.assertEqual(libc.mprotect(base, len(region), 5), 0)
                        out = Module()
                        self.assertEqual(self.inspect(profile, C.byref(out)), 1)
                        self.assertEqual(out.base, base)
                        self.assertEqual(out.profile, profile)
                        self.assertEqual(os.fsdecode(out.path), str(path))
                        self.assertIsNone(out.handle)
                        self.assertEqual(self.address(C.byref(out), 0, 8, 5), base)
                        self.assertIsNone(self.address(C.byref(out), 0, 8, 3))
                        self.assertIsNone(self.address(C.byref(out), out.size, 1, 1))
                        self.assertIsNone(self.address(C.byref(out), 0, 0, 1))
                        self.assertIsNone(self.address(C.byref(out), 2**64-1, 8, 1))
                        self.assertEqual(libc.mprotect(base, len(region), 7), 0)
                        old = region[128]
                        region[128] ^= 1
                        self.assertEqual(libc.mprotect(base, len(region), 5), 0)
                        self.unchanged_failure(profile)  # disk remains correct, live text differs
                        self.assertEqual(libc.mprotect(base, len(region), 7), 0)
                        region[128] = old
                        self.assertEqual(libc.mprotect(base, len(region), 5), 0)
                        other = mmap.mmap(stream.fileno(), 0, flags=mmap.MAP_PRIVATE,
                                          prot=mmap.PROT_READ | mmap.PROT_EXEC)
                        try:
                            self.unchanged_failure(profile)  # same basename, two distinct bases
                        finally:
                            other.close()
                        self.assertEqual(self.inspect(profile, C.byref(out)), 1)
                    finally:
                        region.close()
                self.unchanged_failure(profile)


if __name__ == '__main__':
    unittest.main()
