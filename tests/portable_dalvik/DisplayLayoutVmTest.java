import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Rect;
import android.view.LayoutInflater;
import android.view.View;
import android.view.SurfaceView;
import android.widget.FrameLayout;
import kr.gen5w.portable.AppLocalLoader;

/** Actual stock XML and Android layout/clip measurement. No native decoder,
 * attached window, CarPlay connection or hardware presentation is implied. */
public final class DisplayLayoutVmTest {
    public static final class Screen extends ContextWrapper {
        public Object kR,kU,kL;
        final Window window;
        Screen(Context context,FrameLayout decor,View root) {
            super(context);window=new Window(decor);kR=root;
            kU=root.findViewById(0x7f070001);kL=root.findViewById(0x7f070002);
        }
        public Window getWindow(){return window;}
    }
    public static final class Window {
        final View decor;Window(View v){decor=v;}public View getDecorView(){return decor;}
    }
    static void measure(FrameLayout decor) {
        decor.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(720,View.MeasureSpec.EXACTLY));
        decor.layout(0,0,1920,720);
    }
    public static void main(String[] args) throws Throwable {
        if(android.os.Looper.getMainLooper()==null)android.os.Looper.prepareMainLooper();
        Class<?> thread=Class.forName("android.app.ActivityThread");
        java.lang.reflect.Method main=thread.getDeclaredMethod("systemMain");main.setAccessible(true);
        Object instance=main.invoke(null);
        java.lang.reflect.Method system=thread.getDeclaredMethod("getSystemContext");system.setAccessible(true);
        Context ctx=((Context)system.invoke(instance)).createPackageContext("com.daudio.app.dipo",3);
        FrameLayout decor=new FrameLayout(ctx);
        View root=LayoutInflater.from(ctx).inflate(0x7f030001,decor,false);decor.addView(root);
        Screen screen=new Screen(ctx,decor,root);measure(decor);
        ClassLoader adapter=AppLocalLoader.create(args[0],args[1],DisplayLayoutVmTest.class.getClassLoader());
        Class<?> binding=Class.forName("kr.gen5w.portable.DipoDisplayBindings",true,adapter);
        java.lang.reflect.Field nativeService=binding.getDeclaredField("nativeService");nativeService.setAccessible(true);
        nativeService.set(null,new Object()); // lifetime token only, no native calls in resize
        Class<?> ui=Class.forName("kr.gen5w.portable.DipoDisplayBindings$UiSession",true,adapter);
        java.lang.reflect.Constructor<?> constructor=ui.getDeclaredConstructor(Object.class);constructor.setAccessible(true);
        Object presentation=constructor.newInstance(screen);
        java.lang.reflect.Method resize=ui.getDeclaredMethod("resize",Integer.TYPE,Integer.TYPE);resize.setAccessible(true);
        SurfaceView surface=(SurfaceView)screen.kL;
        for(int width:new int[]{1920,1280,1920}) {
            resize.invoke(presentation,width,720);measure(decor);
            Rect visible=new Rect();boolean shown=surface.getGlobalVisibleRect(visible);
            System.out.println("stock XML requested="+width+" surface="+surface.getWidth()+
                " parent="+((View)surface.getParent()).getWidth()+" visible="+visible);
            if(!shown || surface.getWidth()!=width || surface.getHeight()!=720 || visible.width()!=width || visible.height()!=720)
                throw new AssertionError("active area clipped by stock XML ancestor at width="+width);
        }
        System.out.println("PASS actual Android stock XML full/split/full measured and unclipped (no hardware window)");
    }
}
