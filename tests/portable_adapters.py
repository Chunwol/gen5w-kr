"""Run production adapters with host Android/OEM boundaries and a recording hook backend."""
from pathlib import Path
import ast, subprocess
import repo_tmp as tempfile
ROOT=Path(__file__).resolve().parents[1]
# Read stub data without executing that standalone regression script.
module=ast.parse((ROOT/'tests/dipo_relay_runtime.py').read_text())
STUBS=ast.literal_eval(next(n.value for n in module.body if isinstance(n,ast.Assign) and any(isinstance(t,ast.Name) and t.id=='STUBS' for t in n.targets)))
STUBS.update({
'android/net/LocalSocketAddress.java':'''package android.net;public class LocalSocketAddress{public final String name;public LocalSocketAddress(String n){this.name=n;}}''',
'android/net/LocalSocket.java':'''package android.net;public class LocalSocket{public static final java.util.List<byte[]> sent=java.util.Collections.synchronizedList(new java.util.ArrayList<byte[]>());boolean connected;public void setSoTimeout(int ms)throws java.io.IOException{if(!connected)throw new java.io.IOException("socket not created");}public void connect(LocalSocketAddress a){connected=true;}public java.io.OutputStream getOutputStream(){return new java.io.ByteArrayOutputStream(){public void flush(){sent.add(toByteArray());reset();}};}public void close(){}}''',
'android/content/ContentResolver.java':'''package android.content;public class ContentResolver{}''',
'android/provider/Settings.java':'''package android.provider;public final class Settings{public static final class System{public static final java.util.Map<String,Integer> VALUES=new java.util.HashMap<String,Integer>();public static int getInt(android.content.ContentResolver r,String name,int def){Integer v=VALUES.get(name);return v!=null?v.intValue():def;}}}''',
'com/hkmc/userprofile/UserProfileManager.java':'''package com.hkmc.userprofile;public class UserProfileManager{public int userType;public int getUserType(){return userType;}}''',
'android/bluetooth/BluetoothProfile.java':'''package android.bluetooth;public interface BluetoothProfile{interface ServiceListener{void onServiceConnected(int p,BluetoothProfile b);void onServiceDisconnected(int p);}}''',
'com/daudio/app/dipo/renamed/BluetoothManager.java':'''package com.daudio.app.dipo.renamed;public class BluetoothManager implements android.bluetooth.BluetoothProfile.ServiceListener{public String saved="KEEP";public int writes;public synchronized void save(String value){saved=value;writes++;}public void onServiceConnected(int p,android.bluetooth.BluetoothProfile b){}public void onServiceDisconnected(int p){}}''',
'com/daudio/app/dipo/service/DipoService.java':'''package com.daudio.app.dipo.service;import com.daudio.app.dipo.renamed.*;public class DipoService extends android.content.Context{public com.hkmc.userprofile.UserProfileManager ir=new com.hkmc.userprofile.UserProfileManager();public boolean stockSplit;public final boolean fy(){return stockSplit;}public Owner owner=new Owner();public BluetoothManager manager=new BluetoothManager();public class Details{public int calls;public boolean fail;public void changed(String address,String name,String transport,String extra)throws Throwable{calls++;String selected=((String)kr.gen5w.portable.Hook.call("reconnectIdentity",owner)).toUpperCase();kr.gen5w.portable.Hook.call("saveAddress",manager,selected.equalsIgnoreCase(address)?address:selected);if(fail)throw new IllegalStateException("callback failure");}}}''',
'android/content/ComponentName.java':'''package android.content;public class ComponentName{String p,c;public ComponentName(String p,String c){this.p=p;this.c=c;}public String getPackageName(){return p;}public String getClassName(){return c;}}''',
'android/content/Intent.java':'''package android.content;public class Intent{public String action;public ComponentName component;public int mode=-1;public Object device;public boolean activeExtra;public long tsExtra=-1L;public Intent(String a){action=a;}public String getAction(){return action;}public Intent setPackage(String p){return this;}public Intent putExtra(String k,long v){return this;}public Intent putExtra(String k,boolean v){return this;}public Intent putExtra(String k,String v){return this;}public ComponentName getComponent(){return component;}public int getIntExtra(String key,int fallback){return mode;}public boolean getBooleanExtra(String key,boolean fallback){return "active".equals(key)?activeExtra:fallback;}public long getLongExtra(String key,long fallback){return "ts".equals(key)?tsExtra:fallback;}public Object getParcelableExtra(String key){return device;}}''',
'android/content/BroadcastReceiver.java':'''package android.content;public abstract class BroadcastReceiver{public static class PendingResult{public volatile int code=-1;public volatile boolean finished;public void setResultCode(int c){code=c;}public void finish(){finished=true;}}public static PendingResult last;public PendingResult goAsync(){last=new PendingResult();return last;}public abstract void onReceive(Context c,Intent i);}''',
'android/content/IntentFilter.java':'''package android.content;public class IntentFilter{public String action;public IntentFilter(String a){action=a;}public void addAction(String a){}}''',
'android/util/Log.java':'''package android.util;public class Log{public static java.util.List<String> lines=new java.util.ArrayList<String>();public static int i(String t,String m){lines.add(t+": "+m);return 0;}public static int w(String t,String m){return 0;}public static int e(String t,String m){return 0;}public static int d(String t,String m){return 0;}}''',
'android/os/Looper.java':'''package android.os;public class Looper{public static final Looper MAIN=new Looper();public static Looper getMainLooper(){return MAIN;}}''',
'android/os/Handler.java':'''package android.os;public class Handler{public static final java.util.List<Runnable> pending=new java.util.ArrayList<Runnable>();public Handler(Looper l){}public boolean post(Runnable r){pending.add(r);return true;}public boolean postDelayed(Runnable r,long delayMs){pending.add(r);return true;}public static void flush(){while(!pending.isEmpty()){pending.remove(0).run();}}}''',
'android/os/SystemClock.java':'''package android.os;public class SystemClock{public static long nowMs=1000L;public static long elapsedRealtime(){return nowMs;}}''',
'com/hkmc/cluster/NavigationCluster.java':'''package com.hkmc.cluster;public class NavigationCluster{public static class CrossroadName{}public static class DestinationName{}public static class TurnList{}public static class LaneInformation{}public int pe00Calls,pe00Parking,pe00Warning,pe00Type;public void updateSTD_NAVI_PE_00_Info(int d,int r,int e,int p,int w,int t){pe00Calls++;pe00Parking=p;pe00Warning=w;pe00Type=t;}public int tbtCalls,lastDisplayType,subCalls,sub2Calls,sub2cCalls,remainCalls,crossCalls,destCalls,listCalls,listNewCalls,tpLaneCalls,laneCalls,slifCalls;public void updateTBTInfo(int dt,int ss,float dir,float dist,int err,int css,int sc,int bg,int bge){tbtCalls++;lastDisplayType=dt;}public void updateTBTSubInfo(float d,int e,int u,int h,int m,int tt,int tf,float c,int ce){subCalls++;}public void updateTBTSubInfo(float d,int e,int u,int h,int m,int tt,int tf,float c,int ce,int ep){subCalls++;}public void updateTBTSubInfo2(float p1,int e1,float p2,int e2,float p3,int e3,int u){sub2Calls++;}public void updateTBTSubInfo2(float p1,int e1,int u1,float p2,int e2,int u2,float p3,int e3,int u3){sub2Calls++;}public void updateTBTSubInfo2C(int a,int b,int c,int d,int e,int f,int g,int h,int i){sub2cCalls++;}public void updateRemainDis(int r,int u,int d,int t){remainCalls++;}public void updateTPCrossroadName(CrossroadName n){crossCalls++;}public void updateTPFlexibleDestinationName(DestinationName n){destCalls++;}public void updateTPTurnList(TurnList[] l){listCalls++;}public void updateTPTurnListNew(byte[] b){listNewCalls++;}public void updateTPLaneInfo(LaneInformation l){tpLaneCalls++;}public void updateLaneInfo(byte[] b){laneCalls++;}public void updateSLIFNaviInformation(int a,int b,int c,int d,int e){slifCalls++;}}''',
'kr/gen5w/portable/NaviPosition.java':'''package kr.gen5w.portable;public class NaviPosition{public static final int VALUES=14,OK=0,NOT_LOADED=-1,OTHER_ENGINE=-2,NOT_READY=-3,NO_ROAD=-4,OVERRUN=-5,LON=0,LAT=1,HEADING=2,SPEED=3,PARCEL=4,LINK=5,DIRECTION=6;public static volatile int status,calls;public static volatile long link=77;public static int query(long[] v){calls++;if(status==0){java.util.Arrays.fill(v,0L);v[LINK]=link;v[PARCEL]=9;v[DIRECTION]=1;}return status;}}''',
'android/content/Context.java':'''package android.content;public class Context{public java.io.File files=new java.io.File(System.getProperty("java.io.tmpdir"));public java.io.File getFilesDir(){return files;}public String pkg="com.daudio.app.dipo";public ContentResolver resolver=new ContentResolver();public BroadcastReceiver registeredReceiver;public String registeredPermission;public String sentAction;public String getPackageName(){return pkg;}public String getPackageCodePath(){return "fake.dex";}public ClassLoader getClassLoader(){return getClass().getClassLoader();}public ContentResolver getContentResolver(){return resolver;}public android.os.Looper getMainLooper(){return android.os.Looper.MAIN;}public BroadcastReceiver apReceiver;public Intent registerReceiver(BroadcastReceiver r,IntentFilter f,String p,android.os.Handler h){if(f!=null&&"android.net.wifi.WIFI_AP_STATION_CONNECTED_CHANGED_ACTION".equals(f.action)){apReceiver=r;return null;}registeredReceiver=r;registeredPermission=p;return null;}public void sendBroadcast(Intent i){sentAction=i!=null?i.getAction():null;}public ComponentName startService(Intent i){return null;}}''',
'android/content/ContextWrapper.java':'''package android.content;public class ContextWrapper extends Context{public int calls;public RuntimeException failure;public ComponentName result=new ComponentName("result","service");public ComponentName startService(Intent i){calls++;if(failure!=null)throw failure;return result;}}''',
'android/app/ContextImpl.java':'''package android.app;public class ContextImpl extends android.content.ContextWrapper{public android.content.ComponentName startService(android.content.Intent i){return super.startService(i);}}''',
'android/content/ServiceConnection.java':'''package android.content;public interface ServiceConnection{void onServiceConnected(ComponentName n,android.os.IBinder b);void onServiceDisconnected(ComponentName n);}''',
'android/os/IBinder.java':'''package android.os;public interface IBinder{default String getInterfaceDescriptor()throws android.os.RemoteException{return "com.tcc.iap2.IIap2Service";}}''',
'android/hardware/usb/UsbDevice.java':'''package android.hardware.usb;public class UsbDevice{public UsbInterface[] items;public UsbDevice(int... classes){items=new UsbInterface[classes.length];for(int i=0;i<classes.length;i++)items[i]=new UsbInterface(classes[i]);}public int getInterfaceCount(){return items.length;}public UsbInterface getInterface(int i){return items[i];}}''',
'android/hardware/usb/UsbInterface.java':'''package android.hardware.usb;public class UsbInterface{int type;public UsbInterface(int t){type=t;}public int getInterfaceClass(){return type;}}''',
'dalvik/system/DexFile.java':'''package dalvik.system;import java.util.*;public class DexFile{public static String[] names;public DexFile(String s){}public Enumeration<String> entries(){return Collections.enumeration(Arrays.asList(names));}public void close(){}}''',
'kr/gen5w/diag/SafeDiagnostic.java':'''package kr.gen5w.diag;public class SafeDiagnostic{public static void failure(String s,Throwable t){}}''',
'kr/gen5w/portable/Hook.java':'''package kr.gen5w.portable;import java.lang.reflect.*;import java.util.*;public class Hook{public static ArrayList<Method> targets=new ArrayList<Method>(),replacements=new ArrayList<Method>();public static ArrayList<Integer> removed=new ArrayList<Integer>();public static int fail=-1;public static int install(Method t,Method r){if(targets.size()==fail)throw new IllegalStateException("install failure");targets.add(t);replacements.add(r);return targets.size()-1;}public static void uninstall(int i){removed.add(i);}public static Object original(int i,Object receiver,Object[]args)throws Throwable{try{Method m=targets.get(i);m.setAccessible(true);return m.invoke(receiver,args);}catch(InvocationTargetException e){throw e.getCause();}}public static Object call(String name,Object receiver,Object...args)throws Throwable{for(int i=0;i<replacements.size();i++){Method m=replacements.get(i);if(m.getName().equals(name)&&targets.get(i).getDeclaringClass().isInstance(receiver)){Object[] values=new Object[args.length+2];values[0]=receiver;System.arraycopy(args,0,values,1,args.length);values[values.length-1]=i;try{return m.invoke(null,values);}catch(InvocationTargetException e){throw e.getCause();}}}throw new AssertionError("missing hook "+name);}}''',
'com/daudio/app/dipo/renamed/Sentinel.java':'''package com.daudio.app.dipo.renamed;public class Sentinel{public static int initialized;}''',
'com/daudio/app/dipo/renamed/Wireless.java':'''package com.daudio.app.dipo.renamed;public class Wireless{static{Sentinel.initialized++;}public boolean isSupportWirelessCarPlay(){return true;}public boolean F(android.content.Context c)throws Throwable{return c!=null&&(Boolean)kr.gen5w.portable.Hook.call("wirelessSupport",this);}}''',
'com/daudio/app/dipo/telechips/CarPlayScreen.java':'''package com.daudio.app.dipo.telechips;public enum CarPlayScreen{VideoStream_1280x720_60fps,VideoStream_1920x720_60fps}''',
'com/daudio/app/dipo/renamed/DisplayConfig.java':'''package com.daudio.app.dipo.renamed;public class DisplayConfig{public int width=1920,calls;public boolean split=true;public RuntimeException failure;public Runnable during;public int mU()throws Throwable{calls++;boolean wireless=(Boolean)kr.gen5w.portable.Hook.call("wirelessSupport",new Wireless());if(during!=null)during.run();if(failure!=null)throw failure;return !wireless&&split&&width==1920?1280:width;}public int mV(){return 720;}public synchronized int mX(){return split?163:243;}public synchronized int mY(){return 243;}public com.daudio.app.dipo.telechips.CarPlayScreen mW()throws Throwable{return mU()==1280?com.daudio.app.dipo.telechips.CarPlayScreen.VideoStream_1280x720_60fps:com.daudio.app.dipo.telechips.CarPlayScreen.VideoStream_1920x720_60fps;}}''',
'com/daudio/app/dipo/renamed/ExtraDisplay.java':'''package com.daudio.app.dipo.renamed;public class ExtraDisplay{public int mU(){return 1920;}public int mV(){return 720;}public com.daudio.app.dipo.telechips.CarPlayScreen mW(){return null;}}''',
'com/daudio/app/dipo/renamed/ExtraWireless.java':'''package com.daudio.app.dipo.renamed;public class ExtraWireless{public boolean isSupportWirelessCarPlay(){return true;}}''',
'com/daudio/app/dipo/renamed/Owner.java':'''package com.daudio.app.dipo.renamed;import com.tcc.iap2.*;import android.content.*;import android.os.*;public class Owner{public String address;public synchronized String identity(){return address;}private boolean notifications;public boolean enabled(){return notifications;}public void clearNotifications(){notifications=false;}public boolean dropBeforeLocal,throwInLocal;public java.util.concurrent.CountDownLatch enteredLatch,releaseLatch;public class Local implements IIap2Listener{public int calls,component;public void connected(int c,String s){if(Owner.this.enteredLatch!=null){Owner.this.enteredLatch.countDown();try{Owner.this.releaseLatch.await(2000,java.util.concurrent.TimeUnit.MILLISECONDS);}catch(InterruptedException ignored){}}if(Owner.this.throwInLocal)throw new RuntimeException("boom");calls++;component=c;}public void disconnected(int c){calls++;component=c;}public void notify(int w,int a,int b,Iap2NotiMsg m){}public class BinderListener extends IIap2Listener.Stub{public int calls,component;public void connected(int c,String s){if(s==null)return;calls++;component=c;if(c==1&&!Owner.this.dropBeforeLocal){Owner.this.notifications=true;try{kr.gen5w.portable.Hook.call("localConnected",Local.this,c,s);}catch(RuntimeException|Error e){throw e;}catch(Throwable e){throw new RuntimeException(e);}}}public void disconnected(int c){calls++;component=c;if(c==1){Owner.this.notifications=false;try{kr.gen5w.portable.Hook.call("localDisconnected",Local.this,c);}catch(RuntimeException|Error e){throw e;}catch(Throwable e){throw new RuntimeException(e);}}}public void notify(int w,int a,int b,Iap2NotiMsg m){calls++;component=w;}}}public class OtherConnection implements ServiceConnection{public int calls;public void onServiceConnected(ComponentName n,IBinder b){calls++;}public void onServiceDisconnected(ComponentName n){}}public class Connection implements ServiceConnection{public int calls;public void onServiceConnected(ComponentName n,IBinder b){calls++;}public void onServiceDisconnected(ComponentName n){}}}''',
})
STUBS['android/content/Intent.java']=STUBS['android/content/Intent.java'].replace('public long tsExtra=-1L;', 'public long tsExtra=-1L;public int barExtra,camSpd,camAlert,camLimit,camOver;').replace('public int getIntExtra(String key,int fallback){return mode;}', 'public int getIntExtra(String key,int fallback){if("bar".equals(key))return barExtra;if("spd".equals(key))return camSpd;if("alert".equals(key))return camAlert;if("limit".equals(key))return camLimit;if("over".equals(key))return camOver;return mode;}')
STUBS['android/content/Intent.java']=STUBS['android/content/Intent.java'].replace('public boolean activeExtra;','public boolean activeExtra,priorityExtra;').replace('return "active".equals(key)?activeExtra:fallback;','return "active".equals(key)?activeExtra:"priority".equals(key)?priorityExtra:fallback;')
STUBS['android/content/Intent.java']=STUBS['android/content/Intent.java'].replace('public boolean activeExtra,','public boolean roadExtra,activeExtra,').replace('return "active".equals(key)?','return "road".equals(key)?roadExtra:"active".equals(key)?')
STUBS['com/hkmc/cluster/NavigationCluster.java']=STUBS['com/hkmc/cluster/NavigationCluster.java'].replace('public int tbtCalls,lastDisplayType', 'public static final class NaviTbtTrapInfo { public int barGraphLevel, busSpeed, cameraSafetyAlert, curveWarning, displayCountry, displayTG, fixedSpeed, mergeWarning, mobileSpeed, nonSpeed, overSpeedAlarm, redlineSpeed, speedInfoType, speedLimit, speedLimitType, speedLimitUnit, tollGate, tollGateCurrency, warningZone, warningZone2, warningZone3, warningZone4; } public Thread lastTrapThread; public boolean throwOnTrap; public int trapThrows; public int trapHandle(){for(int i=0;i<kr.gen5w.portable.Hook.targets.size();i++)if("updateTBTTrapInfoNew".equals(kr.gen5w.portable.Hook.targets.get(i).getName()))return i;return -1;} public int trapCalls,legacyTrapCalls,lastTrapBar,lastTrapSpeedLimit,lastTrapFixedSpeed,lastTrapWarningZone2,lastTrapCountry,lastTrapCameraAlert,lastTrapSpdInfo,lastTrapOver,lastTrapUnit,tbtCalls,lastDisplayType').replace('public void updateTBTInfo(int dt,int ss,float dir,float dist,int err,int css,int sc,int bg,int bge){tbtCalls++;lastDisplayType=dt;}', 'public void updateTBTInfo(int dt,int ss,float dir,float dist,int err,int css,int sc,int bg,int bge){tbtCalls++;lastDisplayType=dt;}public void updateTBTTrapInfo(int a,int b,int c,int d,int e,int f,int g,int h,int i,int j,int k,int l,int m,int n,int o,int p,int q){legacyTrapCalls++;}public void updateTBTTrapInfoNew(NaviTbtTrapInfo info){if(throwOnTrap){trapThrows++;throw new RuntimeException("trap binder fail");}trapCalls++;lastTrapThread=Thread.currentThread();if(info!=null){lastTrapBar=info.barGraphLevel;lastTrapSpeedLimit=info.speedLimit;lastTrapFixedSpeed=info.fixedSpeed;lastTrapWarningZone2=info.warningZone2;lastTrapCountry=info.displayCountry;lastTrapCameraAlert=info.cameraSafetyAlert;lastTrapSpdInfo=info.speedInfoType;lastTrapOver=info.overSpeedAlarm;lastTrapUnit=info.speedLimitUnit;}}')
STUBS['com/daudio/app/dipo/telechips/CarPlayService.java']=STUBS['com/daudio/app/dipo/telechips/CarPlayService.java'].replace('public int requests','public int originals;public Runnable onFinalizeOriginal;public void onDisableBluetooth(String why){originals++;}public void onSessionCreated(){originals++;}public void onSessionStarted(int t){originals++;}public void onSessionFinalized(int r){originals++;if(onFinalizeOriginal!=null){Runnable r0=onFinalizeOriginal;onFinalizeOriginal=null;r0.run();}}public void oniAPSendMessage(byte[] b,int n){originals++;}public int requests')
STUBS['com/tcc/iap2/IIap2Service.java']=STUBS['com/tcc/iap2/IIap2Service.java'].replace('public interface IIap2Service {','public interface IIap2Service {class Stub {public static IIap2Service value;public static IIap2Service asInterface(android.os.IBinder b){return value;}}')
STUBS['com/daudio/app/dipo/telechips/CarPlayService.java']=STUBS['com/daudio/app/dipo/telechips/CarPlayService.java'].replace('public int originals;', 'public int originals;public int rate,stoppedStream,audioType;public void onAudioStreamStart(int s,int t,int r){originals++;rate=r;}public void onAudioStreamStop(int s){originals++;stoppedStream=s;}public void onSetPropertyAudioType(int r){originals++;audioType=r;}public int screenMode;public void onModeChanged(int a,int b,int c,int d,int e,int f){originals++;screenMode=a;}public java.util.List<String> screenCalls=new java.util.ArrayList<String>();public void changeModeBorrowScreen(CarPlayTransferPriority p,CarPlayConstraint c,String id){screenCalls.add("borrow "+p+" "+c+" "+id);}public void changeModeUnborrowScreen(String id){screenCalls.add("unborrow "+id);}public void onScreenTimeout(){originals++;}public void onScreenStarted(){originals++;}')
for name in ('CarPlayTransferPriority','CarPlayConstraint'):
    STUBS['com/daudio/app/dipo/telechips/'+name+'.java']=(ROOT/'tools/v039-relay/dipo-stubs/com/daudio/app/dipo/telechips'/(name+'.java')).read_text()
