import android.content.ContextWrapper;
import kr.gen5w.portable.AppLocalLoader;
public final class AdapterDiscoveryVmTest {
    public static final class AppContext extends ContextWrapper {
        private final ClassLoader loader;
        private final String name, apk;
        AppContext(ClassLoader loader, String name, String apk) { super(null); this.loader=loader;this.name=name;this.apk=apk; }
        public ClassLoader getClassLoader() { return loader; }
        public String getPackageName() { return name; }
        public String getPackageCodePath() { return apk; }
    }
    public static void main(String[] args) throws Throwable {
        ClassLoader owner = AppLocalLoader.create(args[0], args[2], AdapterDiscoveryVmTest.class.getClassLoader());
        ClassLoader adapters = AppLocalLoader.create(args[1], args[2], owner);
        Class<?> plan = AppLocalLoader.loadWith(adapters, "kr.gen5w.portable.DipoAdapters");
        Object count = AppLocalLoader.invoke(plan.getMethod("validate", android.content.Context.class), null,
            new Object[]{new AppContext(owner, "com.daudio.app.dipo", "/system/app/HKMC_DiPO.apk")});
        if (!Integer.valueOf(32).equals(count)) throw new AssertionError("DiPO discovery count=" + count);
        // Check the actual reviewed boundaries, not just a growing hook count.
        java.lang.reflect.Method discover = plan.getDeclaredMethod("dipo",android.content.Context.class);
        discover.setAccessible(true);
        java.util.List<?> entries = (java.util.List<?>)AppLocalLoader.invoke(discover,null,
            new Object[]{new AppContext(owner,"com.daudio.app.dipo","/system/app/HKMC_DiPO.apk")});
        java.util.Set<String> display = new java.util.HashSet<String>();
        for (Object entry:entries) {
            java.lang.reflect.Field targetField=entry.getClass().getDeclaredField("target"),
                replacementField=entry.getClass().getDeclaredField("replacement");
            targetField.setAccessible(true);replacementField.setAccessible(true);
            java.lang.reflect.Method target=(java.lang.reflect.Method)targetField.get(entry),
                replacement=(java.lang.reflect.Method)replacementField.get(entry);
            if (!replacement.getName().startsWith("display") || replacement.getName().equals("displayResumed") ||
                replacement.getName().equals("displayPaused")) continue;
            String seam=replacement.getName()+"="+target.getDeclaringClass().getName()+"."+target.getName();
            display.add(seam);
            if (target.getReturnType()!=replacement.getReturnType()) throw new AssertionError("typed return mismatch "+seam);
        }
        java.util.Set<String> expected=new java.util.HashSet<String>(java.util.Arrays.asList(
            "displayCreate=com.daudio.app.dipo.e.b.l",
            "displayScreen=com.daudio.app.dipo.e.a.i.mW",
            "displayPixelWidth=com.daudio.app.dipo.e.a.i.mU",
            "displayPhysicalWidth=com.daudio.app.dipo.e.a.i.mX",
            "displayDelete=com.daudio.app.dipo.telechips.CarPlayService.deleteCarPlay",
            "displayTouch=com.daudio.app.dipo.e.b.a"));
        if (!display.equals(expected)) throw new AssertionError("display seams="+display);
        if (args.length>3) {
            System.load(args[3]);
            Object transaction=AppLocalLoader.invoke(plan.getMethod("beginInstall",android.content.Context.class),null,
                new Object[]{new AppContext(owner,"com.daudio.app.dipo","/system/app/HKMC_DiPO.apk")});
            // Do not commit/start receivers in the fixture context. Actual
            // managed methods are installed and rolled back in this process.
            AppLocalLoader.invoke(transaction.getClass().getMethod("rollback"),transaction,new Object[0]);
            java.lang.reflect.Field active=kr.gen5w.portable.Hook.class.getDeclaredField("active");active.setAccessible(true);
            for (Object value:(java.util.List<?>)active.get(null))
                if (Boolean.TRUE.equals(value)) throw new AssertionError("managed hook remained after rollback");
            System.out.println("PASS actual Dalvik managed installation/rollback (not native Create)");
        }
        System.out.println("PASS V039 actual stock DiPO adapter discovery hooks=" + count);
    }
}
