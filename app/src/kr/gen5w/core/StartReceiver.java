package kr.gen5w.core;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class StartReceiver extends BroadcastReceiver {
    public static final String ACTION_STAR_SHORTCUT = "kr.gen5w.action.STAR_SHORTCUT";

    @Override public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STAR_SHORTCUT.equals(action)) {
            Intent launch = new Intent(context, kr.gen5w.ui.MainActivity.class);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            context.startActivity(launch);
            return;
        }
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || "com.hkmc.intent.action.SYSTEM_POWERON".equals(action)) {
            context.startService(new Intent(context, CoreService.class).setAction(action));
        }
    }
}
