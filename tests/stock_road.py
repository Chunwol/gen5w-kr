"""The road of the stock navigation engine on its way to the core: engine record, crash note, sending."""
import ast
from pathlib import Path
import os
import shutil
import subprocess
import repo_tmp as tempfile

ROOT = Path(__file__).resolve().parents[1]
stubs_code = (ROOT / 'tests/portable_adapters.py').read_text(encoding='utf-8').split('HARNESS=', 1)[0]
space = {'__file__': str(ROOT / 'tests/portable_adapters.py')}
exec(stubs_code, space)
STUBS = dict(space['STUBS'])

# The record as the V039 260902 engine wrote it in an emulator, after its own setters were given these values.
RECORD = (
    'f0184e142b7bb9028021cd003412000000000000000000000000000000000000000000000000000000000000000000000000'
    '0000000000000000000000000000000000000000000000000000000000000000000000000000fefffffffeffffffffffffff'
    'ffffffff00000000171300f1070000000326a000000000000000000000000100de0000006f0000000406000301000000feff'
    'ffff00000000000000000000000000000000000001000000000000000000000000000000000000000000000000fefffffffe'
    'fffffffeffffff00000000000000000000000000000000000000000000000000000000000000000000000000000000000000'
    '0000000000000000000000000000000000000000000000000000000000feffffff0000000000000000a5a5a5a5a5a5a5a5a5'
    'a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5'
    'a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5')
C_TEST = r'''
#define NP_HOST_TEST 1
#include "@SOURCE@"
#include <stdio.h>
#include <stdlib.h>
static int hexdigit(int c) { return c <= '9' ? c - '0' : c - 'a' + 10; }
#define CHECK(x) do { if (!(x)) { fprintf(stderr, "line %d: %s\n", __LINE__, #x); return 1; } } while (0)
int main(void) {
    static const char hex[] = "@RECORD@";
    uint8_t r[NP_RECORD + NP_GUARD]; int64_t v[NP_VALUES]; size_t i;
    CHECK(sizeof(hex) - 1 == 2 * sizeof(r));
    for (i = 0; i < sizeof(r); i++) r[i] = (uint8_t)(hexdigit(hex[2 * i]) << 4 | hexdigit(hex[2 * i + 1]));
    CHECK(np_decode(r, v) == NP_OK);
    CHECK(v[0] == 126 * 360000 + 350123 && v[1] == 37 * 360000 + 123456 && v[2] == 0x1234);
    CHECK(v[4] == (0x7f1LL << 24 | 0x1317) && v[5] == (5 << 21 | 19 << 9 | 3) && v[6] == 1);
    CHECK(v[7] == 111 && v[8] == 222 && v[9] == 3 && v[10] == 0 && v[11] == 1 && v[12] == 4 && v[13] == 6);
    memset(r + 0x74, 0xff, 8); CHECK(np_decode(r, v) == NP_NO_ROAD);
    r[NP_RECORD + 5] = 0; CHECK(np_decode(r, v) == NP_OVERRUN);
    { /* the component list: {vtable, list, not-single}, {_, next, prev}, {next, prev, component} */
        uintptr_t node[3], list[3], c[3] = {1, 0, 0};
        CHECK(!np_component(0) && !np_component(c));
        c[1] = (uintptr_t)list; list[1] = list[2] = (uintptr_t)(list + 1); CHECK(!np_component(c));
        list[1] = list[2] = (uintptr_t)node; node[0] = node[1] = (uintptr_t)(list + 1); node[2] = 0; CHECK(!np_component(c));
        node[2] = (uintptr_t)r; CHECK(np_component(c) == r);
        c[2] = 1; CHECK(!np_component(c));
    }
    { /* a component whose position object is being built or taken down is not asked */
        static uint8_t manager[0x20], info[0x200]; uintptr_t p = (uintptr_t)info, source = 1;
        CHECK(!np_running(0) && !np_running(manager));
        memcpy(manager + 0xc, &p, sizeof(p)); CHECK(!np_running(manager));
        info[0x4a] = 1; CHECK(!np_running(manager));
        memcpy(info + 0x1b4, &source, sizeof(source)); CHECK(np_running(manager));
        info[0x4a] = 0; CHECK(!np_running(manager));
    }
    { /* only the very code that was read is ever run */
        static uint8_t copy[NP_CODE_BYTES]; uint8_t *image = calloc(1, 0x2d80000); CHECK(image);
        CHECK(!np_same_code((uintptr_t)image, copy)); free(image);
    }
    puts("stock road record: ok"); return 0;
}
'''.replace('@RECORD@', RECORD)

