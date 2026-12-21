package kr.gen5w.hud;

/** Joins independent AA turn and distance updates. Wire messages carry no turn
 * sequence identifier, so a changed first step always invalidates old distance.
 * A distance before the initial step is buffered once; inactive events are ignored.
 */
public final class AaNavigationState {
 public static final class Snapshot {
  public final int icon, secondIcon;
  public final long distanceMeters;
  public final String road;
  public final boolean tunnel;
  public final boolean clear;
  public final Maneuver maneuver;
  private final byte[] laneBytes;
  private Snapshot(int icon,int second,long meters,String road,boolean tunnel,byte[] lanes,boolean clear,Maneuver maneuver){
   this.icon=icon;secondIcon=second;distanceMeters=meters;this.road=road;this.tunnel=tunnel;
   laneBytes=lanes.clone();this.clear=clear;this.maneuver=maneuver==null?null:maneuver.copy();
  }
  public byte[] lanes(){return laneBytes.clone();}
 }
 private AaNavigationParser.Step first,second;
 private long distance=-1;
 private String currentRoad;
 private boolean inactive, allowInitialDistance=true;
 public synchronized void reset(){first=null;second=null;distance=-1;currentRoad=null;inactive=false;allowInitialDistance=true;}
 public synchronized Snapshot accept(AaNavigationParser.Event e){
  if(e==null)throw new IllegalArgumentException("AA event");
  if(e.messageId==0x8003){
    if(e.status==0 || e.status==2){
    first=null;second=null;distance=-1;currentRoad=null;
    inactive=e.status!=3;allowInitialDistance=false;
     return clear();
    }
    if(e.status==3){
     // Keep the last rendered turn during recalculation, but require a fresh
     // 0x8007 distance before emitting it again.
     first=null; second=null; distance=-1; allowInitialDistance=false; return null;
    }
   if(e.status==1){if(inactive)allowInitialDistance=true;inactive=false;}
   return null;
  }
  if(inactive)return null;
  if(e.messageId==0x8007){
   if(e.currentRoad!=null && !e.currentRoad.isEmpty())currentRoad=e.currentRoad;
   if(e.distanceMeters<0)return null;
   if(first==null){if(allowInitialDistance)distance=e.distanceMeters;return null;}
   distance=e.distanceMeters;return snapshot();
  }
  if(e.messageId!=0x8006)return null;
  AaNavigationParser.Step next=e.steps.isEmpty()?null:e.steps.get(0);
  if(next==null || next.icon()<=0){
   first=null;second=null;distance=-1;allowInitialDistance=false;return clear();
  }
  // Android Auto guides a roundabout as ENTER_AND_EXIT (with the exit) and then a bare
  // ENTER/EXIT step inside it; keep the exit icon until the next real maneuver.
  if(next.roundaboutContinuation() && first!=null && first.roundaboutWithExit()){
   second=e.steps.size()>1?e.steps.get(1):null;allowInitialDistance=false;
   return distance>=0?snapshot():null;
  }
  boolean changed=first!=null && !same(first,next);
  boolean hadGuidance=first!=null && distance>=0;
  if(changed)distance=-1;
  first=next;second=e.steps.size()>1?e.steps.get(1):null;allowInitialDistance=false;
  if(distance>=0)return snapshot();
   return null;
 }
 private Snapshot snapshot(){
  String road=(first.maneuver.afterRoad!=null && !first.maneuver.afterRoad.isEmpty())?first.maneuver.afterRoad:currentRoad;
  int laneIcon=TurnFrame.effectiveIcon(first.icon(),distance);
  return new Snapshot(first.icon(),second==null?0:Math.max(0,second.icon()),distance,road,ClusterIcon.tunnelAhead(first.icon(),road,first.maneuver.desc),LaneFrame.encode(first.lanes,laneIcon),false,first.maneuver);
 }
 private static Snapshot clear(){return new Snapshot(0,0,-1,null,false,LaneFrame.clear(),true,null);}
 private static boolean same(AaNavigationParser.Step a,AaNavigationParser.Step b){
  return a.aaType==b.aaType && a.roundaboutExit==b.roundaboutExit && a.roundaboutAngle==b.roundaboutAngle
   && equal(a.maneuver.afterRoad,b.maneuver.afterRoad) && equal(a.maneuver.desc,b.maneuver.desc);
 }
 private static boolean equal(String a,String b){return a==null?b==null:a.equals(b);}
}
