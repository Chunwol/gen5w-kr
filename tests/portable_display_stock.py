"""Exact stock identity plus loaded executable-segment validation.

Breaks caught: weak prefix/size acceptance; trusting on-disk identity while
the loaded text is different; validating the wrong module or buffer range.
"""
import ctypes as C
import os
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
PRIVATE = ROOT.parent / 'analysis_private'
LIBS = [(1, 'libCarPlay.so'), (2, 'libCarPlayCore.so'),
        (3, 'libCarPlayUtils.so'), (4, 'libtcc.video.call.direct.interface.so'),
        (5, 'libDirect.Player.Wrapper.so'), (6, 'libCarPlayAndroid.so'),
        (7, 'libCarPlayCoreUtils.so'), (8, 'libOMX.TCC.VPUDec.so')]


def sample(name):
    if name == LIBS[3][1]:
        return PRIVATE / 'info-resize-20261129' / name
    return PRIVATE / 'hud-v039/sys/lib' / name


def load_image(data):
    phoff, = struct.unpack_from('<I', data, 28)
    entsize, count = struct.unpack_from('<HH', data, 42)
    segments = [struct.unpack_from('<8I', data, phoff+i*entsize) for i in range(count)]
    loads = [s for s in segments if s[0] == 1]
    image = bytearray(max(s[2]+s[5] for s in loads))
    for s in loads:
        image[s[2]:s[2]+s[4]] = data[s[1]:s[1]+s[4]]
    return image, [(s[2], s[4], s[5]) for s in loads if s[6] & 1]


class StockVerificationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory(prefix='gen5w-stock-')
        path = Path(cls.temp.name) / ('stock.dll' if os.name == 'nt' else 'stock.so')
        result = subprocess.run([shutil.which('gcc') or shutil.which('cc'),
              '-std=c99', '-shared', '-fPIC', '-O2', '-Wall', '-Wextra', '-Werror',
              str(ROOT / 'tools/portable/dalvik/display/display_stock.c'), '-o', str(path)],
              capture_output=True, encoding='utf-8', errors='replace')
        if result.returncode:
            cls.temp.cleanup()
            raise AssertionError('missing/broken stock verifier:\n' + result.stderr)
        cls.lib = C.CDLL(str(path))
        cls.verify = cls.lib.dp_stock_verify
        cls.verify.argtypes = [C.c_int, C.c_void_p, C.c_size_t]
        cls.verify.restype = C.c_int
        cls.validate = cls.lib.dp_stock_validate
        cls.validate.argtypes = [C.c_int, C.c_void_p, C.c_size_t, C.c_void_p, C.c_size_t]
        cls.validate.restype = C.c_int

    @classmethod
    def tearDownClass(cls):
        if os.name == 'nt':
            import _ctypes
            _ctypes.FreeLibrary(cls.lib._handle)
        cls.temp.cleanup()

    def test_unknown_null_forged_and_unbounded_files_rejected(self):
        for profile in (-1, 0, 1, 2, 3, 4, 5, 6, 7, 8, 1000):
            for data in (None, b'', b'\x7fELF'+b'\0'*100, b'A'*200):
                self.assertEqual(self.verify(profile, data, len(data) if data else 0), 0)
        self.assertEqual(self.verify(1, b'A', 2**32), 0)
        self.assertEqual(self.validate(1, None, 1, None, 1), 0)

    def test_each_actual_stock_module_has_its_own_exact_identity(self):
        if not all(sample(name).is_file() for _, name in LIBS):
            self.skipTest('private stock libraries unavailable')
        for profile, name in LIBS:
            data = sample(name).read_bytes()
            with self.subTest(name=name):
                self.assertEqual(self.verify(profile, data, len(data)), 1)
                for other, _ in LIBS:
                    if other != profile:
                        self.assertEqual(self.verify(other, data, len(data)), 0)
                for length in (0, 4, 51, len(data)-1):
                    self.assertEqual(self.verify(profile, data, length), 0)
                for pos in (0, len(data)//2, len(data)-1):
                    bad = bytearray(data)
                    bad[pos] ^= 1
                    self.assertEqual(self.verify(profile, bytes(bad), len(bad)), 0)

    def test_loaded_text_must_match_even_when_disk_hash_is_right(self):
        if not all(sample(name).is_file() for _, name in LIBS):
            self.skipTest('private stock libraries unavailable')
        for profile, name in LIBS:
            data = sample(name).read_bytes()
            image, text_segments = load_image(data)
            with self.subTest(name=name):
                self.assertEqual(self.validate(profile, data, len(data),
                                               bytes(image), len(image)), 1)
                self.assertEqual(self.validate(profile, data, len(data), None, len(image)), 0)
                for begin, length, memory_length in text_segments:
                    self.assertEqual(self.validate(profile, data, len(data),
                                                   bytes(image), begin+length-1), 0)
                    for pos in (begin, begin+length//2, begin+length-1):
                        tampered = bytearray(image)
                        tampered[pos] ^= 1
                        self.assertEqual(self.validate(profile, data, len(data),
                                             bytes(tampered), len(tampered)), 0)


if __name__ == '__main__':
    unittest.main()
