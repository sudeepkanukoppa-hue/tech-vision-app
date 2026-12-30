package com.sudeep.va;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;

final class LicenseManager {
    static final String CLOUDFLARE_WORKER_URL = "https://tech-vision-pro.sudeep-kanukoppa.workers.dev";
    static final String UPI_PAY_URI = "upi://pay?pa=7795805513@ybl&pn=Tech%20Vision&am=49&cu=INR&tn=Tech%20Vision%20Pro%20Subscription";
    static final String WHATSAPP_URL = "https://wa.me/917795805513";

    static final String PREF_LICENSE_ACTIVE = "license_active";
    static final String PREF_LICENSE_KEY = "license_key";
    static final String PREF_LICENSE_EXPIRY = "license_expiry";
    static final String PREF_LICENSE_STATUS = "license_status";
    static final String PREF_DEVICE_ID = "license_device_id";

    static final String MSG_INVALID_LICENSE_KN = "ದಯವಿಟ್ಟು ಮಾನ್ಯವಾದ ಲೈಸೆನ್ಸ್ ಕೀ ಎಂಟ್ರಿ ಮಾಡಿ";
    static final String MSG_INVALID_LICENSE_EN = "Please enter a valid license key";
    static final String MSG_NEED_GEMINI_KEY_KN = "ದಯವಿಟ್ಟು ಸೆಟ್ಟಿಂಗ್ಸ್‌ನಲ್ಲಿ ನಿಮ್ಮ Google Gemini API Key ಎಂಟ್ರಿ ಮಾಡಿ";
    static final String MSG_NEED_GEMINI_KEY_EN = "Please enter your Google Gemini API Key in Settings";
    static final String MSG_DEVICE_LOCKED_KN = "ಈ ಲೈಸೆನ್ಸ್ ಕೀ ಈಗಾಗಲೇ ಬೇರೆ ಫೋನ್‌ನಲ್ಲಿ ಆಕ್ಟಿವೇಟ್ ಆಗಿದೆ";
    static final String MSG_DEVICE_LOCKED_EN = "This license key is already activated on another phone";
    static final String MSG_PAUSED_KN = "ನಿಮ್ಮ ಸಬ್ಸ್ಕ್ರಿಪ್ಷನ್ ತಾತ್ಕಾಲಿಕವಾಗಿ ನಿಲ್ಲಿಸಲಾಗಿದೆ (Paused). ದಯವಿಟ್ಟು ಬೆಂಬಲವನ್ನು ಸಂಪರ್ಕಿಸಿ.";
    static final String MSG_PAUSED_EN = "Your subscription is temporarily paused. Please contact support.";
    static final String MSG_REVOKED_KN = "ನಿಮ್ಮ ಸಬ್ಸ್ಕ್ರಿಪ್ಷನ್ ನಿಲ್ಲಿಸಲಾಗಿದೆ / ರಿಫಂಡ್ ಪ್ರಕ್ರಿಯೆಯಲ್ಲಿದೆ";
    static final String MSG_REVOKED_EN = "Your subscription has been stopped / refund is in progress";

    static final String WHY_49_KN = "ಸಬ್ಸ್ಕ್ರಿಪ್ಷನ್ ಶುಲ್ಕ (₹49) ಯಾಕೆ? Tech Vision ಆ್ಯಪ್‌ನಲ್ಲಿರುವ Live AI Assistant, Walking Assistant, Live Documents Reader ಮತ್ತು Disability Job Search ಫೀಚರ್‌ಗಳು ಸುಧಾರಿತ Google Gemini AI ಮತ್ತು ಕ್ಲೌಡ್ ಸರ್ವರ್ (Cloudflare Worker / Firebase) ಮೂಲಕ ಕೆಲಸ ಮಾಡುತ್ತವೆ. ಈ AI API ಮತ್ತು ಸರ್ವರ್ ಸೇವೆಗಳಿಗೆ ನಮಗೆ ನಿರಂತರವಾಗಿ ಬಿಲ್ (ಖರ್ಚು) ಬರುತ್ತದೆ. ಇದು ವೈಯಕ್ತಿಕ ಲಾಭಕ್ಕಾಗಿ ಮಾತ್ರವಲ್ಲದೆ, ನಿಮಗೆ ಯಾವುದೇ ಜಾಹೀರಾತು (Ads) ಇಲ್ಲದೆ, ವೇಗವಾದ ಮತ್ತು ನಿರಂತರ ಸೇವೆ ನೀಡಲು, ಹಾಗೂ ಸರ್ವರ್ ಮತ್ತು AI ಬಿಲ್ ವೆಚ್ಚವನ್ನು ಸರಿದೂಗಿಸಲು ಮಾತ್ರ ಈ ಸಣ್ಣ ₹49 ಮಾಸಿಕ ಶುಲ್ಕವನ್ನು ವಿಧಿಸಲಾಗುತ್ತಿದೆ.";
    static final String WHY_49_EN = "Why ₹49/Month? Tech Vision's Live AI Assistant, Walking Assistant, Live Documents Reader, and Disability Job Search are powered by cloud AI and server infrastructure (Cloudflare Worker / Firebase) that carry ongoing billing costs. This small ₹49 monthly fee is solely to cover server and AI bills so we can keep the app completely Ad-Free, fast, and reliable — not merely for personal profit.";

    private LicenseManager() {}

    static boolean hasOwnApiKey(Context context) {
        if (!FlavorConfig.USE_PLAY_BYOK || context == null) return false;
        return context.getSharedPreferences("va", Context.MODE_PRIVATE)
                .getString("key", "").trim().length() > 0;
    }

