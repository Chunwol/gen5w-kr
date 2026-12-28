"""Relocation-safe, exact-prologue code generation; no live process writes.

The SETUP entry has a PC-relative literal load. Blindly copying its first
eight bytes is a bug. Run original and relocated prologues in ARM when the
private hash-gated fixtures and Unicorn are available.
"""
import ctypes as C
import hashlib
import os
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
CROP = bytes.fromhex('30b50446006887b0')
SETUP = bytes.fromhex('2de9f04fdff8b84b')
LOCAL = bytes.fromhex('2de9f341124f0646')
RENDER = bytes.fromhex('2de9f0479a4690f83c3088b0')
DECODE = bytes.fromhex('2de9f04f1d46dff838341646')
TEARDOWN = bytes.fromhex('2de9f04f2ded028b')
FRAMES = bytes.fromhex('2de9f04fdff83436')
PROFILES = [(1,CROP,0x7400), (2,SETUP,0x10f58), (3,LOCAL,0x72d8),
            (4,RENDER,0x7bc0), (5,DECODE,0x61e8), (6,TEARDOWN,0xf6c8),
            (7,FRAMES,0x146a0)]


class Plan(C.Structure):
    _fields_ = [('patch', C.c_ubyte * 8), ('trampoline', C.c_ubyte * 24),
                ('length', C.c_uint32), ('resume_size', C.c_uint32)]


class ThumbPlanTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory(prefix='gen5w-thumb-')
        path = Path(cls.temp.name) / ('thumb.dll' if os.name == 'nt' else 'thumb.so')
        result = subprocess.run([shutil.which('gcc') or shutil.which('cc'),
             '-std=c99', '-shared', '-fPIC', '-O2', '-Wall', '-Wextra', '-Werror',
             str(ROOT / 'tools/portable/dalvik/display/display_thumb.c'), '-o', str(path)],
             capture_output=True, encoding='utf-8', errors='replace')
        if result.returncode:
            cls.temp.cleanup()
            raise AssertionError('missing/broken Thumb plan builder:\n' + result.stderr)
        cls.lib = C.CDLL(str(path))
        cls.fn = cls.lib.dp_thumb_plan
        cls.fn.argtypes = [C.c_int, C.c_void_p, C.c_size_t, C.c_uint32,
                           C.c_uint32, C.POINTER(Plan)]
        cls.fn.restype = C.c_int

    @classmethod
    def tearDownClass(cls):
        if os.name == 'nt':
            import _ctypes
            _ctypes.FreeLibrary(cls.lib._handle)
        cls.temp.cleanup()

    def build(self, profile=1, original=CROP, entry=0x107400, target=0x801001):
        out = Plan()
        C.memset(C.byref(out), 0xa5, C.sizeof(out))
        before = bytes(out)
        rc = self.fn(profile, original, len(original), entry, target, C.byref(out))
        return rc, out, before

    def test_crop_preserves_eight_position_independent_bytes(self):
        rc, out, _ = self.build()
        self.assertEqual(rc, 1)
        self.assertEqual(bytes(out.patch), bytes.fromhex('dff800f001108000'))
        self.assertEqual(bytes(out.trampoline[:8]), CROP)
        self.assertEqual(bytes(out.trampoline[8:16]), bytes.fromhex('dff800f009741000'))
        self.assertEqual(out.length, 16)
        self.assertEqual(out.resume_size, 8)

    def test_setup_literal_is_relocated_not_copied(self):
        rc, out, _ = self.build(2, SETUP, 0x110f58)
        self.assertEqual(rc, 1)
        self.assertEqual(bytes(out.trampoline[:out.length]),
             bytes.fromhex('2de9f04fdff80840dff800f0610f1100d0eb0000'))
        self.assertEqual(out.length, 20)

    def test_queue_decode_literal_relocation_and_whole_instruction_resume(self):
        for profile, raw, entry, want, length, resume in [
            (3, LOCAL, 0x1072d8, '2de9f341dff80c70064600bfdff800f0e172100040420f00', 24, 8),
            (4, RENDER, 0x107bc0, '2de9f0479a4690f83c3088b0dff800f0cd7b1000', 20, 12),
            (5, DECODE, 0x1061e8, '2de9f04f1d461646dff80830dff800f0f5611000106c0000', 24, 12),
            (6, TEARDOWN, 0x10f6c8, '2de9f04f2ded028bdff800f0d1f61000', 16, 8),
            (7, FRAMES, 0x1146a0, '2de9f04fdff80830dff800f0a946110086b40000', 20, 8)]:
            with self.subTest(profile=profile):
                rc, out, _ = self.build(profile, raw, entry)
                self.assertEqual(rc, 1)
                self.assertEqual((out.length, out.resume_size), (length, resume))
                self.assertEqual(bytes(out.trampoline[:length]), bytes.fromhex(want))
                for size in range(len(raw)):
                    rc, bad, before = self.build(profile, raw[:size], entry)
                    self.assertEqual(rc, 0)
                    self.assertEqual(bytes(bad), before)

    def test_unknown_profile_bad_prologue_and_unaligned_entries_preserve_output(self):
        for profile, original, entry, target in [
                (0, CROP, 0x107400, 0x801001),
                (8, CROP, 0x107400, 0x801001),
                (1, SETUP, 0x107400, 0x801001),
                (2, CROP, 0x110f58, 0x801001),
                (1, CROP[:7], 0x107400, 0x801001),
                (1, CROP, 0x107402, 0x801001),
                (1, CROP, 0, 0x801001),
                (1, CROP, 0xfffffff8, 0x801001),
                (1, CROP, 0x107400, 0),
                (1, CROP, 0x107400, 0x801000),
                (1, CROP, 0x107400, 0x107401),
                (1, CROP, 0x107400, 0x107405)]:
            with self.subTest(profile=profile, original=original, entry=entry, target=target):
                rc, out, before = self.build(profile, original, entry, target)
                self.assertEqual(rc, 0)
                self.assertEqual(bytes(out), before)
        self.assertEqual(self.fn(1, None, 8, 0x107400, 0x801001, None), 0)

    def test_patch_redirect_preserves_arguments_and_stack(self):
        try:
            from unicorn import Uc, UC_ARCH_ARM, UC_MODE_ARM
            from unicorn.arm_const import (UC_ARM_REG_R0, UC_ARM_REG_R1,
                UC_ARM_REG_R2, UC_ARM_REG_R3, UC_ARM_REG_SP, UC_ARM_REG_LR,
                UC_ARM_REG_PC)
        except ImportError:
            self.skipTest('Unicorn ARM execution unavailable')
        for profile, original, offset in PROFILES:
            entry = 0x100000+offset
            rc, plan, _ = self.build(profile, original, entry)
            self.assertEqual(rc, 1)
            uc = Uc(UC_ARCH_ARM, UC_MODE_ARM)
            uc.mem_map(0x100000, 0x20000)
            uc.mem_map(0x800000, 0x20000)
            uc.mem_write(entry, bytes(plan.patch))
            regs = [UC_ARM_REG_R0, UC_ARM_REG_R1, UC_ARM_REG_R2, UC_ARM_REG_R3,
                    UC_ARM_REG_SP, UC_ARM_REG_LR]
            values = [0x1234, 0x4567, 0xabcd, 0xef01, 0x810000, 0x10abcd]
            for reg, value in zip(regs, values):
                uc.reg_write(reg, value)
            uc.mem_write(0x810000, struct.pack('<I', 719))
            uc.emu_start(entry+1, 0x801000, count=4)
            self.assertEqual(uc.reg_read(UC_ARM_REG_PC), 0x801000)
            self.assertEqual([uc.reg_read(reg) for reg in regs], values)
            self.assertEqual(bytes(uc.mem_read(0x810000, 4)), b'\xcf\x02\0\0')

    def test_original_and_relocated_arm_prologues_have_identical_effects(self):
        try:
            from unicorn import Uc, UC_ARCH_ARM, UC_MODE_ARM
            from unicorn.arm_const import (UC_ARM_REG_R0, UC_ARM_REG_R1,
                UC_ARM_REG_R2, UC_ARM_REG_R3, UC_ARM_REG_R4, UC_ARM_REG_R5,
                UC_ARM_REG_R6, UC_ARM_REG_R7, UC_ARM_REG_R8, UC_ARM_REG_R9,
                UC_ARM_REG_R10, UC_ARM_REG_R11, UC_ARM_REG_R12,
                UC_ARM_REG_SP, UC_ARM_REG_LR, UC_ARM_REG_PC,
                UC_ARM_REG_C1_C0_2, UC_ARM_REG_FPEXC, UC_ARM_REG_D8)
        except ImportError:
            self.skipTest('Unicorn ARM execution unavailable')
        fixture = ROOT.parent / 'analysis_private/hud-v039/sys/lib/libCarPlayCore.so'
        if not fixture.is_file():
            self.skipTest('private V039 fixture unavailable')
        core = fixture.read_bytes()
        self.assertEqual(hashlib.sha256(core).hexdigest(),
             '3924bfb709e7c84a72b196a17b470edc3e5920de5e41cd699a8a289952af1585')
        self.assertEqual(core[0x10f58:0x10f60], SETUP)
        self.assertEqual(struct.unpack_from('<I', core, 0x11b18)[0], 0xebd0)
        self.assertEqual(struct.unpack_from('<I', core, 0x14cdc)[0], 0xb486)
        render_path = ROOT.parent / 'analysis_private/info-resize-20261129/libtcc.video.call.direct.interface.so'
        renderer = render_path.read_bytes()
        self.assertEqual(hashlib.sha256(renderer).hexdigest(),
             'f5bcd944eeb2141fa69905a31a0e4e8ccf4608baf7b67905ff0b8483a4f8e3dd')
        self.assertEqual(struct.unpack_from('<I', renderer, 0x7328)[0], 1000000)
        self.assertEqual(struct.unpack_from('<I', renderer, 0x6628)[0], 0x6c10)
        regs = [UC_ARM_REG_R0, UC_ARM_REG_R1, UC_ARM_REG_R2, UC_ARM_REG_R3,
                UC_ARM_REG_R4, UC_ARM_REG_R5, UC_ARM_REG_R6, UC_ARM_REG_R7,
                UC_ARM_REG_R8, UC_ARM_REG_R9, UC_ARM_REG_R10, UC_ARM_REG_R11,
                UC_ARM_REG_R12, UC_ARM_REG_SP, UC_ARM_REG_LR, UC_ARM_REG_D8]
        for profile, prologue, offset in PROFILES:
            stock = core if profile in (2, 6, 7) else renderer
            self.assertEqual(stock[offset:offset+len(prologue)], prologue)
            for base in (0x100000, 0x400000, 0x20000000):
                entry, trampoline, stack, obj = base+offset, base+0x20000, base+0x40000, base+0x50000
                rc, plan, _ = self.build(profile, prologue, entry)
                self.assertEqual(rc, 1)
                effects = []
                for relocated in (False, True):
                    uc = Uc(UC_ARCH_ARM, UC_MODE_ARM)
                    uc.reg_write(UC_ARM_REG_C1_C0_2, 0xf00000)
                    uc.reg_write(UC_ARM_REG_FPEXC, 0x40000000)
                    uc.mem_map(base, 0x60000)
                    uc.mem_write(entry, prologue)
                    if profile == 2:
                        uc.mem_write(entry+0xbc0, struct.pack('<I', 0xebd0))
                    if profile == 3:
                        uc.mem_write(entry+0x50, struct.pack('<I', 1000000))
                    if profile == 5:
                        uc.mem_write(entry+0x440, struct.pack('<I', 0x6c10))
                    if profile == 7:
                        uc.mem_write(entry+0x63c, struct.pack('<I', 0xb486))
                    uc.mem_write(trampoline, bytes(plan.trampoline[:plan.length]))
                    uc.mem_write(obj, struct.pack('<I', obj+64))
                    for i, reg in enumerate(regs):
                        uc.reg_write(reg, i+0x1500)
                    uc.reg_write(UC_ARM_REG_R0, obj)
                    uc.reg_write(UC_ARM_REG_SP, stack)
                    uc.emu_start((trampoline if relocated else entry)+1, entry+len(prologue), count=20)
                    self.assertEqual(uc.reg_read(UC_ARM_REG_PC), entry+len(prologue))
                    effects.append(([uc.reg_read(reg) for reg in regs],
                                    bytes(uc.mem_read(stack-64, 64))))
                self.assertEqual(effects[0], effects[1])


if __name__ == '__main__':
    unittest.main()
