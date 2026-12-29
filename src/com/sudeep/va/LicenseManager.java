package com.sudeep.va;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.provider.Settings;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

final class LicenseManager {
    static final String CLOUDFLARE_WORKER_URL = "https://tech-vision-pro.sudeep-kanukoppa.workers.dev";

    static final String PREF_LICENSE_ACTIVE = "license_active";
    static final String PREF_LICENSE_KEY = "license_key";
    static final String PREF_LICENSE_EXPIRY = "license_expiry";
    static final String PREF_DEVICE_ID = "license_device_id";

    static final String MSG_INVALID_LICENSE_KN = "ದಯವಿಟ್ಟು ಮಾನ್ಯವಾದ ಲೈಸೆನ್ಸ್ ಕೀ ಎಂಟ್ರಿ ಮಾಡಿ";
    static final String MSG_INVALID_LICENSE_EN = "Please enter a valid license key";

    private LicenseManager() {}

    static boolean hasOwnApiKey(Context context) {
        return false; // BYOK removed — all AI requests route strictly via Cloudflare Worker license proxy
    }

    static boolean hasProAccess(Context context) {
        return isActivatedLocally(context);
    }

    static boolean requireProAccess(Context context) {
        if (hasProAccess(context)) return true;
        String msg = Ui.t(context, MSG_INVALID_LICENSE_EN, MSG_INVALID_LICENSE_KN);
        try { Ui.toast(context, msg); } catch (Throwable ignored) { }
        try { Ui.speakAnnouncement(context, msg); } catch (Throwable ignored) { }
        Intent intent = new Intent(context, ActivationActivity.class);
        if (!(context instanceof android.app.Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
        return false;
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

    static boolean isActivatedLocally(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("va", Context.MODE_PRIVATE);
        if (!prefs.getBoolean(PREF_LICENSE_ACTIVE, false)) return false;

        String expiry = prefs.getString(PREF_LICENSE_EXPIRY, "");
        if (expiry.length() == 0) return false;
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

    static void saveActivation(Context context, String code, String expiry) {
        context.getSharedPreferences("va", Context.MODE_PRIVATE).edit()
                .putBoolean(PREF_LICENSE_ACTIVE, true)
                .putString(PREF_LICENSE_KEY, code)
                .putString(PREF_LICENSE_EXPIRY, expiry)
                .putString(PREF_DEVICE_ID, getDeviceId(context))
                .apply();
    }
}
