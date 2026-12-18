"""Execute CoreService's actual delivery method with the real route state/parser.
Only Android dispatch/ownership and vehicle output boundaries are substituted.
"""
from pathlib import Path
import subprocess, tempfile, os
ROOT=Path(__file__).resolve().parents[1]
s=(ROOT/'app/src/kr/gen5w/core/CoreService.java').read_text(encoding='utf-8')
a=s.index('    private void deliverCarPlayFields(');b=s.index('{',a);depth=1;i=b+1
while depth:
    depth += (s[i]=='{')-(s[i]=='}');i+=1
method=s[a:i]
harness=r'''
import java.util.*;import kr.gen5w.hud.*;import kr.gen5w.probe.Item;
public class RouteConfirmationTest {
 static class Dispatch {void post(Runnable r){r.run();}}
 static class Log {static void w(String t,String s){}}
 Dispatch io=new Dispatch();NotificationEpoch epoch=new NotificationEpoch();
 GuidanceRequest guidanceRequest=new GuidanceRequest();long outputEpoch=-1;
 GuidanceSession session=new GuidanceSession(new GuidanceSession.Sink(){public boolean turns(byte[] b){return true;}});
 void logNaviDebug(int w,List<Item> f){}boolean refreshOwnership(){return true;}long now(){return 100;}void yieldAaToCarPlay(){}
 static Item n(int id,int...v){Item i=new Item();i.id=id;i.ints=v;return i;}
 static void ck(boolean b,String m){if(!b)throw new AssertionError(m);}
 public static void main(String[] args){
  RouteConfirmationTest c=new RouteConfirmationTest();long t=c.epoch.open(5);
  c.deliverCarPlayFields(t,GuidanceParser.STATUS,Arrays.asList(n(0,1),n(1,1),n(13,7),n(10,200)));
  ck(c.session.hasPhoneRoute()&&!c.guidanceRequest.isConfirmed(t),"route status without a cached maneuver must keep discovery alive");
  Item clear=new Item();clear.id=2;
  c.deliverCarPlayFields(t,GuidanceParser.LANES,Arrays.asList(n(0,1),n(1,0),clear));
  ck(!c.guidanceRequest.isConfirmed(t),"empty lane removal must not end HUD discovery");
  c.deliverCarPlayFields(t,GuidanceParser.MANEUVER,Arrays.asList(n(0,1),n(1,7),n(3,1),n(8,0)));
  ck(c.session.hasActiveGuidance()&&c.guidanceRequest.isConfirmed(t),"parsed current maneuver must end recovery");
  System.out.println("PASS Core route confirmation requires parsed current maneuver; status/empty lanes keep recovery alive");
 }
'''
with tempfile.TemporaryDirectory(prefix='gen5w-route-confirmation-') as tmp:
    out=Path(tmp);p=out/'RouteConfirmationTest.java';p.write_text(harness+method+'\n}',encoding='utf-8')
    subprocess.run(['javac','--release','8','-encoding','UTF-8','-Xlint:-options','-d',tmp,'-sourcepath',os.pathsep.join(str(ROOT/r) for r in ['app/src','probe/src','shared/src']),str(p)],check=True)
    subprocess.run(['java','-cp',tmp,'RouteConfirmationTest'],check=True,timeout=15)

# Init may synchronously deliver authentication. Its zero-delay request must
# not be overwritten by the post-registration settle interval.
a=s.index('    private void register()');b=s.index('{',a);depth=1;i=b+1
while depth:
    depth += (s[i]=='{')-(s[i]=='}');i+=1
register=s[a:i]
harness=r'''
import kr.gen5w.hud.*;
public class RegistrationRequestTest {
 boolean stopping,registered;Object listener=new Object();String TAG="test";
 NotificationEpoch epoch=new NotificationEpoch();Service iap2=new Service();long delay=-1;
 class Service {boolean Iap2SvcIsIap2Connected(){return true;}boolean Iap2SvcInit(Object l,Iap2ListenerInfo i){queueGuidanceRequest(0);return true;}}
 static class Iap2ListenerInfo {void onSetListenerName(String s){}void onSetSupportType(int t){}}
 static class Log {static void i(String t,String s){}static void w(String t,String s){}}
 static class Main {void postDelayed(Object r,long n){}}Main main=new Main();Object registerRetry=new Object();long RETRY_MS=1000;
 void queueGuidanceRequest(long d){delay=d;}void disconnected(){}
 public static void main(String[] args){RegistrationRequestTest t=new RegistrationRequestTest();t.register();
 if(!t.registered||t.delay!=0)throw new AssertionError("registration must request immediately after Init/auth replay; delay="+t.delay);
 System.out.println("PASS authenticated registration cannot reintroduce 1s initial delay");}
'''
with tempfile.TemporaryDirectory(prefix='gen5w-route-register-') as tmp:
    p=Path(tmp)/'RegistrationRequestTest.java';p.write_text(harness+register+'\n}',encoding='utf-8')
    subprocess.run(['javac','--release','8','-Xlint:-options','-d',tmp,'-sourcepath',str(ROOT/'app/src'),str(p)],check=True)
    subprocess.run(['java','-cp',tmp,'RegistrationRequestTest'],check=True,timeout=15)

