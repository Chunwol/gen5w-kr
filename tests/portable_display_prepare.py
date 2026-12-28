"""Catch wrong module/GOT/entry ordering in the actual 14-hook installer plan."""
import ctypes as C
import os
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
import unittest
from portable_display_stock import ROOT, LIBS, sample, load_image


class Image(C.Structure):
    _fields_ = [('base', C.c_uint32), ('bytes', C.c_void_p), ('size', C.c_size_t)]


class Write(C.Structure):
    _fields_ = [('address', C.c_size_t), ('size', C.c_uint), ('code', C.c_uint),
                ('expected', C.c_ubyte*8), ('replacement', C.c_ubyte*8)]


class Plan(C.Structure):
    _fields_ = [('writes', Write*14), ('trampolines', (C.c_ubyte*32)*7),
                ('originals', C.c_uint32*14)]


class PrepareTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory(prefix='gen5w-display-prepare-')
        dest = Path(cls.temp.name) / ('prepare.dll' if os.name == 'nt' else 'prepare.so')
        source = ROOT / 'tools/portable/dalvik/display'
        result = subprocess.run([shutil.which('gcc') or 'cc', '-std=c99', '-shared',
            '-fPIC', '-O2', '-Wall', '-Wextra', '-Werror', str(source/'display_prepare.c'),
            str(source/'display_thumb.c'), '-o', str(dest)], capture_output=True,
            encoding='utf-8', errors='replace')
        if result.returncode:
            cls.temp.cleanup()
            raise AssertionError(result.stderr)
        cls.lib = C.CDLL(str(dest))
        cls.build = cls.lib.dp_prepare_plan
        cls.build.argtypes = [C.POINTER(Image), C.POINTER(C.c_uint32),
            C.POINTER(C.c_uint32), C.c_uint32, C.POINTER(Plan)]
        cls.build.restype = C.c_int

    @classmethod
    def tearDownClass(cls):
        if os.name == 'nt':
            import _ctypes
            _ctypes.FreeLibrary(cls.lib._handle)
        cls.temp.cleanup()

    def setUp(self):
        if not all(sample(name).is_file() for _, name in LIBS):
            self.skipTest('private stock files unavailable')
        self.images = (Image*8)()
        self.buffers = []
        for index, (_, name) in enumerate(LIBS):
            data, _ = load_image(sample(name).read_bytes())
            buffer = C.create_string_buffer(bytes(data))
            self.buffers.append(buffer)
            self.images[index] = Image(0x100000+index*0x100000, C.addressof(buffer), len(data))
        self.targets = (C.c_uint32*14)(*[0x1000001+i*0x100 for i in range(14)])
        self.expected = (C.c_uint32*7)(0x209e8d,0x20f52d,0x313e31,0x31437d,
                                                    0x2000101,0x803381,0x2100101)
        self.locations = [(0,0x15f14),(0,0x15fcc),(1,0x1ff30),(1,0x1ff28),
                          (3,0xcf2c),(3,0xcf4c),(3,0xce64)]
        for i, (module, offset) in enumerate(self.locations):
            C.memmove(C.addressof(self.buffers[module])+offset, struct.pack('<I',self.expected[i]), 4)

    def invoke(self):
        out = Plan()
        C.memset(C.byref(out), 0xa5, C.sizeof(out))
        before = bytes(out)
        rc = self.build(self.images, self.targets, self.expected, 0x3000000, C.byref(out))
        if not rc:
            self.assertEqual(bytes(out), before)
        return rc, out

    def test_fourteen_real_entries_and_original_forwarders(self):
        rc, out = self.invoke()
        self.assertEqual(rc, 1)
        addresses = [0x115f14,0x115fcc,0x21ff30,0x21ff28,0x40cf2c,0x40cf4c,0x40ce64,
                     0x407400,0x210f58,0x4072d8,0x407bc0,0x4061e8,0x20f6c8,0x2146a0]
        self.assertEqual([w.address for w in out.writes], addresses)
        self.assertEqual([w.size for w in out.writes], [4]*7+[8]*7)
        self.assertEqual([w.code for w in out.writes], [0]*7+[1]*7)
        self.assertEqual(list(out.originals[:7]), list(self.expected))
        self.assertEqual(list(out.originals[7:]), [0x3000001,0x3000021,0x3000041,
                                                 0x3000061,0x3000081,0x30000a1,0x30000c1])
        for i, w in enumerate(out.writes):
            if i < 7:
                self.assertEqual(bytes(w.replacement[:4]), struct.pack('<I',self.targets[i]))
            else:
                self.assertEqual(bytes(w.replacement[:4]), bytes.fromhex('dff800f0'))
                self.assertEqual(bytes(w.replacement[4:8]), struct.pack('<I',self.targets[i]))

    def test_any_mismatching_got_or_entry_declines_whole_plan(self):
        for i, (module, offset) in enumerate(self.locations):
            pointer = C.addressof(self.buffers[module])+offset
            C.memmove(pointer, struct.pack('<I',self.expected[i]^4), 4)
            self.assertEqual(self.invoke()[0], 0)
            C.memmove(pointer, struct.pack('<I',self.expected[i]), 4)
        for module, offset in [(3,0x7400),(1,0x10f58),(3,0x72d8),(3,0x7bc0),
                               (3,0x61e8),(1,0xf6c8),(1,0x146a0)]:
            pointer = C.addressof(self.buffers[module])+offset
            old = C.string_at(pointer, 1)
            C.memmove(pointer, b'\0', 1)
            self.assertEqual(self.invoke()[0], 0)
            C.memmove(pointer, old, 1)

    def test_overflow_target_alias_and_invalid_module_refused(self):
        for index in range(14):
            saved = self.targets[index]
            for value in (0, 0x100000, 0x407401, 0x3000001):
                self.targets[index] = value
                self.assertEqual(self.invoke()[0], 0)
            self.targets[index] = saved
        for index in range(8):
            old = self.images[index].base
            self.images[index].base = 0xfffffff8
            self.assertEqual(self.invoke()[0], 0)
            self.images[index].base = old
        self.images[3].size = 0x7404
        self.assertEqual(self.invoke()[0], 0)


if __name__ == '__main__':
    unittest.main()
