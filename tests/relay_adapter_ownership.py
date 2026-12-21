"""Actual adapter/pipe ownership can be reclaimed after an SPP wait times out."""
import ast
from pathlib import Path
import subprocess
import tempfile

root=Path(__file__).resolve().parents[1]
tree=ast.parse((root/'tests/wireless_bridge_integration.py').read_text(encoding='utf-8'))
stubs=ast.literal_eval(next(n.value for n in tree.body if isinstance(n,ast.Assign) and any(isinstance(t,ast.Name) and t.id=='stubs' for t in n.targets)))
stubs.pop('kr/gen5w/wireless/V039RelayCoordinator.java')
stubs.update({
'android/content/Context.java': 'package android.content; public abstract class Context { public static final int BIND_AUTO_CREATE=1; public static final String USB_SERVICE="usb"; public abstract Object getSystemService(String s); public boolean bindService(Intent i,ServiceConnection s,int f){return true;} public void unbindService(ServiceConnection s){} public ComponentName startService(Intent i){return new ComponentName();} }',
'android/content/ComponentName.java':'package android.content; public class ComponentName {}',
'android/content/ServiceConnection.java':'package android.content; public interface ServiceConnection {void onServiceConnected(ComponentName n,android.os.IBinder b);void onServiceDisconnected(ComponentName n);}',
'android/content/Intent.java':'package android.content; public class Intent {public Intent(String s){} public Intent setPackage(String s){return this;} public Intent putExtra(String k,int v){return this;} public Intent putExtra(String k,String v){return this;}}',
'android/os/IBinder.java':'package android.os; public interface IBinder {}',
'android/os/RemoteException.java':'package android.os; public class RemoteException extends Exception {}',
'com/tcc/iap2/IIap2Listener.java':'package com.tcc.iap2; public interface IIap2Listener {public abstract class Stub implements IIap2Listener {public abstract void connected(int c,String s);public abstract void disconnected(int c);public abstract void notify(int w,int a,int b,Iap2NotiMsg m);}}',
'com/tcc/iap2/IIap2Service.java':'package com.tcc.iap2; public class IIap2Service {public static class Stub {public static IIap2Service asInterface(android.os.IBinder b){return new IIap2Service();}} public boolean Iap2SvcInit(IIap2Listener l,Iap2ListenerInfo i)throws android.os.RemoteException{return true;} public boolean Iap2SvcTransportReadDone(byte[] b,int n)throws android.os.RemoteException{return false;}}',
'com/tcc/iap2/Iap2ListenerInfo.java':'package com.tcc.iap2; public class Iap2ListenerInfo {public void onSetSupportType(int i){}public void onSetListenerName(String s){}}',
'com/tcc/iap2/Iap2NotiMsg.java':'package com.tcc.iap2; public class Iap2NotiMsg {public static final int OBJ_BLOB=1;public Iap2ObjGroup getItemGroup(){return null;}public static class Iap2ObjGroup {public int getItemCnt(){return 0;}public Iap2ObjItem getObjItem(int i){return null;}}public static class Iap2ObjItem{public int getItemParamType(){return 0;}public byte[] getItemByteArray(){return null;}}}',
})
harness='''package kr.gen5w.wireless;
public class RelayAdapterOwnershipTest {
 static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
 static void set(Object o,String n,Object v)throws Exception{java.lang.reflect.Field f=o.getClass().getDeclaredField(n);f.setAccessible(true);f.set(o,v);}
 static int connectedCallbacks,failedCallbacks;
 static long lastFailedGen,authenticatedOwner;
 static V039BtRelayAdapter.Failure lastFailure;
 static class Manager extends com.broadcom.bt.hfdevice.hfbtcm.HfDeviceBTCMManager {int connects,registers;boolean connected,up=true;Runnable onQuery;java.util.List<Object> list=new java.util.ArrayList<Object>();Object transmit,serverHas;public com.broadcom.bt.hfdevice.hfbtcm.IHfDeviceBTCMService getRemoteService(){return up?new com.broadcom.bt.hfdevice.hfbtcm.IHfDeviceBTCMService(){}:null;}public void registerHfDeviceStatusListener(com.broadcom.bt.hfdevice.hfbtcm.HfDeviceStatusListener l){registers++;if(transmit==null){transmit=new Object();if(up)serverHas=transmit;}if(!list.contains(l))list.add(l);}public void unregisterHfDeviceStatusListener(com.broadcom.bt.hfdevice.hfbtcm.HfDeviceStatusListener l){list.remove(l);if(list.isEmpty()&&transmit!=null){if(up&&serverHas==transmit)serverHas=null;transmit=null;}}boolean delivers(){return !list.isEmpty()&&transmit!=null&&serverHas==transmit;}public boolean IbtcmSppConnect(String a){connects++;return true;}public boolean IbtcmIsSppConnectedDevice(String a){if(onQuery!=null){Runnable r=onQuery;onQuery=null;r.run();}return connected;}}
 public static void main(String[]args)throws Exception{
 V039BtRelayAdapter a=new V039BtRelayAdapter(new android.content.Context(){public Object getSystemService(String n){return null;}},new V039BtRelayAdapter.Listener(){public void ready(){}public void sppConnected(long g){connectedCallbacks++;}public void iap2Connected(long g,int c){}public void authenticated(long g){authenticatedOwner=g;}public void disconnected(long g,int c){}public void failed(long g,V039BtRelayAdapter.Failure f){failedCallbacks++;lastFailedGen=g;lastFailure=f;}},new BtRelayPipe.Diagnostics(){public void event(BtRelayPipe.Event e,int c){}});
 Manager m=new Manager();set(a,"btcm",m);set(a,"iap2",new com.tcc.iap2.IIap2Service());
 // The car: registering before the service is bound leaves an unlinked transmit that no later register fixes.
 Manager bug=new Manager();bug.up=false;com.broadcom.bt.hfdevice.hfbtcm.HfDeviceStatusListener probe=new com.broadcom.bt.hfdevice.hfbtcm.HfDeviceStatusListener(){};
 bug.registerHfDeviceStatusListener(probe);bug.up=true;bug.registerHfDeviceStatusListener(probe);check(!bug.delivers(),"model reproduces the V039 library: early register never links");
 m.up=false;a.registerBtcm(false);check(m.registers==0&&!m.delivers(),"no registration while the service is unbound");
 check(android.util.Log.lines.contains("path=relay event=btcm result=waiting-service"),"waiting is logged");
 check(!a.connect(9,"phone")&&m.connects==0,"no SPP attempt without a linked listener");
 m.up=true;a.registerBtcm(true);check(m.delivers()&&m.list.size()==1,"service-connected links the listener once");
 check(android.util.Log.lines.contains("path=relay event=btcm result=listener-renewed"),"renewal is logged");
 a.registerBtcm(false);check(m.list.size()==1&&m.registers==1,"no duplicate registration");
 // Service restart: the server loses the link; our manager reference must survive and relink.
 java.lang.reflect.Field sf=a.getClass().getDeclaredField("btcmService");sf.setAccessible(true);
 com.broadcom.bt.hfdevice.hfbtcm.HfDeviceBTCMManager.BTCMServiceListener svc=(com.broadcom.bt.hfdevice.hfbtcm.HfDeviceBTCMManager.BTCMServiceListener)sf.get(a);
 m.up=false;m.serverHas=null;svc.onBTCMServiceDisconnected();check(!m.delivers(),"restart drops the link");
 m.up=true;svc.onBTCMServiceConnected();check(m.delivers()&&m.list.size()==1,"reconnected service is linked again");
 java.lang.reflect.Field lf=a.getClass().getDeclaredField("btcmListener");lf.setAccessible(true);
 com.broadcom.bt.hfdevice.hfbtcm.HfDeviceStatusListener spp=(com.broadcom.bt.hfdevice.hfbtcm.HfDeviceStatusListener)lf.get(a);
 // First attempt: wait briefly for stock BTCM SPP, then active requestSppConnect fallback runs inside attempt #1.
 check(a.connect(1,"phone"),"initial SPP wait");check(m.connects==0,"first attempt waits initially for the stock SPP link");
 check(android.util.Log.lines.contains("path=relay event=spp-connect result=waiting-stock-spp device=phone"),"wait is logged");
 check(!a.requestSppConnect(999L)&&m.connects==0,"stale generation cannot trigger active SPP fallback");
 check(a.requestSppConnect(1L)&&m.connects==1,"active fallback requests IbtcmSppConnect inside first attempt");
 check(android.util.Log.lines.contains("path=relay event=spp-connect result=fallback-requested device=phone"),"fallback request is logged");
 check(!a.requestSppConnect(1L)&&m.connects==1,"duplicate fallback in same generation is ignored");
 check(!a.connect(2,"other"),"single local owner before cleanup");
 spp.onBTCMSppStatusChanged(new android.bluetooth.BluetoothDevice(),1);check(connectedCallbacks==0&&m.connects==1,"a non-connected status before attach changes nothing");
 a.disconnect();check(a.connect(3,"phone"),"SPP timeout cleanup releases adapter owner for retry");
 check(m.connects==2,"retry after a wait that got nothing asks BTCM to connect");
 check(!a.requestSppConnect(3L)&&m.connects==2,"retry that already called IbtcmSppConnect does not call it again");
 check(android.util.Log.lines.contains("path=relay event=spp-connect result=requested device=phone"),"request is logged");
 check(android.util.Log.lines.contains("path=relay event=cleanup result=local-owner-released-oem-spp-retained"),"explicit physical SPP limitation diagnostic");
 a.disconnect();m.connected=true;check(a.connect(5,"phone"),"reviewed OEM query permits retained SPP reuse");check(m.connects==2&&connectedCallbacks==1,"retained link attaches fresh pipe without duplicate OEM connect");
 a.stop(4);a.disconnect();check(a.connect(6,"phone"),"reuse after component stop");check(connectedCallbacks==2,"component stop releases pipe before clearing adapter owner");
 a.stop(4);a.disconnect();m.connected=false;check(a.connect(7,"phone"),"fresh attempt after disconnect");m.connected=true;
 check(a.requestSppConnect(7L)&&m.connects==2&&connectedCallbacks==3,"fallback attaches if SPP already came up before active call");
 a.stop(4);a.disconnect();m.connected=false;check(a.connect(8,"phone"),"fresh attempt for concurrent SPP callback");
 m.onQuery=new Runnable(){public void run(){spp.onBTCMSppStatusChanged(new android.bluetooth.BluetoothDevice(){public String getAddress(){return "phone";}},2);}};
 check(a.requestSppConnect(8L)&&m.connects==2&&connectedCallbacks==4,"concurrent SPP callback during fallback query prevents duplicate IbtcmSppConnect");
 // Car 2026-11-12 09:15: phone data reached the adapter, the V039 server returned false (it always
 // does) and the relay tore the link down. The stub returns false like the real server.
 final int[] reads={0};final boolean[] lost={false};
 set(a,"iap2",new com.tcc.iap2.IIap2Service(){public boolean Iap2SvcTransportReadDone(byte[] b,int n){reads[0]++;return false;}});
 check(a.readDone(4,new byte[]{1},1)&&reads[0]==1,"false from the V039 server still counts as delivered");
 BtRelayPipe pipe=new BtRelayPipe(new BtRelayPipe.SppEndpoint(){public boolean write(byte[] p,int l){return true;}public void disconnect(){lost[0]=true;}},
   new BtRelayPipe.Iap2Endpoint(){public boolean readDone(int c,byte[] p,int l){return a.readDone(c,p,l);}public void stop(int c){lost[0]=true;}},
   new BtRelayPipe.Diagnostics(){public void event(BtRelayPipe.Event e,int c){}});
 check(pipe.attach(1)&&pipe.phoneToIap2(1,new byte[]{(byte)0xff,0x55,2,0,(byte)0xee,0x10},6)&&pipe.phoneToIap2(1,new byte[]{1},1),"phone data keeps flowing");
 check(pipe.isActive()&&!lost[0]&&reads[0]==3,"the link stays up");
 set(a,"iap2",new com.tcc.iap2.IIap2Service(){public boolean Iap2SvcTransportReadDone(byte[] b,int n)throws android.os.RemoteException{throw new android.os.RemoteException();}});
 java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();java.io.PrintStream original=System.err;
 boolean sent;try{System.setErr(new java.io.PrintStream(bytes));sent=a.readDone(4,new byte[]{1},1);}finally{System.setErr(original);}
 check(!sent&&bytes.toString("UTF-8").contains("bt.iap.read"),"iAP transport failure must retain false and diagnostic");
 // Car 2026-12-14 19:09:00: MFi auth timeout sends iAP2 NotiType=4 (sendInitFailed / ACTION_IAP2_CONNECTFAIL).
 // Adapter must fail fast instead of hanging 54s for activation_timeout; non-error notifies (0, 5) must not fail.
 java.lang.reflect.Field iapf=a.getClass().getDeclaredField("iap2Listener");iapf.setAccessible(true);
 com.tcc.iap2.IIap2Listener.Stub iapL=(com.tcc.iap2.IIap2Listener.Stub)iapf.get(a);
 a.stop(4);a.disconnect();m.connected=true;check(a.connect(9,"phone"),"attempt 9 for iAP2 init-fail test");
 int beforeFail=failedCallbacks;
 iapL.notify(0,0,0,null);iapL.notify(5,0,0,null);
 check(authenticatedOwner==0,"no Bluetooth link owner yet");
 iapL.connected(4,"other");iapL.notify(5,0,0,null);check(authenticatedOwner==0,"foreign device ignored");
 iapL.connected(4,"phone");iapL.notify(5,0,0,null);check(authenticatedOwner!=0,"owned Bluetooth authentication reported");
 authenticatedOwner=0;iapL.connected(5,"phone");iapL.notify(5,0,0,null);check(authenticatedOwner==0,"Wi-Fi channel auth not reused");
 check(failedCallbacks==beforeFail,"IdentificationAccepted(0) and AuthenticationSuccess(5) must not fail");
 iapL.notify(4,0,0,null);
 check(failedCallbacks==beforeFail+1&&lastFailedGen==9&&lastFailure==V039BtRelayAdapter.Failure.TRANSPORT,"iAP2 init failure type-4 must fail active attempt immediately");
 a.close();System.out.println("PASS production relay adapter ownership cleanup");
 }}'''
with tempfile.TemporaryDirectory(prefix='gen5w-adapter-owner-') as tmp:
    base=Path(tmp)
    for name,source in stubs.items():
        p=base/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(source,encoding='utf-8')
    (base/'kr/gen5w/wireless/RelayAdapterOwnershipTest.java').write_text(harness,encoding='utf-8')
    prod=root/'packages/wireless-bridge/src/kr/gen5w/wireless'
    oem=root/'packages/wireless-bridge/stubs/com/broadcom/bt/hfdevice/hfbtcm'
    subprocess.run(['javac','--release','8','-d',tmp,str(root/'shared/src/kr/gen5w/diag/SafeDiagnostic.java')]+[str(p) for p in base.rglob('*.java')]+[str(prod/n) for n in ['V039BtRelayAdapter.java','BtRelayPipe.java']]+[str(p) for p in oem.glob('*.java')],check=True)
    subprocess.run(['java','-cp',tmp,'kr.gen5w.wireless.RelayAdapterOwnershipTest'],check=True)
