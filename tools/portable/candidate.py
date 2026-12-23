"""Assemble the opt-in portability candidate without touching release outputs."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import stat
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
HERE = Path(__file__).resolve().parent
TIMER_SCRIPTS = ('common.sh', 'errors.sh', 'install-hold.sh', 'timer.sh')
BLUELINK_SCRIPTS = ('common.sh', 'errors.sh', 'install-hold.sh', 'quiet.sh', 'post.sh', 'preun.sh')


def git_output(*arguments: str) -> str:
    environment = os.environ.copy()
    dotgit = ROOT / '.git'
    if os.name != 'nt' and dotgit.is_file() and not environment.get('GIT_DIR'):
        reference = dotgit.read_text(encoding='utf-8').strip()
        if reference.startswith('gitdir: '):
            path = reference[8:].replace('\\', '/')
            if len(path) > 3 and path[1:3] == ':/':
                translated = Path('/mnt') / path[0].lower() / path[3:]
                if translated.is_dir():
                    environment['GIT_DIR'] = str(translated)
                    environment['GIT_WORK_TREE'] = str(ROOT)
    return subprocess.check_output(
        ['git', *arguments], cwd=ROOT, env=environment,
        text=True, encoding='utf-8', errors='replace'
    ).strip()


def no_symlink(path: Path) -> None:
    for part in (path, *path.parents):
        if part.is_symlink():
            raise ValueError('symlink path component is not permitted: ' + str(part))


def check_dalvik_inputs(directory: Path) -> None:
    """Dalvik artifacts must be built from this exact source (build.py records
    the digest) and the hook must never touch the bootclasspath."""
    import importlib.util
    spec = importlib.util.spec_from_file_location('gen5w_dalvik_build', HERE / 'dalvik' / 'build.py')
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    recorded = directory / 'source.sha256'
    if not recorded.is_file():
        raise ValueError('dalvik inputs carry no source.sha256; rebuild them with tools/portable/dalvik/build.py')
    if recorded.read_text(encoding='ascii').strip() != module.source_digest():
        raise ValueError('dalvik inputs were built from different sources; rebuild them with tools/portable/dalvik/build.py')
    if b'-Xbootclasspath' in (directory / 'libgen5whook.so').read_bytes():
        raise ValueError('libgen5whook.so changes the bootclasspath (shared dex cache rewrite)')


def check_audio_helper(helper, suffix=''):
    """The helper is git-ignored build output, so an old one can linger in a checkout.

    0.3.172-0.3.176 shipped a November build that never advertised wireless media
    (stream 102), and the iPhone kept all CarPlay sound (#15). The helper embeds
    the digests it was built for: require the current recipe's.
    """
    check_audio_bytes(helper.read_bytes(), helper.name, suffix)


def check_audio_bytes(data, name, suffix=''):
    recipe = json.loads((ROOT / 'tools/audio' / ('recipe' + suffix + '.json')).read_text(encoding='utf-8'))
    for key in ('original_sha256', 'patched_sha256'):
        if recipe[key].encode() not in data:
            raise ValueError(f'stale audio helper {name}: {key} differs from recipe {recipe["id"]}; '
                             'run tools/audio/build.py')


def check_tracked(sources, inputs: Path) -> None:
    """Checkout files must be the committed ones.

    A git-ignored build result does not show in `git status`, so one left over
    from an old build ships unnoticed. Compiled inputs belong in `inputs`, where
    source digests cover them; the audio helpers have check_audio_helper.
    """
    tracked = set(git_output('-c', 'core.quotepath=off', 'ls-files').splitlines())
    for source in sources:
        path = source.absolute()
        if inputs in path.parents or path.name in ('audio-patch', 'audio-patch-v035'):
            continue
        if path.relative_to(ROOT).as_posix() not in tracked:
            raise ValueError('not a committed file, refusing to package it: ' + str(path))


def check_apps_inputs(directory: Path) -> None:
    """Refuse stale core/host APKs and bridge DEX before staging any output."""
    import importlib.util
    spec = importlib.util.spec_from_file_location('gen5w_apps_build', HERE / 'build_apps.py')
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    recorded = directory / 'source.sha256'
    no_symlink(recorded.absolute())
    if not recorded.is_file():
        raise ValueError('apps inputs carry no source.sha256; rebuild them with tools/portable/build_apps.py')
    if recorded.read_text(encoding='ascii').strip() != module.source_digest():
        raise ValueError('apps inputs were built from different sources; rebuild them with tools/portable/build_apps.py')


def assemble(output: Path, inputs: Path, runtime: bool = False) -> None:
    output = output.absolute()
    inputs = inputs.absolute()
    no_symlink(output)
    no_symlink(inputs)
    resolved = output.resolve()
    # Only .build is a permitted destination inside this checkout.
    if resolved == ROOT or ROOT in resolved.parents:
        allowed = ROOT / '.build'
        if resolved == allowed or allowed not in resolved.parents:
            raise ValueError('candidate output must be outside source/release artifacts')
    if output.exists() or output.is_symlink():
        raise FileExistsError(output)
    files = {
        'bin/dex-patch': inputs / 'dex-patch',
        'prepare.sh': HERE / 'prepare.sh',
        'overlay.sh': HERE / 'overlay.sh',
        'portable.sh': HERE / 'portable.sh',
        'check.sh': HERE / 'check.sh',
        'framework.sh': HERE / 'framework.sh',
        'README.md': ROOT / 'docs/portable-candidate.md',
        'LICENSE': ROOT / 'LICENSE',
        'NOTICE.md': ROOT / 'NOTICE.md',
        'SOURCE.md': ROOT / 'SOURCE.md',
    }
    if runtime:
        for name in ('engine.jar', 'adapter.jar', 'libgen5whook.so', 'abi.sha256', 'hook-vm-test.jar'):
            files['dalvik/' + name] = inputs / 'dalvik' / name
        for name in ('runtime.sh', 'ap.sh', 'framework.sh', 'persistent-migrate.sh', 'persistent-start.sh', 'wrap-dipo.sh', 'wrap-gpm.sh', 'wrap-navi.sh', 'wrap-pp.sh', 'projection-stock.sh', 'wrap-common.sh', 'wrap-probe.sh', 'session.sh', 'diagnostics.sh', 'debug.sh', 'ui.sh', 'boot.sh', 'rescue.sh', 'rescue-watch.sh', 'bootguard.sh', 'state-reset.sh', 'package-pre.sh', 'package-post.sh', 'package-preun.sh', 'service.sh', 'NEMESIS.data', 'wifi-backend.sh', 'dongle.sh', 'network-adb.sh', 'core-ready.sh'):
            files[name] = HERE / name
        files['bootguard-restore.sh'] = HERE / 'recovery-usb/restore.sh'
        # USB Wi-Fi dongle payload (used only when the install-time check
        # chooses the dongle): the stand-in module, driver modules, catalog
        # and firmware. Built from the kernel GPL source (tools/usb-wifi).
        dongle = ROOT / 'tools/usb-wifi/package/files'
        files['dongle/bcmdhd.ko'] = dongle / 'bcmdhd.ko'
        for source in sorted((dongle / 'modules').iterdir()):
            files['dongle/modules/' + source.name] = source
        for source in sorted(path for path in (dongle / 'firmware').rglob('*') if path.is_file()):
            files['dongle/firmware/' + source.relative_to(dongle / 'firmware').as_posix()] = source
        # Firmware and GPL licences travel with the binaries they cover.
        for source in sorted((dongle.parent / 'licenses').iterdir()):
            files['dongle/licenses/' + source.name] = source
        # The stock-warning timer and Bluelink reminder packages, unchanged, as services.
        for name in TIMER_SCRIPTS:
            files['timer/' + name] = ROOT / 'packages/consent-timer/scripts' / name
        for name in BLUELINK_SCRIPTS:
            files['bluelink/' + name] = ROOT / 'packages/bluelink-quiet/scripts' / name
        # USB drive log (simple log, default on): portable service + the shared drive-log helpers.
        files['drivelog/service.sh'] = HERE / 'drivelog.sh'
        for name in ('common.sh', 'install-hold.sh'):
            files['drivelog/' + name] = ROOT / 'packages/drive-log/scripts' / name
        for name, source in (('bridge.dex', inputs / 'apps/bridge.dex'),
                             ('wireless-host.apk', inputs / 'apps/wireless-host.apk'),
                             ('gen5w-core.apk', inputs / 'apps/gen5w-core.apk')):
            files['app/' + name] = source
    for name in ('com.hkmc.software.connectivity.carplay_wireless.xml',
                 'com.hkmc.software.connectivity.androidauto_wireless.xml',
                 'com.hkmc.software.wifihotspot.xml'):
        files['permissions/' + name] = ROOT / 'packages/wireless-enable/files/permissions' / name
    files['bin/aa-native-patch'] = ROOT / 'packages/core/bin/aa-native-patch'
    files['bin/iap2-lane-patch'] = ROOT / 'packages/core/bin/iap2-lane-patch'
    # The reviewed audio helper remains hash-bound; an unknown native ABI skips audio.
    for suffix in ('', '-v035'):
        helper = ROOT / 'packages/audio-format/bin' / ('audio-patch' + suffix)
        if helper.is_file():
            check_audio_helper(helper, suffix)
            files['bin/audio-patch' + suffix] = helper
            if runtime and not suffix:
                # timer/common.sh verifies SystemUI.odex with $PKG/bin/sha256-check.
                files['bin/sha256-check'] = helper
            files['audio/recipe' + suffix + '.sh'] = ROOT / 'packages/audio-format/scripts' / ('recipe' + suffix + '.sh')
        elif runtime:
            raise FileNotFoundError(f'{helper} is missing; run tools/audio/build.py')
    regional_audio = inputs / 'audio/audio-region-patch'
    if regional_audio.is_file():
        if (inputs / 'audio/BUILD-FAILED').exists():
            raise ValueError('incomplete regional audio build')
        files['bin/audio-region-patch'] = regional_audio
    for source in files.values():
        no_symlink(source.absolute())
        if not source.is_file():
            raise FileNotFoundError(source)
    check_tracked(files.values(), inputs)
    if runtime:
        check_dalvik_inputs(inputs / 'dalvik')
        check_apps_inputs(inputs / 'apps')
    output.parent.mkdir(parents=True, exist_ok=True)
    stage = Path(tempfile.mkdtemp(prefix='.portable-candidate-', dir=output.parent))
    try:
        for name, source in files.items():
            target = stage / name
            target.parent.mkdir(parents=True, exist_ok=True)
            # Refuse a source replaced by a symlink after the preflight.
            no_symlink(source.absolute())
            descriptor = os.open(source, os.O_RDONLY | getattr(os, 'O_NOFOLLOW', 0))
            with os.fdopen(descriptor, 'rb') as stream:
                if not stat.S_ISREG(os.fstat(stream.fileno()).st_mode):
                    raise ValueError('candidate input must be a regular file')
                with target.open('xb') as destination:
                    shutil.copyfileobj(stream, destination)
            target.chmod(0o755 if name.endswith('.sh') or name.startswith('bin/') else 0o644)
        metadata = {
            'format': 1,
            'activation': 'persistent-system-next-boot-wireless' if runtime else 'manual',
            'system_changes': 'allowlisted-/system-with-immutable-stock-restore' if runtime else 'none-until-explicit-apply',
            'vehicle_verified': False,
            'structural_patches': ['bt', 'route', 'lane', 'dipo', 'gpm', 'hotspot'],
            'runtime_hooks': 'persistent-verified-start-without-zygote-restart' if runtime else 'separate-explicit-activation-required',
            'source_revision': git_output('rev-parse', 'HEAD'),
            'source_dirty': bool(git_output('status', '--porcelain')),
            'audio_compatibility': 'reviewed-elf-regions' if 'bin/audio-region-patch' in files else 'legacy-exact-profiles',
        }
        (stage / 'CANDIDATE.json').write_text(json.dumps(metadata, indent=2) + '\n', encoding='utf-8', newline='\n')
        hashes = []
        for path in sorted(stage.rglob('*')):
            if path.is_file():
                hashes.append(hashlib.sha256(path.read_bytes()).hexdigest() + '  ' + path.relative_to(stage).as_posix())
        (stage / 'SHA256SUMS').write_text('\n'.join(hashes) + '\n', encoding='ascii', newline='\n')
        # mkdir reserves the destination without POSIX rename replacing a
        # concurrently created empty directory.
        no_symlink(output)
        for directory in (path for path in stage.rglob('*') if path.is_dir()):
            directory.chmod(0o755)
        output.mkdir(mode=0o755)
        output.chmod(0o755)
        try:
            for child in stage.iterdir():
                child.rename(output / child.name)
            stage.rmdir()
        except BaseException:
            shutil.rmtree(output)
            raise
    except BaseException:
        if stage.exists(): shutil.rmtree(stage)
        raise


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, default=ROOT / '.build/portable/candidate')
    parser.add_argument('--inputs', type=Path, default=ROOT / '.build/portable')
    parser.add_argument('--build', action='store_true')
    parser.add_argument('--ndk', type=Path)
    parser.add_argument('--runtime', action='store_true', help='include automatic startup and locally probed authored Dalvik adapters')
    args = parser.parse_args()
    if args.build:
        command = [os.sys.executable, str(HERE / 'build.py')]
        if args.ndk:
            command += ['--ndk', str(args.ndk)]
        subprocess.run(command, cwd=ROOT, check=True)
    assemble(args.output, args.inputs, runtime=args.runtime)
    print('Candidate assembled:', args.output)


if __name__ == '__main__':
    main()
