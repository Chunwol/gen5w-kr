package com.daudio.app.dipo.telechips;
public class CarPlayService extends android.app.Service {
    public android.os.IBinder onBind(android.content.Intent intent) { return null; }
    public CarPlayReturn iAPSendMessage(byte[] data, int length) { return null; }
    public void changeModeBorrowScreen(CarPlayTransferPriority priority, CarPlayConstraint unborrow, String borrowId) { }
    public void changeModeUnborrowScreen(String borrowId) { }
}
