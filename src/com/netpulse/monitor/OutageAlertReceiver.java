package com.netpulse.monitor;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Reliable non-exported receiver for the Outage Alert notification "Stop Alert" action
 * and swipe-dismiss deleteIntent. Works even when the app is backgrounded or the
 * foreground monitoring service is paused/stopped (unlike PendingIntent.getService on Android 12+).
 */
public final class OutageAlertReceiver extends BroadcastReceiver {
    public static final String ACTION_STOP_ALERT = "com.netpulse.monitor.ACTION_DISMISS_OUTAGE_ALERT";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (ACTION_STOP_ALERT.equals(intent.getAction())) {
            OutageAlertManager.stopAlertByUser(context.getApplicationContext());
        }
    }
}
