"""Read-only INFO measurements, unknown shapes, bounded main-thread observations."""
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
FILES = {
    'android/content/Context.java': '''package android.content; public class Context {
      public Object getMainLooper(){return null;}}''',
    'android/os/Handler.java': '''package android.os; public class Handler {
      public static java.util.List<Runnable> pending=new java.util.ArrayList<Runnable>();
      public Handler(Object l){} public boolean postDelayed(Runnable r,long d){pending.add(r);return true;}
      public static void flush(){for(Runnable r:pending)r.run();pending.clear();}}''',
    'kr/gen5w/diag/DebugTrace.java': '''package kr.gen5w.diag;public class DebugTrace {
      public static boolean on=true;public static int displays;public static long[] last;
      public static boolean enabled(){return on;}
      public static void event(String c,long...v){if(c.equals("cp.display")){displays++;last=v;}}}''',
    'com/daudio/app/dipo/service/DipoService.java': '''package com.daudio.app.dipo.service;
      public class DipoService extends android.content.Context {
      public Object fH,aj;public static DipoService value;
      public static DipoService bC(){return value;}}''',
    'ProbeTest.java': '''import kr.gen5w.portable.DipoDisplayProbe;
      import kr.gen5w.diag.DebugTrace;import android.os.Handler;
      import com.daudio.app.dipo.service.DipoService;public class ProbeTest {
      public static class View {public int w,h;View(int a,int b){w=a;h=b;}
      public int getWidth(){return w;}public int getHeight(){return h;}}
      public static class Window {View decor=new View(1920,720);public View getDecorView(){return decor;}}
      public static class Screen {private View kL=new View(1280,720);Window window=new Window();
      public Window getWindow(){return window;}}
      public static class Player {public int calls;public int m(){calls++;return 1280;}}
      public static class Config {public int mU(){return 1280;}public int mX(){return 163;}}
      static void check(boolean value,String text){if(!value)throw new AssertionError(text);}
      public static void main(String[] args){Screen screen=new Screen();DipoService service=new DipoService();
      Player player=new Player();service.fH=player;service.aj=new Config();DipoService.value=service;
      long[] v=DipoDisplayProbe.snapshot(screen,service,0);
      check(java.util.Arrays.equals(v,new long[]{0,1280,720,1920,720,1280,1280,163}),"measured dimensions");
      check(screen.kL.w==1280&&screen.window.decor.w==1920,"probe does not resize anything");
      check(java.util.Arrays.equals(DipoDisplayProbe.snapshot(new Object(),new Object(),1),
          new long[]{1,-1,-1,-1,-1,-1,-1,-1}),"unknown shape remains unknown");
      DipoDisplayProbe.resumed(screen);check(Handler.pending.size()==3,"three bounded samples");
      DipoDisplayProbe.changed(service,0);check(Handler.pending.size()==6,"no recurring poll");
      Handler.flush();check(DebugTrace.displays==3&&DebugTrace.last[0]==0,"stale event suppressed");
      DipoDisplayProbe.changed(service,1);DipoDisplayProbe.paused(screen);Handler.flush();
      check(DebugTrace.displays==3,"paused screen is not sampled");
      DebugTrace.on=false;DipoDisplayProbe.resumed(screen);DipoDisplayProbe.changed(service,1);
      check(Handler.pending.isEmpty(),"disabled tracing schedules no work");
      System.out.println("PASS INFO probe: measured/unknown dimensions, read-only, bounded samples, pause and trace-off");}}''',
}


def main():
    with tempfile.TemporaryDirectory(prefix='gen5w-display-') as temp:
        folder = Path(temp)
        sources = []
        for name, content in FILES.items():
            path = folder / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content, encoding='utf-8')
            sources.append(str(path))
        sources.append(str(ROOT / 'tools/portable/adapters/src/kr/gen5w/portable/DipoDisplayProbe.java'))
        subprocess.run(['javac', '--release', '8', '-d', str(folder / 'classes'), *sources], check=True)
        subprocess.run(['java', '-cp', str(folder / 'classes'), 'ProbeTest'], check=True, timeout=15)


if __name__ == '__main__':
    main()
