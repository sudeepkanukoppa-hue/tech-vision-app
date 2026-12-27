package com.sudeep.va;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;

/**
 * Keeps floating controls and Accessibility binding state alive seamlessly across
 * in-place app updates (MY_PACKAGE_REPLACED) and device restarts (BOOT_COMPLETED /
 * LOCKED_BOOT_COMPLETED) without forcing the user to re-enable permissions.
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
            SharedPreferences prefs = app.getSharedPreferences("va", Context.MODE_PRIVATE);
            // Warm up bundled offline OCR models after every update
            LocalTessOcr.ensureModelsAsync(app);
            // Keep Time Announcer alarm active across updates and restarts
            TimeAnnouncer.scheduleNext(app);

            // Restore floating left-edge overlay automatically if overlay permission is granted
            boolean overlayEnabled = prefs.getBoolean("quick_on", true);
            boolean canDraw = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(app);
            if (overlayEnabled && canDraw && !Quick.running) {
                Intent svc = new Intent(app, Quick.class);
                if (Build.VERSION.SDK_INT >= 26) {
                    app.startForegroundService(svc);
                } else {
                    app.startService(svc);
                }
            }
            // Refresh floating button states if AccessibilityService is already re-bound
            Quick.refreshAllStates();
        } catch (Throwable ignored) { }
    }
}
