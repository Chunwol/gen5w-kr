"""Managed create/delete boundary; JNI and OEM call bodies are external doubles.
Checks that legacy enum is untouched and unsafe native install never calls Create.
"""
from pathlib import Path
import subprocess,tempfile
ROOT=Path(__file__).resolve().parents[1]
FILES={
'android/content/Context.java':'''package android.content;public class Context {public Object getMainLooper(){return null;}}''',
'android/os/Handler.java':'''package android.os;public class Handler {public Handler(Object o){}public boolean postDelayed(Runnable r,long t){return true;}}''',
'android/os/SystemClock.java':'''package android.os;public class SystemClock {public static long elapsedRealtime(){return 100;}}''',
'kr/gen5w/diag/DebugTrace.java':'''package kr.gen5w.diag;public class DebugTrace {public static java.util.List<String> modes=new java.util.ArrayList<String>();public static boolean enabled(){return false;}public static void event(String s,long...v){if(s.equals("cp.display.mode"))modes.add(java.util.Arrays.toString(v));}}''',
'kr/gen5w/portable/DisplayNative.java':'''package kr.gen5w.portable;public class DisplayNative {
 public static int status=1,prepares,legacys,before,after,lastArea=-1;public static boolean canDelete=true;
 public static int prepare(int area){prepares++;lastArea=area;return status;}
 public static int prepareLegacy(){legacys++;return 1;}
 public static boolean beforeDelete(){before++;return canDelete;}
 public static void afterDelete(){after++;}
 public static long[] snapshot(){return null;}
 public static boolean desire(int a){return false;}public static boolean layout(long[] a,int w,int h){return false;}
 public static boolean input(Object s,long g,long n,float x,float y,boolean d){return false;}
 public static boolean bindSurface(Object s,long e){return true;}public static int poll(){return 0;}}
''',
'kr/gen5w/portable/Hook.java':'''package kr.gen5w.portable;public class Hook {
 public static int creates,deletes;public static boolean explode,probe,probeDelete;public static boolean lifecycleRan;public static Object main,legacy;
 public static int createPixels,createMm,padMm,enumPixels;
 public static Object original(int h,Object receiver,Object[] args)throws Throwable {
 if(h==1){creates++;Config cfg=((Owner)receiver).aj;
  createPixels=DipoDisplayBindings.width(cfg,cfg.mU());((Owner)receiver).ay=createPixels;
  enumPixels=DipoDisplayBindings.width(cfg,cfg.mU());
 main=DipoDisplayBindings.screen(cfg,cfg.mW());
  createMm=DipoDisplayBindings.physicalWidth(cfg,cfg.mX());padMm=DipoDisplayBindings.physicalWidth(cfg,cfg.mX());
 legacy=DipoDisplayBindings.screen(cfg,cfg.mW());
 if(probe){Thread t=new Thread(new Runnable(){public void run(){DipoDisplayBindings.changed();lifecycleRan=true;}});t.start();t.join(100);}
 if(explode)throw new Exception("original create failure");return true;}
 if(h==2){deletes++;if(probeDelete){Thread t=new Thread(new Runnable(){public void run(){DipoDisplayBindings.changed();lifecycleRan=true;}});t.start();t.join(100);}if(explode)throw new Exception("original delete failure");return "OK";}throw new AssertionError();}}
''',
'kr/gen5w/portable/BindingTest.java':'''package kr.gen5w.portable;
 import kr.gen5w.diag.DebugTrace;
 enum Screen {VideoStream_1280x720_30fps,VideoStream_1280x720_60fps,VideoStream_1920x720_30fps,VideoStream_1920x720_60fps,VideoStream_CustomResolution;}
 class Config {public int w=1280;public Screen value=Screen.VideoStream_1280x720_60fps;
 public int mU(){return w;}public int mV(){return 720;}public Screen mW(){return value;}
 public int mX(){return w==1280?163:243;}public int mY(){return 243;}}
 enum Return {OK,NOT_READY;}
 class Service {private boolean created;public Return deleteCarPlay(){return Return.OK;}}
 class Owner {private Service al=new Service();Config aj=new Config();int ay;}
 public class BindingTest {static void ck(boolean b,String m){if(!b)throw new AssertionError(m);}
 public static void main(String[] args)throws Throwable {
 if(args.length>0&&"early".equals(args[0])){Owner early=new Owner();java.lang.reflect.Field service=Owner.class.getDeclaredField("al");service.setAccessible(true);service.set(early,null);Hook.explode=true;
 try{DipoDisplayBindings.create(early,1);throw new AssertionError();}catch(Exception expected){}
 ck(Hook.creates==1,"stock original throwing on early passthrough must not run twice");
 System.out.println("PASS early passthrough calls throwing original once");return;}
 java.lang.reflect.Method gate=DipoDisplayBindings.class.getDeclaredMethod("enabled",java.io.File.class);gate.setAccessible(true);
 java.io.File controls=new java.io.File(args[0]);controls.mkdir();
 ck(Boolean.TRUE.equals(gate.invoke(null,controls)),"cp_display default enabled");
 for(String m:new String[]{"gen5wkr.ui-cp-display-off","gen5w-hooks-off"}){
  java.io.File f=new java.io.File(controls,m);f.createNewFile();ck(Boolean.FALSE.equals(gate.invoke(null,controls)),"cp_display disabled by "+m);f.delete();
 }
 // The opt-in stock-split marker is the only thing that keeps an OEM 1280 stream on stock passthrough.
 java.lang.reflect.Method split=DipoDisplayBindings.class.getDeclaredMethod("stockSplit",java.io.File.class);split.setAccessible(true);
 java.io.File flag=new java.io.File(controls,"gen5wkr.ui-cp-split-stock");
 ck(Boolean.FALSE.equals(split.invoke(null,controls)),"absent split-stock marker means dynamic");
 ck(Boolean.FALSE.equals(split.invoke(null,new java.io.File(controls,"missing-directory"))),"unreachable marker directory means dynamic");
 flag.createNewFile();ck(Boolean.TRUE.equals(split.invoke(null,controls)),"split-stock marker detected");flag.delete();
 java.lang.reflect.Field controlField=DipoDisplayBindings.class.getDeclaredField("controlDirectory");controlField.setAccessible(true);controlField.set(null,controls);
 flag.createNewFile();Owner stockFirst=new Owner();
 ck(DipoDisplayBindings.create(stockFirst,1)&&Hook.main==Screen.VideoStream_1280x720_60fps&&Hook.legacy==Screen.VideoStream_1280x720_60fps
 &&DisplayNative.prepares==0&&DisplayNative.legacys==0,"marker: 1280 split keeps the stock enum and never calls native prepare (not installed)");
 ck(Hook.createPixels==1280&&Hook.createMm==163&&Hook.padMm==163,"stock split keeps both the pixel and physical width");
 ck(DebugTrace.modes.size()==1&&DebugTrace.modes.get(0).equals("[0, 1280, 0, 0]"),"marker passthrough decision traced once (passthrough,mU,installed,site)");
 flag.delete();DebugTrace.modes.clear();
 Owner o=new Owner();DisplayNative.status=0;
 ck(DipoDisplayBindings.create(o,1)&&Hook.main==Screen.VideoStream_1280x720_60fps,"declined install preserves stock Create");
 ck(Hook.createPixels==1280&&Hook.createMm==163&&o.ay==1280,"declined install keeps the OEM 1280/163 mm geometry");
 ck(DisplayNative.prepares==1&&DisplayNative.lastArea==1&&DebugTrace.modes.size()==1&&DebugTrace.modes.get(0).equals("[1, 1280, 0, 0]"),
 "no marker: 1280 split asks native for initial area 1 (declined here, so no screen event)");
 DisplayNative.status=1;
 Hook.probe=true; Hook.lifecycleRan=false; Owner probed=new Owner();
 ck(DipoDisplayBindings.create(probed,1)&&Hook.lifecycleRan,"OEM Create must not hold lifecycle lock");
 Hook.probe=false;
 DebugTrace.modes.clear();
 ck(DipoDisplayBindings.create(o,1)&&Hook.main==Screen.VideoStream_1920x720_60fps&&Hook.legacy==Screen.VideoStream_1280x720_60fps&&DisplayNative.lastArea==1,
 "split create is dynamic by default: first enum read promoted to 1920 (initial area 1), second read stays stock");
 ck(Hook.createPixels==1920&&Hook.createMm==243&&Hook.padMm==243,
 "managed 1920 stream also announces 1920 px and the full-panel 243 mm (vehicle 2026-12-16: 1280/163 mm put the dock at the bottom and the HID touch range at 1280)");
 ck(Hook.enumPixels==1280,"subsequent width queries still get the stock split width");
 ck(o.ay==1280,"OEM split width field is restored after Create so stock layout decisions stay unchanged");
 ck(DebugTrace.modes.size()==2&&DebugTrace.modes.get(0).equals("[1, 1280, 1, 0]")&&DebugTrace.modes.get(1).equals("[1, 1280, 1, 1]"),
 "dynamic decision traced once in create and once in screen");
 ck(o.aj.w==1280&&DipoDisplayBindings.screen(o.aj,o.aj.mW())==o.aj.value&&DipoDisplayBindings.width(o.aj,o.aj.mU())==1280
 &&DipoDisplayBindings.physicalWidth(o.aj,o.aj.mX())==163,"outside managed Create the OEM pixel and physical widths remain stock");
 Owner nativeOwner=new Owner();nativeOwner.aj.w=1920;nativeOwner.aj.value=Screen.VideoStream_1920x720_60fps;
 ck(DipoDisplayBindings.create(nativeOwner,1),"full-width create installs native lease");
 java.lang.reflect.Field f=Owner.class.getDeclaredField("al");f.setAccessible(true);Object svc=f.get(nativeOwner);
 DisplayNative.canDelete=false;
 ck(DipoDisplayBindings.delete(svc,2)==Return.NOT_READY&&Hook.deletes==0&&DisplayNative.after==0,"live native lease refuses Delete without calling OEM or clearing records");
 DisplayNative.canDelete=true;DisplayNative.before=0;
 Hook.probeDelete=true; Hook.lifecycleRan=false;
 ck("OK".equals(DipoDisplayBindings.delete(svc,2))&&Hook.lifecycleRan&&DisplayNative.before==1&&DisplayNative.after==1,"OEM Delete must not hold lifecycle lock");
 Hook.probeDelete=false; DisplayNative.before=0;
 ck("OK".equals(DipoDisplayBindings.delete(svc,2))&&Hook.deletes==2,"second Delete keeps stock call ordering");
 o.aj.value=Screen.VideoStream_1280x720_30fps;
 ck(DipoDisplayBindings.create(o,1)&&Hook.main==Screen.VideoStream_1920x720_30fps&&Hook.legacy==Screen.VideoStream_1280x720_30fps,"split 30fps dynamic keeps the FPS variant on the 1920 enum");
 Hook.explode=true;try{DipoDisplayBindings.create(o,1);throw new AssertionError();}catch(Exception expected){}
 ck(DipoDisplayBindings.screen(o.aj,o.aj.mW())==o.aj.value,"throwing original cannot leak create scope");Hook.explode=false;
 int count=Hook.creates;o.aj.value=Screen.VideoStream_CustomResolution;
 ck(!DipoDisplayBindings.create(o,1)&&Hook.creates==count,"installed native cannot fall through to incompatible stock canvas");
 o.aj.w=1920;o.aj.value=Screen.VideoStream_1920x720_60fps;DisplayNative.status=-1;
 ck(!DipoDisplayBindings.create(o,1)&&Hook.creates==count,"unsafe partial installation aborts Create");
 // B10: 1920 -> delete -> 1280 split transition calls prepareLegacy(), and throwing delete clears deleteInFlightTicket.
 java.lang.reflect.Field unsafeField=DipoDisplayBindings.class.getDeclaredField("unsafe");
 unsafeField.setAccessible(true); unsafeField.setBoolean(null,false);
 DisplayNative.status=1;
 Owner f2=new Owner(); f2.aj.w=1920; f2.aj.value=Screen.VideoStream_1920x720_60fps;
 ck(DipoDisplayBindings.create(f2,1),"re-install 1920 session");
 Object svc2=f.get(f2);
 Hook.explode=true;
 try{DipoDisplayBindings.delete(svc2,2);throw new AssertionError("delete failure must propagate");}catch(Exception expected){}
 Hook.explode=false;
 java.lang.reflect.Field delTicket=DipoDisplayBindings.class.getDeclaredField("deleteInFlightTicket");
 delTicket.setAccessible(true);
 ck(delTicket.getLong(null)==-1L,"throwing original delete must clear deleteInFlightTicket");
 ck("OK".equals(DipoDisplayBindings.delete(svc2,2)),"subsequent delete succeeds after exception");
 DisplayNative.legacys=0;DisplayNative.prepares=0;DisplayNative.lastArea=-1;
 Owner splitNext=new Owner(); splitNext.aj.w=1280; splitNext.aj.value=Screen.VideoStream_1280x720_60fps;
 ck(DipoDisplayBindings.create(splitNext,1)&&DisplayNative.legacys==0&&DisplayNative.prepares==1&&DisplayNative.lastArea==1&&Hook.main==Screen.VideoStream_1920x720_60fps,
     "1920 -> delete -> 1280 split stays on the managed path (initial area 1, 1920 enum), no legacy reset");
 // Marker present: the old stock passthrough, including prepareLegacy after an installed session.
 flag.createNewFile();DisplayNative.prepares=0;DebugTrace.modes.clear();
 Owner splitStock=new Owner();
 ck(DipoDisplayBindings.create(splitStock,1)&&DisplayNative.legacys==1&&DisplayNative.prepares==0
     &&Hook.main==Screen.VideoStream_1280x720_60fps&&Hook.legacy==Screen.VideoStream_1280x720_60fps,
     "marker: 1280 split passthrough resets native dynamic_enabled via prepareLegacy and keeps the stock enum");
 ck(DebugTrace.modes.size()==1&&DebugTrace.modes.get(0).equals("[0, 1280, 1, 0]"),"marker passthrough traced once with installed=1");
 Owner fullWithMarker=new Owner(); fullWithMarker.aj.w=1920; fullWithMarker.aj.value=Screen.VideoStream_1920x720_60fps;
 ck(DipoDisplayBindings.create(fullWithMarker,1)&&DisplayNative.prepares==1&&DisplayNative.lastArea==0&&Hook.main==Screen.VideoStream_1920x720_60fps,
     "marker only affects the OEM 1280 stream; 1920 stays dynamic (initial area 0)");
 flag.delete();
 // Early-return Hook.original must not hold LOCK.
 Hook.probe=true; Hook.lifecycleRan=false;
 Owner earlySvc=new Owner(); f.set(earlySvc,null);
 ck(DipoDisplayBindings.create(earlySvc,1)&&Hook.lifecycleRan,"early create passthrough must not hold LOCK");
 Hook.probe=false;
 Hook.probeDelete=true; Hook.lifecycleRan=false;
 ck("OK".equals(DipoDisplayBindings.delete(new Service(),2))&&Hook.lifecycleRan,"early delete passthrough must not hold LOCK");
 Hook.probeDelete=false;
 System.out.println("PASS create boundaries: 1280 split dynamic by default (area 1, 1920 enum, FPS kept), marker passthrough, stock decline, unsafe abort, scoped cleanup, delete order");}}
'''}
with tempfile.TemporaryDirectory(prefix='gen5w-bindings-') as temp:
 directory=Path(temp);sources=[]
 for name,body in FILES.items():
  path=directory/name;path.parent.mkdir(parents=True,exist_ok=True);path.write_text(body,encoding='utf-8');sources.append(str(path))
 sources += [str(ROOT/'tools/portable/adapters/src/kr/gen5w/portable'/name) for name in ('DipoDisplayBindings.java','DipoDisplayCoordinator.java')]
 subprocess.run(['javac','--release','8','-Xlint:-options','-d',str(directory/'classes'),*sources],check=True)
 subprocess.run(['java','-cp',str(directory/'classes'),'kr.gen5w.portable.BindingTest',str(directory/'controls')],check=True,timeout=15)
 subprocess.run(['java','-cp',str(directory/'classes'),'kr.gen5w.portable.BindingTest','early'],check=True,timeout=15)
