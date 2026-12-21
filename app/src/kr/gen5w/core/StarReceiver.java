package kr.gen5w.core;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Stock ModeManagerService sends the Star key's custom action (persist.sys.key.custom) as an ordered
 * broadcast. This receiver is kept separate from StartReceiver because the portable build disables
 * StartReceiver; it never starts CoreService, it only opens the Gen5W KR screen.
 */
public final class StarReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (!StarKeyPolicy.ACTION.equals(action)) return;
        Intent launch = new Intent(context, kr.gen5w.ui.MainActivity.class);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            context.startActivity(launch);
            Log.i("Gen5wCore", "STAR_KEY: pressed -> open");
        } catch (RuntimeException e) {
            Log.w("Gen5wCore", "STAR_KEY: pressed -> open failed " + e);
        }
    }
}
