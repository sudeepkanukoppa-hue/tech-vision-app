package com.sudeep.va;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Safely keeps offline OCR models warm and Time Announcer scheduled across updates
 * and restarts WITHOUT starting foreground overlay services during MY_PACKAGE_REPLACED
 * (which can destabilize TalkBack / Jieshuo binding on Android 12-16 OEM ROMs).
 */
public class PackageReplacedReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                && !Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !"android.intent.action.LOCKED_BOOT_COMPLETED".equals(action)) {
            return;
        }
        try {
            Context app = context.getApplicationContext();
            LocalTessOcr.ensureModelsAsync(app);
            TimeAnnouncer.scheduleNext(app);
        } catch (Throwable ignored) { }
    }
}
