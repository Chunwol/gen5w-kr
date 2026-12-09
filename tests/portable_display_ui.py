"""Actual reflective UI binding against minimal Android boundary fixtures.
No decoder/Surface hardware behavior is claimed. Inject partial registration
failure to prove rollback; replacing that cleanup with logging must fail.
"""
from pathlib import Path
import ast,subprocess,tempfile
ROOT=Path(__file__).resolve().parents[1]
module=ast.parse((ROOT/'tests/portable_display_bindings.py').read_text(encoding='utf-8'))
FILES=ast.literal_eval(next(n.value for n in module.body if isinstance(n,ast.Assign) and any(isinstance(t,ast.Name) and t.id=='FILES' for t in n.targets)))
FILES.update({
'android/os/Looper.java':'''package android.os;public class Looper {}''',
'android/content/Context.java':'''package android.content;public class Context {public android.os.Looper getMainLooper(){return new android.os.Looper();}}''',
'android/os/Handler.java':'''package android.os;public class Handler {
 public static java.util.List<Runnable> tasks=new java.util.ArrayList<Runnable>();
 public Handler(Looper l){}public boolean postDelayed(Runnable r,long t){tasks.add(r);return true;}
 public static void tick(){java.util.List<Runnable> list=new java.util.ArrayList<Runnable>(tasks);tasks.clear();for(Runnable r:list)r.run();}}
''',
'android/os/HandlerThread.java':'''package android.os;public class HandlerThread {
 public HandlerThread(String name,int priority){}public void start(){}public Looper getLooper(){return new Looper();}}
''',
'android/view/ViewGroup.java':'''package android.view;public class ViewGroup {
 public static class LayoutParams {public int width=1280,height=720;}}
''',
'android/view/MotionEvent.java':'''package android.view;public class MotionEvent {
 int action;public MotionEvent(int a){action=a;}public int getAction(){return action;}}
''',
'android/view/ViewTreeObserver.java':'''package android.view;public class ViewTreeObserver {
 public interface OnGlobalLayoutListener {void onGlobalLayout();}
 public java.util.List<OnGlobalLayoutListener> listeners=new java.util.ArrayList<OnGlobalLayoutListener>();
 public void addOnGlobalLayoutListener(OnGlobalLayoutListener v){listeners.add(v);}
 public void removeOnGlobalLayoutListener(OnGlobalLayoutListener v){listeners.remove(v);}}
''',
'android/view/View.java':'''package android.view;public class View {
 public interface OnTouchListener {boolean onTouch(View v,MotionEvent e);}
 public static class ListenerInfo {public OnTouchListener mOnTouchListener;}
 public ListenerInfo info=new ListenerInfo();public ViewGroup.LayoutParams params=new ViewGroup.LayoutParams();
 public View parent;public View getParent(){return parent;}public ViewTreeObserver observer=new ViewTreeObserver();public int w=1280,h=720,visibility;
 protected ListenerInfo getListenerInfo(){return info;}
 public ViewGroup.LayoutParams getLayoutParams(){return params;}
 public void setLayoutParams(ViewGroup.LayoutParams p){params=p;}
 public int getWidth(){return w;}public int getHeight(){return h;}
 public void setOnTouchListener(OnTouchListener t){info.mOnTouchListener=t;}
 public ViewTreeObserver getViewTreeObserver(){return observer;}
 public void setVisibility(int v){visibility=v;}public boolean isShown(){return visibility==0;}}
''',
'android/view/SurfaceHolder.java':'''package android.view;public interface SurfaceHolder {
 interface Callback {void surfaceCreated(SurfaceHolder h);void surfaceChanged(SurfaceHolder h,int f,int w,int height);void surfaceDestroyed(SurfaceHolder h);}}
''',
'android/view/SurfaceView.java':'''package android.view;public class SurfaceView extends View {
 public Holder holder=new Holder();public Holder getHolder(){return holder;}
 public static class Surface {public boolean isValid(){return true;}}
 public static class Holder implements SurfaceHolder {
 public boolean throwAdd;public java.util.List<Callback> callbacks=new java.util.ArrayList<Callback>();
 public void addCallback(Callback c){callbacks.add(c);if(throwAdd)throw new RuntimeException("partial registration");}
 public void removeCallback(Callback c){callbacks.remove(c);}public Surface getSurface(){return new Surface();}}
}
''',
'kr/gen5w/portable/UiTest.java':'''package kr.gen5w.portable;
 import android.view.*;import android.os.Handler;
 public class UiTest {static void ck(boolean b,String m){if(!b)throw new AssertionError(m);}
 public static class Screen extends android.content.Context {
 public SurfaceView kL=new SurfaceView();public View kR=new View(),kU=new View();public Window window=new Window();
 public Screen(){kL.parent=kR;}public Window getWindow(){return window;}private void W(boolean down){}public boolean isFinishing(){return false;}
 public static class Window {public View decor=new View();public View getDecorView(){return decor;}}}
 public static void main(String[] ignored)throws Throwable {
 Owner owner=new Owner();DipoDisplayBindings.create(owner,1);
 Screen broken=new Screen();broken.kL.holder.throwAdd=true;DipoDisplayBindings.resumed(broken);
 ck(broken.kL.holder.callbacks.isEmpty(),"partial Surface callback registration must roll back");
 Screen s=new Screen();final int[] touches={0};View.OnTouchListener original=new View.OnTouchListener(){
 public boolean onTouch(View v,MotionEvent e){touches[0]++;return true;}};
 s.kL.setOnTouchListener(original);DipoDisplayBindings.resumed(s);
 ck(s.kL.holder.callbacks.size()==1&&s.kL.observer.listeners.size()==1,"both lifecycle listeners installed");
 ck(s.kL.info.mOnTouchListener!=original,"cancel-aware wrapper installed");
 s.kL.info.mOnTouchListener.onTouch(s.kL,new MotionEvent(0));
 s.kL.info.mOnTouchListener.onTouch(s.kL,new MotionEvent(3));
 ck(touches[0]==1,"cancel does not invoke OEM down/move handler");
 for(int i=0;i<10;i++)DipoDisplayBindings.changed();Handler.tick();
 ck(Handler.tasks.size()==2,"panel events must not multiply recurring poll chains");
 DipoDisplayBindings.paused(s);
 ck(s.kL.holder.callbacks.isEmpty()&&s.kL.observer.listeners.isEmpty()&&s.kL.info.mOnTouchListener==original,"pause removes listeners and restores original touch exactly");
 Handler.tick();ck(Handler.tasks.isEmpty(),"stale UI and command tasks stop after pause");
 System.out.println("PASS UI bindings: partial rollback, Surface/layout callbacks, cancel wrapper, no timer multiplication, pause cleanup");}}
''',
})
# Managed UI probes need a supported 1920x720 create; 1280 remains covered by
# portable_display_bindings.py as the stock passthrough contract.
FILES['kr/gen5w/portable/BindingTest.java'] = FILES['kr/gen5w/portable/BindingTest.java'].replace(
    'public int w=1280;public Screen value=Screen.VideoStream_1280x720_60fps;',
    'public int w=1920;public Screen value=Screen.VideoStream_1920x720_60fps;')
