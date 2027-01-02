package com.sudeep.va;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * Google Play Store In-App Update helper (Play flavor only).
 * Uses reflection so both Gradle (with playImplementation com.google.android.play:app-update:2.1.0)
 * and direct/build.sh builds compile cleanly with zero missing references.
 * Fails completely silently when offline, sideloaded, or Play Store is unavailable.
 */
final class PlayUpdateHelper {
    static final int REQ_PLAY_UPDATE = 9421;
    private static final int UPDATE_AVAILABLE = 2;
    private static final int DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS = 3;
    private static final int APP_UPDATE_TYPE_IMMEDIATE = 1;
    private static final long MIN_CHECK_INTERVAL_MS = 10L * 60L * 1000L;

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static long lastCheckMs = 0L;
    private static boolean fallbackShownThisSession = false;

    private PlayUpdateHelper() {}

    static void check(final Activity activity, final boolean force) {
        if (!FlavorConfig.IS_PLAY_STORE || activity == null) return;
        try {
            if (activity.isFinishing()) return;
            if (Build.VERSION.SDK_INT >= 17 && activity.isDestroyed()) return;
            long now = System.currentTimeMillis();
            if (!force && lastCheckMs > 0L && (now - lastCheckMs) < MIN_CHECK_INTERVAL_MS) {
                return;
            }
            lastCheckMs = now;

            final Class<?> factoryCls = Class.forName("com.google.android.play.core.appupdate.AppUpdateManagerFactory");
            final Object manager = factoryCls.getMethod("create", Context.class).invoke(null, activity);
            if (manager == null) return;

            final Object task = manager.getClass().getMethod("getAppUpdateInfo").invoke(manager);
            if (task == null) return;

            Class<?> successListenerCls = Class.forName("com.google.android.gms.tasks.OnSuccessListener");
            Object successProxy = Proxy.newProxyInstance(
                    successListenerCls.getClassLoader(),
                    new Class<?>[]{successListenerCls},
                    new InvocationHandler() {
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String mName = method.getName();
                            if ("equals".equals(mName)) return Boolean.valueOf(proxy == (args != null && args.length == 1 ? args[0] : null));
                            if ("hashCode".equals(mName)) return Integer.valueOf(System.identityHashCode(proxy));
                            if ("toString".equals(mName)) return "PlayUpdateSuccessListener";
                            if ("onSuccess".equals(mName) && args != null && args.length == 1 && args[0] != null) {
                                final Object info = args[0];
                                UI.post(new Runnable() {
                                    public void run() {
                                        handleUpdateInfo(activity, manager, info);
                                    }
                                });
                            }
                            return null;
                        }
                    });
            task.getClass().getMethod("addOnSuccessListener", successListenerCls).invoke(task, successProxy);

            // Fail completely silently when offline / sideloaded / Play services missing
            Class<?> failListenerCls = Class.forName("com.google.android.gms.tasks.OnFailureListener");
            Object failProxy = Proxy.newProxyInstance(
                    failListenerCls.getClassLoader(),
                    new Class<?>[]{failListenerCls},
                    new InvocationHandler() {
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String mName = method.getName();
                            if ("equals".equals(mName)) return Boolean.valueOf(proxy == (args != null && args.length == 1 ? args[0] : null));
                            if ("hashCode".equals(mName)) return Integer.valueOf(System.identityHashCode(proxy));
                            if ("toString".equals(mName)) return "PlayUpdateFailureListener";
                            return null;
                        }
                    });
            task.getClass().getMethod("addOnFailureListener", failListenerCls).invoke(task, failProxy);
        } catch (Throwable ignored) {
            // Fail silently
        }
    }

    private static void handleUpdateInfo(final Activity activity, final Object manager, final Object info) {
        try {
            if (activity.isFinishing()) return;
            if (Build.VERSION.SDK_INT >= 17 && activity.isDestroyed()) return;

            int availability = ((Integer) info.getClass().getMethod("updateAvailability").invoke(info)).intValue();
            boolean immediateAllowed = ((Boolean) info.getClass()
                    .getMethod("isUpdateTypeAllowed", int.class)
                    .invoke(info, Integer.valueOf(APP_UPDATE_TYPE_IMMEDIATE))).booleanValue();

            if (availability == DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS) {
                tryStartImmediate(activity, manager, info, false);
            } else if (availability == UPDATE_AVAILABLE) {
                boolean started = immediateAllowed && tryStartImmediate(activity, manager, info, true);
                if (!started && !fallbackShownThisSession) {
                    fallbackShownThisSession = true;
                    showFallbackDialog(activity);
                }
            }
        } catch (Throwable ignored) {
            // Fail silently
        }
    }

    private static boolean tryStartImmediate(Activity activity, Object manager, Object info, boolean allowFallback) {
        try {
            Class<?> infoCls = Class.forName("com.google.android.play.core.appupdate.AppUpdateInfo");
            Method startMethod = manager.getClass().getMethod(
                    "startUpdateFlowForResult", infoCls, int.class, Activity.class, int.class);
            Object result = startMethod.invoke(manager, info, Integer.valueOf(APP_UPDATE_TYPE_IMMEDIATE),
                    activity, Integer.valueOf(REQ_PLAY_UPDATE));
            return result instanceof Boolean && ((Boolean) result).booleanValue();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void showFallbackDialog(final Activity activity) {
        try {
            if (activity.isFinishing()) return;
            if (Build.VERSION.SDK_INT >= 17 && activity.isDestroyed()) return;
            String title = Ui.localizedString(activity, R.string.update_available_title, Ui.appLanguage(activity));
            String msg = Ui.localizedString(activity, R.string.update_available_message, Ui.appLanguage(activity));
            String now = Ui.localizedString(activity, R.string.update_now_btn, Ui.appLanguage(activity));
            String later = Ui.localizedString(activity, R.string.update_later_btn, Ui.appLanguage(activity));

            // Silent dialog (NO auto-TTS)
            new AlertDialog.Builder(activity)
                    .setTitle(title)
                    .setMessage(msg)
                    .setPositiveButton(now, new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            openPlayStore(activity);
                        }
                    })
                    .setNegativeButton(later, null)
                    .show();
        } catch (Throwable ignored) { }
    }

    static void openPlayStore(Context c) {
        String pkg = c.getPackageName();
        try {
            Intent m = new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + pkg));
            if (!(c instanceof Activity)) m.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(m);
        } catch (Throwable ignored) {
            try {
                Intent w = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/apps/details?id=" + pkg));
                if (!(c instanceof Activity)) w.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(w);
            } catch (Throwable ig2) { }
        }
    }
}
