"""Real session core and pthread mutex; only CF root refcount primitive doubled."""
from pathlib import Path
import os
import subprocess
import sys
import tempfile
ROOT=Path(__file__).resolve().parents[1]
if os.name=='nt':
    path='/mnt/'+ROOT.drive[0].lower()+ROOT.as_posix().split(':',1)[1]+'/tests/portable_display_session.py'
    sys.exit(subprocess.run(['wsl.exe','-e','python3',path]).returncode)
with tempfile.TemporaryDirectory(prefix='gen5w-session-') as directory:
    source=ROOT/'tools/portable/dalvik/display';binary=Path(directory)/'session'
    subprocess.run(['gcc','-std=c99','-O1','-g','-Wall','-Wextra','-Werror',
        '-fsanitize=address,undefined,float-cast-overflow','-fno-omit-frame-pointer',
        str(ROOT/'tests/portable_display_session.c'),
        *[str(source/name) for name in ('display_session.c','display_state.c','display_provenance.c')],
        '-pthread','-o',str(binary)],check=True)
    subprocess.run([str(binary)],check=True,timeout=20)
