"""Execute production recovery methods against host IPC/provider boundaries."""
from pathlib import Path
import subprocess
import repo_tmp as tempfile

root = Path(__file__).resolve().parents[1]

def block(source, signature):
    start = source.index(signature)
    begin = source.index('{', start)
    end, depth = begin + 1, 1
    while depth:
        depth += (source[end] == '{') - (source[end] == '}')
        end += 1
    return source[start:end]

owner = (root/'app/src/kr/gen5w/core/StockOwner.java').read_text(encoding='utf-8')
methods = block(owner, 'private static int read(')
for signature in ['private static int readProvider(', 'static final class Observation']:
    if signature in owner:
        methods += '\n' + block(owner, signature)
flag = (root/'app/src/kr/gen5w/core/StockFlag.java').read_text(encoding='utf-8')
flag = flag[flag.index('public final class StockFlag'):].replace('public final class', 'static final class', 1)
harness = r'''
import java.util.concurrent.*;
public class OwnerRecoveryTest {
    static final Object STATE = new Object();
    static final Observation observation = new Observation();
    interface Source { Cursor query(Object uri, String[] columns) throws Exception; }
    static class Context implements Source {
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch entered = new CountDownLatch(1);
        volatile boolean stalled = true;
        int calls;
        public Cursor query(Object u, String[] columns) {
            calls++;
            entered.countDown();
            if (stalled) try { release.await(); } catch (InterruptedException e) { throw new RuntimeException(e); }
            return new Cursor();
        }
    }
    static class Cursor {
        boolean moved;
        int getColumnCount() { return 1; }
        boolean moveToNext() { boolean result = !moved; moved = true; return result; }
        boolean isNull(int column) { return false; }
        String getString(int column) { return "0"; }
        void close() {}
    }
    static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    public static void main(String[] args) throws Exception {
        final Context context = new Context();
        ExecutorService caller = Executors.newSingleThreadExecutor();
        try {
            java.io.ByteArrayOutputStream diagnostics=new java.io.ByteArrayOutputStream();
            java.io.PrintStream original=System.err;System.setErr(new java.io.PrintStream(diagnostics));
            Future<Integer> first = caller.submit(new Callable<Integer>() {
                public Integer call() { return read(context); }
            });
            check(context.entered.await(3, TimeUnit.SECONDS), "test provider did not start");
            int result;
            try { result = first.get(700, TimeUnit.MILLISECONDS); }
            catch (TimeoutException e) { throw new AssertionError("provider stall blocks ownership clients", e); }
            finally { System.setErr(original); }
            check(result == '?', "timeout must be UNKNOWN");
            check(diagnostics.toString("UTF-8").contains("core.owner.timeout"),"provider timeout reason must be observable");
            for (int i=0; i<30; i++) check(read(context)=='?', "busy provider must remain UNKNOWN");
            check(context.calls == 1, "stalled provider must not spawn more observations");
            context.stalled = false; context.release.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            do { result = read(context); Thread.yield(); } while (result=='?' && System.nanoTime()<deadline);
            check(result == '0' && context.calls >= 2, "recovery requires fresh provider observation");
            System.out.println("PASS owner timeout, bounded pending query, fresh recovery");
        } finally { context.release.countDown(); caller.shutdownNow(); }
    }
'''
# Before bounded observation exists, omit its field so the regression fails at runtime.
if 'static final class Observation' not in owner:
    harness = harness.replace('    static final Observation observation = new Observation();\n', '')
with tempfile.TemporaryDirectory(prefix='gen5w-recovery-') as tmp:
    path = Path(tmp)/'OwnerRecoveryTest.java'
    path.write_text(harness + methods + '\n' + flag + '\n}', encoding='utf-8')
    subprocess.run(['javac', '--release', '8', '-d', tmp, str(path),str(root/'shared/src/kr/gen5w/diag/SafeDiagnostic.java'),str(root/'shared/src/kr/gen5w/diag/DebugTrace.java')], check=True)
    subprocess.run(['java', '-cp', tmp, 'OwnerRecoveryTest'], check=True, timeout=10)

