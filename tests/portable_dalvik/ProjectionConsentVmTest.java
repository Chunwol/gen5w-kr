import android.content.ContextWrapper;
import kr.gen5w.portable.AppLocalLoader;
/** Actual OEM metadata and Dalvik installation only; no popup or device approval. */
public final class ProjectionConsentVmTest {
  static final class AppContext extends ContextWrapper {
    private final ClassLoader loader;
    AppContext(ClassLoader value) { super(null); loader=value; }
    public String getPackageName() { return "com.daudio.app.phoneprojection"; }
    public ClassLoader getClassLoader() { return loader; }
  }
  public static void main(String[] args) throws Throwable {
    System.load(args[3]);
    ClassLoader owner=AppLocalLoader.create(args[0],args[2],ProjectionConsentVmTest.class.getClassLoader());
    ClassLoader adapters=AppLocalLoader.create(args[1],args[2],owner);
    Class<?> entry=AppLocalLoader.loadWith(adapters,"kr.gen5w.portable.ProjectionAdapters");
    Object tx=AppLocalLoader.invoke(entry.getMethod("beginInstall",android.content.Context.class),null,
        new Object[]{new AppContext(owner)});
    if(tx==null)throw new AssertionError("consent dispatch declined");
    java.lang.reflect.Field field=kr.gen5w.portable.Hook.class.getDeclaredField("active");field.setAccessible(true);
    int count=0;
    for(Object active:(java.util.List<?>)field.get(null))if(Boolean.TRUE.equals(active))count++;
    if(count!=2)throw new AssertionError("expected two popup hooks, found "+count);
    AppLocalLoader.invoke(tx.getClass().getMethod("rollback"),tx,new Object[0]);
    for(Object active:(java.util.List<?>)field.get(null))
      if(Boolean.TRUE.equals(active))throw new AssertionError("consent hook remained after rollback");
    System.out.println("PASS actual stock PhoneProjection dispatch and private popup hook install/rollback; no dialog created/clicked");
  }
}
