"""SETUP may precede /info: the first SETUP's viewAreas offer must not wait for a display UUID.

The session core and tests/portable_display_session.c are built for that order ("SETUP acceptance must survive a
later /info display UUID"). The 0.3.117 "&& has_uuid" gate in the native setup() hook refused every offer made
before /info, and the 0.3.126 car drive (E: 32 GB USB, 2026-12-10) never negotiated: the stream SETUPs logged
afterwards all show uuid=1. display_native.c is ARM-only, so this guards the two source lines that decide it;
the state machine behind them has real tests in portable_display_session.c.
"""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
source = (ROOT / 'tools/portable/dalvik/display/display_native.c').read_text(encoding='utf-8')

setup = source[source.index('static THUMB int setup('):]
setup = setup[:setup.index('static THUMB void teardown(')]
offer = re.search(r'if \(dyn && !rc && resp_ok && views==1[^\n]*\) \{', setup)
assert offer, 'setup() offer condition not found'
assert 'has_uuid' not in offer.group(0), 'a known display UUID must not be a precondition of the SETUP offer'
assert 'dp_session_begin(&owner,session,initial_area,now)' in setup, 'an accepted offer must begin the session'

render = source[source.index('static int classify_render('):]
render = render[:render.index('static THUMB int render(')]
assert 'dp_session_uuid_wait_ok_locked(&owner,now)' in render, \
    'a session suspended for want of the UUID must stop skipping frames at the transition deadline'
assert 'DP_RENDER_BASELINE' in render.split('dp_session_uuid_wait_ok_locked(&owner,now)', 1)[1].splitlines()[1], \
    'when the UUID wait runs out the frame is rendered stock'

print('PASS display SETUP offer does not require a known display UUID; the UUID wait is bounded')
