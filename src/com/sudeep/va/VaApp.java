package com.sudeep.va;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;

/**
 * Lightweight Application subclass that catches any uncaught exception anywhere in the app
 * (Main, Quick, Assist, Upi, threads) and persists the exact stack trace so it can be
 * displayed and copied cleanly on the next launch instead of failing silently.
 */
public class VaApp extends Application {
    private static Context applicationContext;
    static Context context() { return applicationContext; }
    private static final String PREF = "va_diag";
    private static final String KEY_CRASH = "last_crash";

    @Override public void onCreate() {
        super.onCreate();
        applicationContext = getApplicationContext();
        LocalTessOcr.ensureModelsAsync(this);
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread t, Throwable e) {
                try {
                    saveCrash(VaApp.this, t != null ? t.getName() : "?", e);
                } catch (Throwable ignored) { }
                if (prev != null) prev.uncaughtException(t, e);
            }
        });
    }

    static void saveCrash(Context c, String where, Throwable e) {
        if (c == null || e == null) return;
        StringWriter sw = new StringWriter();
        sw.append("[").append(where).append("] Android ")
                .append(android.os.Build.VERSION.RELEASE)
                .append(" (API ").append(String.valueOf(android.os.Build.VERSION.SDK_INT))
                .append(") ").append(android.os.Build.MANUFACTURER)
                .append(" ").append(android.os.Build.MODEL).append("\n");
        e.printStackTrace(new PrintWriter(sw));
        String trace = sw.toString();
        if (trace.length() > 6000) trace = trace.substring(0, 6000);
        try {
            c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                    .edit().putString(KEY_CRASH, trace).commit();
        } catch (Throwable ignored) { }
        try {
            File dir = c.getExternalFilesDir(null);
            if (dir != null) {
                File f = new File(dir, "va_crash.txt");
                FileOutputStream fos = new FileOutputStream(f);
                fos.write(trace.getBytes("UTF-8"));
                fos.flush();
                fos.close();
            }
        } catch (Throwable ignored) { }
    }

    static String readCrash(Context c) {
        try {
            return c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_CRASH, "");
        } catch (Throwable e) {
            return "";
        }
    }

    static void clearCrash(Context c) {
        try {
            c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().remove(KEY_CRASH).commit();
        } catch (Throwable ignored) { }
    }
}
