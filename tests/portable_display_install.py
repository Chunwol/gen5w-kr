"""Execute real patch-transaction logic with injected memory/permission faults."""
from pathlib import Path
import os
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
with tempfile.TemporaryDirectory(prefix='gen5w-display-install-') as directory:
    binary = Path(directory) / ('install.exe' if os.name == 'nt' else 'install')
    subprocess.run([shutil.which('gcc') or shutil.which('cc'), '-std=c99',
        '-O2', '-Wall', '-Wextra', '-Werror',
        str(ROOT / 'tests/portable_display_install.c'),
        str(ROOT / 'tools/portable/dalvik/display/display_install.c'),
        '-o', str(binary)], check=True)
    subprocess.run([str(binary)], check=True)
