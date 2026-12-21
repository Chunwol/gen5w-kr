"""Real Linux process-memory operations, including permission enforcement."""
from pathlib import Path
import os
import shutil
import subprocess
import tempfile
import sys

ROOT = Path(__file__).resolve().parents[1]
if os.name == 'nt':
    linux_script = '/mnt/' + ROOT.drive[0].lower() + ROOT.as_posix().split(':', 1)[1] + '/tests/portable_display_memory.py'
    sys.exit(subprocess.run(['wsl.exe', '-e', 'python3', linux_script]).returncode)
with tempfile.TemporaryDirectory(prefix='gen5w-display-memory-') as directory:
    binary = Path(directory) / 'memory'
    subprocess.run([shutil.which('gcc') or shutil.which('cc'), '-std=c99',
        '-O2', '-Wall', '-Wextra', '-Werror',
        str(ROOT / 'tests/portable_display_memory.c'),
        str(ROOT / 'tools/portable/dalvik/display/display_memory.c'),
        str(ROOT / 'tools/portable/dalvik/display/display_install.c'),
        '-o', str(binary)], check=True)
    subprocess.run([str(binary)], check=True)
