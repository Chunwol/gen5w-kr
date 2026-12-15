"""Real managed controller; only JNI/Android presentation boundaries doubled.
Removing pending-header layout or lift-before-desire must break this test.
Native parser/state/CF/renderer have separate actual C/ARM tests.
"""
from pathlib import Path
import subprocess
import tempfile
ROOT=Path(__file__).resolve().parents[1]
HARNESS=r'''
package kr.gen5w.portable;
import java.util.*;
public final class CoordinatorTest {
 static void ck(boolean b,String m){if(!b)throw new AssertionError(m);}
 static class Native implements DipoDisplayCoordinator.NativePort {
  long[] s={4,1,1,1,1,1,4,1,1920,720,0,0,1280,720,0};
  List<String> calls=new ArrayList<String>();boolean failLift;long epoch;
  public long[] snapshot(){return s.clone();}
  public boolean desire(int area){calls.add("desire"+area);s[3]=area;return true;}
  public boolean layout(long[] label,int w,int h){
   calls.add("layout"+w);ck(label[6]==s[6]&&label[7]==s[7],"immutable header generation/serial");
   return false; /* not a commit: native frame/crop boundaries remain missing */
  }
  public boolean input(Object service,long g,long serial,float x,float y,boolean down){
   calls.add((down?"down":"up")+g+":"+serial+":"+x+":"+y);
   if(!down)return !failLift;
   return s[2]==2&&s[3]==s[4]&&g==s[0]&&serial==s[1];
  }
  public boolean surface(Object object,long ticket){ck(ticket>epoch,"monotonic surface ticket");epoch=ticket;calls.add(object==null?"surface-null":"surface");return true;}
  public int poll(){calls.add("poll");return 0;}
 }
 static class View implements DipoDisplayCoordinator.Presentation {
  int width=1280,height=720,requestedWidth,errors,recoveries;
  DipoDisplayCoordinator acknowledgeFailure;
  public int width(){return width;}public int height(){return height;}
  public void resize(int w,int h){requestedWidth=w;ck(h==720,"native active height");}
  public void failed(){errors++;if(acknowledgeFailure!=null)acknowledgeFailure.abort();}
  public void recover(){recoveries++;}
 }
 public static void main(String[] args){
  Native n=new Native();View v=new View();Object service=new Object();
  DipoDisplayCoordinator c=new DipoDisplayCoordinator(n,v,service);
  c.surface(new Object());c.update(1920,720,10);
  ck(v.requestedWidth==0&&n.calls.contains("layout1280"),"pending split header, not desired full, drives layout");
  ck(!c.touch(20,20,true),"layout alone cannot enable input");
  n.s[1]=n.s[7]=2;n.s[2]=1;n.s[4]=0;n.s[12]=1920;
  c.update(1920,720,20);ck(v.requestedWidth==0,"full header alone cannot stretch the queued split frame");
  n.s[14]=1;c.update(1920,720,21);
  ck(v.requestedWidth==1920,"a queued full frame with the correct crop can resize the presentation");
  ck(!n.calls.contains("layout1920"),"setLayoutParams is not measured layout acknowledgement");
  v.width=1920;c.update(1920,720,30);ck(n.calls.contains("layout1920"),"measured full layout acknowledged");
  n.s[2]=2;ck(c.touch(1919,719,true),"commit opens rightmost valid pixel");
  ck(!c.touch(1920,719,true)&&!c.touch(Float.NaN,0,true),"bounds and nonfinite input rejected");
  n.calls.clear();c.update(1280,720,40);
  ck(c.inputEpoch()>0,"cancel/Surface invalidation advances the gesture epoch");
  ck(n.calls.get(0).startsWith("up4:2:1919.0:719.0")&&n.calls.get(1).equals("desire1"),"lift old geometry BEFORE area request");
  ck(!c.touch(10,10,true),"pending intent blocks new down");
  n.s[1]=n.s[7]=3;n.s[4]=1;n.s[12]=1280;n.s[2]=2;v.width=1280;
  c.update(1280,720,50);ck(c.touch(100,60,true),"next split commit opens input");
  n.failLift=true;n.calls.clear();c.update(1920,720,60);
  ck(!n.calls.contains("desire0")&&!c.touch(5,5,true),"failed lift blocks command and new input");
  n.failLift=false;c.update(1920,720,70);ck(n.calls.contains("desire0"),"failed lift retried before area change");
  c.pause();n.calls.clear();c.poll();ck(n.calls.isEmpty()&&!c.touch(1,1,true),"paused has no command or press");
  c.surface(new Object());n.s[1]=n.s[7]=4;n.s[2]=1;
  c.update(1280,720,80000);ck(!c.touch(1,1,true),"new Surface must await native re-commit, not reuse old input");
  n.s[2]=2;c.update(1280,720,80001);ck(c.touch(5,5,true),"new presentation commit can resume");
  c.update(1440,720,80002);ck(!c.touch(1,1,true),"unknown parent size is not rounded to split");
  n.s[2]=3;c.update(1280,720,80003);c.update(1280,720,80004);
  ck(v.errors==1&&!c.isDynamicManaged()&&!c.touch(1,1,true),"failed session stops dynamic control once, cannot reopen dynamic input");
  Native u=new Native();View w=new View();u.s[5]=0;u.s[2]=0;u.s[6]=u.s[7]=0;
  DipoDisplayCoordinator d=new DipoDisplayCoordinator(u,w,service);d.surface(new Object());
  d.update(1920,720,100);ck(w.errors==0&&!d.isDynamicManaged()&&w.requestedWidth==0,"unnegotiated video must retain stock geometry until header negotiation");
  w.width=1920;
  d.update(1280,720,5099);d.update(1280,720,5100);d.update(1280,720,20000);
  ck(w.errors==0&&!d.isDynamicManaged()&&w.requestedWidth==0,"unnegotiated canvas must never resize on parent-only evidence");
  Native blocked=new Native();View hidden=new View();blocked.s[2]=2;
  DipoDisplayCoordinator e=new DipoDisplayCoordinator(blocked,hidden,service);e.surface(new Object());e.update(1280,720,10);
  ck(e.touch(8,9,true),"accepted press before a transport failure");blocked.failLift=true;blocked.s[2]=3;
  e.update(1280,720,11);ck(hidden.errors==1,"failed HID lift cannot delay hiding a failed presentation");
  Native heal=new Native();View back=new View();heal.s[2]=2;
  DipoDisplayCoordinator f=new DipoDisplayCoordinator(heal,back,service);f.surface(new Object());f.update(1280,720,10);
  ck(f.isDynamicManaged(),"healthy negotiated session is dynamic managed");
  heal.s[2]=3;f.update(1280,720,11);ck(!f.isDynamicManaged()&&f.blocksStockTouch(),"degraded negotiated session cannot send unverified stock touches");
  heal.s[2]=2;heal.s[14]=1;f.update(1280,720,11);
  ck(!f.isDynamicManaged()&&back.recoveries==0,"a native failure never uses same-generation Java timeout recovery");
  heal.s[0]=heal.s[6]=5;heal.s[2]=2;
  ck(!f.touch(10,20,true),"new session cannot inherit cached presentation before its managed observation");
  f.update(1280,720,12);ck(!f.blocksStockTouch()&&back.recoveries==1&&f.isDynamicManaged(),"a genuinely new session can restore dynamic management");
  // Negotiated, usable header, phase stays "waiting" (native suspended without a UUID, or no frames to tick
  // the 5 s deadline): press events must not be consumed for ever.
  Native stuck=new Native();View stuckView=new View();stuck.s[2]=1;
  DipoDisplayCoordinator g=new DipoDisplayCoordinator(stuck,stuckView,service);g.surface(new Object());
  stuckView.acknowledgeFailure=g; // Production UiSession.failed() calls back into abort().
  g.update(1280,720,1000);ck(g.isDynamicManaged()&&stuckView.errors==0,"a fresh waiting header starts managed");
  g.update(1280,720,1000+DipoDisplayCoordinator.WAIT_LIMIT_MS-1);
  ck(g.isDynamicManaged()&&stuckView.errors==0,"waiting inside the limit keeps managed control");
  g.update(1280,720,1000+DipoDisplayCoordinator.WAIT_LIMIT_MS);
  ck(!g.isDynamicManaged()&&stuckView.errors==1,"a header that never commits stops managed control and reports failure");
  stuck.calls.clear();stuck.s[14]=1;
  g.update(1280,720,8001);
  ck(stuck.calls.contains("layout1280")&&!stuck.calls.contains("poll")&&!g.isDynamicManaged()
     &&g.blocksStockTouch()&&!g.touch(5,6,true),
     "late frame/crop only retries this timeout's measured presentation; no command or touch before commit");
  stuck.s[2]=2;g.update(1280,720,8002);
  ck(g.isDynamicManaged()&&stuckView.recoveries==1&&g.touch(5,6,true),
     "late native commit in the same generation repairs the Java-only timeout latch");
  g.touch(5,6,false);
  Native unmeasured=new Native();View slowView=new View();
  DipoDisplayCoordinator slow=new DipoDisplayCoordinator(unmeasured,slowView,service);
  slow.surface(new Object());slow.update(1280,720,1000);slow.update(1280,720,8000);
  slowView.width=640;unmeasured.s[14]=1;slow.update(1280,720,8001);
  ck(slowView.requestedWidth==1280&&!slow.isDynamicManaged(),"timeout retry can size only a proven queued frame");
  slowView.requestedWidth=0;slow.update(1280,720,15001);
  ck(slowView.requestedWidth==0&&!slow.isDynamicManaged(),"an unmeasured timeout retry is bounded");
  slowView.width=1280;unmeasured.s[2]=2;slow.update(1280,720,15002);
  ck(!slow.isDynamicManaged()&&slowView.recoveries==0,"an exhausted retry cannot silently reopen input");
  Native external=new Native();View externalView=new View();
  DipoDisplayCoordinator fault=new DipoDisplayCoordinator(external,externalView,service);
  fault.surface(new Object());fault.update(1280,720,1000);fault.update(1280,720,8000);
  fault.abort();external.s[14]=1;external.s[2]=2;fault.update(1280,720,8001);
  ck(!fault.isDynamicManaged()&&externalView.recoveries==0,
     "an independent presentation failure cancels the timeout-only retry");
  Native held=new Native();View heldView=new View();held.s[2]=2;
  DipoDisplayCoordinator heldRetry=new DipoDisplayCoordinator(held,heldView,service);
  heldRetry.surface(new Object());heldRetry.update(1280,720,10);
  ck(heldRetry.touch(12,13,true),"HID failure fixture has an accepted press");
  held.failLift=true;held.s[2]=1;held.s[14]=0;
  heldRetry.update(1280,720,1000);heldRetry.update(1280,720,8000);
  held.calls.clear();held.s[14]=1;heldRetry.update(1280,720,8001);
  ck(!held.calls.contains("layout1280")&&!held.calls.contains("poll")&&!heldRetry.isDynamicManaged(),
     "failed HID lift cannot retry presentation, send commands, or reopen input");
  held.failLift=false;heldRetry.update(1280,720,8002);
  ck(held.calls.contains("layout1280")&&!heldRetry.isDynamicManaged(),
     "successful exact-coordinate lift permits presentation-only retry");
  Native fresh=new Native();View freshView=new View();fresh.s[2]=1;
  DipoDisplayCoordinator h=new DipoDisplayCoordinator(fresh,freshView,service);h.surface(new Object());
  h.update(1280,720,1000);fresh.s[1]=fresh.s[7]=2;h.update(1280,720,1000+DipoDisplayCoordinator.WAIT_LIMIT_MS);
  ck(h.isDynamicManaged()&&freshView.errors==0,"a new transition serial restarts the wait");
  Native idle=new Native();View idleView=new View();idle.s[2]=1;
  DipoDisplayCoordinator k=new DipoDisplayCoordinator(idle,idleView,service);k.surface(new Object());
  k.update(1280,720,1000);k.pause();k.update(1280,720,1000+3*DipoDisplayCoordinator.WAIT_LIMIT_MS);
  ck(idleView.errors==0,"a hidden presentation is a lifecycle pause, not a failed wait");
  System.out.println("PASS managed INFO: pending header layout, measured ack, touch gate, lift/retry, Surface epoch, pause, failure");
 }
}
'''
with tempfile.TemporaryDirectory(prefix='gen5w-coordinator-') as temp:
 directory=Path(temp);fixture=directory/'CoordinatorTest.java';fixture.write_text(HARNESS,encoding='utf-8')
 source=ROOT/'tools/portable/adapters/src/kr/gen5w/portable/DipoDisplayCoordinator.java'
 subprocess.run(['javac','--release','8','-Xlint:-options','-d',str(directory/'classes'),str(source),str(fixture)],check=True)
 subprocess.run(['java','-cp',str(directory/'classes'),'kr.gen5w.portable.CoordinatorTest'],check=True,timeout=15)
