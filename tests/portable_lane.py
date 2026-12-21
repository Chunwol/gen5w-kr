"""V039 native lane table patch: exact identity, no partial publication, OEM bytes."""
import ctypes
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
STOCK = ROOT.parent / 'analysis_private/hud-v039/sys/lib/libiap2session.so'
BEFORE = '910d59d4c1e892f0955e6033bbb45f6caf1ea24aa404d2371ef4178d5c1617e2'
AFTER = 'df484e77eda972612e45921a338003ed2b3226e9c3c60ffaf00ef4d9868d57d4'


class LanePatchTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.work = tempfile.TemporaryDirectory(prefix='gen5w-lane-')
        cls.folder = Path(cls.work.name)
        cls.binary = Path(os.environ.get('PORTABLE_PATCHER_BIN', ROOT / '.build/portable' /
                         ('dex-patch-host.exe' if os.name == 'nt' else 'dex-patch-host')))
        cls.run_prefix = (['qemu-arm'] if os.environ.get('PORTABLE_LANE_ARM') == '1' else [])
        cc = shutil.which('gcc') or shutil.which('cc')
        library = cls.folder / ('patch.dll' if os.name == 'nt' else 'patch.so')
        subprocess.run([cc, '-shared', '-fPIC', '-O2', str(ROOT / 'tools/portable/dex_patch.c'),
                        '-o', str(library)], check=True)
        cls.library = ctypes.CDLL(str(library))
        cls.patch = cls.library.dex_patch
        cls.patch.argtypes = [ctypes.c_char_p, ctypes.c_void_p, ctypes.c_size_t]
        cls.patch.restype = ctypes.c_int

    @classmethod
    def tearDownClass(cls):
        if os.name == 'nt':
            import _ctypes
            _ctypes.FreeLibrary(cls.library._handle)
        cls.work.cleanup()

    def run_patch(self, data, destination=None):
        with tempfile.TemporaryDirectory(dir=self.folder) as temp:
            source = Path(temp) / 'source.so'
            output = Path(temp) / 'output.so'
            source.write_bytes(data)
            if destination is not None:
                output.write_bytes(destination)
            result = subprocess.run([*self.run_prefix, str(self.binary), 'lane', str(source), str(output)])
            self.assertEqual(source.read_bytes(), data, 'source was modified')
            return result.returncode, output.read_bytes() if output.exists() else None

    def test_raw_entrypoint_rejects_forged_table_without_mutation(self):
        forged = bytearray(0x30c90)
        forged[0x30c7c:0x30c84] = bytes.fromhex('2f 6f 02 00 02 52 00 00')
        buffer = ctypes.create_string_buffer(bytes(forged), len(forged))
        self.assertEqual(self.patch(b'lane', buffer, len(forged)), 0)
        self.assertEqual(buffer.raw, forged)

    @unittest.skipUnless(STOCK.is_file(), 'private V039 sample unavailable')
    def test_stock_patches_only_lane_id_and_keeps_maneuver_entry(self):
        original = STOCK.read_bytes()
        self.assertEqual(hashlib.sha256(original).hexdigest(), BEFORE)
        rc, output = self.run_patch(original)
        self.assertEqual(rc, 0)
        self.assertEqual(hashlib.sha256(output).hexdigest(), AFTER)
        self.assertEqual(output[:0x30c80], original[:0x30c80])
        self.assertEqual(output[0x30c82:], original[0x30c82:])
        self.assertEqual(output[0x30c80:0x30c82], b'\x04\x52')
        self.assertEqual(output[0x30c64:0x30c7c], original[0x30c64:0x30c7c])

    @unittest.skipUnless(STOCK.is_file(), 'private V039 sample unavailable')
    def test_wrong_hash_truncations_and_already_patched_publish_nothing(self):
        original = STOCK.read_bytes()
        bad = bytearray(original)
        bad[0] ^= 1
        already = bytearray(original)
        already[0x30c80] = 4
        for data in [bytes(bad), bytes(already), b'', original[:0x30c80],
                     original[:0x30c82], original[:-1]]:
            with self.subTest(size=len(data)):
                self.assertEqual(self.run_patch(data), (1, None))

    @unittest.skipUnless(STOCK.is_file(), 'private V039 sample unavailable')
    def test_existing_destination_is_preserved(self):
        self.assertEqual(self.run_patch(STOCK.read_bytes(), b'keep'), (1, b'keep'))

    @unittest.skipUnless(STOCK.is_file() and os.name != 'nt', 'Linux stock fixture required')
    def test_prepare_preserves_original_and_seals_native_manifest(self):
        if self.run_prefix:
            self.skipTest('prepare integration uses the host executable')
        with tempfile.TemporaryDirectory(dir=self.folder) as temp:
            root = Path(temp) / 'root'
            bundle = Path(temp) / 'bundle'
            (root / 'system/lib').mkdir(parents=True)
            (root / 'data').mkdir()
            (bundle / 'bin').mkdir(parents=True)
            shutil.copy2(ROOT / 'tools/portable/prepare.sh', bundle / 'prepare.sh')
            shutil.copy2(self.binary, bundle / 'bin/dex-patch')
            source = root / 'system/lib/libiap2session.so'
            shutil.copy2(STOCK, source)
            env = dict(os.environ, PORTABLE_TEST_ROOT=str(root),
                       PORTABLE_TEST_HELPER=str(bundle / 'bin/dex-patch'))
            result = subprocess.run(['mksh', str(bundle / 'prepare.sh'), '/data/lane-plan',
                                     '--stock-origins', 'lane'], env=env, capture_output=True, text=True)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            plan = root / 'data/lane-plan'
            self.assertEqual(hashlib.sha256(source.read_bytes()).hexdigest(), BEFORE)
            self.assertEqual((plan / 'stock-origins/system/lib/libiap2session.so').read_bytes(),
                             source.read_bytes())
            fields = (plan / 'manifest').read_text().strip().split('|')
            self.assertEqual(fields[:4], ['lane', '/data/lane-plan/files/lane.so',
                                         '/system/lib/libiap2session.so', AFTER])
            self.assertEqual(hashlib.sha256((plan / 'files/lane.so').read_bytes()).hexdigest(), AFTER)
            self.assertFalse((plan / 'files/lane.so.part').exists())
            # Fresh install retry after rescue publication, before migration:
            # accept only the exact bundle's three-file guard footprint.
            guard = root / 'data/local/gen5w-portable/persistent/bootguard'
            (guard / 'bin').mkdir(parents=True)
            for source_name, guard_name in [('bootguard.sh', 'guard.sh'),
                                            ('recovery-usb/restore.sh', 'restore.sh')]:
                shutil.copy2(ROOT / 'tools/portable' / source_name, guard / guard_name)
            shutil.copy2(ROOT / 'tools/portable/bootguard.sh', bundle / 'bootguard.sh')
            shutil.copy2(ROOT / 'tools/portable/recovery-usb/restore.sh', bundle / 'bootguard-restore.sh')
            shutil.copy2(bundle / 'bin/dex-patch', guard / 'bin/dex-patch')
            retry = subprocess.run(['mksh', str(bundle / 'prepare.sh'), '/data/guard-retry',
                                    '--stock-origins', 'lane'], env=env, capture_output=True, text=True)
            self.assertEqual(retry.returncode, 0, retry.stdout + retry.stderr)
            (guard / 'count').write_text('0\n')
            blocked = subprocess.run(['mksh', str(bundle / 'prepare.sh'), '/data/unsafe-guard-retry',
                                      '--stock-origins', 'lane'], env=env, capture_output=True, text=True)
            self.assertNotEqual(blocked.returncode, 0)
            self.assertIn('persistent recovery manifest missing', blocked.stderr)
            (guard / 'count').unlink()
            for path in [guard / 'guard.sh', guard / 'restore.sh', guard / 'bin/dex-patch']:
                path.unlink()
            (guard / 'bin').rmdir()
            guard.rmdir()
            guard.parent.rmdir()
            # A faulty helper returning success with wrong bytes must never
            # produce a final source or a manifest row.
            native = bundle / 'bin/dex-patch'
            real = bundle / 'bin/dex-patch.real'
            native.rename(real)
            native.write_text('#!/bin/sh\nif [ "$1" = lane ]; then\n'
                              'printf wrong > "$3"; exit 0\nfi\n'
                              'exec "' + str(real) + '" "$@"\n')
            native.chmod(0o755)
            corrupt = subprocess.run(['mksh', str(bundle / 'prepare.sh'), '/data/corrupt-plan',
                                      '--stock-origins', 'lane'], env=env, capture_output=True, text=True)
            self.assertNotEqual(corrupt.returncode, 0)
            self.assertIn('native patch read-back differs', corrupt.stderr)
            self.assertFalse((root / 'data/corrupt-plan/files/lane.so').exists())
            self.assertEqual((root / 'data/corrupt-plan/manifest').read_bytes(), b'')
            wrong = bytearray(source.read_bytes())
            wrong[0] ^= 1
            source.write_bytes(wrong)
            denied = subprocess.run(['mksh', str(bundle / 'prepare.sh'), '/data/wrong-plan',
                                     '--stock-origins', 'lane'], env=env, capture_output=True, text=True)
            self.assertEqual(denied.returncode, 77, denied.stdout + denied.stderr)
            self.assertEqual((root / 'data/wrong-plan/manifest').read_bytes(), b'')


if __name__ == '__main__':
    unittest.main()
