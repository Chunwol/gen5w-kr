import kr.gen5w.portable.DisplayNative;

/** Off-car Android VM only: loader/JNI/guard behavior, NOT a real phone session. */
public final class DisplayNativeVmTest {
    private static void check(boolean value,String message) {
        if (!value) throw new AssertionError(message);
    }
    public static void main(String[] args) throws Exception {
        System.load(args[0]);
        check(DisplayNative.snapshot()==null,"no implicit native activation");
        check(DisplayNative.prepare(-1)==0,"invalid area safely declined");
        check(DisplayNative.screenTeardowns()==-1,"inactive hooks report no teardown count");
        check(DisplayNative.prepareLegacy()==0,"inactive legacy preparation has no side effect");
        check(DisplayNative.beforeDelete(),"inactive delete passes");
        check(!DisplayNative.bindSurface(new Object(),1),"wrong Surface type rejected");
        check(!DisplayNative.layout(null,1280,720),"missing immutable label rejected");
        check(!DisplayNative.input(null,1,1,10,10,true),"null service rejected");
        check(DisplayNative.poll()==0,"no session command emitted");
        if (args.length>1 && args[1].equals("supported")) {
            Class.forName("com.daudio.app.dipo.telechips.CarPlayService");
            check(DisplayNative.prepare(1)==1,"verified native transaction ready");
            long[] state=DisplayNative.snapshot();
            check(state!=null && state.length==15 && state[0]==0 && state[2]==0 && state[5]==0 && state[14]==0,
                "pre-create JNI snapshot uses full generation/serial/geometry schema");
            check(!DisplayNative.bindSurface(new Object(),1),"wrong Surface cannot mutate active state");
            check(DisplayNative.bindSurface(null,1),"null Surface lifecycle event accepted");
            check(!DisplayNative.bindSurface(null,1),"old Surface ticket rejected");
            check(!DisplayNative.layout(new long[15],1920,720),"uncommitted layout never opens input");
            check(!DisplayNative.input(new Object(),1,1,10,10,true),"wrong service type rejected");
            check(DisplayNative.poll()==0,"no root session means no command");
            check(DisplayNative.beforeDelete(),"pre-create teardown is safe");
            DisplayNative.afterDelete();
            check(DisplayNative.prepareLegacy()==1,"quiescent post-Delete legacy passthrough is ready");
            check(DisplayNative.prepare(0)==1,"repeat prepare preserves hooks and changes next initial area");
        } else {
            check(DisplayNative.prepare(1)==0,"unloaded OEM native engine must stay stock");
            check(DisplayNative.snapshot()==null,"declined preparation does not attach callbacks");
        }
        System.out.println("PASS DisplayNative JNI "+(args.length>1?args[1]:"decline")+
            ": no native Create, no iPhone, no hardware presentation");
    }
}