a=s.index('    private void requestGuidance()');b=s.index('{',a);depth=1;i=b+1
while depth:
    depth += (s[i]=='{')-(s[i]=='}');i+=1
request=s[a:i]
harness=r'''
import kr.gen5w.hud.*;
public class StockDuringRecoveryTest {
 static class Opts{boolean phoneFirst;}Opts hudOpts=new Opts();boolean stopping,registered=true,stockOwnsHud;String TAG="test",mapMatchInitSummary="";long RETRY_MS=1000;
 NotificationEpoch epoch=new NotificationEpoch();GuidanceRequest guidanceRequest=new GuidanceRequest();
 static class IIap2Service {
 int starts,stops;int Iap2SvcGetRouteGuidanceRegisteredComponentCount(){return 1;}
 int Iap2SvcGetRouteGuidanceComponentNameList(int[] i,String[] n){i[0]=1;n[0]="RouteGuidanceComponent0";return 1;}
 int Iap2SvcGetRouteGuidanceComponentNameIdList(int[] i,String[] n){return Iap2SvcGetRouteGuidanceComponentNameList(i,n);}
 int Iap2SvcGetRouteGuidanceComponentIdByName(String n){return 1;}
 boolean Iap2SvcStartRouteGuidanceUpdate(String[] n,boolean a,boolean b){starts++;return true;}
 boolean Iap2SvcStopRouteGuidanceUpdate(String[] n){stops++;return true;}
 }IIap2Service iap2=new IIap2Service();
 static class Log {static void i(String t,String s){}static void w(String t,String s){}}
 static class Main {void postDelayed(Object r,long n){}}Main main=new Main();Object routeRetry=new Object();
 boolean requestMedia(IIap2Service s,long t){return true;}void writeDebugLog(String s){}
 public static void main(String[] args){StockDuringRecoveryTest c=new StockDuringRecoveryTest();c.epoch.open(5);
 c.requestGuidance();c.requestGuidance();if(c.iap2.starts!=1||c.iap2.stops!=1)throw new AssertionError("fixture did not Stop");
 c.stockOwnsHud=true;c.requestGuidance();if(c.iap2.starts!=2||c.iap2.stops!=1)throw new AssertionError("stock output ownership must not strand a stopped phone subscription");
 c.requestGuidance();if(c.iap2.stops!=1)throw new AssertionError("stock ownership must still prevent additional Stop cycles");
 System.out.println("PASS stock ownership permits only outstanding Start restoration, then defers further Stop cycles");
 StockDuringRecoveryTest idle=new StockDuringRecoveryTest();idle.epoch.open(5);for(int k=0;k<4;k++)idle.requestGuidance();
 StockDuringRecoveryTest first=new StockDuringRecoveryTest();first.epoch.open(5);first.hudOpts.phoneFirst=true;first.stockOwnsHud=true;for(int k=0;k<4;k++)first.requestGuidance();
 if(first.iap2.starts!=idle.iap2.starts||first.iap2.stops!=idle.iap2.stops)throw new AssertionError("phone-first: a set stock route must not hold back the CarPlay route request");
 System.out.println("PASS phone-first requests the CarPlay route as if stock were idle");}
'''
with tempfile.TemporaryDirectory(prefix='gen5w-route-stock-') as tmp:
    p=Path(tmp)/'StockDuringRecoveryTest.java';p.write_text(harness+request+'\n}',encoding='utf-8')
    subprocess.run(['javac','--release','8','-encoding','UTF-8','-Xlint:-options','-d',tmp,'-sourcepath',os.pathsep.join(str(ROOT/r) for r in ['app/src','shared/src']),str(p)],check=True)
    subprocess.run(['java','-cp',tmp,'StockDuringRecoveryTest'],check=True,timeout=15)

# Run the actual rearm + scheduling methods: cached confirmation must not
# swallow a new authentication/expiry request, including while Stop is pending.
def extract(signature):
    a=s.index(signature);b=s.index('{',a);depth=1;i=b+1
    while depth:
        depth += (s[i]=='{')-(s[i]=='}');i+=1
    return s[a:i]