FILES['kr/gen5w/portable/DisplayNative.java']=FILES['kr/gen5w/portable/DisplayNative.java'].replace(
 'public static int status=1',
 'public static long[] state;public static int status=1').replace(
 'snapshot(){return null;}', 'snapshot(){return state==null?null:state.clone();}')
FILES['android/os/SystemClock.java']='''package android.os;public class SystemClock {
 public static long now=100;public static long elapsedRealtime(){return now;}}'''
FILES['kr/gen5w/portable/DisplayNative.java']=FILES['kr/gen5w/portable/DisplayNative.java'].replace(
 'public static boolean input(Object s,long g,long n,float x,float y,boolean d){return false;}',
 'public static int presses,lifts;public static boolean input(Object s,long g,long n,float x,float y,boolean d){if(d){presses++;return state!=null&&state[2]==2&&state[0]==g&&state[1]==n;}lifts++;return true;}')
FILES['kr/gen5w/portable/GestureTest.java']='''package kr.gen5w.portable;
 import android.view.*;public class GestureTest {
 static void ck(boolean b,String m){if(!b)throw new AssertionError(m);}
 static void event(UiTest.Screen s,int action){s.kL.info.mOnTouchListener.onTouch(s.kL,new MotionEvent(action));}
 public static void main(String[] ignored)throws Throwable {
 final Owner owner=new Owner();DipoDisplayBindings.create(owner,1);
 DisplayNative.state=new long[]{4,1,2,1,1,1,4,1,1920,720,0,0,1280,720};
 UiTest.Screen s=new UiTest.Screen();s.kL.setOnTouchListener(new View.OnTouchListener(){
 public boolean onTouch(View v,MotionEvent e){DipoDisplayBindings.touch(owner,10,20,e.getAction()!=1);return true;}});
 DipoDisplayBindings.resumed(s);event(s,0);ck(DisplayNative.presses==1,"first DOWN accepted");
 DisplayNative.state[2]=1;s.kL.holder.callbacks.get(0).surfaceChanged(s.kL.holder,0,1280,720);
 ck(DisplayNative.lifts==1,"Surface change lifts old accepted gesture");
 DisplayNative.state[1]=DisplayNative.state[7]=2;DisplayNative.state[2]=2;
 event(s,2);ck(DisplayNative.presses==1,"MOVE after transition cannot manufacture a new DOWN");
 event(s,1);event(s,0);ck(DisplayNative.presses==2,"fresh DOWN after UP is accepted");event(s,1);
 DisplayNative.state[2]=1;event(s,0);DisplayNative.state[2]=2;event(s,2);
 ck(DisplayNative.presses==2,"dropped DOWN during transition cannot resurrect as MOVE");
 event(s,1);event(s,0);ck(DisplayNative.presses==3,"next actual gesture works after commit");
 System.out.println("PASS gesture epoch: lift/rebind, no phantom DOWN from MOVE, rejected gesture stays rejected until UP");}}
'''
FILES['kr/gen5w/portable/NonDestructiveTest.java']='''package kr.gen5w.portable;
 import android.os.Handler;import android.os.SystemClock;
 public class NonDestructiveTest {
 static void ck(boolean b,String m){if(!b)throw new AssertionError(m);}
 public static void main(String[] args)throws Throwable {
 Owner owner=new Owner();DipoDisplayBindings.create(owner,1);
 DisplayNative.state=new long[]{4,0,0,1,1,0,0,0,0,0,0,0,0,0};
 UiTest.Screen screen=new UiTest.Screen();DipoDisplayBindings.resumed(screen);
 String mode=args.length>0?args[0]:"unnegotiated";
 if(mode.equals("unnegotiated")) {
  SystemClock.now=5100;for(int i=0;i<6;i++)Handler.tick();
  ck(Hook.creates==1&&DisplayNative.before==0&&DisplayNative.after==0,"unnegotiated timeout never calls delete/recreate");
  ck(screen.kL.visibility==0,"unnegotiated Surface remains visible");
  ck(!DipoDisplayBindings.touch(owner,10,20,true),"unnegotiated touch passes through to stock OEM");
  screen.window.decor.w=1920;Handler.tick();
  ck(screen.kL.params.width==1280,"unnegotiated Surface must retain original width despite full decor");
 } else {
  DisplayNative.state=new long[]{4,1,2,1,1,1,4,1,1920,720,0,0,1280,720};
  Handler.tick();
  ck(DipoDisplayBindings.touch(owner,10,20,true),"negotiated committed touch uses dynamic coordinator");
  DisplayNative.state[2]=3;Handler.tick();
  ck(Hook.creates==1&&DisplayNative.before==0&&screen.kL.visibility==0,"degraded session keeps Surface visible without recreate");
  ck(!DipoDisplayBindings.touch(owner,10,20,true),"degraded session restores stock OEM touch passthrough");
  DisplayNative.state[0]=DisplayNative.state[6]=5;DisplayNative.state[2]=2;DisplayNative.state[5]=1;
  Handler.tick();
  ck(DipoDisplayBindings.touch(owner,10,20,true),"recovered session re-enables dynamic touch");
 }
 System.out.println("PASS non-destructive display recovery "+mode);}}
'''