PROBE = r'''
package kr.gen5w.portable;
import java.nio.ByteBuffer;
public class StockRoadProbe {
  static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
  static int sent(char last) {
    int n = 0;
    synchronized (android.net.LocalSocket.sent) {
      for (byte[] p : android.net.LocalSocket.sent) if (p.length > 4 && p[0] == 'S' && p[1] == 'R' && p[2] == 'D' && p[3] == last) n++;
    }
    return n;
  }
  static void waitFor(java.util.concurrent.Callable<Boolean> what, String name) throws Exception {
    for (int i = 0; i < 400; i++) { if (what.call()) return; Thread.sleep(10); }
    throw new AssertionError("timeout: " + name);
  }
  public static void main(String[] args) throws Throwable {
    // A process that died inside the query leaves its mark; the query stays off until another build comes.
    ByteBuffer note = ByteBuffer.allocate(16);
    StockRoadForwarder.checkNote(note, 129); check(StockRoadForwarder.allowed(note), "first start");
    StockRoadForwarder.checkNote(note, 129); check(StockRoadForwarder.allowed(note), "clean restart");
    note.putInt(8, 1); StockRoadForwarder.checkNote(note, 129); check(!StockRoadForwarder.allowed(note), "died inside");
    StockRoadForwarder.checkNote(note, 129); check(!StockRoadForwarder.allowed(note), "stays off");
    StockRoadForwarder.checkNote(note, 130); check(StockRoadForwarder.allowed(note), "another build tries again");
    check(!StockRoadForwarder.allowed(null), "no note, no query");

    long[] a = new long[14], b = new long[14]; b[NaviPosition.LINK] = 1;
    check(StockRoadForwarder.due(true, 0, a, Integer.MIN_VALUE, null, 0), "first");
    check(!StockRoadForwarder.due(true, 0, a, 0, a, 999) && StockRoadForwarder.due(true, 0, a, 0, a, 1000), "same road once a second");
    check(StockRoadForwarder.due(true, 0, b, 0, a, 1), "another road at once");
    check(!StockRoadForwarder.due(false, -3, a, -3, null, 9999) && StockRoadForwarder.due(false, -4, a, -3, null, 1), "states");

    a[0] = 45710123; a[1] = 13443456; a[4] = 7; a[5] = 10526723; a[6] = 1; a[11] = 1;
    byte[] p = StockRoadForwarder.packet(5000, 0, a);
    java.io.DataInputStream in = new java.io.DataInputStream(new java.io.ByteArrayInputStream(p));
    check(in.readInt() == 0x53524431, "SRD1");
    kr.gen5w.map.StockRoad road = kr.gen5w.map.StockRoad.read(in, in.readInt());
    check(road != null && road.captureMs == 5000 && road.lonU == 45710123 && road.latU == 13443456 && road.link == 10526723
        && road.forward && road.underpass && !road.overpass && in.read() < 0, "the core reads what was sent");

    // Only while the phone guides, and not before the engine has been up for a while.
    android.content.Context c = new android.content.Context(); c.pkg = "com.mnsoft.navi"; c.files = new java.io.File(args[0]);
    android.os.Handler.pending.clear(); check(ProjectionAdapters.install(c), "install"); android.os.Handler.flush();
    com.hkmc.cluster.NavigationCluster nc = new com.hkmc.cluster.NavigationCluster();
    android.os.SystemClock.nowMs = 1000L;
    Hook.call("dropTbtSubInfo10", nc, 0f, -3, 15, 255, 255, 3, 3, 90f, 0, 255);
    final android.content.Intent on = new android.content.Intent("kr.gen5w.action.PHONE_GUIDING");
    on.activeExtra = true; on.tsExtra = 1000L; c.registeredReceiver.onReceive(c, on);
    Thread.sleep(400); check(NaviPosition.calls == 0, "not asked for");
    on.roadExtra = true; on.tsExtra = 1100L; c.registeredReceiver.onReceive(c, on);
    Thread.sleep(400); check(NaviPosition.calls == 0, "the engine is not up long enough");
    android.os.SystemClock.nowMs = 17000L; on.tsExtra = 17000L; c.registeredReceiver.onReceive(c, on);
    waitFor(new java.util.concurrent.Callable<Boolean>() { public Boolean call() { return sent('1') >= 1; } }, "sent");
    int before = sent('1'); NaviPosition.link = 78;
    waitFor(new java.util.concurrent.Callable<Boolean>() { public Boolean call() { return NaviPosition.calls > 3; } }, "asked on");
    check(sent('1') > before, "another road is sent although no second has passed");
    on.activeExtra = false; on.tsExtra = 17001L; c.registeredReceiver.onReceive(c, on);
    Thread.sleep(600); int calls = NaviPosition.calls; Thread.sleep(600);
    check(NaviPosition.calls == calls, "guidance over, no more questions");

    // The engine went away or is not up yet: it gets its settle time again, from the first call it makes.
    android.os.SystemClock.nowMs = 40000L; NaviPosition.status = NaviPosition.NOT_READY;
    on.activeExtra = true; on.roadExtra = true; on.tsExtra = 40000L; c.registeredReceiver.onReceive(c, on);
    final int first = calls;
    waitFor(new java.util.concurrent.Callable<Boolean>() { public Boolean call() { return NaviPosition.calls > first; } }, "asked again");
    NaviPosition.status = NaviPosition.OK;
    Thread.sleep(1300); check(NaviPosition.calls == first + 1, "not asked while the engine is away");
    Hook.call("dropTbtSubInfo10", nc, 0f, -3, 15, 255, 255, 3, 3, 90f, 0, 255);
    android.os.SystemClock.nowMs = 54000L; on.tsExtra = 54000L; c.registeredReceiver.onReceive(c, on);
    Thread.sleep(400); check(NaviPosition.calls == first + 1, "nor right after it is back");
    android.os.SystemClock.nowMs = 55100L; on.tsExtra = 55100L; c.registeredReceiver.onReceive(c, on);
    waitFor(new java.util.concurrent.Callable<Boolean>() { public Boolean call() { return NaviPosition.calls > first + 1; } }, "asked again later");
    System.out.println("stock road adapter: ok");
    System.exit(0);
  }
}
'''