close_accepted = owner[owner.index('private static volatile Class<?> cachedSocketClass;'):owner.index('public static void main(')]
fd_harness = r'''
public class SocketFdLeakTest {
    static class FakeSocketImpl {
        boolean mFdCreatedInternally = false;
        boolean fdClosed = false;
        int fdCloseCount = 0;
    }
    static class LocalSocket {
        FakeSocketImpl impl = new FakeSocketImpl();
        boolean closed;
        void close() throws java.io.IOException {
            closed = true;
            synchronized (impl) {
                if (!impl.mFdCreatedInternally) return;
                if (!impl.fdClosed) {
                    impl.fdClosed = true;
                    impl.fdCloseCount++;
                }
            }
        }
    }
    static class NoImplLocalSocket extends LocalSocket {
        int fallbackClosed;
        @Override void close() throws java.io.IOException { fallbackClosed++; }
    }
    static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    public static void main(String[] args) throws Exception {
        LocalSocket leaked = new LocalSocket();
        leaked.close();
        check(leaked.closed && !leaked.impl.fdClosed, "raw Android 4.3 accepted LocalSocket.close() reproduces FD leak");
        LocalSocket fixed = new LocalSocket();
        closeAccepted(fixed);
        check(fixed.closed && fixed.impl.mFdCreatedInternally && fixed.impl.fdClosed && fixed.impl.fdCloseCount == 1,
                "closeAccepted must set mFdCreatedInternally=true before close() so underlying FD closes");
        closeAccepted(fixed);
        check(fixed.impl.fdCloseCount == 1, "repeated closeAccepted remains idempotent");
        closeAccepted(null);
        NoImplLocalSocket noImpl = new NoImplLocalSocket();
        closeAccepted(noImpl);
        check(noImpl.fallbackClosed == 1, "missing impl field degrades safely and still closes socket");
        System.out.println("PASS accepted LocalSocket FD leak repair");
    }
'''
with tempfile.TemporaryDirectory(prefix='gen5w-fd-leak-') as tmp:
    path = Path(tmp)/'SocketFdLeakTest.java'
    path.write_text(fd_harness + close_accepted + '\n}', encoding='utf-8')
    subprocess.run(['javac', '--release', '8', '-d', tmp, str(path)], check=True)
    subprocess.run(['java', '-cp', tmp, 'SocketFdLeakTest'], check=True, timeout=10)

core = (root/'app/src/kr/gen5w/core/CoreService.java').read_text(encoding='utf-8')
methods = block(core, 'private void startAaSocketServer()')
if 'private void stopAaSocketServer()' in core:
    methods += '\n' + block(core, 'private void stopAaSocketServer()')
