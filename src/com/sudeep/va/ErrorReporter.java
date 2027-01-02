package com.sudeep.va;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Centralized error/crash formatter and accessible (NO auto-TTS) report dialog.
 * Automatically copies full diagnostic details to the clipboard and offers:
 *  - Copy Error
 *  - Send to Developer (via Android Email/Share intent)
 *  - Close
 */
final class ErrorReporter {
    private static final Handler UI = new Handler(Looper.getMainLooper());

    private ErrorReporter() {}

    static String formatError(Context c, String where, String message, Throwable e) {
        StringBuilder sb = new StringBuilder();
        try {
            SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US);
            sb.append("Tech Vision Error Report\n");
            sb.append("Date/Time: ").append(sdf.format(new Date())).append('\n');
            sb.append("App Version: ").append(getAppVersionLabel(c)).append('\n');
            sb.append("Android Version: ").append(Build.VERSION.RELEASE)
                    .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
            sb.append("Device Model: ").append(Build.MANUFACTURER == null ? "" : Build.MANUFACTURER)
                    .append(' ').append(Build.MODEL == null ? "" : Build.MODEL).append('\n');
            if (where != null && where.length() > 0) {
                sb.append("Source: ").append(where).append('\n');
            }
            if (message != null && message.trim().length() > 0) {
                sb.append("Error Message: ").append(message.trim()).append('\n');
            } else if (e != null && e.getMessage() != null) {
                sb.append("Error Message: ").append(e.getMessage()).append('\n');
            }
            if (e != null) {
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                sb.append("\nStack Trace:\n").append(sw.toString());
            }
        } catch (Throwable ignored) {
            if (message != null) sb.append(message);
        }
        String out = sb.toString();
        if (out.length() > 8000) out = out.substring(0, 8000) + "\n... [truncated]";
        return out;
    }

    private static String getAppVersionLabel(Context c) {
        if (c != null) {
            try {
                PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
                long code = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
                String name = pi.versionName == null ? String.valueOf(Tools.CURRENT_VERSION) : pi.versionName;
                return name + " (code " + code + ", " + FlavorConfig.FLAVOR + ")";
            } catch (Throwable ignored) { }
        }
        return Tools.CURRENT_VERSION + ".0 (" + FlavorConfig.FLAVOR + ")";
    }

    private static String str(Context c, int resId, String fallback) {
        if (c == null) return fallback;
        try {
            return Ui.localizedString(c, resId, Ui.appLanguage(c));
        } catch (Throwable ignored) {
            try { return c.getString(resId); } catch (Throwable ig2) { return fallback; }
        }
    }

    static void copyToClipboard(Context c, String text) {
        if (c == null || text == null) return;
        try {
            ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("va_err", text));
            }
        } catch (Throwable ignored) { }
    }

    static void sendToDeveloper(Context c, String report) {
        if (c == null || report == null) return;
        copyToClipboard(c, report);
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_EMAIL, new String[]{Main.DEV_EMAIL});
            send.putExtra(Intent.EXTRA_SUBJECT, "Tech Vision Error Report (" + getAppVersionLabel(c) + ")");
            send.putExtra(Intent.EXTRA_TEXT, report);
            Intent chooser = Intent.createChooser(send, str(c, R.string.error_send_chooser, "Send error report"));
            if (!(c instanceof Activity)) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(chooser);
        } catch (Throwable ignored) {
            Toast.makeText(c, str(c, R.string.error_copied_toast, "Error details copied to clipboard"), Toast.LENGTH_LONG).show();
        }
    }

    static void showErrorDialog(final Context c, final String where, final String message, final Throwable e) {
        final String report = formatError(c, where, message, e);
        showFormattedDialog(c, report, false);
    }

    /**
     * Shows the error dialog silently (NO auto-TTS!) and immediately copies the report to clipboard.
     */
    static void showFormattedDialog(final Context c, final String rawReport, final boolean clearCrashOnClose) {
        if (c == null || rawReport == null || rawReport.trim().length() == 0) return;
        final String report = rawReport.trim();
        // Copy immediately to clipboard on any thread-safe UI dispatch
        UI.post(new Runnable() {
            public void run() {
                copyToClipboard(c, report);
                try {
                    if (c instanceof Activity) {
                        Activity act = (Activity) c;
                        if (act.isFinishing()) return;
                        if (Build.VERSION.SDK_INT >= 17 && act.isDestroyed()) return;
                    }
                    ScrollView sv = new ScrollView(c);
                    TextView tv = new TextView(c);
                    tv.setText(report);
                    tv.setTextSize(13);
                    tv.setTextColor(Color.WHITE);
                    tv.setBackgroundColor(0xFF0E1726);
                    tv.setTextIsSelectable(true);
                    tv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                    int pad = Ui.dp(c, 14);
                    tv.setPadding(pad, pad, pad, pad);
                    sv.addView(tv);

                    AlertDialog dlg = new AlertDialog.Builder(c)
                            .setTitle(str(c, R.string.error_dialog_title, "Error Details"))
                            .setView(sv)
                            .setPositiveButton(str(c, R.string.error_copy_btn, "Copy Error"),
                                    new DialogInterface.OnClickListener() {
                                        public void onClick(DialogInterface d, int w) {
                                            copyToClipboard(c, report);
                                            Toast.makeText(c,
                                                    str(c, R.string.error_copied_toast, "Error details copied to clipboard"),
                                                    Toast.LENGTH_LONG).show();
                                            if (clearCrashOnClose) VaApp.clearCrash(c);
                                        }
                                    })
                            .setNeutralButton(str(c, R.string.error_send_dev_btn, "Send to Developer"),
                                    new DialogInterface.OnClickListener() {
                                        public void onClick(DialogInterface d, int w) {
                                            sendToDeveloper(c, report);
                                            if (clearCrashOnClose) VaApp.clearCrash(c);
                                        }
                                    })
                            .setNegativeButton(str(c, R.string.error_close_btn, "Close"),
                                    new DialogInterface.OnClickListener() {
                                        public void onClick(DialogInterface d, int w) {
                                            if (clearCrashOnClose) VaApp.clearCrash(c);
                                        }
                                    })
                            .create();
                    dlg.show();
                } catch (Throwable ignored) { }
            }
        });
    }
}