FILES['kr/gen5w/portable/DisplayNative.java']=FILES['kr/gen5w/portable/DisplayNative.java'].replace(
 'public static boolean bindSurface(Object s,long e){return true;}',
 'public static int binds,desired=-1;public static boolean bindSurface(Object s,long e){binds++;return true;}').replace(
 'public static boolean desire(int a){return false;}',
 'public static boolean desire(int a){desired=a;if(state!=null)state[3]=a;return true;}')
FILES['kr/gen5w/portable/UiTest.java']=FILES['kr/gen5w/portable/UiTest.java'].replace(
 'public SurfaceView kL=new SurfaceView();',
 'public Panel iO=new Panel();public static class Panel {public boolean on;public boolean isSplitScreenOn(){return on;}}public SurfaceView kL=new SurfaceView();')
FILES['kr/gen5w/portable/PanelRoundTripTest.java']='''package kr.gen5w.portable;
 import android.os.Handler;import android.view.*;
 public class PanelRoundTripTest {
 static void ck(boolean b,String m){if(!b)throw new AssertionError(m);}
 public static void main(String[] args)throws Throwable {
 Owner owner=new Owner();DipoDisplayBindings.create(owner,1);
 DisplayNative.state=new long[]{4,1,2,0,0,1,4,1,1920,720,0,0,1920,720};
 UiTest.Screen s=new UiTest.Screen();s.window.decor.w=1920;s.kL.w=1920;
 DipoDisplayBindings.resumed(s);int binds=DisplayNative.binds;
 s.iO.on=true;DipoDisplayBindings.changed();Handler.tick();
 ck(DisplayNative.desired==1,"INFO open must request split even when decor remains 1920");
 for(int round=0;round<4;round++){
  boolean split=(round%2)==0;int w=split?1280:1920;int area=split?1:0;
  s.iO.on=split;DipoDisplayBindings.changed();Handler.tick();
  DisplayNative.state[1]=DisplayNative.state[7]=round+2;DisplayNative.state[2]=1;
  DisplayNative.state[4]=area;DisplayNative.state[12]=w;
  DipoDisplayBindings.changed();Handler.tick();ck(s.kL.params.width==w,"new verified header drives Surface size");
  s.kL.w=w;s.kR.w=w;s.kL.holder.callbacks.get(0).surfaceChanged(s.kL.holder,0,w,720);
  ck(DisplayNative.binds==binds,"size-only surfaceChanged must not create a new native presentation serial");
  DisplayNative.state[2]=2;Handler.tick();
 }
 // A stock visibility/layout change can narrow the container without changing the Surface dimensions.
 s.kR.w=640;s.kR.params.width=640;Handler.tick();
 ck(s.kR.params.width==1920,"narrow video container must be repaired even when Surface is full size");
 DipoDisplayBindings.paused(s);
 ck(s.kL.params.width==1280&&s.kR.params.width==1280,
    "ending the dynamic session restores the OEM layout parameters");
 System.out.println("PASS INFO split/full and 640px ancestor recovery with OEM layout restore");
 }}
'''