STUBS['com/daudio/app/dipo/telechips/CarPlayService$1iAPSendMessage.java']='''package com.daudio.app.dipo.telechips;public class CarPlayService$1iAPSendMessage extends Thread{private byte[] msg=new byte[6];private int len;private synchronized void setMsgDataLen(int n){if(len>Integer.MAX_VALUE||len<Integer.MIN_VALUE)len=n;}public int length(){return len;}}'''
HARNESS='''import kr.gen5w.portable.*;import kr.gen5w.dipo.RelayBridge;import android.content.*;import android.hardware.usb.*;import com.daudio.app.dipo.renamed.*;import com.daudio.app.dipo.telechips.*;import com.tcc.iap2.*;
public class AdapterTest {
 static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
 static class Port implements IIap2Service {int registered,reads;public boolean Iap2SvcInit(IIap2Listener l,Iap2ListenerInfo i){registered++;return true;}public boolean Iap2SvcTransportReadDone(byte[] b,int n){reads++;return false;}}
 public static void main(String[] args)throws Throwable{
 String mode=args[0];Context c=new Context();dalvik.system.DexFile.names=new String[]{"com.daudio.app.dipo.renamed.Owner","com.daudio.app.dipo.renamed.Owner$Local","com.daudio.app.dipo.renamed.Owner$Local$BinderListener","com.daudio.app.dipo.renamed.Owner$Connection","com.daudio.app.dipo.renamed.Owner$OtherConnection","com.daudio.app.dipo.renamed.Wireless","com.daudio.app.dipo.renamed.DisplayConfig","com.daudio.app.dipo.renamed.BluetoothManager","com.daudio.app.dipo.service.DipoService$Details"};
 if(mode.equals("ambiguous")){String[] old=dalvik.system.DexFile.names;dalvik.system.DexFile.names=java.util.Arrays.copyOf(old,old.length+1);dalvik.system.DexFile.names[old.length]="com.daudio.app.dipo.renamed.ExtraWireless";try{ProjectionAdapters.install(c);throw new AssertionError("accepted ambiguity");}catch(IllegalArgumentException expected){}check(Hook.targets.size()==0,"ambiguity must install nothing");return;}
 if(mode.equals("rollback")){Hook.fail=5;try{ProjectionAdapters.install(c);throw new AssertionError("accepted failed install");}catch(IllegalStateException expected){}check(Hook.removed.equals(java.util.Arrays.asList(4,3,2,1,0)),"rollback reverse order");return;}
 if(mode.startsWith("gpm")){c.pkg="com.google.android.projection.sink";ProjectionAdapters.install(c);android.app.ContextImpl receiver=new android.app.ContextImpl();Intent intent=new Intent("start");intent.component=new ComponentName("com.google.android.projection.sink","com.google.android.projection.service.GalReceiverService");intent.mode=1;intent.device=new UsbDevice(8,9);
 check(Hook.call("startService",receiver,intent)==null&&receiver.calls==0,"storage-only service start suppressed");
 intent.device=new UsbDevice(8,255);check(Hook.call("startService",receiver,intent)==receiver.result&&receiver.calls==1,"mixed USB original exactly once");
 intent.device=new UsbDevice(8);intent.mode=2;check(Hook.call("startService",receiver,intent)==receiver.result&&receiver.calls==2,"other start mode unchanged");
 RuntimeException sentinel=new RuntimeException("identity");receiver.failure=sentinel;try{Hook.call("startService",receiver,intent);throw new AssertionError("swallowed");}catch(RuntimeException e){check(e==sentinel,"preserve exception identity");}check(receiver.calls==3,"failure cannot retry original");return;}
 if(mode.equals("navi")) {
  c.pkg="com.mnsoft.navi";
  android.os.Handler.pending.clear();
  check(ProjectionAdapters.install(c),"navi install accepted");
  android.os.Handler.flush();
  check(Hook.targets.size()==15,"exact 15 cluster TBT/HUD hooks installed without SLIF");
  check("kr.gen5w.permission.HUD_INPUT".equals(c.registeredPermission),"PHONE_GUIDING receiver requires HUD_INPUT signature permission");
  check(c.sentAction==null,"no unauthenticated NAVI_READY broadcast emitted");
  com.hkmc.cluster.NavigationCluster nc=new com.hkmc.cluster.NavigationCluster();
  Hook.call("updateTBTInfo",nc,8,0,0f,0f,-3,0,15,0,0);
  check(nc.tbtCalls==1&&nc.lastDisplayType==8,"stock DisplayType(8) passes when phone not guiding");
  Intent on=new Intent("kr.gen5w.action.PHONE_GUIDING"); on.activeExtra=true; on.tsExtra=1000L; on.barExtra=70;
  c.registeredReceiver.onReceive(c,on);
  Hook.call("updateTBTInfo",nc,8,0,0f,0f,-3,0,15,0,0);
  Hook.call("updateTBTInfo",nc,0,0,0f,0f,-3,0,15,0,0);
  Hook.call("dropTbtSubInfo9",nc,0f,0,15,-1,-1,0,0,0f,-1);
  Hook.call("dropTbtSubInfo2C",nc,0,0,0,0,0,0,0,0,0);
  Hook.call("dropRemainDis",nc,0,0,0,0);
  Hook.call("dropOneArg",nc,new com.hkmc.cluster.NavigationCluster.CrossroadName());
  Hook.call("dropOneArg",nc,new byte[]{1});
  check(nc.tbtCalls==1&&nc.subCalls==0&&nc.sub2cCalls==0&&nc.remainCalls==0&&nc.crossCalls==0&&nc.laneCalls==0,"idle stock TBT calls suppressed while phone guiding");
  // Code review 2026-12-29: the stub accepted setSoTimeout() before connect(), the car does not.
  byte[] idleLane=new byte[81]; idleLane[0]=(byte)0xf1; idleLane[1]=1; idleLane[0x13]=1;
  Hook.call("dropOneArg",nc,idleLane);
  for(int waited=0;waited<2000&&android.net.LocalSocket.sent.isEmpty();waited+=20)Thread.sleep(20);
  check(android.net.LocalSocket.sent.size()==1&&android.net.LocalSocket.sent.get(0).length==97
      &&android.net.LocalSocket.sent.get(0)[0]=='S'&&android.net.LocalSocket.sent.get(0)[3]=='1'
      &&(android.net.LocalSocket.sent.get(0)[16]&255)==0xf1&&nc.laneCalls==0,"dropped stock idle lane frame is forwarded to the core");
  Hook.call("dropPe00",nc,0,0,0,0,0,0);
  check(nc.pe00Calls==0,"unrelated stock tunnel packet suppressed during phone route");
  Hook.call("dropPe00",nc,0,0,0,1,0,0);
  check(nc.pe00Calls==1&&nc.pe00Parking==1,"parking packet is preserved");
  Hook.call("dropPe00",nc,0,0,0,0,1,2);
  check(nc.pe00Calls==2&&nc.pe00Warning==1&&nc.pe00Type==2,"HVAC warning fields preserved");
  nc.updateSLIFNaviInformation(60,0,0,0,0);
  check(nc.slifCalls==1,"SLIF speed limit warnings never hooked or suppressed");
  Hook.call("updateTBTInfo",nc,0x42,0,0f,500f,0,0,0,0,0);
  check(nc.tbtCalls==2&&nc.lastDisplayType==0x42,"real stock turn immediately yields phone guidance and executes");
  Intent duringStock=new Intent("kr.gen5w.action.PHONE_GUIDING"); duringStock.activeExtra=true; duringStock.tsExtra=2000L;
  c.registeredReceiver.onReceive(c,duringStock);
  Hook.call("dropTbtSubInfo9",nc,0f,0,15,-1,-1,0,0,0f,-1);
  check(nc.subCalls==1,"PHONE_GUIDING ignored while stock active turn owns cluster");
  Hook.call("updateTBTInfo",nc,8,0,0f,0f,-3,0,15,0,0);
  check(nc.tbtCalls==3,"cleared guiding flag allows subsequent DisplayType(8)");
  Intent staleOld=new Intent("kr.gen5w.action.PHONE_GUIDING"); staleOld.activeExtra=true; staleOld.tsExtra=900L;
  Intent staleSame=new Intent("kr.gen5w.action.PHONE_GUIDING"); staleSame.activeExtra=true; staleSame.tsExtra=1000L;
  Intent staleNoTs=new Intent("kr.gen5w.action.PHONE_GUIDING"); staleNoTs.activeExtra=true; staleNoTs.tsExtra=-1L;
  c.registeredReceiver.onReceive(c,staleOld);
  c.registeredReceiver.onReceive(c,staleSame);
  c.registeredReceiver.onReceive(c,staleNoTs);
  Hook.call("updateTBTInfo",nc,8,0,0f,0f,-3,0,15,0,0);
  check(nc.tbtCalls==4,"stale or missing-ts pre-yield broadcasts cannot reclaim cluster lease");
  android.os.SystemClock.nowMs=1500L;
  Intent fresh=new Intent("kr.gen5w.action.PHONE_GUIDING"); fresh.activeExtra=true; fresh.tsExtra=1500L;
  c.registeredReceiver.onReceive(c,fresh);
  Hook.call("updateTBTInfo",nc,8,0,0f,0f,-3,0,15,0,0);
  check(nc.tbtCalls==4,"post-yield fresh PHONE_GUIDING suppresses idle stock DisplayType(8)");
  Intent off=new Intent("kr.gen5w.action.PHONE_GUIDING"); off.activeExtra=false; off.tsExtra=1600L;
  c.registeredReceiver.onReceive(c,off);
  android.os.SystemClock.nowMs=20000L;
  Intent expired=new Intent("kr.gen5w.action.PHONE_GUIDING"); expired.activeExtra=true; expired.tsExtra=2000L;
  Intent future=new Intent("kr.gen5w.action.PHONE_GUIDING"); future.activeExtra=true; future.tsExtra=25000L;
  c.registeredReceiver.onReceive(c,expired);
  c.registeredReceiver.onReceive(c,future);
  Hook.call("updateTBTInfo",nc,8,0,0f,0f,-3,0,15,0,0);
  check(nc.tbtCalls==5,"expired-in-transit and future timestamps must not arm lease");
  Intent delayedFresh=new Intent("kr.gen5w.action.PHONE_GUIDING"); delayedFresh.activeExtra=true; delayedFresh.tsExtra=19000L;
  c.registeredReceiver.onReceive(c,delayedFresh);
  Intent outOfOrderOff=new Intent("kr.gen5w.action.PHONE_GUIDING"); outOfOrderOff.activeExtra=false; outOfOrderOff.tsExtra=18000L;
  c.registeredReceiver.onReceive(c,outOfOrderOff);
  Hook.call("updateTBTInfo",nc,8,0,0f,0f,-3,0,15,0,0);
  check(nc.tbtCalls==5,"out-of-order older inactive broadcast cannot clear newer lease");
  android.os.SystemClock.nowMs=34000L;
  Hook.call("updateTBTInfo",nc,8,0,0f,0f,-3,0,15,0,0);
  check(nc.tbtCalls==6,"lease expires from sentAtMs+LEASE_MS rather than receipt time");
  android.os.Handler.pending.clear();
  try {
   java.lang.reflect.Field reg=NaviAdapters.class.getDeclaredField("receiverRegistered");
   java.lang.reflect.Field sch=NaviAdapters.class.getDeclaredField("receiverScheduled");
   reg.setAccessible(true); sch.setAccessible(true);
   reg.setBoolean(null,false); sch.setBoolean(null,false);
   c.registeredReceiver=null; c.sentAction=null;
   Hook.call("dropOneArg",nc,new com.hkmc.cluster.NavigationCluster.CrossroadName());
   android.os.Handler.flush();
   check(nc.crossCalls==1&&c.registeredReceiver!=null&&c.sentAction==null,"non-TBT hook self-heals receiver registration without unauthenticated broadcast");
  } catch (NoSuchFieldException ignored) { throw new AssertionError("missing receiver flags"); }
  android.os.SystemClock.nowMs=34000L;
  Intent trapOn=new Intent("kr.gen5w.action.PHONE_GUIDING"); trapOn.activeExtra=true; trapOn.tsExtra=34000L; trapOn.barExtra=70;
  c.registeredReceiver.onReceive(c,trapOn);
  check(nc.trapCalls==0,"no trap frame means no invented resend");
  com.hkmc.cluster.NavigationCluster.NaviTbtTrapInfo trap=new com.hkmc.cluster.NavigationCluster.NaviTbtTrapInfo();
  trap.barGraphLevel=0; trap.speedLimit=13; trap.fixedSpeed=80;
  Hook.call("updateTBTTrapInfoNew",nc,trap);
  check(nc.trapCalls==1&&nc.lastTrapBar==70&&nc.lastTrapSpeedLimit==0,"phone guidance sets its bar and blanks the stock route speed limit (0.3.147 map-owned warnings)");
  check(trap.barGraphLevel==0,"original NaviTbtTrapInfo is not mutated");
  java.lang.reflect.Method awaitResend=NaviAdapters.class.getDeclaredMethod("awaitTrapResendForTest");
  awaitResend.setAccessible(true);
  trapOn.tsExtra=34001L; trapOn.barExtra=40; c.registeredReceiver.onReceive(c,trapOn);
  awaitResend.invoke(null);
  check(nc.trapCalls==2&&nc.lastTrapBar==40&&nc.lastTrapSpeedLimit==0,"bar change resends last stock trap asynchronously, still map-owned");
  android.os.SystemClock.nowMs=40000L;
  trap.barGraphLevel=0;
  Hook.call("updateTBTTrapInfoNew",nc,trap);
  check(nc.trapCalls==3&&nc.lastTrapBar==0,"expired phone bar passes stock trap unchanged");
  trapOn.activeExtra=false; trapOn.tsExtra=40001L; trapOn.barExtra=0; c.registeredReceiver.onReceive(c,trapOn);
  awaitResend.invoke(null);
  trap.barGraphLevel=5;
  Hook.call("updateTBTTrapInfoNew",nc,trap);
  check(nc.trapCalls==5&&nc.lastTrapBar==5,"guidance end resends the latest stock frame once (0.3.147), then stock passes unchanged");
  // Phone-first (0.3.167): CarPlay/AA connected while a stock route stays set.
  android.os.SystemClock.nowMs=41000L;
  int tbt0=nc.tbtCalls;
  Hook.call("updateTBTInfo",nc,0x42,0,0f,500f,0,0,0,0,0);
  check(nc.tbtCalls==tbt0+1,"stock route turn passes before any phone lease");
  Intent plain=new Intent("kr.gen5w.action.PHONE_GUIDING"); plain.activeExtra=true; plain.tsExtra=41000L;
  c.registeredReceiver.onReceive(c,plain);
  int sub0=nc.subCalls;
  Hook.call("dropTbtSubInfo9",nc,0f,0,15,-1,-1,0,0,0f,-1);
  check(nc.subCalls==sub0+1,"lease without priority still yields to an active stock route");
  Intent first=new Intent("kr.gen5w.action.PHONE_GUIDING"); first.activeExtra=true; first.tsExtra=41001L; first.barExtra=60; first.priorityExtra=true;
  c.registeredReceiver.onReceive(c,first);
  awaitResend.invoke(null);
  int rem0=nc.remainCalls, trap0=nc.trapCalls;
  Hook.call("updateTBTInfo",nc,0x42,0,0f,480f,0,0,0,0,0);
  Hook.call("dropTbtSubInfo9",nc,0f,0,15,-1,-1,0,0,0f,-1);
  Hook.call("dropRemainDis",nc,0,0,0,0);
  check(nc.tbtCalls==tbt0+1&&nc.subCalls==sub0+1&&nc.remainCalls==rem0,"phone-first lease holds back active stock route TBT, sub-info and remaining distance");
  trap.barGraphLevel=5; trap.speedLimit=13;
  Hook.call("updateTBTTrapInfoNew",nc,trap);
  check(nc.trapCalls>trap0&&nc.lastTrapBar==60&&nc.lastTrapSpeedLimit==0,"phone-first: phone bar and map-owned warnings over the stock route trap");
  Intent firstOff=new Intent("kr.gen5w.action.PHONE_GUIDING"); firstOff.activeExtra=false; firstOff.tsExtra=41002L;
  c.registeredReceiver.onReceive(c,firstOff);
  awaitResend.invoke(null);
  Hook.call("updateTBTInfo",nc,0x42,0,0f,470f,0,0,0,0,0);
  check(nc.tbtCalls==tbt0+2,"phone guidance end returns the HUD to the stock route");
  Intent again=new Intent("kr.gen5w.action.PHONE_GUIDING"); again.activeExtra=true; again.tsExtra=41003L; again.priorityExtra=true;
  c.registeredReceiver.onReceive(c,again);
  Hook.call("updateTBTInfo",nc,0x42,0,0f,460f,0,0,0,0,0);
  check(nc.tbtCalls==tbt0+2,"phone-first lease re-armed over the stock route");
  android.os.SystemClock.nowMs=41003L+16000L;
  Hook.call("updateTBTInfo",nc,0x42,0,0f,450f,0,0,0,0,0);
  check(nc.tbtCalls==tbt0+3,"an unrenewed phone-first lease expires and stock resumes");
  awaitResend.invoke(null);
  return;
 }
 if(mode.equals("reconnect")) {
  ProjectionAdapters.install(c);com.daudio.app.dipo.service.DipoService service=new com.daudio.app.dipo.service.DipoService();com.daudio.app.dipo.service.DipoService.Details details=service.new Details();
  check(Hook.call("reconnectIdentity",service.owner)==null,"getter outside callback stays null");
  Hook.call("sessionDetails",details,"aa:bb","name","wireless","extra");check("aa:bb".equals(service.manager.saved),"missing identity falls back to session");
  service.manager.saved="KEEP";int writes=service.manager.writes;Hook.call("sessionDetails",details,null,"name",null,null);check("KEEP".equals(service.manager.saved)&&writes==service.manager.writes,"both missing preserves saved address");
  service.owner.address="cc:dd";Hook.call("sessionDetails",details,"aa:bb",null,null,null);check("CC:DD".equals(service.manager.saved),"iAP identity wins");
  service.owner.address=null;details.fail=true;try{Hook.call("sessionDetails",details,"aa:bb",null,null,null);throw new AssertionError("missing failure");}catch(IllegalStateException expected){}
  check(Hook.call("reconnectIdentity",service.owner)==null,"throwing callback cleans scope");Hook.call("saveAddress",service.manager,"");check("".equals(service.manager.saved),"outside callback setter unchanged");return;
 }
 ProjectionAdapters.Transaction bootstrapTx=ProjectionAdapters.beginInstall(c);
 check(bootstrapTx!=null&&c.registeredReceiver==null,"restart receiver stays unregistered until commit");
 bootstrapTx.commit();
 check("kr.gen5w.wireless.RELAY_HANDOVER_DISCONNECTED".equals(c.sentAction),"DiPO install commit emits handover disconnect to cancel orphaned cp5 relay");
 check(c.registeredReceiver!=null&&"kr.gen5w.permission.HUD_INPUT".equals(c.registeredPermission),"beginInstall+commit (Bootstrap path) registers RESTART_CARPLAY receiver with HUD_INPUT permission"); check(c.apReceiver!=null,"commit registers AP station receiver (phone-left-AP disconnect)");
 c.registeredReceiver.onReceive(c,new Intent("kr.gen5w.dipo.RESTART_CARPLAY"));
 for(int n=0;n<200&&!android.content.BroadcastReceiver.last.finished;n++)Thread.sleep(5);
 check(android.content.BroadcastReceiver.last.finished&&android.content.BroadcastReceiver.last.code==kr.gen5w.dipo.RelayBridge.RESTART_NONE,"ordered receiver distinguishes NO_SESSION");
 check(Hook.targets.size()==25,"complete hook set");check(Sentinel.initialized==0,"discovery must not initialize classes");check(ProjectionAdapters.install(c)&&Hook.targets.size()==25,"installation idempotent");
 Owner owner=new Owner();Owner.Local local=owner.new Local();Owner.Local.BinderListener binder=local.new BinderListener();Owner.Connection connection=owner.new Connection();CarPlayService car=new CarPlayService();
 owner.dropBeforeLocal=true;
 Hook.call("binderConnected",binder,5,"peer");check(binder.calls==1&&local.calls==0,"OEM early drop must not lock cp5 remap");
 owner.dropBeforeLocal=false;
 owner.throwInLocal=true;
 try{Hook.call("binderConnected",binder,5,"peer");throw new AssertionError("exception must propagate");}catch(RuntimeException expected){}
 owner.throwInLocal=false;
 check(local.calls==0,"throwing connect callback leaves cp5 retryable");
 Hook.call("binderConnected",binder,5,"peer");
 check(local.calls==1&&binder.component==1&&local.component==1&&owner.enabled(),"cp5 retries cleanly after exception");
 Hook.call("binderDisconnected",binder,1);
 local.calls=0;binder.calls=0;owner.clearNotifications();
 owner.enteredLatch=new java.util.concurrent.CountDownLatch(1);
 owner.releaseLatch=new java.util.concurrent.CountDownLatch(1);
 final java.util.concurrent.atomic.AtomicBoolean discDone=new java.util.concurrent.atomic.AtomicBoolean(false);
 final java.util.concurrent.atomic.AtomicReference<Throwable> threadErr=new java.util.concurrent.atomic.AtomicReference<Throwable>();
 final Owner.Local.BinderListener concBinder=binder;
 Thread tConn=new Thread(()->{try{Hook.call("binderConnected",concBinder,5,"peer");}catch(Throwable t){threadErr.compareAndSet(null,t);}});
 tConn.setDaemon(true);
 Thread tDisc=new Thread(()->{try{Hook.call("binderDisconnected",concBinder,1);discDone.set(true);}catch(Throwable t){threadErr.compareAndSet(null,t);}});
 tDisc.setDaemon(true);
 try{
  tConn.start();
  check(owner.enteredLatch.await(2000,java.util.concurrent.TimeUnit.MILLISECONDS),"binderConnected entered OEM local");
  tDisc.start();
  long blockDeadline=System.currentTimeMillis()+2000L;
  while(tDisc.getState()!=Thread.State.BLOCKED&&System.currentTimeMillis()<blockDeadline)Thread.sleep(5);
  check(tDisc.getState()==Thread.State.BLOCKED&&!discDone.get(),"binderDisconnected must block on DipoAdapters BINDER_CALLBACK_LOCK while OEM connect runs");
 }finally{
  owner.releaseLatch.countDown();
  tConn.join(2000);tDisc.join(2000);
  owner.enteredLatch=null;owner.releaseLatch=null;
 }
 check(!tConn.isAlive()&&!tDisc.isAlive(),"concurrent binder callbacks completed");
 if(threadErr.get()!=null)throw threadErr.get();
 check(discDone.get(),"binderDisconnected completed after connect released lock");
 local.calls=0;binder.calls=0;owner.clearNotifications();
 Hook.call("binderConnected",binder,5,(Object)null);check(binder.calls==0,"null serial 5 cannot trigger connect or burn cp5 state");
 Hook.call("binderConnected",binder,5,"peer");check(binder.calls==1&&binder.component==1&&owner.enabled()&&local.calls==1,"late-bind 5 without prior 4 reaches DiPO as phone");
 Hook.call("binderConnected",binder,5,"peer");check(owner.enabled()&&binder.calls==1&&local.calls==1,"subsequent 5 enables notifications without restarting session");
 Hook.call("binderDisconnected",binder,1);check(binder.calls==2&&binder.component==1&&local.calls==2&&!owner.enabled(),"disconnect reaches DiPO, forwards local disconnect, and clears session state");
 Owner.Local.BinderListener binder2=local.new BinderListener();
 Hook.call("binderConnected",binder,4,"peer");check(binder.calls==3&&binder.component==1&&local.calls==3,"4 maps to stock phone");Hook.call("binderConnected",binder,5,"peer");check(binder.calls==3,"5 cannot restart stock session on same listener");
 Hook.call("binderConnected",binder2,5,"peer");check(binder2.calls==1&&binder2.component==1&&local.calls==4,"recreated listener remaps component 5");
 Hook.call("binderConnected",binder2,4,"peer");check(binder2.calls==1,"delayed 4 after connected 5 stays notify-only");
 Hook.call("binderConnected",binder2,2,"peer");check(binder2.calls==2&&binder2.component==2,"other component preserved");
 Hook.call("localConnected",local,5,"peer");check(local.calls==4,"local channel consumed");Hook.call("localConnected",local,4,"peer");check(local.calls==5&&local.component==4,"local nonchannel unchanged");
 Hook.call("localDisconnected",local,5);check(local.calls==6&&local.component==5,"local disconnect runs cleanup and delegates to OEM");
 Port port=new Port();IIap2Service.Stub.value=port;Hook.call("serviceConnected",connection,new ComponentName("p","c"),new android.os.IBinder(){});check(connection.calls==1&&port.registered==1,"bind after original");
 Hook.call("serviceConnected",connection,new ComponentName("p","c"),new android.os.IBinder(){public String getInterfaceDescriptor(){return "other.Binder";}});check(connection.calls==2&&port.registered==1,"unrelated binder delegates only");
 Hook.call("serviceConnected",connection,new ComponentName("p","c"),new android.os.IBinder(){public String getInterfaceDescriptor()throws android.os.RemoteException{throw new android.os.RemoteException();}});check(connection.calls==3&&port.registered==1,"descriptor failure preserves original");
 Owner.OtherConnection other=owner.new OtherConnection();Hook.call("serviceConnected",other,new ComponentName("p","c"),new android.os.IBinder(){public String getInterfaceDescriptor(){return "carplay.Binder";}});check(other.calls==1&&port.registered==1,"second owner connection delegates unrelated binder");
 Hook.call("sessionCreated",car);Hook.call("sessionStarted",car,1);check(car.originals==2&&car.requests==1,"sessions bridge and original exactly once");
 Hook.call("disableBluetooth",car,"wireless");check(car.originals==3,"wireless CarPlay delivers the OEM Bluetooth handover");
 int old=binder.calls;Hook.call("binderDisconnected",binder,4);Hook.call("binderNotify",binder,0,1,2,new Iap2NotiMsg());check(binder.calls==old,"wireless disconnect and identification suppressed");Hook.call("binderNotify",binder,81,1,2,new Iap2NotiMsg());check(binder.calls==old+1,"other notify preserved");
 Hook.call("fromCarPlay",car,new byte[]{1},1);check(car.originals==3,"relayed outbound callback must not also enter the null OEM path");Hook.call("sessionFinalized",car,7);check(car.originals==4 && !owner.enabled() && binder2.component==1 && local.component==1,"finalized original runs once and delivers component-1 disconnect to DiPO listener");Hook.call("disableBluetooth",car,"finalized");check(car.originals==5,"finalized session delegates OEM Bluetooth cleanup");Hook.call("sessionCreated",car);Hook.call("sessionStarted",car,0);Hook.call("disableBluetooth",car,"wired");check(car.originals==8,"wired callbacks preserve OEM Bluetooth cleanup");Hook.call("fromCarPlay",car,new byte[]{1},1);check(car.originals==9,"wired outbound retains the OEM callback");
 Hook.call("binderConnected",binder2,4,"peer");check(RelayBridge.isConnectedOwner(binder2),"4 mapped to 1 while idle");Hook.call("binderDisconnected",binder2,4);check(!owner.enabled() && binder2.component==1 && !RelayBridge.isConnectedOwner(binder2),"pre-wireless BT disconnect maps 4->1 so DiPO clears CarPlay connected state");
 check(!(Boolean)Hook.call("wirelessSupport",new Wireless()),"stock wireless path disabled");
 DisplayConfig display=new DisplayConfig();
 check(display.mU()==1280,"split ON keeps stock 1280 width matching 1280x720 SurfaceView");
 check(display.mW()==CarPlayScreen.VideoStream_1280x720_60fps,"split ON selects 1280x720 video stream");
 display.split=false;
 check(display.mU()==1920&&display.mW()==CarPlayScreen.VideoStream_1920x720_60fps,"split OFF keeps full 1920x720 video");

 check((Boolean)Hook.call("splitScreen",new Wireless(),c),"INFO capability must be available inside OEM split preference query");
 check(!(Boolean)Hook.call("splitScreen",new Wireless(),(Object)null),"OEM null context rejection retained");
 check(!(Boolean)Hook.call("wirelessSupport",new Wireless()),"INFO scope cannot enable stock wireless connection");
 com.daudio.app.dipo.service.DipoService splitService=new com.daudio.app.dipo.service.DipoService();
 android.provider.Settings.System.VALUES.clear();
 check(!(Boolean)Hook.call("splitScreenEnabled",splitService),"splitScreenEnabled stays false when stock is false");
 android.provider.Settings.System.VALUES.put("phoneprojection_setting_use_split_screen",1);
 android.provider.Settings.System.VALUES.put("carplay_ss_osd",0);
 check(!(Boolean)Hook.call("splitScreenEnabled",splitService),"splitScreenEnabled never OR-overrides stock false");
 splitService.stockSplit=true;
 check((Boolean)Hook.call("splitScreenEnabled",splitService),"splitScreenEnabled preserves stock true");
 Hook.call("audioStreamStart",car,100,1,48000);Hook.call("audioStreamStop",car,102);Hook.call("setPropertyAudioType",car,2);Hook.call("modeChanged",car,2,2,0,0,0,0);check(car.originals==13&&car.rate==48000&&car.stoppedStream==102&&car.audioType==2,"trace callbacks preserve original delivery, stop, audio type, and sample rate");
 {java.util.List<Runnable> due=android.os.Handler.pending;java.lang.reflect.Field rf=DipoAdapters.class.getDeclaredField("screenResumed");rf.setAccessible(true);rf.setBoolean(null,true);
 int o0=car.originals;Hook.call("screenTimeout",car);check(car.originals==o0+1,"screen timeout keeps stock delivery");int queued=due.size();Hook.call("screenTimeout",car);check(due.size()==queued,"a repeated timeout keeps one recovery loop");
 android.os.SystemClock.nowMs+=500;due.remove(due.size()-1).run();check(car.screenCalls.equals(java.util.Arrays.asList("borrow UserInitiated Never gen5w-recover")),"stalled screen is borrowed like the stock reversing camera");
 Hook.call("modeChanged",car,2,2,0,0,0,0);check(car.screenMode==1,"our borrow must not send DipoActivity to the back");
 android.os.SystemClock.nowMs+=32000;due.remove(due.size()-1).run();check(car.screenCalls.size()==1,"held until the phone dropped the dead stream");
 android.os.SystemClock.nowMs+=500;due.remove(due.size()-1).run();check(car.screenCalls.size()==2&&"unborrow gen5w-recover".equals(car.screenCalls.get(1)),"released 33 s after the timeout when no teardown can be seen");
 Hook.call("modeChanged",car,1,2,0,0,0,0);check(car.screenMode==1,"phone owns the screen again");
 o0=car.originals;Hook.call("screenStarted",car);check(car.originals==o0+1,"screen started keeps stock delivery");android.os.SystemClock.nowMs+=5000;due.remove(due.size()-1).run();check(car.screenCalls.size()==2,"nothing after the screen restarted");
 Hook.call("modeChanged",car,2,2,0,0,0,0);check(car.screenMode==2,"stock mode changes pass through without our borrow");
 Hook.call("screenTimeout",car);android.os.SystemClock.nowMs+=1500;due.remove(due.size()-1).run();Hook.call("modeChanged",car,2,2,0,0,0,0);check(car.screenMode==1,"masked while held");
 com.daudio.app.dipo.ui.DipoActivity left=new com.daudio.app.dipo.ui.DipoActivity();Hook.call("displayPaused",left);check(car.screenCalls.size()==4&&"unborrow gen5w-recover".equals(car.screenCalls.get(3)),"leaving CarPlay releases our borrow at once");
 android.os.SystemClock.nowMs+=3000;due.remove(due.size()-1).run();check(car.screenMode==2,"stock learns that the car still owns the screen");check(car.screenCalls.size()==4,"another owner ends our recovery");
 rf.setBoolean(null,true);Hook.call("screenTimeout",car);android.os.SystemClock.nowMs+=1500;due.remove(due.size()-1).run();check(car.screenCalls.size()==5,"borrowed again");rf.setBoolean(null,false);}
 CarPlayService$1iAPSendMessage packet=new CarPlayService$1iAPSendMessage();Hook.call("iapSendLength",packet,6);check(packet.length()==6,"native iAP2 send must retain its actual packet length");
 try{Hook.call("iapSendLength",packet,7);throw new AssertionError("accepted oversized iAP2 length");}catch(IllegalArgumentException expected){}check(packet.length()==6,"rejected length must preserve the packet");
 Hook.call("sessionCreated",car);Hook.call("sessionStarted",car,1);
 check(c.registeredReceiver!=null,"RESTART_CARPLAY receiver must be registered via Bootstrap transaction");
 c.registeredReceiver.onReceive(c,new Intent("kr.gen5w.dipo.RESTART_CARPLAY"));long dl=System.currentTimeMillis()+2000L;while(car.disconnects==0&&System.currentTimeMillis()<dl)Thread.sleep(5);check(car.disconnects==1,"RESTART_CARPLAY receiver disconnects active session");
 // Concurrent binderConnected establishing a new session during onSessionFinalized must not be disconnected by stale finalize cleanup.
 Hook.call("binderConnected",binder2,4,"peer");
 check(owner.enabled()&&RelayBridge.isConnectedOwner(binder2),"new session owner connected");
 car.onFinalizeOriginal=()->{
  Thread racer=new Thread(()->{try{Hook.call("binderConnected",binder2,4,"peer2");}catch(Throwable t){throw new RuntimeException(t);}});
  racer.start();try{racer.join(2000);}catch(InterruptedException ignored){}
 };
 Hook.call("sessionFinalized",car,0);
 check(owner.enabled()&&RelayBridge.isConnectedOwner(binder2),"stale sessionFinalized cleanup must not disconnect newly established session");
 }
}'''
GPM_HARNESS='import kr.gen5w.portable.*;import android.content.*;import android.hardware.usb.*;public class GpmOnlyTest{static void check(boolean b,String m){if(!b)throw new AssertionError(m);}public static void main(String[] args)throws Throwable{Context c=new Context();'+HARNESS.split('if(mode.startsWith("gpm")){',1)[1].split('return;}\n',1)[0]+'}}'
STUBS['com/hkmc/split/manager/SplitScreenManager.java']='''package com.hkmc.split.manager;public class SplitScreenManager{public interface SplitListener{void onChangeOnOff(boolean on);}}'''
STUBS['com/daudio/app/dipo/renamed/PanelListener.java']='''package com.daudio.app.dipo.renamed;public class PanelListener implements com.hkmc.split.manager.SplitScreenManager.SplitListener{public com.daudio.app.dipo.service.DipoService owner=new com.daudio.app.dipo.service.DipoService();public int calls;public boolean last;public void onChangeOnOff(boolean on){calls++;last=on;}}'''
STUBS['com/daudio/app/dipo/ui/DipoActivity.java']='''package com.daudio.app.dipo.ui;public class DipoActivity{public int resumes,pauses;protected void onResume(){resumes++;}protected void onPause(){pauses++;}}'''
HARNESS=HARNESS.replace('"com.daudio.app.dipo.service.DipoService$Details"};', '"com.daudio.app.dipo.service.DipoService$Details","com.daudio.app.dipo.renamed.PanelListener"};')
HARNESS=HARNESS.replace('Hook.targets.size()==25','Hook.targets.size()==28')
HARNESS=HARNESS.replace('CarPlayService$1iAPSendMessage packet=', '''PanelListener panel=new PanelListener();Hook.call("splitPanelChanged",panel,true);check(panel.calls==1&&panel.last&&!panel.owner.stockSplit,"panel probe preserves callback and split setting");
 com.daudio.app.dipo.ui.DipoActivity probeScreen=new com.daudio.app.dipo.ui.DipoActivity();Hook.call("displayResumed",probeScreen);Hook.call("displayPaused",probeScreen);check(probeScreen.resumes==1&&probeScreen.pauses==1,"display probe preserves lifecycle exactly once");
 CarPlayService$1iAPSendMessage packet=''')

