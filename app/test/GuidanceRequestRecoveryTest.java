import kr.gen5w.hud.*;
public final class GuidanceRequestRecoveryTest {
 static void ck(boolean b,String m){if(!b)throw new AssertionError(m);}
 static class Backend implements GuidanceRequest.StopBackend {
  int starts,stops;boolean accept=true,throwStop;
  public int count(){return 1;}public int components(int[] i,String[] n){i[0]=1;n[0]="RouteGuidanceComponent0";return 1;}
  public int componentId(String n){return 1;}public boolean canonicalFallbackAllowed(){return true;}
  public boolean start(String[] n){starts++;return accept;}public boolean stop(String[] n){stops++;if(throwStop)throw new IllegalStateException("reply lost after Stop");return true;}
 }
 public static void main(String[] args)throws Exception{
  GuidanceRequest unavailable=new GuidanceRequest();
  GuidanceRequest.Backend notReady=new GuidanceRequest.Backend() {
   public int count(){return 0;}public int components(int[] i,String[] n){return 0;}public boolean start(String[] n){return false;}
  };
  long[] discoveryDelays={1000L,2000L,5000L,15000L,30000L,30000L};
  for(int i=0;i<discoveryDelays.length;i++) {
   GuidanceRequest.Step waiting=unavailable.step(7,notReady);
   ck(!waiting.done&&waiting.nextDelayMs==discoveryDelays[i],"unavailable discovery uses capped backoff at attempt "+i);
  }
  unavailable.requestAgain(7);
  ck(unavailable.step(7,notReady).nextDelayMs==1000L,"fresh auth resets the unavailable discovery backoff");

  GuidanceRequest q=new GuidanceRequest();Backend b=new Backend();q.step(1,b);q.step(1,b);q.confirmData(1);
  ck(!q.isConfirmed(1),"confirmed notification must not hide an outstanding Start from CoreService");
  q.step(1,b);ck(b.starts==2&&b.stops==1&&q.isConfirmed(1),"Stop must be paired with Start before confirmation ends retries");
  q=new GuidanceRequest();b=new Backend();q.step(2,b);q.step(2,b);b.accept=false;
  GuidanceRequest.Step failed=q.step(2,b);ck(!failed.done&&failed.nextDelayMs==GuidanceRequest.DISCOVERY_RETRY_MS,"rejected restart must retry Start without another Stop");
  q.confirmData(2);ck(!q.isConfirmed(2),"confirmation cannot abandon rejected restart");b.accept=true;q.step(2,b);
  ck(b.starts==3&&b.stops==1&&q.isConfirmed(2),"accepted restart closes pending Stop exactly once");
  q=new GuidanceRequest();b=new Backend();q.step(3,b);b.throwStop=true;
  GuidanceRequest.Step lostReply=q.step(3,b);
  ck(!lostReply.done&&lostReply.nextDelayMs==GuidanceRequest.STOP_TO_START_DELAY_MS,
    "lost Stop reply must retain a retryable restoration obligation");
  q.confirmData(3);ck(!q.isConfirmed(3),"Stop exception after remote delivery must still require Start");
  q.step(3,b);ck(b.starts==2&&b.stops==1&&q.isConfirmed(3),"restore Start after lost Stop reply without another Stop");
  q=new GuidanceRequest();b=new Backend();q.step(4,b);q.confirmData(4);
  ck(q.isConfirmed(4),"fixture confirmed old route");
  java.lang.reflect.Method again;
  try{again=GuidanceRequest.class.getMethod("requestAgain",Long.TYPE);}
  catch(NoSuchMethodException missing){throw new AssertionError("reauthentication/stale expiry needs subscription rearm without abandoning Stop",missing);}
  again.invoke(q,4L);ck(!q.isConfirmed(4),"reauthentication must invalidate previous confirmation");
  q.confirmData(4);ck(!q.isConfirmed(4),"late data cannot cancel the fresh authentication Start obligation");
  q.step(4,b);ck(b.starts==2&&b.stops==0,"rearm must send a new Start before any recovery Stop");
  q=new GuidanceRequest();b=new Backend();q.step(4,b);q.step(4,b);ck(q.isRestartPending(4),"fixture pending Start");
  again.invoke(q,4L);q.step(4,b);
  ck(b.starts==2&&b.stops==1&&!q.isRestartPending(4),"rearm cannot erase a pending Start obligation");
  q.confirmData(4);again.invoke(q,3L);ck(q.isConfirmed(4),"old epoch cannot rearm current confirmation");
  q=new GuidanceRequest();b=new Backend();q.step(5,b);
  for(int i=0;i<GuidanceRequest.RETRY_BACKOFF_MS.length;i++){q.step(5,b);if(i+1<GuidanceRequest.RETRY_BACKOFF_MS.length)q.step(5,b);}
  ck(q.isRestartPending(5),"fixture final recovery Stop");
  again.invoke(q,5L);GuidanceRequest.Step resumed=q.step(5,b);
  ck(!resumed.done&&resumed.nextDelayMs==GuidanceRequest.RETRY_BACKOFF_MS[0],"fresh auth preserves Start obligation and renews bounded discovery budget");
  q=new GuidanceRequest();
  GuidanceRequest.Backend plain=new GuidanceRequest.Backend() {
   public int count(){return 1;} public int components(int[] i,String[] n){i[0]=1;n[0]="RouteGuidanceComponent0";return 1;}
   public int componentId(String n){return 1;} public boolean canonicalFallbackAllowed(){return true;}
   public boolean start(String[] n){return true;}
  };
  q.step(6,plain); q.step(6,plain); q.confirmData(6); GuidanceRequest.Step plainRetry=q.step(6,plain);
  ck(plainRetry.nextDelayMs==GuidanceRequest.STOP_TO_START_DELAY_MS,"non-StopBackend must not loop forever before Start");
  System.out.println("PASS route recovery: confirmation during Stop/Start, rejected restart, no extra Stop");
 }
}
