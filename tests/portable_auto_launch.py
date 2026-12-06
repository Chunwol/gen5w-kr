"""Deterministic OEM-boundary test: no actual mode service or vehicle implied."""
from pathlib import Path
import subprocess
import tempfile
ROOT = Path(__file__).resolve().parents[1]
FILES = {
 'android/content/Context.java': '''package android.content;public class Context {
 public Object getMainLooper(){return null;}}''',
 'android/os/Handler.java': '''package android.os;public class Handler {
 public static java.util.List<Runnable> tasks=new java.util.ArrayList<Runnable>();
 public Handler(Object l){} public boolean postDelayed(Runnable r,long d){tasks.add(r);return true;}
 public static void tick(){java.util.List<Runnable> batch=new java.util.ArrayList<Runnable>(tasks);
 tasks.clear();for(Runnable r:batch)r.run();}}''',
 'kr/gen5w/diag/DebugTrace.java': '''package kr.gen5w.diag;public class DebugTrace {
 public static void event(String name,long...v){}}''',
 'com/daudio/app/dipo/service/DipoService.java': '''package com.daudio.app.dipo.service;
 public class DipoService extends android.content.Context {
 public static DipoService instance;public static DipoService bC(){return instance;}
 private Utils in=new Utils();public Utils utils(){return in;}
 public boolean connected,off,camera;public Mode mode=new Mode();
 public boolean er(){return connected;}public boolean dX(){return off;}
 public boolean eF(){return camera;}private Mode fL(){return mode;}
 public static class Utils {public boolean consent,password;
 public boolean ix(){return consent;}public boolean ji(){return password;}}
 public static class Mode {public boolean rear,foreground;public int launches;
 public boolean isRearViewOn(){return rear;}
 public boolean isForegroundActivity(String name){return foreground;}
 public void launchMode(int value,boolean fg){if(value!=115||!fg)throw new AssertionError();launches++;}}
 }''',
 'AutoLaunchTest.java': '''import kr.gen5w.portable.DipoAutoLaunch;
 import android.os.Handler;import com.daudio.app.dipo.service.DipoService;
 public class AutoLaunchTest {static void ck(boolean b,String m){if(!b)throw new AssertionError(m);}
 public static void main(String[] args)throws Exception{
 java.lang.reflect.Method gate=DipoAutoLaunch.class.getDeclaredMethod("enabled",java.io.File.class);gate.setAccessible(true);
 java.io.File controls=new java.io.File(args[0]);controls.mkdir();
 ck(Boolean.TRUE.equals(gate.invoke(null,controls)),"auto-launch enabled by default");
 for(String m:new String[]{"gen5wkr.ui-cp-autolaunch-off","gen5w-hooks-off"}){
  java.io.File f=new java.io.File(controls,m);f.createNewFile();ck(Boolean.FALSE.equals(gate.invoke(null,controls)),"disabled by "+m);f.delete();
 }
 Object first=new Object(),second=new Object();
 DipoService s=new DipoService();DipoService.instance=s;
 DipoAutoLaunch.started(first);DipoAutoLaunch.started(first);
 ck(Handler.tasks.size()==1,"duplicate native callbacks schedule once");
 Handler.tick();ck(s.mode.launches==0,"not yet connected");s.connected=true;
 Handler.tick();ck(s.mode.launches==0,"never bypass vehicle consent");s.utils().consent=true;
 s.mode.rear=true;Handler.tick();ck(s.mode.launches==0,"rear camera protected");
 s.mode.rear=false;s.camera=true;Handler.tick();ck(s.mode.launches==0,"user camera protected");
 s.camera=false;s.off=true;Handler.tick();ck(s.mode.launches==0,"power/screen-off protected");
 s.off=false;s.utils().password=true;Handler.tick();ck(s.mode.launches==0,"profile lock protected");
 s.utils().password=false;Handler.tick();ck(s.mode.launches==1&&Handler.tasks.isEmpty(),"launch exactly once when ready");
 DipoAutoLaunch.started(first);Handler.tick();ck(s.mode.launches==1,"does not steal focus after user leaves");
 DipoAutoLaunch.finalized(first);DipoAutoLaunch.started(first);DipoAutoLaunch.resumed();
 Handler.tick();ck(s.mode.launches==1,"manual entry cancels pending auto entry");
 DipoAutoLaunch.finalized(first);DipoAutoLaunch.started(first);DipoAutoLaunch.started(second);
 DipoAutoLaunch.finalized(first);Handler.tick();ck(s.mode.launches==2,"stale finalize/runnable cannot affect replacement session");
 DipoAutoLaunch.finalized(second);s.utils().consent=false;DipoAutoLaunch.started(second);
 for(int i=0;i<130;i++)Handler.tick();ck(Handler.tasks.isEmpty()&&s.mode.launches==2,"bounded wait without overriding consent");
 DipoAutoLaunch.finalized(second);DipoAutoLaunch.started(second);DipoAutoLaunch.finalized(second);
 Handler.tick();ck(s.mode.launches==2,"disconnect cancels pending entry");
 System.out.println("PASS auto-entry: session identity, OEM consent/camera/power/profile gates, one launch, cancellation, bounded wait");}}
''',
}
with tempfile.TemporaryDirectory(prefix='gen5w-auto-') as temp:
 directory=Path(temp);sources=[]
 for name,body in FILES.items():
  path=directory/name;path.parent.mkdir(parents=True,exist_ok=True);path.write_text(body,encoding='utf-8');sources.append(str(path))
 sources.append(str(ROOT/'tools/portable/adapters/src/kr/gen5w/portable/DipoAutoLaunch.java'))
 subprocess.run(['javac','--release','8','-d',str(directory/'classes'),*sources],check=True)
 subprocess.run(['java','-cp',str(directory/'classes'),'AutoLaunchTest',str(directory/'controls')],check=True,timeout=15)
