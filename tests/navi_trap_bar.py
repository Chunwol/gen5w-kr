"""Regression contract for the V039 stock-navigation trap-bar seam."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
NAVI = (ROOT / 'tools/portable/adapters/src/kr/gen5w/portable/NaviAdapters.java').read_text(encoding='utf-8')
CORE = (ROOT / 'app/src/kr/gen5w/core/CoreService.java').read_text(encoding='utf-8')

# These are intentionally red until the bounded trap hook is implemented.
assert 'updateTBTTrapInfo' in NAVI
assert 'barGraphLevel' in NAVI
assert 'phoneBarGraphLevel' in NAVI
assert 'lastTrapFrame' in NAVI
assert 'OURS trapBar' in NAVI
assert 'putExtra("bar", active ? boundedBar : 0)' in CORE
assert 'notifyNaviPhoneGuiding(true, barLevel)' in CORE
assert 'arg 12' in NAVI or 'TRAP_BAR_INDEX = 11' in NAVI

# The receiver must carry the same stock formula output to com.mnsoft.navi for both sources.
assert 'TurnFrame.tbtBarGraphLevel' in CORE
assert 'active ? boundedBar : 0' in CORE