# 1280x720 is an explicit stock passthrough at create(); managed lifecycle
# probes use the proven 1920x720 path before exercising split transitions.
for _name in ('kr/gen5w/portable/UiTest.java', 'kr/gen5w/portable/GestureTest.java',
              'kr/gen5w/portable/NonDestructiveTest.java', 'kr/gen5w/portable/PanelRoundTripTest.java'):
    FILES[_name] = FILES[_name].replace(
        'Owner owner=new Owner();DipoDisplayBindings.create(owner,1);',
        'Owner owner=new Owner();owner.aj.w=1920;DipoDisplayBindings.create(owner,1);')

with tempfile.TemporaryDirectory(prefix='gen5w-ui-bindings-') as temp:
 directory=Path(temp);sources=[]
 for name,body in FILES.items():
  path=directory/name;path.parent.mkdir(parents=True,exist_ok=True);path.write_text(body,encoding='utf-8');sources.append(str(path))
 sources += [str(ROOT/'tools/portable/adapters/src/kr/gen5w/portable'/name) for name in ('DipoDisplayBindings.java','DipoDisplayCoordinator.java')]
 subprocess.run(['javac','--release','8','-Xlint:-options','-d',str(directory/'classes'),*sources],check=True)
 subprocess.run(['java','-cp',str(directory/'classes'),'kr.gen5w.portable.UiTest'],check=True,timeout=15)
 failures=[]
 for case in (['unnegotiated'],['degraded']):
  result=subprocess.run(['java','-cp',str(directory/'classes'),'kr.gen5w.portable.NonDestructiveTest',*case],timeout=15)
  if result.returncode:failures.append(case)
 assert not failures,failures
 subprocess.run(['java','-cp',str(directory/'classes'),'kr.gen5w.portable.GestureTest'],check=True,timeout=15)

 subprocess.run(['java','-cp',str(directory/'classes'),'kr.gen5w.portable.PanelRoundTripTest'],check=True,timeout=15)
