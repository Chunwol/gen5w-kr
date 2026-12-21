"""Run authored protocol code against refcounted platform-boundary fixtures."""
from pathlib import Path
import os
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
with tempfile.TemporaryDirectory(prefix='gen5w-protocol-') as directory:
    binary = Path(directory) / ('protocol.exe' if os.name == 'nt' else 'protocol')
    subprocess.run([shutil.which('gcc') or shutil.which('cc'), '-std=c99',
        '-O2', '-Wall', '-Wextra', '-Werror',
        str(ROOT / 'tests/portable_display_protocol.c'),
        str(ROOT / 'tools/portable/dalvik/display/display_protocol.c'),
        str(ROOT / 'tools/portable/dalvik/display/display_bind.c'),
        '-o', str(binary)], check=True)
    subprocess.run([str(binary)], check=True)