LOCATION_HARNESS='''package kr.gen5w.portable;import kr.gen5w.dipo.RelayBridge;import com.daudio.app.dipo.telechips.CarPlayService;import com.tcc.iap2.*;import java.util.*;
public class LocationFeedTest{
 static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
 /** Stands for DiPO's listener, whose notify() is the hooked one on the car. */
 static class Listener extends IIap2Listener.Stub{final List<Integer> got=new ArrayList<Integer>();Iap2NotiMsg last;public void connected(int c,String s){}public void disconnected(int c){}
  public void notify(int w,int a,int b,Iap2NotiMsg m){boolean dropped=RelayBridge.dropListenerNotify(w);if(!dropped){if(LocationFeed.stopsFirst(w,m))got.add(11);got.add(w);last=m;}LocationFeed.notified(this,w,dropped,m);}}
 static CarPlayService car;static Listener l;
 static void begin(int transport){car=new CarPlayService();l=new Listener();android.os.Handler.pending.clear();RelayBridge.sessionCreated(car);RelayBridge.sessionStarted(car,transport);}
 static void end(){LocationFeed.finalized();RelayBridge.sessionFinalized(car);}
 static int starts(){int n=0;for(int w:l.got)if(w==10)n++;return n;}
 static boolean logged(String s){for(String x:android.util.Log.lines)if(x.endsWith("event=location result="+s))return true;return false;}
 public static void main(String[] a){
  // The phone never asked: started once, with what the car offers.
  begin(1);l.notify(0,0,0,new Iap2NotiMsg());check(l.got.isEmpty(),"identification of the Wi-Fi link stays hidden from DiPO");check(android.os.Handler.pending.size()==1,"checked once later");
  l.notify(0,0,0,new Iap2NotiMsg());check(android.os.Handler.pending.size()==1,"one check for one session");
  android.os.Handler.flush();check(l.got.equals(Arrays.asList(10))&&l.last.items.added.equals(Arrays.asList(1,2,4))&&logged("resume-default"),"default request");
  l.notify(11,0,0,null);android.os.Handler.flush();check(starts()==1,"the phone's own stop is obeyed");end();
  // The phone asked on Bluetooth and the feed survived: left alone.
  Iap2NotiMsg mine=new Iap2NotiMsg();l=new Listener();l.notify(10,0,0,mine);Listener kept=l;begin(1);l=kept;l.notify(0,0,0,new Iap2NotiMsg());android.os.Handler.flush();check(starts()==1&&logged("kept"),"running feed is not started twice");end();
  // Asked, then cancelled at the move: the phone's own request is repeated.
  begin(1);l.notify(10,0,0,mine);l.notify(11,0,0,null);l.notify(0,0,0,new Iap2NotiMsg());android.os.Handler.flush();check(l.got.equals(Arrays.asList(10,11,10))&&l.last==mine&&logged("resume-asked"),"cancelled request repeated once");end();
  // A start without a message does nothing in the stock code, so it does not count as running.
  begin(1);l.notify(10,0,0,null);l.notify(0,0,0,new Iap2NotiMsg());android.os.Handler.flush();check(starts()==2,"empty start is not a running feed");end();
  // The phone asks after all: the feed started here is stopped first, the phone's own one is then like any other.
  begin(1);l.notify(0,0,0,new Iap2NotiMsg());android.os.Handler.flush();l.notify(10,0,0,mine);check(l.got.equals(Arrays.asList(10,11,10))&&l.last==mine,"never two feeds");
  l.notify(10,0,0,mine);check(l.got.equals(Arrays.asList(10,11,10,10)),"only the feed started here");l.notify(11,0,0,null);end();
  // The session ended, or another one began, before the check.
  begin(1);l.notify(0,0,0,new Iap2NotiMsg());end();android.os.Handler.flush();check(starts()==0&&logged("session-over"),"nothing after the session");
  begin(1);l.notify(0,0,0,new Iap2NotiMsg());Runnable old=android.os.Handler.pending.get(0);Listener first=l;end();begin(1);old.run();check(first.got.isEmpty()&&starts()==0,"a stale check cannot act on the next session");end();
  // Wired CarPlay: nothing hidden, nothing started.
  begin(0);l.notify(0,0,0,new Iap2NotiMsg());check(l.got.equals(Arrays.asList(0))&&android.os.Handler.pending.isEmpty(),"wired CarPlay untouched");end();
 }}'''

