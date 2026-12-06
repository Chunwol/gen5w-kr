"""Authored popup behavior at Android/OEM boundaries; not a vehicle test."""
from pathlib import Path
import subprocess
import tempfile
ROOT = Path(__file__).resolve().parents[1]
FILES = {
 'android/content/Context.java': '''package android.content;public class Context {
 public ClassLoader getClassLoader(){return getClass().getClassLoader();}
 public String getPackageName(){return "com.daudio.app.phoneprojection";}}''',
 'android/app/Activity.java': '''package android.app;public class Activity {
 public boolean finishing,focus=true;public boolean isFinishing(){return finishing;}
 public boolean hasWindowFocus(){return focus;}}''',
 'android/widget/Button.java': '''package android.widget;public class Button {
 public boolean enabled=true,shown=true;public int calls;public Runnable action;
 public boolean isEnabled(){return enabled;}public boolean isShown(){return shown;}
 public boolean performClick(){calls++;if(action!=null)action.run();return true;}}''',
 'android/app/AlertDialog.java': '''package android.app;public class AlertDialog {
 public boolean showing=true,dialogFocus=false;
 public android.widget.Button yes=new android.widget.Button(),no=new android.widget.Button();
 public boolean hasNo=true;
 public static class Decor {final AlertDialog d;Decor(AlertDialog d){this.d=d;}public boolean hasWindowFocus(){return d.dialogFocus;}}
 public static class Win {final AlertDialog d;Win(AlertDialog d){this.d=d;}public Decor getDecorView(){return new Decor(d);}}
 public Win getWindow(){return new Win(this);}
 public boolean isShowing(){return showing;}public android.widget.Button getButton(int which){
 if(which==-2)return yes;if(which==-1)return hasNo?no:null;throw new AssertionError("unexpected button");}}''',
 'android/os/Looper.java': '''package android.os;public class Looper {public static Looper getMainLooper(){return new Looper();}}''',
 'android/os/Handler.java': '''package android.os;public class Handler {
 public static java.util.List<Runnable> tasks=new java.util.ArrayList<Runnable>();public Handler(Looper l){}
 public boolean post(Runnable r){tasks.add(r);return true;}public boolean postDelayed(Runnable r,long d){tasks.add(r);return true;}
 public static void tick(){java.util.List<Runnable> batch=new java.util.ArrayList<Runnable>(tasks);tasks.clear();for(Runnable r:batch)r.run();}}''',
 'kr/gen5w/portable/ProjectionAdapters.java': '''package kr.gen5w.portable;public class ProjectionAdapters {
 public static class RollbackFailure extends IllegalStateException {public RollbackFailure(Throwable t){super(t);}}
 public static class Transaction {boolean committed,rolled;public void add(java.lang.reflect.Method t,java.lang.reflect.Method r){Hook.targets.add(t);}
 public boolean isCommitted(){return committed;}public boolean isRolledBack(){return rolled;}
 public void commit(){committed=true;}public void rollback(){rolled=true;}}
 }''',
 'kr/gen5w/portable/Hook.java': '''package kr.gen5w.portable;public class Hook {
 public static java.util.List<java.lang.reflect.Method> targets=new java.util.ArrayList<java.lang.reflect.Method>();
 public static Object original(int h,Object receiver,Object[] args)throws Throwable {
 java.lang.reflect.Method t=targets.get(h);t.setAccessible(true);try{return t.invoke(receiver,args);}catch(java.lang.reflect.InvocationTargetException e){throw e.getCause();}}}''',
 'com/daudio/app/phoneprojection/a/b.java': '''package com.daudio.app.phoneprojection.a;
 public class b {public static boolean wireless=true;public static boolean isSupportWirelessCarPlay(){return wireless;}}''',
 'com/daudio/app/phoneprojection/popup/ad.java': '''package com.daudio.app.phoneprojection.popup;
 public class ad {private android.app.AlertDialog Io;public ad(android.app.AlertDialog d){Io=d;}public android.app.AlertDialog dialog(){return Io;}}''',
 'com/daudio/app/phoneprojection/popup/AlertDialogActivity.java': '''package com.daudio.app.phoneprojection.popup;
 public class AlertDialogActivity extends android.app.Activity {
 private ad ch;private boolean cl;private int cn;public int co;
 public int originals,accepted,cancelled;public boolean result=true,twoPage=true,defaultDialogFocus=false;
 public android.app.AlertDialog dialog(){return ch==null?null:ch.dialog();}
 private boolean a(boolean update,boolean init,int kind){originals++;cl=init;cn=kind;if(co==0)co=1;
 if(!result)return false;
 final android.app.AlertDialog d=new android.app.AlertDialog();d.dialogFocus=defaultDialogFocus;
 if(com.daudio.app.phoneprojection.a.b.isSupportWirelessCarPlay()&&kind==1){
  d.yes.action=new Runnable(){public void run(){if(twoPage&&co<2){co++;d.showing=false;try{kr.gen5w.portable.ProjectionConsentAdapters.showInit(AlertDialogActivity.this,false,cl,cn,1);}catch(Throwable t){throw new RuntimeException(t);}}else{accepted++;d.showing=false;}}};
  d.no.action=new Runnable(){public void run(){cancelled++;d.showing=false;}};
 }else{
  d.yes.enabled=false;d.yes.shown=false;
  d.no.action=new Runnable(){public void run(){if(twoPage&&co<2){co++;d.showing=false;try{kr.gen5w.portable.ProjectionConsentAdapters.showInit(AlertDialogActivity.this,false,cl,cn,1);}catch(Throwable t){throw new RuntimeException(t);}}else{accepted++;d.showing=false;}}};
 }
 ch=new ad(d);return true;}}''',
 'com/daudio/app/phoneprojection/wireless/popup/WirelessAlertDialogActivity.java': '''package com.daudio.app.phoneprojection.wireless.popup;
 public class WirelessAlertDialogActivity extends android.app.Activity {
 private int um;private android.app.AlertDialog mDialog;private boolean Hc;
 public int originals,accepted,declined;public boolean result=true,fail;public android.app.AlertDialog dialog(){return mDialog;}
 public void kind(int k){um=k;}public void selected(){Hc=true;}
 private synchronized int fK(){return um;}
 private boolean c(boolean update,int kind){originals++;if(fail)throw new IllegalStateException("stock failure");
 if(!update){um=kind;Hc=false;mDialog=new android.app.AlertDialog();final android.app.AlertDialog d=mDialog;
 d.yes.action=new Runnable(){public void run(){accepted++;Hc=true;d.showing=false;}};
 d.no.action=new Runnable(){public void run(){declined++;d.showing=false;}};}
 return result;}}
 ''',
 'ConsentTest.java': '''import kr.gen5w.portable.*;import android.os.Handler;
 import com.daudio.app.phoneprojection.popup.AlertDialogActivity;
 import com.daudio.app.phoneprojection.wireless.popup.WirelessAlertDialogActivity;
 public class ConsentTest {static void ck(boolean b,String m){if(!b)throw new AssertionError(m);}
 static WirelessAlertDialogActivity show(int kind)throws Throwable {WirelessAlertDialogActivity a=new WirelessAlertDialogActivity();
 ck(ProjectionConsentAdapters.show(a,false,kind,0),"stock result preserved");return a;}
 static AlertDialogActivity showInit(AlertDialogActivity a,boolean init,int kind)throws Throwable {
 ck(ProjectionConsentAdapters.showInit(a,false,init,kind,1),"stock init result preserved");return a;}
 public static void main(String[] ignored)throws Throwable {
 java.lang.reflect.Method gate=ProjectionConsentAdapters.class.getDeclaredMethod("enabled",java.io.File.class);gate.setAccessible(true);
 java.io.File controls=new java.io.File(ignored[0]);controls.mkdir();ck(Boolean.TRUE.equals(gate.invoke(null,controls)),"default enabled");
 for(String marker:new String[]{"gen5wkr.ui-cp-consent-off","gen5w-hooks-off"}){
 java.io.File file=new java.io.File(controls,marker);file.createNewFile();ck(Boolean.FALSE.equals(gate.invoke(null,controls)),"user OFF preserved "+marker);file.delete();}
 java.io.File timerMarker=new java.io.File(controls,"gen5wkr.ui-timer-off");timerMarker.createNewFile();
 ck(Boolean.TRUE.equals(gate.invoke(null,controls)),"timer switch must not disable independent CP consent gate");timerMarker.delete();
 ProjectionAdapters.Transaction tx=ProjectionConsentAdapters.beginInstall(new android.content.Context());
 WirelessAlertDialogActivity before=show(1);Handler.tick();ck(before.accepted==0,"no acceptance before commit");
 AlertDialogActivity initBefore=new AlertDialogActivity();showInit(initBefore,true,1);Handler.tick();ck(initBefore.accepted==0,"no init acceptance before commit");
 tx.commit();
 WirelessAlertDialogActivity a=show(1);ck(a.originals==1&&a.accepted==0,"one original, deferred main loop");
 Handler.tick();ck(a.accepted==1&&a.declined==0&&!a.dialog().showing,"use is NEGATIVE; stock callback and dismiss");
 ProjectionConsentAdapters.show(a,true,1,0);Handler.tick();ck(a.accepted==1,"same dialog is one-shot");
 for(int k=0;k<=29;k++)if(k!=1){WirelessAlertDialogActivity other=show(k);Handler.tick();ck(other.accepted==0&&other.declined==0,"only CP first-use "+k);}
 WirelessAlertDialogActivity disabled=show(1);disabled.dialog().yes.enabled=false;for(int i=0;i<30;i++)Handler.tick();
 ck(disabled.accepted==0&&Handler.tasks.isEmpty(),"disabled button never forced, finite wait");
 WirelessAlertDialogActivity hidden=show(1);hidden.dialog().showing=false;Handler.tick();ck(hidden.accepted==0,"paused/dismissed stays manual");
 WirelessAlertDialogActivity replaced=show(1);android.app.AlertDialog old=replaced.dialog();ProjectionConsentAdapters.show(replaced,false,2,0);Handler.tick();
 ck(old.yes.calls==0&&replaced.accepted==0,"stale dialog/AA replacement rejected");
 WirelessAlertDialogActivity changed=show(1);changed.kind(7);Handler.tick();ck(changed.accepted==0,"changed popup type rejected");
 WirelessAlertDialogActivity manual=show(1);manual.selected();Handler.tick();ck(manual.accepted==0,"user choice already made");
 WirelessAlertDialogActivity finishing=show(1);finishing.finishing=true;Handler.tick();ck(finishing.accepted==0,"finishing cancelled");
 WirelessAlertDialogActivity focus=show(1);focus.focus=false;Handler.tick();ck(focus.accepted==0,"no focus, no click");
 focus.focus=true;Handler.tick();ck(focus.accepted==1,"bounded focus readiness");
 WirelessAlertDialogActivity invisible=show(1);invisible.dialog().yes.shown=false;for(int i=0;i<30;i++)Handler.tick();ck(invisible.accepted==0,"hidden button rejected");
 WirelessAlertDialogActivity failed=new WirelessAlertDialogActivity();failed.result=false;
 ck(!ProjectionConsentAdapters.show(failed,false,1,0),"false result preserved");Handler.tick();ck(failed.accepted==0&&failed.originals==1,"failed show untouched");
 failed.fail=true;try{ProjectionConsentAdapters.show(failed,false,1,0);throw new AssertionError("exception swallowed");}
 catch(IllegalStateException expected){ck(expected.getMessage().equals("stock failure")&&failed.originals==2,"original exception once");}
 com.daudio.app.phoneprojection.a.b.wireless=true;
 AlertDialogActivity initTwo=new AlertDialogActivity();initTwo.focus=false;initTwo.defaultDialogFocus=true;
 showInit(initTwo,true,1);Handler.tick();ck(initTwo.co==2&&initTwo.accepted==0,"page 1 clicked via dialog window focus without activity focus");
 Handler.tick();ck(initTwo.accepted==1&&initTwo.cancelled==0&&!initTwo.dialog().showing,"page 2 wireless negative accept completed");
 com.daudio.app.phoneprojection.a.b.wireless=false;
 AlertDialogActivity initOne=new AlertDialogActivity();initOne.twoPage=false;showInit(initOne,true,1);Handler.tick();
 ck(initOne.accepted==0&&initOne.cancelled==0,"non-wireless consent remains stock/manual");
 AlertDialogActivity initAa=new AlertDialogActivity();showInit(initAa,true,2);Handler.tick();
 ck(initAa.accepted==0&&initAa.cancelled==0,"init AA popup untouched");
 AlertDialogActivity common=new AlertDialogActivity();showInit(common,false,1);Handler.tick();
 ck(common.accepted==0&&common.cancelled==0,"common non-init popup untouched");
 WirelessAlertDialogActivity cancelled=show(1);AlertDialogActivity cancelledInit=showInit(new AlertDialogActivity(),true,1);
 tx.rollback();Handler.tick();ck(cancelled.accepted==0&&cancelledInit.accepted==0,"rollback cancels queued work");
 System.out.println("PASS CP consent: WirelessAlertDialogActivity + AlertDialogActivity, dialog window focus, button mapping, CP-init-only, rollback");}}
 ''',
}
with tempfile.TemporaryDirectory(prefix='gen5w-projection-consent-') as temp:
 directory=Path(temp); sources=[]
 for name,body in FILES.items():
  path=directory/name;path.parent.mkdir(parents=True,exist_ok=True);path.write_text(body,encoding='utf-8');sources.append(str(path))
 sources.append(str(ROOT/'tools/portable/adapters/src/kr/gen5w/portable/ProjectionConsentAdapters.java'))
 subprocess.run(['javac','--release','8','-d',str(directory/'classes'),*sources],check=True)
 subprocess.run(['java','-cp',str(directory/'classes'),'ConsentTest',str(directory/'controls')],check=True,timeout=15)