harness = r'''
public class SocketRecoveryTest {
    static final String TAG="test";
    static final long RETRY_MS=5;
    volatile boolean stopping;
    final Object aaSocketLock = new Object();
    volatile LocalServerSocket aaServer;
    volatile LocalSocket aaClient;
    Thread aaThread;
    volatile int handled;
    boolean blockClient;
    static class Log { static void w(String tag, String value) {} static void i(String tag, String value) {} }
    static class LocalSocket { volatile boolean closed; void close() throws java.io.IOException { closed=true; } }
    static class StockOwner { static void closeAccepted(LocalSocket s) { if (s != null) try { s.close(); } catch (java.io.IOException ignored) {} } }
    static class LocalServerSocket {
        static volatile int binds, closed;
        int accepts;
        boolean ended;
        LocalServerSocket(String name) throws java.io.IOException {
            if (++binds==1) throw new java.io.IOException("transient bind");
        }
        synchronized LocalSocket accept() throws java.io.IOException {
            if (binds==2) throw new java.io.IOException("transient accept");
            if (accepts++==0) return new LocalSocket();
            while (!ended) try { wait(); } catch (InterruptedException e) { throw new java.io.IOException(); }
            throw new java.io.IOException("closed");
        }
        synchronized void close() throws java.io.IOException { ended=true; closed++; notifyAll(); }
    }
    void handleAaClient(LocalSocket client) {
        handled++;
        if(blockClient) while(!client.closed) Thread.yield();
        try { client.close(); } catch (Exception e) {}
    }
    static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    public static void main(String[] args) throws Exception {
        SocketRecoveryTest service=new SocketRecoveryTest();
        service.startAaSocketServer();
        long deadline=System.nanoTime()+2000000000L;
        while(service.handled==0 && System.nanoTime()<deadline) Thread.yield();
        try { check(service.handled==1, "listener must recover after bind and accept failure"); }
        finally {
            service.stopping=true;
            STOP
        }
        if(service.aaThread!=null) service.aaThread.join(500);
        check(service.aaServer==null, "shutdown releases listener reference");
        check(service.aaThread==null || !service.aaThread.isAlive(), "shutdown terminates listener");
        check(LocalServerSocket.closed>=2, "failed and stopped listeners close");
        SocketRecoveryTest blocked=new SocketRecoveryTest(); blocked.blockClient=true;
        blocked.startAaSocketServer();
        deadline=System.nanoTime()+2000000000L;
        while(blocked.handled==0 && System.nanoTime()<deadline) Thread.yield();
        check(blocked.handled==1, "client entered handler");
        blocked.stopping=true;
        STOP_BLOCKED
        blocked.aaThread.join(500);
        check(!blocked.aaThread.isAlive() && blocked.aaClient==null, "shutdown closes active client");
        System.out.println("PASS AA bind/accept recovery and shutdown");
    }
'''
harness = harness.replace('STOP_BLOCKED', 'blocked.stopAaSocketServer();' if 'private void stopAaSocketServer()' in core
                          else 'if(blocked.aaServer!=null) blocked.aaServer.close();')
harness = harness.replace('STOP', 'service.stopAaSocketServer();' if 'private void stopAaSocketServer()' in core
                          else 'if(service.aaServer!=null) service.aaServer.close();')
with tempfile.TemporaryDirectory(prefix='gen5w-socket-recovery-') as tmp:
    path=Path(tmp)/'SocketRecoveryTest.java'
    path.write_text(harness+methods+'\n}', encoding='utf-8')
    subprocess.run(['javac', '--release', '8', '-d', tmp, str(path)], check=True)
    subprocess.run(['java', '-cp', tmp, 'SocketRecoveryTest'], check=True, timeout=10)

methods = block(core, 'private final Runnable outputRetry') + ';'
if 'private void recordHudHealth()' in core:
    methods += '\n' + block(core, 'private void recordHudHealth()')