    static boolean hasProAccess(Context context) {
        if (FlavorConfig.USE_PLAY_BYOK) {
            return hasOwnApiKey(context) || BillingHook.hasActivePlaySubscription(context);
        }
        return isActivatedLocally(context);
    }

    static boolean requireProAccess(Context context) {
        if (hasProAccess(context)) return true;
        if (FlavorConfig.USE_PLAY_BYOK) {
            String msg = Ui.t(context, MSG_NEED_GEMINI_KEY_EN, MSG_NEED_GEMINI_KEY_KN);
            try { Ui.toast(context, msg); } catch (Throwable ignored) { }
            try { Ui.speakAnnouncement(context, msg); } catch (Throwable ignored) { }
            Intent intent = new Intent(context, PlayByokActivity.class);
            if (!(context instanceof android.app.Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return false;
        }
        String msg = Ui.t(context, MSG_INVALID_LICENSE_EN, MSG_INVALID_LICENSE_KN);
        try { Ui.toast(context, msg); } catch (Throwable ignored) { }
        try { Ui.speakAnnouncement(context, msg); } catch (Throwable ignored) { }
        Intent intent = new Intent(context, ActivationActivity.class);
        if (!(context instanceof android.app.Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
        return false;
    }

    static void openAccessSettings(Context context) {
        if (FlavorConfig.IS_PLAY_STORE) {
            Intent i = new Intent(context, PlayByokActivity.class);
            if (!(context instanceof android.app.Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(i);
        } else {
            Intent i = new Intent(context, ActivationActivity.class);
            if (!(context instanceof android.app.Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(i);
        }
    }

    static String getDeviceId(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("va", Context.MODE_PRIVATE);
        String saved = prefs.getString(PREF_DEVICE_ID, "").trim();
        if (saved.length() > 0) return saved;

        String androidId = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID);
        if (androidId == null || androidId.trim().length() == 0
                || "9774d56d682e549c".equals(androidId.trim())
                || androidId.trim().matches("(?i)0+")) {
            androidId = "TV-" + UUID.randomUUID().toString();
        }
        prefs.edit().putString(PREF_DEVICE_ID, androidId).apply();
        return androidId;
    }

    static String getDeviceModel() {
        String m = (Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim())
                + " " + (Build.MODEL == null ? "" : Build.MODEL.trim());
        m = m.trim();
        return m.length() > 0 ? m : "Android Device";
    }

    static String nowIsoTimestamp() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
        return sdf.format(new Date());
    }

    static boolean isActivatedLocally(Context context) {
        if (FlavorConfig.USE_PLAY_BYOK) {
            return hasOwnApiKey(context) || BillingHook.hasActivePlaySubscription(context);
        }
        SharedPreferences prefs = context.getSharedPreferences("va", Context.MODE_PRIVATE);
        if (!prefs.getBoolean(PREF_LICENSE_ACTIVE, false)) return false;
        String status = prefs.getString(PREF_LICENSE_STATUS, "active");
        if (!"active".equalsIgnoreCase(status)) return false;

        String expiry = prefs.getString(PREF_LICENSE_EXPIRY, "");
        if (expiry.length() == 0) return false;
        return isValidExpiryDate(expiry);
    }

    static boolean isValidExpiryDate(String expiry) {
        if (expiry == null || expiry.length() == 0) return false;
        try {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            format.setLenient(false);
            Date date = format.parse(expiry);
            if (date == null) return false;
            Calendar calendar = Calendar.getInstance();
            calendar.setTime(date);
            calendar.set(Calendar.HOUR_OF_DAY, 23);
            calendar.set(Calendar.MINUTE, 59);
            calendar.set(Calendar.SECOND, 59);
            calendar.set(Calendar.MILLISECOND, 999);
            return System.currentTimeMillis() <= calendar.getTimeInMillis();
        } catch (ParseException e) {
            return false;
        }
    }

    static String mapServerError(Context ctx, String rawError, String statusValue) {
        if (FlavorConfig.USE_PLAY_BYOK) {
            return Ui.t(ctx, MSG_NEED_GEMINI_KEY_EN, MSG_NEED_GEMINI_KEY_KN);
        }
        String low = rawError == null ? "" : rawError.toLowerCase(Locale.US);
        String st = statusValue == null ? "" : statusValue.toLowerCase(Locale.US);
        if ("paused".equals(st) || low.contains("paused")) {
            return Ui.t(ctx, MSG_PAUSED_EN, MSG_PAUSED_KN);
        }
        if ("revoked".equals(st) || low.contains("revoked") || low.contains("refund")) {
            return Ui.t(ctx, MSG_REVOKED_EN, MSG_REVOKED_KN);
        }
        if (low.contains("another device") || low.contains("device_mismatch")
                || low.contains("already activated") || low.contains("device mismatch")) {
            return Ui.t(ctx, MSG_DEVICE_LOCKED_EN, MSG_DEVICE_LOCKED_KN);
        }
        return Ui.t(ctx, MSG_INVALID_LICENSE_EN, MSG_INVALID_LICENSE_KN);
    }

    static void saveActivation(Context context, String code, String expiry) {
        context.getSharedPreferences("va", Context.MODE_PRIVATE).edit()
                .putBoolean(PREF_LICENSE_ACTIVE, true)
                .putString(PREF_LICENSE_STATUS, "active")
                .putString(PREF_LICENSE_KEY, code)
                .putString(PREF_LICENSE_EXPIRY, expiry)
                .putString(PREF_DEVICE_ID, getDeviceId(context))
                .apply();
    }

    static void clearActivation(Context context, String status) {
        context.getSharedPreferences("va", Context.MODE_PRIVATE).edit()
                .putBoolean(PREF_LICENSE_ACTIVE, false)
                .putString(PREF_LICENSE_STATUS, status == null ? "revoked" : status)
                .apply();
    }
}
