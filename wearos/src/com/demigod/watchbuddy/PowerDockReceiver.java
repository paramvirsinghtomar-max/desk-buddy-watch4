package com.demigod.watchbuddy;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Dock-to-Wake Auto-Launcher for Samsung Galaxy Watch 4.
 * When placed on the magnetic desk charger (ACTION_POWER_CONNECTED),
 * launches Desk Buddy immediately with zero taps!
 */
public class PowerDockReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String act = intent.getAction();
        if (Intent.ACTION_POWER_CONNECTED.equals(act) || Intent.ACTION_BOOT_COMPLETED.equals(act)) {
            Intent launch = new Intent(context, MainActivity.class);
            launch.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            );
            try {
                context.startActivity(launch);
            } catch (Exception ignored) {}
        }
    }
}
