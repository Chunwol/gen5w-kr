"""Real bounded packet/decoder provenance and geometry-state composition."""
from pathlib import Path
import os
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
with tempfile.TemporaryDirectory(prefix='gen5w-provenance-') as directory:
    binary = Path(directory) / ('provenance.exe' if os.name == 'nt' else 'provenance')
    subprocess.run([shutil.which('gcc') or shutil.which('cc'), '-std=c99',
        '-O2', '-Wall', '-Wextra', '-Werror',
        str(ROOT / 'tests/portable_display_provenance.c'),
        str(ROOT / 'tools/portable/dalvik/display/display_provenance.c'),
        str(ROOT / 'tools/portable/dalvik/display/display_state.c'),
        '-o', str(binary)], check=True)
    subprocess.run([str(binary)], check=True)