harness = r'''
public class HudHealthTest {
    static final String TAG="test";
    static class Log { static void w(String a,String b) {} static void i(String a,String b) {} }
    static class Handler { void postDelayed(Runnable r,long delay) {} }
    static class Session { void retryOutput() {} void expireLocating(long ms) {} void expireTurnHold(long ms) {} boolean expireStale(long ms) { return false; } }
    Handler io=new Handler(); Session session=new Session();
    long now() { return 0; }
    boolean stopping; String ownerState="UNKNOWN";
    static final long HUD_HEALTH_WRITE_MS=3000L; String hudHealthOwner; long hudHealthAtMs=-1L;
    java.io.File folder;
    java.io.File getFilesDir() { return folder; }
    void refreshOwnership() {}
    void flushAaClear() {}
    void expireAaRoute() {}
    void retryAaOutput() {}
    void maintainTunnelPe00() {}
    void rearmGuidanceRequest() {}
    boolean isAaGuidanceActive() { return false; }
    void notifyNaviPhoneGuiding(boolean active) {}
    public static void main(String[] args) throws Exception {
        HudHealthTest service=new HudHealthTest();
        service.folder=new java.io.File(args[0]);
        service.outputRetry.run();
        java.io.File status=new java.io.File(service.folder,"hud-health.status");
        if(!status.isFile()) throw new AssertionError("retry must publish fresh ownership heartbeat");
        String result=new String(java.nio.file.Files.readAllBytes(status.toPath()),"US-ASCII");
        if(!result.equals("123 UNKNOWN\n")) throw new AssertionError("heartbeat must describe UNKNOWN with monotonic observation time");
        service.ownerState="STOCK"; service.outputRetry.run();
        result=new String(java.nio.file.Files.readAllBytes(status.toPath()),"US-ASCII");
        if(!result.equals("123 STOCK\n")) throw new AssertionError("heartbeat must replace ownership atomically");
        // An unchanged owner is written every 3 s, not every second (each write is an fsync on the guidance thread).
        status.delete(); android.os.SystemClock.now=125999; service.outputRetry.run();
        if(status.exists()) throw new AssertionError("unchanged heartbeat rewritten within 3 s");
        android.os.SystemClock.now=126000; service.outputRetry.run();
        result=new String(java.nio.file.Files.readAllBytes(status.toPath()),"US-ASCII");
        if(!result.equals("126 STOCK\n")) throw new AssertionError("unchanged heartbeat not refreshed after 3 s");
        android.os.SystemClock.now=123000; service.ownerState="AA";
        java.nio.file.Files.write(status.toPath(),"123 STOCK\n".getBytes("US-ASCII"));
        new java.io.File(service.folder,"hud-health.status.tmp").mkdir();
        java.io.ByteArrayOutputStream diagnostics=new java.io.ByteArrayOutputStream();java.io.PrintStream original=System.err;
        try {System.setErr(new java.io.PrintStream(diagnostics));service.outputRetry.run();}finally{System.setErr(original);}
        if(!diagnostics.toString("UTF-8").contains("core.hud.heartbeat.write"))throw new AssertionError("heartbeat write failure lost");
        if(!new String(java.nio.file.Files.readAllBytes(status.toPath()),"US-ASCII").equals("123 STOCK\n"))throw new AssertionError("failed heartbeat corrupted last observation");
        new java.io.File(service.folder,"hud-health.status.tmp").delete(); service.outputRetry.run();
        if(!new String(java.nio.file.Files.readAllBytes(status.toPath()),"US-ASCII").equals("123 AA\n"))throw new AssertionError("failed heartbeat not retried at the next tick");
        System.out.println("PASS periodic HUD ownership heartbeat");
    }
'''
with tempfile.TemporaryDirectory(prefix='gen5w-health-') as tmp:
    path=Path(tmp)/'HudHealthTest.java'
    path.write_text(harness+methods+'\n}', encoding='utf-8')
    clock=Path(tmp)/'android/os/SystemClock.java'
    clock.parent.mkdir(parents=True)
    clock.write_text('package android.os; public class SystemClock { public static long now = 123000; public static long elapsedRealtime() { return now; } }',encoding='utf-8')
    atomic=Path(tmp)/'android/util/AtomicFile.java'
    atomic.parent.mkdir(parents=True)
    atomic.write_text('''package android.util;
public class AtomicFile {
    final java.io.File target, temporary;
    public AtomicFile(java.io.File file) { target=file; temporary=new java.io.File(file+".tmp"); }
    public java.io.FileOutputStream startWrite() throws java.io.IOException { return new java.io.FileOutputStream(temporary); }
    public void finishWrite(java.io.FileOutputStream out) {
        try { out.close(); java.nio.file.Files.move(temporary.toPath(),target.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
        catch(java.io.IOException e) { throw new AssertionError(e); }
    }
    public void failWrite(java.io.FileOutputStream out) { try { out.close(); } catch(java.io.IOException e) {} }
}''', encoding='utf-8')
    subprocess.run(['javac','--release','8','-d',tmp,str(path),str(clock),str(atomic),str(root/'shared/src/kr/gen5w/diag/SafeDiagnostic.java'),str(root/'shared/src/kr/gen5w/diag/DebugTrace.java')],check=True)
    subprocess.run(['java','-cp',tmp,'HudHealthTest',tmp],check=True,timeout=10)

# V039 car findings (2026-11-12 diag): an app_process owner has no app record, so a
# ContentResolver query is refused by ActivityManagerService; the package service can be
# absent at early boot; finish() is checked against GET_TASKS by the car's activity controller.
owner_main = block(owner, 'public static void main(')
if 'getContentResolver()' in owner or 'new ExternalSource()' not in owner_main:
    raise SystemExit('FAIL owner must read the stock provider without an app record')
