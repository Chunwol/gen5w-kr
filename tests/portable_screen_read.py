"""The screen reader waits out a gap that stock treats as the end of the stream.

Car 2026-12-24 16:23 and 17:30: "screen stream timeout - body" froze the CarPlay picture. Where the private
stock library and Unicorn are available, the real NetSocket_ReadInternal/NetSocket_Wait run under the reader.
"""
import ctypes as C
import os
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
import unittest
from portable_display_stock import ROOT, load_image, sample

TIMEOUT, CANCELED, SLICE = -6722, -6723, -65536
READ = C.CFUNCTYPE(C.c_int, C.c_void_p, C.c_size_t, C.c_size_t, C.c_void_p,
                   C.POINTER(C.c_size_t), C.c_int, C.c_int)
WAITING = C.CFUNCTYPE(None, C.c_void_p)


class Gap(C.Structure):
    _fields_ = [('slices', C.c_uint), ('longest', C.c_uint), ('length', C.c_size_t)]


class StockSocket:
    """Stock ARM code over a scripted socket: bytes arrive, int = silence in ms, 'cancel' = NetSocket_Cancel."""
    IMAGE, SOCKET, OUT, BUFFER, STACK, RETURN = 0x100000, 0x400000, 0x401000, 0x410000, 0x4f0000, 0x500000

    def __init__(self, script):
        from unicorn import Uc, UC_ARCH_ARM, UC_MODE_ARM, UC_HOOK_CODE
        from unicorn import arm_const as A
        self.A, self.script, self.waits = A, list(script), []
        image, _ = load_image(sample('libCarPlayCoreUtils.so').read_bytes())
        self.uc = uc = Uc(UC_ARCH_ARM, UC_MODE_ARM)
        uc.mem_map(self.IMAGE, 0x100000)
        uc.mem_map(self.SOCKET, 0x101000)
        uc.mem_write(self.IMAGE, bytes(image))
        uc.mem_write(self.SOCKET, struct.pack('<IiBxxxii', 0x6e736f63, 5, 0, 6, 7) + bytes(0x40))
        self.calls = {0xea6c: self.memset, 0xea60: self.memcpy, 0xed24: self.select,
                      0xed30: self.recv, 0xeb08: self.errno}
        for offset in self.calls:
            uc.hook_add(UC_HOOK_CODE, self.call, begin=self.IMAGE+offset, end=self.IMAGE+offset)

    def reg(self, n):
        return self.uc.reg_read(getattr(self.A, f'UC_ARM_REG_R{n}'))

    def call(self, uc, address, size, data):
        uc.reg_write(self.A.UC_ARM_REG_R0, self.calls[address-self.IMAGE]() & 0xffffffff)
        uc.reg_write(self.A.UC_ARM_REG_PC, uc.reg_read(self.A.UC_ARM_REG_LR))

    def memset(self):
        self.uc.mem_write(self.reg(0), bytes([self.reg(1) & 255])*self.reg(2))
        return self.reg(0)

    def memcpy(self):
        self.uc.mem_write(self.reg(0), bytes(self.uc.mem_read(self.reg(1), self.reg(2))))
        return self.reg(0)

    def errno(self):
        self.uc.mem_write(self.OUT+16, struct.pack('<I', 11))
        return self.OUT+16

    def recv(self):
        if not self.script or not isinstance(self.script[0], bytes):
            return -1
        take = self.script[0][:self.reg(2)]
        rest = self.script.pop(0)[len(take):]
        if rest:
            self.script.insert(0, rest)
        self.uc.mem_write(self.reg(1), take)
        return len(take)

    def select(self):
        pointer, = struct.unpack('<I', self.uc.mem_read(self.uc.reg_read(self.A.UC_ARM_REG_SP), 4))
        limit = None
        if pointer:
            seconds, micros = struct.unpack('<II', self.uc.mem_read(pointer, 8))
            limit = seconds*1000 + micros//1000
        self.waits.append(limit)
        event = self.script[0] if self.script else 10**9
        if event == 'cancel':
            self.uc.mem_write(self.SOCKET+8, b'\1')
            return 1
        if isinstance(event, int):
            if event > limit:
                self.script[:1] = [event-limit]
                self.uc.mem_write(self.reg(1), bytes(128))
                return 0
            self.script.pop(0)
        self.uc.mem_write(self.reg(1), struct.pack('<I', 1 << 5) + bytes(124))
        return 1

    def read(self, socket, minimum, maximum, buffer, length, flags, timeout):
        A, uc = self.A, self.uc
        for n, value in enumerate((self.SOCKET, minimum, maximum, self.BUFFER)):
            uc.reg_write(getattr(A, f'UC_ARM_REG_R{n}'), value)
        uc.reg_write(A.UC_ARM_REG_SP, self.STACK)
        uc.mem_write(self.STACK, struct.pack('<IIi', self.OUT, flags, timeout))
        uc.reg_write(A.UC_ARM_REG_LR, self.RETURN)
        uc.emu_start(self.IMAGE+0x4bbe1, self.RETURN, count=2_000_000)
        size, = struct.unpack('<I', uc.mem_read(self.OUT, 4))
        C.memmove(buffer, bytes(uc.mem_read(self.BUFFER, size)), size)
        if length:
            length[0] = size
        return C.c_int(uc.reg_read(A.UC_ARM_REG_R0)).value


class ScreenReadTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory(prefix='gen5w-screen-read-')
        path = Path(cls.temp.name) / ('read.dll' if os.name == 'nt' else 'read.so')
        subprocess.run([shutil.which('gcc') or 'cc', '-std=c99', '-shared', '-fPIC', '-O2', '-Wall', '-Wextra',
            '-Werror', str(ROOT/'tools/portable/dalvik/display/display_read.c'), '-o', str(path)], check=True)
        cls.lib = C.CDLL(str(path))
        cls.patient = cls.lib.dp_read_patient
        cls.patient.argtypes = [READ, C.c_void_p, C.c_size_t, C.c_size_t, C.c_void_p, C.POINTER(C.c_size_t),
                                C.c_int, C.POINTER(Gap), WAITING, C.c_void_p]
        cls.patient.restype = C.c_int

    @classmethod
    def tearDownClass(cls):
        if os.name == 'nt':
            import _ctypes
            _ctypes.FreeLibrary(cls.lib._handle)
        cls.temp.cleanup()

    def run_patient(self, read, size):
        buffer, length, gap, waits = C.create_string_buffer(size), C.c_size_t(99), Gap(), []
        rc = self.patient(READ(read), None, size, size, buffer, C.byref(length), 0, C.byref(gap),
                          WAITING(lambda _: waits.append(1)), None)
        return rc, buffer.raw[:length.value], gap, len(waits)

    def stock(self, script):
        try:
            import unicorn  # noqa: F401
        except ImportError:
            self.skipTest('Unicorn ARM execution unavailable')
        if not sample('libCarPlayCoreUtils.so').is_file():
            self.skipTest('private stock files unavailable')
        return StockSocket(script)

    def test_stock_ends_a_frame_after_200_ms(self):
        socket = self.stock([b'a'*600, 300, b'b'*400])
        buffer, length = C.create_string_buffer(1000), C.c_size_t()
        self.assertEqual(socket.read(None, 1000, 1000, buffer, C.pointer(length), 0, SLICE), TIMEOUT)
        self.assertEqual((socket.waits, length.value), ([200], 600))

    def test_the_same_gap_is_waited_out_without_losing_a_byte(self):
        for silence, slices in ((150, 0), (300, 1), (3700, 18), (9900, 49)):
            with self.subTest(silence=silence):
                socket = self.stock([b'a'*600, silence, b'b'*400, b'NEXT'])
                rc, data, gap, waits = self.run_patient(socket.read, 1000)
                self.assertEqual((rc, data), (0, b'a'*600+b'b'*400))
                self.assertEqual((gap.slices, gap.longest, waits), (slices, slices, min(slices, 1)))
                self.assertEqual(socket.script, [b'NEXT'])

    def test_a_dead_link_still_ends_the_stream(self):
        socket = self.stock([b'a'*600, 60000])
        rc, data, gap, _ = self.run_patient(socket.read, 1000)
        self.assertEqual((rc, data, gap.longest), (TIMEOUT, b'a'*600, 50))

    def test_teardown_is_not_delayed(self):
        socket = self.stock([b'a'*600, 500, b'b', 'cancel'])
        rc, data, gap, _ = self.run_patient(socket.read, 1000)
        self.assertEqual((rc, len(data), gap.slices), (CANCELED, 601, 2))

    def test_reader_alone(self):
        steps = [(TIMEOUT, 3), (TIMEOUT, 0), (0, 5)]
        asked = []

        def read(_, minimum, maximum, buffer, length, flags, timeout):
            asked.append((minimum, maximum, timeout))
            rc, size = steps.pop(0)
            C.memmove(buffer, b'x'*size, size)
            length[0] = size
            return rc
        rc, data, gap, waits = self.run_patient(read, 8)
        self.assertEqual((rc, data, gap.slices, gap.longest, waits), (0, b'x'*8, 2, 2, 1))
        self.assertEqual(asked, [(8, 8, SLICE), (5, 5, SLICE), (5, 5, SLICE)])
        steps[:] = [(-6753, 2)]
        self.assertEqual(self.run_patient(read, 8)[:2], (-6753, b'xx'))


if __name__ == '__main__':
    unittest.main()