def adapter_stubs():
 stubs=dict(STUBS)
 module=ast.parse((ROOT/'tests/portable_projection_consent.py').read_text(encoding='utf-8'))
 consent=ast.literal_eval(next(n.value for n in module.body if isinstance(n,ast.Assign) and any(isinstance(t,ast.Name) and t.id=='FILES' for t in n.targets)))
 for name in ('android/app/Activity.java','android/app/AlertDialog.java','android/widget/Button.java'):
  stubs[name]=consent[name]
 stubs['com/daudio/app/dipo/telechips/CarPlayReturn.java']=(ROOT/'tools/v039-relay/dipo-stubs/com/daudio/app/dipo/telechips/CarPlayReturn.java').read_text()
 return stubs

def main():
 source=ROOT/'tools/portable/adapters/src/kr/gen5w/portable/ProjectionAdapters.java'
 assert source.exists(),'app-local structural adapter is missing'
 with tempfile.TemporaryDirectory(dir=ROOT/'tests') as temporary:
  tmp=Path(temporary);sources=[]
  for name,content in dict(adapter_stubs(),**{'AdapterTest.java':HARNESS,'GpmOnlyTest.java':GPM_HARNESS,'kr/gen5w/portable/LocationFeedTest.java':LOCATION_HARNESS}).items():
   path=tmp/name;path.parent.mkdir(parents=True,exist_ok=True);path.write_text(content);sources.append(path)
  sources+=list((ROOT/'tools/portable/adapters/src').rglob('*.java'))
  sources += [ROOT/'shared/src/kr/gen5w/diag/DebugTrace.java']
  sources += [ROOT/'tools/v039-relay/dipo-src/kr/gen5w/dipo/Iap2LaneTap.java',ROOT/'shared/src/kr/gen5w/net/ApPresence.java',ROOT/'tools/v039-relay/dipo-src/kr/gen5w/dipo/RelayBridge.java',ROOT/'tools/v039-relay/gpm-src/kr/gen5w/gpm/GpmUsbGuard.java']
  subprocess.run(['javac','--release','8','-Xlint:-options','-d',str(tmp/'classes'),*map(str,sources)],check=True)
  subprocess.run(['java','-cp',str(tmp/'classes'),'kr.gen5w.portable.LocationFeedTest'],check=True,timeout=30);print('PASS portable adapters location')
  for case in ['dipo','ambiguous','rollback','reconnect','navi','gpm']:
   if case=='gpm':
    (tmp/'classes/com/daudio').rename(tmp/'hidden-dipo');(tmp/'classes/com/tcc').rename(tmp/'hidden-tcc')
   subprocess.run(['java','-cp',str(tmp/'classes'),'GpmOnlyTest' if case=='gpm' else 'AdapterTest',case],check=True,timeout=30)
   print('PASS portable adapters',case)
if __name__=='__main__':main()