for name in ('"getContentProviderExternal"', '"removeContentProviderExternal"', '"android.content.IContentProvider"'):
    if name not in owner:
        raise SystemExit('FAIL owner external provider path is missing ' + name)
if 'getPackageManager().getApplicationInfo' in owner_main or 'clientUid(context)' not in owner_main:
    raise SystemExit('FAIL owner must wait for the package service at early boot')
manifest = (root/'app/AndroidManifest.xml').read_text(encoding='utf-8')
activity = (root/'app/src/kr/gen5w/ui/MainActivity.java').read_text(encoding='utf-8')
if 'android.permission.GET_TASKS' not in manifest or 'catch (SecurityException e)' not in activity or 'moveTaskToBack(true)' not in activity:
    raise SystemExit('FAIL back button must survive the car activity controller GET_TASKS check')
print('PASS owner provider path, early boot wait, back button permission')

# Exercise the production lease broadcaster: an unleased interval permits stock
# writes, so unchanged outputs must become pending once on reacquisition.
methods = block(core, 'private void notifyNaviPhoneGuiding(boolean active)') + '\n' + block(core, 'private void notifyNaviPhoneGuiding(boolean active, int barGraphLevel)')
harness = r'''public class LeaseRecoveryTest {
    static final String ACTION_PHONE_GUIDING="phone";
    static final long PHONE_GUIDING_RENEW_MS=2000;
    boolean stopping, lastPhoneGuidingSent, lastPhonePrioritySent;
    static class Opts { boolean phoneFirst = true, stockRoad = true; } Opts hudOpts = new Opts(); int versionCode = 129;
    int lastPhoneBarLevel;
    long lastPhoneGuidingSentMs=-2000, clock=1000, lastPe00Bucket=300;
    long now() { return clock; }
    static class Session { int invalidations; void invalidateOutput() { invalidations++; } }
    Session session=new Session();
    static class DriveLog { static void core(int event,long a,long b,long c,long d,long e,long f) {} }
    static class Io { int waiting; void postDelayed(Runnable r,long ms) { check(ms==1000); waiting++; } void removeCallbacks(Runnable r) { waiting=0; } }
    Io io=new Io(); final Runnable repeatOutput=new Runnable() { public void run() {} };
    static class Intent { Intent(String action) {} void setPackage(String pkg) {} void putExtra(String key,boolean value) {} void putExtra(String key,int value) {} void putExtra(String key,long value) {} }
    int broadcasts; void sendBroadcast(Intent intent) { broadcasts++; }
    static void check(boolean value) { if(!value) throw new AssertionError("lease recovery"); }
    public static void main(String[] args) {
        LeaseRecoveryTest t=new LeaseRecoveryTest();
        t.notifyNaviPhoneGuiding(true); check(t.session.invalidations==1 && t.broadcasts==1 && t.io.waiting==1); t.io.waiting=0;
        t.clock+=2000; t.notifyNaviPhoneGuiding(true); check(t.session.invalidations==1 && t.broadcasts==2 && t.io.waiting==0);
        t.clock+=15000; t.notifyNaviPhoneGuiding(true); check(t.session.invalidations==2 && t.lastPe00Bucket==Long.MIN_VALUE);
        t.notifyNaviPhoneGuiding(false); check(t.io.waiting==0); t.notifyNaviPhoneGuiding(true); check(t.session.invalidations==3 && t.io.waiting==1);
        t.stopping=true; t.clock+=20000; t.notifyNaviPhoneGuiding(true); check(t.session.invalidations==3);
        System.out.println("PASS production lease reacquisition invalidates outputs once and repeats them once; renewals do not");
    }
'''
with tempfile.TemporaryDirectory(prefix='gen5w-lease-') as tmp:
    path=Path(tmp)/'LeaseRecoveryTest.java'
    path.write_bytes((harness+methods+'\n}').encode('utf-8'))
    subprocess.run(['javac','--release','8','-d',tmp,str(path)],check=True)
    subprocess.run(['java','-cp',tmp,'LeaseRecoveryTest'],check=True)