methods=extract('    private void rearmGuidanceRequest()')+extract('    private void queueGuidanceRequest(')
harness=r'''import kr.gen5w.hud.*;
public class RearmSchedulingTest {
 boolean stopping;NotificationEpoch epoch=new NotificationEpoch();GuidanceRequest guidanceRequest=new GuidanceRequest();
 Object routeRetry=new Object();static class Main {int posts;void removeCallbacks(Object o){}void post(Object o){posts++;}void postDelayed(Object o,long n){posts++;}}
 Main main=new Main();public static void main(String[] a){RearmSchedulingTest t=new RearmSchedulingTest();long e=t.epoch.open(5);
 t.guidanceRequest.confirmData(e);t.queueGuidanceRequest(0);if(t.main.posts!=0)throw new AssertionError("fixture confirmed");
 t.rearmGuidanceRequest();if(t.main.posts!=1||t.guidanceRequest.isConfirmed(e))throw new AssertionError("fresh auth/expiry swallowed by old confirmation");
 t.stopping=true;t.rearmGuidanceRequest();if(t.main.posts!=1)throw new AssertionError("stopped service queued retry");
 System.out.println("PASS fresh auth/expiry rearms actual Core scheduling after cached confirmation");}
'''
with tempfile.TemporaryDirectory(prefix='gen5w-rearm-') as tmp:
    p=Path(tmp)/'RearmSchedulingTest.java';p.write_text(harness+methods+'\n}',encoding='utf-8')
    subprocess.run(['javac','--release','8','-d',tmp,'-sourcepath',str(ROOT/'app/src'),str(p)],check=True)
    subprocess.run(['java','-cp',tmp,'RearmSchedulingTest'],check=True,timeout=15)
assert 'what == 0 || what == 5)) { rearmGuidanceRequest();' in s
assert 'guidance expired without a disconnect signal");\n            rearmGuidanceRequest();' in s

# Unavailable iAP2 discovery must back off to 30s even while Now Playing media subscription is not ready.
harness=r'''import kr.gen5w.hud.*;
public class UnavailableDiscoveryBackoffTest {
 static class Opts{boolean phoneFirst;}Opts hudOpts=new Opts();boolean stopping,registered=true,stockOwnsHud;String TAG="test",mapMatchInitSummary="";long RETRY_MS=5000;
 NotificationEpoch epoch=new NotificationEpoch();GuidanceRequest guidanceRequest=new GuidanceRequest();
 static class IIap2Service {
  int Iap2SvcGetRouteGuidanceRegisteredComponentCount(){return 0;}
  int Iap2SvcGetRouteGuidanceComponentNameIdList(int[] i,String[] n){return 0;}
  int Iap2SvcGetRouteGuidanceComponentIdByName(String n){return -1;}
  boolean Iap2SvcStartRouteGuidanceUpdate(String[] n,boolean a,boolean b){return false;}
  boolean Iap2SvcStopRouteGuidanceUpdate(String[] n){return false;}
 }IIap2Service iap2=new IIap2Service();
 static class Log {static void i(String t,String s){}static void w(String t,String s){}}
 static class Main {long lastDelay=-1;void postDelayed(Object r,long n){lastDelay=n;}}Main main=new Main();Object routeRetry=new Object();
 boolean requestMedia(IIap2Service s,long t){return false;}void writeDebugLog(String s){}
 public static void main(String[] args){
  UnavailableDiscoveryBackoffTest c=new UnavailableDiscoveryBackoffTest();c.epoch.open(5);
  long[] expected={1000L,2000L,5000L,15000L,30000L,30000L};
  for(int i=0;i<expected.length;i++){
   c.main.lastDelay=-1;c.requestGuidance();
   if(c.main.lastDelay!=expected[i])throw new AssertionError("attempt "+i+" expected "+expected[i]+"ms got "+c.main.lastDelay+"ms");
  }
  System.out.println("PASS unavailable discovery backs off to 30s even while media subscription is not ready");
 }
'''
with tempfile.TemporaryDirectory(prefix='gen5w-route-backoff-') as tmp:
    p=Path(tmp)/'UnavailableDiscoveryBackoffTest.java';p.write_text(harness+request+'\n}',encoding='utf-8')
    subprocess.run(['javac','--release','8','-encoding','UTF-8','-Xlint:-options','-d',tmp,'-sourcepath',os.pathsep.join(str(ROOT/r) for r in ['app/src','shared/src']),str(p)],check=True)
    subprocess.run(['java','-cp',tmp,'UnavailableDiscoveryBackoffTest'],check=True,timeout=15)
