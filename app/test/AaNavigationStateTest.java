import kr.gen5w.hud.*;
public class AaNavigationStateTest {
 static void ok(boolean b){if(!b)throw new AssertionError();}
 static AaNavigationParser.Event turn(int type, boolean lanes){
  byte[] step=AaNavigationParserTest.field(1,AaNavigationParserTest.b(8,type));
  if(lanes)step=AaNavigationParserTest.cat(step,AaNavigationParserTest.field(3,AaNavigationParserTest.field(1,AaNavigationParserTest.b(8,1,16,1))));
  return AaNavigationParser.parse(0x8006,AaNavigationParserTest.field(1,step));
 }
 static AaNavigationParser.Event distance(int n){
  java.io.ByteArrayOutputStream v=new java.io.ByteArrayOutputStream();
  v.write(8);
  int x=n;
  do{int b=x&127;x>>>=7;if(x!=0)b|=128;v.write(b);}while(x!=0);
  return AaNavigationParser.parse(0x8007,AaNavigationParserTest.field(1,AaNavigationParserTest.field(1,v.toByteArray())));
 }
 static AaNavigationParser.Event status(int n){return AaNavigationParser.parse(0x8003,AaNavigationParserTest.b(8,n));}
 public static void main(String[] args){
  AaNavigationState s=new AaNavigationState();
  ok(s.accept(distance(90))==null);
  AaNavigationState.Snapshot a=s.accept(turn(7,true));ok(a.icon==0x46 && a.distanceMeters==90 && a.lanes()[1]==1);
  byte[] mutable=a.lanes();mutable[1]=0;ok(a.lanes()[1]==1);
  a=s.accept(turn(7,false));ok(a.distanceMeters==90 && a.lanes()[1]==0);
   a=s.accept(turn(8,false));ok(a==null);ok(s.accept(turn(8,false))==null);
  a=s.accept(distance(30));ok(a.icon==0x43 && a.distanceMeters==30);
  ok(s.accept(turn(99,false)).clear);ok(s.accept(distance(20))==null);
  ok(s.accept(status(1))==null);ok(s.accept(distance(19))==null);
  ok(s.accept(turn(7,false))==null);ok(s.accept(distance(15)).icon==0x46);
   ok(s.accept(status(3))==null);ok(s.accept(status(1))==null);
  ok(s.accept(turn(7,false))==null);ok(s.accept(distance(10)).distanceMeters==10);
  ok(s.accept(status(2)).clear);ok(s.accept(distance(5))==null);ok(s.accept(turn(8,false))==null);
  ok(s.accept(status(1))==null);ok(s.accept(distance(4))==null);ok(s.accept(turn(8,false)).icon==0x43);
   ok(s.accept(status(3))==null);
  ok(s.accept(distance(80))==null); // no pre-reroute maneuver may survive
  ok(s.accept(turn(8,false))==null); // reroute distance cannot precede the new step
  ok(s.accept(distance(8)).distanceMeters==8);
   ok(s.accept(status(3))==null); // repeated reroute invalidates even pending distance
  ok(s.accept(turn(7,true))==null);
  ok(s.accept(distance(7)).lanes()[1]==1);
  ok(s.accept(status(0)).clear);s.reset();ok(s.accept(distance(3))==null);ok(s.accept(turn(7,false)).distanceMeters==3);
  ok(s.accept(AaNavigationParser.parse(0x8006,new byte[0])).clear);
  // 0x8007 currentRoad fills missing maneuver road and 3km threshold applies to lane icons.
  s.reset();
  byte[] currentRoadDist=AaNavigationParserTest.cat(AaNavigationParserTest.field(1,AaNavigationParserTest.field(1,AaNavigationParserTest.b(8,194,3))),AaNavigationParserTest.field(3,AaNavigationParserTest.field(1,"강남대로".getBytes(java.nio.charset.StandardCharsets.UTF_8))));
  ok(s.accept(AaNavigationParser.parse(0x8007,currentRoadDist))==null);
  AaNavigationState.Snapshot cr=s.accept(turn(25,true));
  ok(cr!=null && "강남대로".equals(cr.road));
  try{
   TurnFrame.setFarStraightThresholdMeters(TurnFrame.STOCK_FAR_STRAIGHT_THRESHOLD_M);
   byte[] roadOverpass=AaNavigationParserTest.field(4,AaNavigationParserTest.field(1,"고가차도 진입".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
   byte[] laneStep=AaNavigationParserTest.cat(AaNavigationParserTest.field(1,AaNavigationParserTest.b(8,25)),roadOverpass,AaNavigationParserTest.field(3,AaNavigationParserTest.field(1,AaNavigationParserTest.b(8,1,16,1))));
   s.accept(AaNavigationParser.parse(0x8006,AaNavigationParserTest.field(1,laneStep)));
   AaNavigationState.Snapshot farSnap=s.accept(distance(3500));
   ok(farSnap!=null && (farSnap.lanes()[LaneBits.OFF_OVER]&0xff)==0); // straight effective icon clears OFF_OVER bit when >3km
   AaNavigationState.Snapshot nearSnap=s.accept(distance(500));
   ok(nearSnap!=null && (nearSnap.lanes()[LaneBits.OFF_OVER]&0xff)!=0); // near overpass sets OFF_OVER bit
  }finally{
   TurnFrame.setFarStraightThresholdMeters(TurnFrame.FAR_STRAIGHT_THRESHOLD_M);
  }
  System.out.println("AaNavigationStateTest OK");
 }
}
