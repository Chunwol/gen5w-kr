"""Release gate for a built portable package.

  python tools/release/check_package.py ZIP [--previous ZIP] [--accept MEMBER]...

1. The package was assembled from a clean checkout of this HEAD.
2. The audio helper is the one the current recipe describes.
3. Every compiled member that differs from the previous release has a source
   change to explain it.

v0.3.172-v0.3.174 failed (2) and (3): the audio helper changed although nobody
had touched tools/audio, and CarPlay sound stayed on the iPhone (#15).
"""
import argparse
import hashlib
import importlib.util
from io import BytesIO
import json
from pathlib import Path
import re
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[2]


def load(relative):
    spec = importlib.util.spec_from_file_location('release_' + Path(relative).stem, ROOT / relative)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def binary_sources():
    """Compiled member (or directory prefix) -> the paths it is built from."""
    dalvik = load('tools/portable/dalvik/build.py').SOURCE_ROOTS
    apps = load('tools/portable/build_apps.py').SOURCE_ROOTS
    return {
        'bin/audio-patch': ('tools/audio',),
        'bin/audio-patch-v035': ('tools/audio',),
        'bin/audio-region-patch': ('tools/audio',),
        'bin/sha256-check': ('tools/audio',),
        'bin/dex-patch': tuple('tools/portable/' + name for name in (
            'build.py', 'main.c', 'dex_patch.c', 'dex_patch.h', 'supervision.c', 'runtime.c', 'stat.S', 'sha256.h'))
            + ('tools/audio/runtime.c', 'tools/audio/syscalls.S'),
        'bin/aa-native-patch': ('packages/core/bin/aa-native-patch',),
        'bin/iap2-lane-patch': ('packages/core/bin/iap2-lane-patch',),
        'dalvik/': tuple(dalvik),
        'app/': tuple(apps),
        'dongle/': ('tools/usb-wifi/package',),
    }


def is_compiled(name, data):
    return name.startswith(('bin/', 'dalvik/', 'app/', 'dongle/')) or data[:4] == b'\x7fELF' or data[:4] == b'dex\n'


def fingerprint(name, data):
    """Ignore archive timestamps and signatures: compare the code and manifest."""
    if name.endswith(('.jar', '.apk')):
        with zipfile.ZipFile(BytesIO(data)) as archive:
            return tuple((n, hashlib.sha256(archive.read(n)).hexdigest())
                         for n in sorted(archive.namelist()) if not n.startswith('META-INF/'))
    return hashlib.sha256(data).hexdigest()


def git_changed(old, new, paths):
    code = subprocess.run(['git', 'diff', '--quiet', old, new, '--', *paths], cwd=ROOT).returncode
    if code not in (0, 1):
        raise ValueError(f'cannot compare {old} with {new}; fetch the previous release commit first')
    return code == 1


def unexplained(files, previous, changed, sources=None):
    """Compiled members that differ from the previous release without a source change."""
    sources = sources or binary_sources()
    problems = []
    for name in sorted(set(files) | set(previous)):
        old, new = previous.get(name), files.get(name)
        if not is_compiled(name, new if new is not None else old):
            continue
        if old is not None and new is not None and fingerprint(name, old) == fingerprint(name, new):
            continue
        paths = next((p for key, p in sources.items() if name == key or (key.endswith('/') and name.startswith(key))), None)
        if paths is None or not changed(paths):
            problems.append(name)
    return problems


def check_revision(info, head):
    if info['source_revision'] != head:
        raise ValueError(f'package was built from {info["source_revision"]}, HEAD is {head}')
    if info['source_dirty']:
        raise ValueError('package was built from a dirty checkout')


def check_audio(files):
    candidate = load('tools/portable/candidate.py')
    for suffix in ('', '-v035'):
        name = 'bin/audio-patch' + suffix
        if name not in files:
            raise ValueError('package has no ' + name)
        candidate.check_audio_bytes(files[name], name, suffix)


def read_zip(path):
    with zipfile.ZipFile(path) as archive:
        return {name: archive.read(name) for name in archive.namelist()}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('zip', type=Path)
    parser.add_argument('--previous', type=Path, help='package of the previous release')
    parser.add_argument('--accept', action='append', default=[], metavar='MEMBER',
                        help='compiled member reviewed by hand although its source did not change')
    args = parser.parse_args()
    files = read_zip(args.zip)
    info = json.loads(files['CANDIDATE.json'])
    head = subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=ROOT, text=True).strip()
    try:
        load('tools/portable/artifact.py').audit(dict(files))
        check_revision(info, head)
        check_audio(files)
        if args.previous:
            previous = read_zip(args.previous)
            base = json.loads(previous['CANDIDATE.json'])['source_revision']
            if not re.fullmatch('[0-9a-f]{40}', base):
                raise ValueError('previous package has no source revision')
            problems = unexplained(files, previous, lambda paths: git_changed(base, head, paths))
            for name in problems:
                print(('ACCEPTED ' if name in args.accept else 'UNEXPLAINED ') + name)
            left = [name for name in problems if name not in args.accept]
            if left:
                raise ValueError('compiled members changed since the previous release without a source change: ' + ', '.join(left))
    except (ValueError, AssertionError) as error:
        sys.exit('RELEASE REFUSED: ' + str(error))
    print('RELEASE CHECK OK', head)


if __name__ == '__main__':
    main()
