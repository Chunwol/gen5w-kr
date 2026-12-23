"""Release gate: a compiled member may change only together with its source (#15)."""
import importlib.util
from io import BytesIO
import json
from pathlib import Path
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('check_package', ROOT / 'tools/release/check_package.py')
gate = importlib.util.module_from_spec(spec)
spec.loader.exec_module(gate)
ELF = b'\x7fELF'


def jar(dex, stamp):
    data = BytesIO()
    with zipfile.ZipFile(data, 'w') as archive:
        archive.writestr(zipfile.ZipInfo('classes.dex', stamp), dex)
        archive.writestr('META-INF/CERT.SF', repr(stamp))
    return data.getvalue()


class ReleasePackageTests(unittest.TestCase):
    def test_the_0_3_172_mistake_is_reported(self):
        old = {'bin/audio-patch': ELF + b'good', 'bin/sha256-check': ELF + b'good', 'ui.sh': b'1'}
        new = {'bin/audio-patch': ELF + b'stale', 'bin/sha256-check': ELF + b'stale', 'ui.sh': b'2'}
        self.assertEqual(gate.unexplained(new, old, lambda paths: False), ['bin/audio-patch', 'bin/sha256-check'])
        self.assertEqual(gate.unexplained(new, old, lambda paths: 'tools/audio' in paths), [])
        self.assertEqual(gate.unexplained(old, dict(old), lambda paths: False), [])

    def test_removed_added_and_unmapped_members_are_reported(self):
        self.assertEqual(gate.unexplained({}, {'bin/dex-patch': ELF}, lambda paths: False), ['bin/dex-patch'])
        self.assertEqual(gate.unexplained({'other.so': ELF}, {}, lambda paths: True), ['other.so'])

    def test_archives_compare_by_code_not_timestamp(self):
        old = {'dalvik/engine.jar': jar(b'dex', (2026, 1, 1, 0, 0, 0))}
        same = {'dalvik/engine.jar': jar(b'dex', (2026, 2, 2, 0, 0, 0))}
        other = {'dalvik/engine.jar': jar(b'dex2', (2026, 1, 1, 0, 0, 0))}
        self.assertEqual(gate.unexplained(same, old, lambda paths: False), [])
        self.assertEqual(gate.unexplained(other, old, lambda paths: False), ['dalvik/engine.jar'])

    def test_revision_must_be_clean_head(self):
        head = 'a' * 40
        gate.check_revision({'source_revision': head, 'source_dirty': False}, head)
        for info in ({'source_revision': 'b' * 40, 'source_dirty': False}, {'source_revision': head, 'source_dirty': True}):
            with self.assertRaises(ValueError):
                gate.check_revision(info, head)

    def test_audio_helper_must_match_recipe(self):
        files = {}
        for suffix in ('', '-v035'):
            recipe = json.loads((ROOT / f'tools/audio/recipe{suffix}.json').read_text(encoding='utf-8'))
            files['bin/audio-patch' + suffix] = (recipe['original_sha256'] + recipe['patched_sha256']).encode()
        gate.check_audio(files)
        with self.assertRaisesRegex(ValueError, 'stale audio helper'):
            gate.check_audio(dict(files, **{'bin/audio-patch': b'f88eb320' * 16}))
        with self.assertRaisesRegex(ValueError, 'package has no'):
            gate.check_audio({})

    def test_every_source_path_exists(self):
        for paths in gate.binary_sources().values():
            for path in paths:
                self.assertTrue((ROOT / path).exists(), path)


if __name__ == '__main__':
    unittest.main()