def main():
    module = ast.parse((ROOT / 'tests/portable_projection_consent.py').read_text(encoding='utf-8'))
    consent = ast.literal_eval(next(n.value for n in module.body if isinstance(n, ast.Assign) and any(isinstance(t, ast.Name) and t.id == 'FILES' for t in n.targets)))
    for name in ('android/app/Activity.java', 'android/app/AlertDialog.java', 'android/widget/Button.java'):
        STUBS[name] = consent[name]
    STUBS['com/daudio/app/dipo/telechips/CarPlayReturn.java'] = (ROOT / 'tools/v039-relay/dipo-stubs/com/daudio/app/dipo/telechips/CarPlayReturn.java').read_text(encoding='utf-8')
    with tempfile.TemporaryDirectory() as temporary:
        tmp = Path(temporary)
        cc = shutil.which('gcc') or shutil.which('cc')
        if cc:
            test = tmp / 'record.c'
            test.write_text(C_TEST.replace('@SOURCE@', (ROOT / 'tools/portable/dalvik/navi_position.c').as_posix()), encoding='utf-8')
            binary = tmp / ('record.exe' if os.name == 'nt' else 'record')
            subprocess.run([cc, '-std=gnu99', '-O1', '-Wall', '-Wextra', '-Werror', '-o', str(binary), str(test)], check=True)
            subprocess.run([str(binary)], check=True, timeout=30)
        else:
            print('SKIP engine record (no C compiler)')
        sources = []
        for name, content in dict(STUBS, **{'kr/gen5w/portable/StockRoadProbe.java': PROBE}).items():
            path = tmp / 'src' / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content, encoding='utf-8')
            sources.append(path)
        sources += list((ROOT / 'tools/portable/adapters/src').rglob('*.java'))
        sources += [ROOT / name for name in (
            'shared/src/kr/gen5w/diag/DebugTrace.java', 'shared/src/kr/gen5w/net/ApPresence.java',
            'tools/v039-relay/dipo-src/kr/gen5w/dipo/Iap2LaneTap.java', 'tools/v039-relay/dipo-src/kr/gen5w/dipo/RelayBridge.java',
            'tools/v039-relay/gpm-src/kr/gen5w/gpm/GpmUsbGuard.java', 'app/src/kr/gen5w/map/StockRoad.java',
            'app/src/kr/gen5w/map/VehiclePose.java')]
        (tmp / 'files').mkdir()
        subprocess.run(['javac', '--release', '8', '-Xlint:-options', '-encoding', 'UTF-8', '-d', str(tmp / 'classes'), *map(str, sources)], check=True)
        subprocess.run(['java', '-cp', str(tmp / 'classes'), 'kr.gen5w.portable.StockRoadProbe', str(tmp / 'files')], check=True, timeout=60)


if __name__ == '__main__':
    main()
