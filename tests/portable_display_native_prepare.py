"""Preparation refusal paths on an actual Linux process, without OEM loading."""
from pathlib import Path
import os
import subprocess
import sys
import tempfile

ROOT=Path(__file__).resolve().parents[1]
if os.name=='nt':
    path='/mnt/'+ROOT.drive[0].lower()+ROOT.as_posix().split(':',1)[1]+'/tests/portable_display_native_prepare.py'
    sys.exit(subprocess.run(['wsl.exe','-e','python3',path]).returncode)
with tempfile.TemporaryDirectory(prefix='gen5w-native-prepare-') as directory:
    source=ROOT/'tools/portable/dalvik/display'
    binary=Path(directory)/'prepare'
    subprocess.run(['gcc','-std=c99','-O2','-Wall','-Wextra','-Werror',
        str(ROOT/'tests/portable_display_native_prepare.c'),
        *[str(source/name) for name in ('display_native_prepare.c','display_prepare.c',
        'display_thumb.c','display_modules.c','display_stock.c','display_memory.c',
        'display_install.c','display_bind.c')],'-ldl','-o',str(binary)],check=True)
    subprocess.run([str(binary)],check=True)
