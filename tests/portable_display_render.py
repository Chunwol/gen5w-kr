"""Execute the production render classifier with real transition deadlines.

The renderer window and decoded frame are boundary doubles. No compositor or
phone behavior is claimed; a timed-out command must not switch canvas formats.
"""
from pathlib import Path
import os
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
if os.name == 'nt':
    path = '/mnt/' + ROOT.drive[0].lower() + ROOT.as_posix().split(':', 1)[1] + '/tests/portable_display_render.py'
    sys.exit(subprocess.run(['wsl.exe', '-e', 'python3', path]).returncode)

directory = ROOT / 'tools/portable/dalvik/display'
native = (directory / 'display_native.c').read_text(encoding='utf-8')
begin = native.index('enum { DP_RENDER_BASELINE=')
end = native.index('static THUMB int render(', begin)
harness = r'''
#include "display_session.h"
#include <assert.h>
#include <string.h>
#include <stdio.h>
static DPSession owner = {.mutex=PTHREAD_MUTEX_INITIALIZER};
typedef struct { DPFrameLabel decoded; int decoded_valid; } Local;
''' + native[begin:end] + r'''
static int classify(Local *frame, uint64_t now) {
    uint64_t gen,serial;int phase,neg,win,same;uintptr_t jw,rw;
    uintptr_t renderer=42;
    return classify_render(frame,&renderer,now,&gen,&serial,&phase,&neg,&win,&same,&jw,&rw);
}
static void start(int committed) {
    owner.root=(DPRef)1;owner.uuid=(DPRef)2;owner.window=42;
    owner.generation=1;owner.negotiated=1;owner.suspended=0;
    memset(&owner.state,0,sizeof(owner.state));
    assert(dp_begin(&owner.state,1,0,100));
    owner.state.committed=committed;
    owner.header=(DPFrameLabel){.generation=1,.serial=1,.geometry={1920,720,0,0,1920,720}};
}
int main(void) {
    Local frame={0};
    assert(classify(&frame,100)==DP_RENDER_BASELINE);
    start(0);frame.decoded_valid=1;frame.decoded=owner.header;
    assert(classify(&frame,101)==DP_RENDER_DYNAMIC);
    assert(classify(&frame,5100)==DP_RENDER_SKIP);
    assert(owner.state.phase==DP_FAILED);
    assert(classify(&frame,5101)==DP_RENDER_SKIP);
    start(-1);
    assert(classify(&frame,5100)==DP_RENDER_BASELINE);
    start(0);owner.suspended=1;owner.uuid=0;
    assert(classify(&frame,5100)==DP_RENDER_SKIP);
    start(0);frame.decoded=owner.header;
    assert(classify(&frame,102)==DP_RENDER_DYNAMIC);
    frame.decoded.serial=0;
    assert(classify(&frame,103)==DP_RENDER_SKIP);
    owner.root=0;
    assert(classify(&frame,104)==DP_RENDER_BASELINE);
    puts("PASS render timeout preserves presented canvas; initial stock fallback, recovery and stale-frame gating");
}
'''
with tempfile.TemporaryDirectory(prefix='gen5w-render-') as tmp:
    source = Path(tmp) / 'render.c'
    source.write_text(harness, encoding='utf-8')
    binary = Path(tmp) / 'render'
    subprocess.run(['gcc', '-std=c99', '-O1', '-g', '-Wall', '-Wextra', '-Werror',
                    '-fsanitize=address,undefined', '-I', str(directory), str(source),
                    *[str(directory / name) for name in ('display_session.c', 'display_state.c', 'display_provenance.c')],
                    '-pthread', '-o', str(binary)], check=True)
    subprocess.run([str(binary)], check=True, timeout=20)
