"""Exercise the real native geometry/transition core, without Android mocks.

Regressions caught: coded/view conflation; unchecked float casts; early input
enable; old-session callbacks; lost last intent; deadline overflow/regression.
"""
import ctypes as C
import importlib.util
import itertools
import math
import os
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / 'tools/portable/dalvik/display/display_state.c'


class Geometry(C.Structure):
    _fields_ = [(n, C.c_uint32) for n in ('coded_w', 'coded_h', 'x', 'y', 'w', 'h')]


class State(C.Structure):
    _fields_ = [(n, C.c_uint64) for n in
                ('generation', 'serial', 'committed_serial', 'deadline', 'last_now')]
    _fields_ += [(n, C.c_int32) for n in
                 ('phase', 'desired', 'pending', 'committed', 'ready')]
    _fields_ += [('candidate', Geometry), ('geometry', Geometry)]


def rect(width=1280, coded=1920):
    return Geometry(coded, 720, 0, 0, width, 720)


def config(coded=(1920., 720.), view=(0., 0., 1280., 720.)):
    header = bytearray(128)
    struct.pack_into('<2f', header, 0x10, *coded)
    struct.pack_into('<4f', header, 0x20, *view)
    return bytes(header)


class DigestTest(unittest.TestCase):
    def test_display_sources_change_the_artifact_digest(self):
        spec = importlib.util.spec_from_file_location('display_build',
                         ROOT / 'tools/portable/dalvik/build.py')
        build = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(build)
        with tempfile.TemporaryDirectory(prefix='gen5w-display-digest-') as temporary:
            root = Path(temporary)
            for relative in build.SOURCE_ROOTS:
                base = root / relative
                if base.suffix in ('.c', '.h', '.py'):
                    base.parent.mkdir(parents=True, exist_ok=True)
                    base.write_text('original\n')
                else:
                    base.mkdir(parents=True, exist_ok=True)
            source = root / 'tools/portable/dalvik/display/display_state.c'
            source.parent.mkdir(parents=True, exist_ok=True)
            source.write_text('geometry version one\n')
            before = build.source_digest(root)
            source.write_text('geometry version two\n')
            self.assertNotEqual(before, build.source_digest(root),
                                'stale native display input was accepted')
            shared_header = root / 'tools/portable/sha256.h'
            shared_header.write_text('hash version one\n')
            before = build.source_digest(root)
            shared_header.write_text('hash version two\n')
            self.assertNotEqual(before, build.source_digest(root),
                                'stale shared verifier input was accepted')


class DisplayStateTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory(prefix='gen5w-display-')
        path = Path(cls.temp.name) / ('display.dll' if os.name == 'nt' else 'display.so')
        cc = shutil.which('gcc') or shutil.which('cc')
        result = subprocess.run([cc, '-std=c99', '-shared', '-fPIC', '-O2',
                                 '-Wall', '-Wextra', '-Werror', str(SOURCE),
                                 '-o', str(path)], capture_output=True, text=True,
                                encoding='utf-8', errors='replace')
        if result.returncode:
            cls.temp.cleanup()
            raise AssertionError('native display core not implemented/buildable:\n' + result.stderr)
        cls.lib = C.CDLL(str(path))
        signatures = {
            'dp_parse_config': [C.c_void_p, C.c_size_t, C.POINTER(Geometry)],
            'dp_begin': [C.POINTER(State), C.c_uint64, C.c_int, C.c_uint64],
            'dp_desire': [C.POINTER(State), C.c_uint64, C.c_int, C.c_uint64],
            'dp_next_command': [C.POINTER(State), C.c_uint64, C.c_uint64,
                                C.POINTER(C.c_int), C.POINTER(C.c_uint64)],
            'dp_ack': [C.POINTER(State), C.c_uint64, C.c_uint64, C.c_uint,
                       C.POINTER(Geometry), C.c_uint64],
            'dp_tick': [C.POINTER(State), C.c_uint64, C.c_uint64],
            'dp_stop': [C.POINTER(State), C.c_uint64],
            'dp_touch': [C.POINTER(State), C.c_uint64, C.c_uint64, C.c_uint64,
                         C.c_float, C.c_float, C.POINTER(C.c_float), C.POINTER(C.c_float)],
        }
        for name, args in signatures.items():
            fn = getattr(cls.lib, name)
            fn.argtypes, fn.restype = args, C.c_int

    @classmethod
    def tearDownClass(cls):
        if os.name == 'nt':
            import _ctypes
            _ctypes.FreeLibrary(cls.lib._handle)
        cls.temp.cleanup()

    def parse(self, header):
        output = Geometry(11, 22, 33, 44, 55, 66)
        result = self.lib.dp_parse_config(header, len(header), C.byref(output))
        return result, tuple(getattr(output, n) for n, _ in Geometry._fields_)

    def begin(self, generation=7, area=1, now=100):
        state = State()
        self.assertEqual(self.lib.dp_begin(C.byref(state), generation, area, now), 1)
        return state

    def ack(self, state, bit, geometry=None, serial=None, generation=7, now=101):
        geometry = geometry or rect(1280 if state.pending else 1920)
        return self.lib.dp_ack(C.byref(state), generation,
                               state.serial if serial is None else serial,
                               bit, C.byref(geometry), now)

    def touch(self, state, x=100., y=300., generation=7, serial=None, now=102):
        out_x, out_y = C.c_float(-5), C.c_float(-6)
        result = self.lib.dp_touch(C.byref(state), generation,
                                   state.committed_serial if serial is None else serial,
                                   now, x, y, C.byref(out_x), C.byref(out_y))
        return result, out_x.value, out_y.value

    def commit(self, state, now=101):
        self.assertEqual(self.ack(state, 1, now=now), 0)
        self.assertEqual(self.ack(state, 2, now=now), 0)
        self.assertEqual(self.ack(state, 4, now=now), 1)

    def command(self, state, now=103):
        area, serial = C.c_int(-9), C.c_uint64(999)
        result = self.lib.dp_next_command(C.byref(state), 7, now,
                                         C.byref(area), C.byref(serial))
        return result, area.value, serial.value

    def test_coded_and_active_geometry_are_separate(self):
        self.assertEqual(self.parse(config()), (1, (1920, 720, 0, 0, 1280, 720)))
        self.assertEqual(self.parse(config(view=(0, 0, 1920, 720))),
                         (1, (1920, 720, 0, 0, 1920, 720)))
        self.assertEqual(self.parse(config(coded=(1280, 720))),
                         (1, (1280, 720, 0, 0, 1280, 720)))

    def test_invalid_headers_never_publish_partial_output(self):
        bad = [b'', config()[:127]]
        for value in (math.nan, math.inf, -math.inf, -1., 0., .5, 2.**32):
            bad.append(config(coded=(value, 720)))
            bad.append(config(view=(0, 0, value, 720)))
        for value in (math.nan, math.inf, -math.inf, -1., .5, 2.**32):
            bad.append(config(view=(value, 0, 1280, 720)))
        bad += [config(view=(641, 0, 1280, 720)),
                config(view=(0, 1, 1280, 720)), config(coded=(1920, 0)),
                config(view=(0, 0, 1280, 0))]
        for header in bad:
            with self.subTest(header=header[16:48]):
                self.assertEqual(self.parse(header), (-1, (11, 22, 33, 44, 55, 66)))
        self.assertEqual(self.parse(config(view=(0, 0, 0, 0))),
                         (0, (11, 22, 33, 44, 55, 66)))
        self.assertEqual(self.lib.dp_parse_config(None, 128, None), -1)

    def test_no_input_until_all_three_boundaries_in_any_order(self):
        for order in itertools.permutations((1, 2, 4)):
            with self.subTest(order=order):
                state = self.begin()
                for index, bit in enumerate(order):
                    self.assertEqual(self.touch(state, now=100), (0, -5., -6.))
                    self.assertEqual(self.ack(state, bit, now=100), int(index == 2))
                self.assertEqual(self.touch(state), (1, 100., 300.))
                self.assertEqual(self.touch(state, x=1279.5, y=719.5), (1, 1279.5, 719.5))

    def test_old_epoch_serial_wrong_rect_and_unknown_boundary_do_not_commit(self):
        state = self.begin()
        self.assertEqual(self.ack(state, 1, generation=6), 0)
        self.assertEqual(self.ack(state, 2, serial=999), 0)
        self.assertEqual(self.ack(state, 4, geometry=rect(1920)), 0)
        for bit in (0, 3, 7, 8, 0xffffffff):
            self.assertEqual(self.ack(state, bit), 0)
        self.assertEqual(state.ready, 0)
        self.assertEqual(self.touch(state), (0, -5., -6.))
        self.commit(state, now=102)
        self.assertEqual(self.touch(state, serial=999), (0, -5., -6.))

    def test_different_coded_sizes_cannot_satisfy_one_commit(self):
        state = self.begin()
        self.assertEqual(self.ack(state, 1, rect(coded=1920)), 0)
        self.assertEqual(self.ack(state, 2, rect(coded=1280)), 0)
        self.assertEqual(self.ack(state, 4, rect(coded=1920)), 0)
        self.assertEqual(self.touch(state), (0, -5., -6.))
        self.assertEqual(self.ack(state, 1, rect(coded=1920), now=102), 0)
        self.assertEqual(self.ack(state, 2, rect(coded=1920), now=102), 1)

    def test_roundtrip_and_latest_desire_wins_without_parallel_commands(self):
        state = self.begin()
        self.commit(state)
        self.assertEqual(self.command(state), (0, -9, 999))
        self.assertEqual(self.lib.dp_desire(C.byref(state), 7, 0, 104), 1)
        self.assertEqual(self.touch(state, now=104), (0, -5., -6.))
        self.assertEqual(self.command(state, now=104), (1, 0, 2))
        for i in range(100):
            self.assertEqual(self.lib.dp_desire(C.byref(state), 7, i % 2, 105), 1)
            self.assertEqual(self.command(state, now=105), (0, -9, 999))
        self.commit(state, now=106)
        self.assertEqual(state.committed, 0)
        self.assertEqual(self.touch(state, now=106), (0, -5., -6.))
        self.assertEqual(self.command(state, now=107), (1, 1, 3))
        self.commit(state, now=108)
        self.assertEqual(self.touch(state, now=109), (1, 100., 300.))
        self.assertEqual(state.committed, 1)

    def test_timeout_cannot_be_resurrected_by_late_acks(self):
        state = self.begin()
        self.ack(state, 1, now=5099)
        self.assertEqual(self.ack(state, 2, now=5100), 0)
        self.assertEqual(self.ack(state, 4, now=5100), 0)
        self.assertEqual(state.phase, 3)
        self.assertEqual(self.touch(state, now=5101), (0, -5., -6.))
        self.assertEqual(self.command(state, now=5101), (0, -9, 999))

    def test_delayed_render_clock_sample_cannot_fail_a_committed_full_view(self):
        state = self.begin(area=0)
        self.commit(state, now=200)
        self.assertEqual(self.lib.dp_tick(C.byref(state), 7, 201), 1)
        # A renderer sampled 200 before the UI acquired the lock at 201.
        self.assertEqual(self.lib.dp_tick(C.byref(state), 7, 200), 1)
        self.assertEqual((state.phase, state.last_now, state.committed), (2, 201, 0))
        self.assertEqual(self.touch(state, x=1919., now=200), (1, 1919., 300.))

    def test_clock_failure_and_overflow_fail_closed(self):
        state = self.begin()
        self.assertEqual(self.lib.dp_tick(C.byref(state), 7, 2**64 - 1), 0)
        self.assertEqual(state.phase, 3)
        for generation, area, now in ((0, 1, 100), (7, 2, 100), (7, 1, 2**64-5000)):
            fresh = State()
            self.assertEqual(self.lib.dp_begin(C.byref(fresh), generation, area, now), 0)
            self.assertEqual(bytes(fresh), bytes(State()))

    def test_stop_and_new_session_ignore_old_callbacks(self):
        state = self.begin()
        self.commit(state)
        self.assertEqual(self.lib.dp_stop(C.byref(state), 6), 0)
        self.assertEqual(self.touch(state), (1, 100., 300.))
        self.assertEqual(self.lib.dp_stop(C.byref(state), 7), 1)
        self.assertEqual(self.touch(state), (0, -5., -6.))
        self.assertEqual(self.lib.dp_begin(C.byref(state), 7, 1, 103), 0)
        self.assertEqual(self.lib.dp_begin(C.byref(state), 8, 0, 103), 1)
        for bit in (1, 2, 4):
            self.assertEqual(self.ack(state, bit, generation=7, now=104), 0)
        self.assertEqual(state.ready, 0)
        for bit in (1, 2, 4):
            self.ack(state, bit, generation=8, now=104)
        self.assertEqual(self.touch(state, generation=8, x=1919.5, now=105),
                         (1, 1919.5, 300.))

    def test_touch_rejects_nonfinite_and_outside_without_writing(self):
        state = self.begin()
        self.commit(state)
        for x, y in ((-1, 0), (1280, 0), (0, 720), (math.nan, 0),
                     (0, math.inf), (math.inf, 0), (0, -math.inf)):
            self.assertEqual(self.touch(state, x, y), (0, -5., -6.))

    def test_surface_rebind_requires_future_frame_crop_and_layout(self):
        fn = self.lib.dp_rebind
        fn.argtypes = [C.POINTER(State), C.c_uint64, C.c_uint64]
        fn.restype = C.c_int
        state = self.begin()
        self.commit(state)
        self.assertEqual(fn(C.byref(state), 7, 103), 1)
        self.assertEqual((state.phase, state.serial, state.ready, state.deadline), (1, 2, 0, 5103))
        self.assertEqual(self.touch(state, now=104), (0, -5., -6.))
        for bit in (1, 2, 4):
            self.assertEqual(self.ack(state, bit, serial=1, now=104), 0)
        self.assertEqual(state.ready, 0)
        self.assertEqual(self.ack(state, 4, now=104), 0)
        self.assertEqual(self.ack(state, 1, now=104), 0)
        self.assertEqual(self.ack(state, 2, now=104), 1)
        self.assertEqual(self.touch(state, now=104), (1, 100., 300.))
        self.assertEqual(fn(C.byref(state), 7, 102), 1)
        self.assertEqual((state.phase, state.serial, state.last_now, state.deadline), (1, 3, 104, 5104))


if __name__ == '__main__':
    unittest.main()
