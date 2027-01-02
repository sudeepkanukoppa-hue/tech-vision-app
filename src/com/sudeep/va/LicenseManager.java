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
    static final String PREF_PLAY_TRIAL_EXHAUSTED = "play_trial_exhausted";
    static final String PREF_PLAY_TRIAL_REASON = "play_trial_reason";
    static final String PREF_PLAY_TRIAL_REMAINING_SEC = "play_trial_remaining_sec";
    static final String PREF_PLAY_TRIAL_MARKED_DAY = "play_trial_marked_day";
    static final long PLAY_TRIAL_WS_SESSION_MS = 60_000L;

    private static volatile long lastTrialPromptMs = 0L;

    static final String MSG_INVALID_LICENSE_KN = "ದಯವಿಟ್ಟು ಮಾನ್ಯವಾದ ಲೈಸೆನ್ಸ್ ಕೀ ಎಂಟ್ರಿ ಮಾಡಿ";
    static final String MSG_INVALID_LICENSE_EN = "Please enter a valid license key";
    static final String MSG_NEED_GEMINI_KEY_KN = "ದಯವಿಟ್ಟು ಸೆಟ್ಟಿಂಗ್ಸ್‌ನಲ್ಲಿ ನಿಮ್ಮ Google Gemini API Key ಎಂಟ್ರಿ ಮಾಡಿ";
    static final String MSG_NEED_GEMINI_KEY_EN = "Please enter your Google Gemini API Key in Settings";
    static final String MSG_TRIAL_EXPIRED_KN = "ನಿಮ್ಮ 5 ನಿಮಿಷಗಳ ಉಚಿತ ಟ್ರಯಲ್ ಮುಗಿದಿದೆ. ಮುಂದುವರಿಸಲು ದಯವಿಟ್ಟು ನಿಮ್ಮದೇ Google Gemini API Key ಎಂಟ್ರಿ ಮಾಡಿ.";
    static final String MSG_TRIAL_EXPIRED_EN = "Your 5-minute free trial has ended. Please enter your own Google Gemini API Key to continue free unlimited use.";
    static final String MSG_DAILY_LIMIT_KN = "ಇಂದಿನ ಉಚಿತ ಟ್ರಯಲ್ ಮಿತಿ ಮುಗಿದಿದೆ. ದಯವಿಟ್ಟು ನಿಮ್ಮದೇ Google Gemini API Key ಎಂಟ್ರಿ ಮಾಡಿ ಅಥವಾ ನಾಳೆ ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಿ.";
    static final String MSG_DAILY_LIMIT_EN = "Today's free trial limit is reached. Please enter your own Google Gemini API Key or try again tomorrow.";
    static final String MSG_TRIAL_SESSION_PAUSED_KN = "ನಿಮ್ಮ ಉಚಿತ ಟ್ರಯಲ್ Live ಸೆಷನ್ ಸಮಯ ಮುಗಿದಿದೆ. ಮಿತಿಯಿಲ್ಲದೆ ಮುಂದುವರಿಸಲು ಸೆಟ್ಟಿಂಗ್ಸ್‌ನಲ್ಲಿ ನಿಮ್ಮದೇ Google Gemini API Key ಎಂಟ್ರಿ ಮಾಡಿ, ಅಥವಾ ಉಳಿದ ಟ್ರಯಲ್ ಸಮಯಕ್ಕೆ ಮತ್ತೆ ಪ್ರಾರಂಭಿಸಿ.";
    static final String MSG_TRIAL_SESSION_PAUSED_EN = "Your free trial Live session has ended. Enter your own Google Gemini API Key in Settings to continue without a session limit, or start another session with your remaining trial time.";
    static final String MSG_DEVICE_LOCKED_KN = "ಈ ಲೈಸೆನ್ಸ್ ಕೀ ಈಗಾಗಲೇ ಬೇರೆ ಫೋನ್‌ನಲ್ಲಿ ಆಕ್ಟಿವೇಟ್ ಆಗಿದೆ";
    static final String MSG_DEVICE_LOCKED_EN = "This license key is already activated on another phone";
    static final String MSG_PAUSED_KN = "ನಿಮ್ಮ ಸಬ್ಸ್ಕ್ರಿಪ್ಷನ್ ತಾತ್ಕಾಲಿಕವಾಗಿ ನಿಲ್ಲಿಸಲಾಗಿದೆ (Paused). ದಯವಿಟ್ಟು ಬೆಂಬಲವನ್ನು ಸಂಪರ್ಕಿಸಿ.";
    static final String MSG_PAUSED_EN = "Your subscription is temporarily paused. Please contact support.";
    static final String MSG_REVOKED_KN = "ನಿಮ್ಮ ಸಬ್ಸ್ಕ್ರಿಪ್ಷನ್ ನಿಲ್ಲಿಸಲಾಗಿದೆ / ರಿಫಂಡ್ ಪ್ರಕ್ರಿಯೆಯಲ್ಲಿದೆ";
    static final String MSG_REVOKED_EN = "Your subscription has been stopped / refund is in progress";

    static final String WHY_49_KN = "ಸಬ್ಸ್ಕ್ರಿಪ್ಷನ್ ಶುಲ್ಕ (₹49) ಯಾಕೆ? Tech Vision ಆ್ಯಪ್‌ನಲ್ಲಿರುವ Live AI Assistant, Walking Assistant ಮತ್ತು Live Documents Reader ಫೀಚರ್‌ಗಳು ಸುಧಾರಿತ Google Gemini AI ಮತ್ತು ಕ್ಲೌಡ್ ಸರ್ವರ್ (Cloudflare Worker / Firebase) ಮೂಲಕ ಕೆಲಸ ಮಾಡುತ್ತವೆ. ಈ AI API ಮತ್ತು ಸರ್ವರ್ ಸೇವೆಗಳಿಗೆ ನಮಗೆ ನಿರಂತರವಾಗಿ ಬಿಲ್ (ಖರ್ಚು) ಬರುತ್ತದೆ. ಇದು ವೈಯಕ್ತಿಕ ಲಾಭಕ್ಕಾಗಿ ಮಾತ್ರವಲ್ಲದೆ, ನಿಮಗೆ ಯಾವುದೇ ಜಾಹೀರಾತು (Ads) ಇಲ್ಲದೆ, ವೇಗವಾದ ಮತ್ತು ನಿರಂತರ ಸೇವೆ ನೀಡಲು, ಹಾಗೂ ಸರ್ವರ್ ಮತ್ತು AI ಬಿಲ್ ವೆಚ್ಚವನ್ನು ಸರಿದೂಗಿಸಲು ಮಾತ್ರ ಈ ಸಣ್ಣ ₹49 ಮಾಸಿಕ ಶುಲ್ಕವನ್ನು ವಿಧಿಸಲಾಗುತ್ತಿದೆ.";
    static final String WHY_49_EN = "Why ₹49/Month? Tech Vision's Live AI Assistant, Walking Assistant, and Live Documents Reader are powered by cloud AI and server infrastructure (Cloudflare Worker / Firebase) that carry ongoing billing costs. This small ₹49 monthly fee is solely to cover server and AI bills so we can keep the app completely Ad-Free, fast, and reliable — not merely for personal profit.";

    private LicenseManager() {}

    static String todayUtcDate() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
        return sdf.format(new Date());
    }

    static String needGeminiKeyMsg(Context context) {
        if (context == null) return MSG_NEED_GEMINI_KEY_EN;
        return Ui.t(context, MSG_NEED_GEMINI_KEY_EN, MSG_NEED_GEMINI_KEY_KN);
    }

    static String trialLimitMsg(Context context, String reason) {
        if ("daily_limit_reached".equals(reason)) {
            return context == null ? MSG_DAILY_LIMIT_EN : Ui.t(context, MSG_DAILY_LIMIT_EN, MSG_DAILY_LIMIT_KN);
        }
        return context == null ? MSG_TRIAL_EXPIRED_EN : Ui.t(context, MSG_TRIAL_EXPIRED_EN, MSG_TRIAL_EXPIRED_KN);
    }

    static boolean hasOwnApiKey(Context context) {
        if (!FlavorConfig.USE_PLAY_BYOK || context == null) return false;
        return context.getSharedPreferences("va", Context.MODE_PRIVATE)
                .getString("key", "").trim().length() > 0;
    }

    static boolean isPlayTrialAvailableLocally(Context context) {
        if (!FlavorConfig.USE_PLAY_BYOK || context == null) return false;
        SharedPreferences prefs = context.getSharedPreferences("va", Context.MODE_PRIVATE);
        if (!prefs.getBoolean(PREF_PLAY_TRIAL_EXHAUSTED, false)) return true;
        String reason = prefs.getString(PREF_PLAY_TRIAL_REASON, "trial_expired");
        if ("daily_limit_reached".equals(reason)) {
            String markedDay = prefs.getString(PREF_PLAY_TRIAL_MARKED_DAY, "");
            if (!todayUtcDate().equals(markedDay)) {
                prefs.edit()
                        .putBoolean(PREF_PLAY_TRIAL_EXHAUSTED, false)
                        .remove(PREF_PLAY_TRIAL_REASON)
                        .remove(PREF_PLAY_TRIAL_MARKED_DAY)
                        .apply();
                return true;
            }
        }
        return false;
    }

    static boolean shouldUsePlayTrialProxy(Context context) {
        return FlavorConfig.USE_PLAY_BYOK
                && context != null
                && !hasOwnApiKey(context)
                && !BillingHook.hasActivePlaySubscription(context)
                && isPlayTrialAvailableLocally(context);
    }

    static void recordPlayTrialHeaders(Context context, java.net.HttpURLConnection conn) {
        if (!FlavorConfig.USE_PLAY_BYOK || context == null || conn == null || hasOwnApiKey(context)) return;
        try {
            String rem = conn.getHeaderField("X-Trial-Remaining-Seconds");
            if (rem != null && rem.trim().length() > 0) {
                int sec = Math.max(0, Integer.parseInt(rem.trim()));
                context.getSharedPreferences("va", Context.MODE_PRIVATE).edit()
                        .putInt(PREF_PLAY_TRIAL_REMAINING_SEC, sec)
                        .apply();
            }
        } catch (Throwable ignored) { }
    }

    static void clearPlayTrialFlag(Context context) {
        if (context == null) return;
        context.getSharedPreferences("va", Context.MODE_PRIVATE).edit()
                .putBoolean(PREF_PLAY_TRIAL_EXHAUSTED, false)
                .remove(PREF_PLAY_TRIAL_REASON)
                .remove(PREF_PLAY_TRIAL_MARKED_DAY)
                .apply();
    }

    static boolean checkAndHandleTrialHttpConnectionError(Context context, java.net.HttpURLConnection conn) {
        if (!FlavorConfig.USE_PLAY_BYOK || context == null || conn == null || hasOwnApiKey(context)) return false;
        try {
            int code = conn.getResponseCode();
            if (code != 429 && code != 402) return false;
            String errBody = "";
            java.io.InputStream es = conn.getErrorStream();
            if (es != null) {
                java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(es, "UTF-8"));
                StringBuilder sb = new StringBuilder();
                char[] buf = new char[512];
                int n;
                while ((n = br.read(buf)) > 0 && sb.length() < 4096) sb.append(buf, 0, n);
                br.close();
                errBody = sb.toString();
            }
            return checkAndHandleTrialError(context, code, errBody);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean checkAndHandleTrialError(final Context context, int httpCode, String errorBody) {
        if (!FlavorConfig.USE_PLAY_BYOK || context == null || hasOwnApiKey(context)) return false;
        String status = "";
        String error = "";
        try {
            org.json.JSONObject body = new org.json.JSONObject(errorBody == null ? "" : errorBody);
            status = body.optString("status", "").toLowerCase(Locale.US);
            error = body.optString("error", "").toLowerCase(Locale.US);
        } catch (org.json.JSONException ignored) { }
        boolean isDaily = "daily_limit_reached".equals(status) || "daily_limit_reached".equals(error);
        boolean isExpired = "trial_expired".equals(status) || "trial_expired".equals(error);
        if (!isDaily && !isExpired) return false;

        final String reason = isDaily ? "daily_limit_reached" : "trial_expired";
        final Context appCtx = context.getApplicationContext();
        appCtx.getSharedPreferences("va", Context.MODE_PRIVATE).edit()
                .putBoolean(PREF_PLAY_TRIAL_EXHAUSTED, true)
                .putString(PREF_PLAY_TRIAL_REASON, reason)
                .putString(PREF_PLAY_TRIAL_MARKED_DAY, todayUtcDate())
                .putInt(PREF_PLAY_TRIAL_REMAINING_SEC, isDaily
                        ? appCtx.getSharedPreferences("va", Context.MODE_PRIVATE).getInt(PREF_PLAY_TRIAL_REMAINING_SEC, 300)
                        : 0)
                .apply();

        long now = System.currentTimeMillis();
        if (now - lastTrialPromptMs >= 3000L) {
            lastTrialPromptMs = now;
            final String msg = trialLimitMsg(appCtx, reason);
            new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                public void run() {
                    try { Ui.toast(appCtx, msg); } catch (Throwable ignored) { }
                    try { Ui.speakAnnouncement(appCtx, msg); } catch (Throwable ignored) { }
                    try {
                        Intent intent = new Intent(appCtx, PlayByokActivity.class);
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                        intent.putExtra("trial_reason", reason);
                        appCtx.startActivity(intent);
                    } catch (Throwable ignored) { }
                }
            });
        }
        return true;
    }

    static boolean hasProAccess(Context context) {
        if (FlavorConfig.USE_PLAY_BYOK) {
            return hasOwnApiKey(context)
                    || BillingHook.hasActivePlaySubscription(context)
                    || isPlayTrialAvailableLocally(context);
        }
        return isActivatedLocally(context);
    }

    static boolean requireProAccess(Context context) {
        if (hasProAccess(context)) return true;
        if (FlavorConfig.USE_PLAY_BYOK) {
            SharedPreferences prefs = context.getSharedPreferences("va", Context.MODE_PRIVATE);
            String reason = prefs.getBoolean(PREF_PLAY_TRIAL_EXHAUSTED, false)
                    ? prefs.getString(PREF_PLAY_TRIAL_REASON, "trial_expired") : "";
            String msg = reason.length() > 0 ? trialLimitMsg(context, reason) : needGeminiKeyMsg(context);
            try { Ui.toast(context, msg); } catch (Throwable ignored) { }
            try { Ui.speakAnnouncement(context, msg); } catch (Throwable ignored) { }
            Intent intent = new Intent(context, PlayByokActivity.class);
            if (!(context instanceof android.app.Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (reason.length() > 0) intent.putExtra("trial_reason", reason);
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

    static void promptForGeminiApiKey(Context context) {
        if (hasOwnApiKey(context)) return;
        String msg = Ui.t(context, MSG_TRIAL_SESSION_PAUSED_EN, MSG_TRIAL_SESSION_PAUSED_KN);
        Ui.toast(context, msg);
        Ui.speakAnnouncement(context, msg);
        openAccessSettings(context);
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
            String low = rawError == null ? "" : rawError.toLowerCase(Locale.US);
            String st = statusValue == null ? "" : statusValue.toLowerCase(Locale.US);
            if ("daily_limit_reached".equals(st) || low.contains("daily_limit_reached")) {
                return trialLimitMsg(ctx, "daily_limit_reached");
            }
            if ("trial_expired".equals(st) || low.contains("trial_expired") || low.contains("429")) {
                return trialLimitMsg(ctx, "trial_expired");
            }
            return needGeminiKeyMsg(ctx);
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

    static final String PREF_LAST_SYNC_MS = "license_last_sync_ms";
    private static volatile boolean syncInFlight = false;

    /**
     * Direct-flavor only: silently checks Cloudflare Worker for Device ID activation or block.
     * Lets users auto-unlock as soon as the admin submits their Device ID on /admin,
     * with ZERO License Key pasting required. Never affects the Play Store flavor.
     */
    static void syncDeviceActivationAsync(final Context context, final boolean force, final Runnable onStateChanged) {
        if (context == null || FlavorConfig.IS_PLAY_STORE || FlavorConfig.USE_PLAY_BYOK) return;
        final Context appCtx = context.getApplicationContext();
        final SharedPreferences prefs = appCtx.getSharedPreferences("va", Context.MODE_PRIVATE);
        final boolean wasActive = isActivatedLocally(appCtx);
        long now = System.currentTimeMillis();
        long lastSync = prefs.getLong(PREF_LAST_SYNC_MS, 0L);
        long minInterval = wasActive ? (30L * 60L * 1000L) : 15000L;
        if (!force && (now - lastSync) < minInterval) return;
        if (syncInFlight) return;

        syncInFlight = true;
        prefs.edit().putLong(PREF_LAST_SYNC_MS, now).apply();
        new Thread("TV_DeviceAutoSync") {
            public void run() {
                try {
                    String deviceId = getDeviceId(appCtx);
                    String savedKey = prefs.getString(PREF_LICENSE_KEY, "").trim();
                    org.json.JSONObject body = new org.json.JSONObject()
                            .put("device_id", deviceId)
                            .put("device_model", getDeviceModel())
                            .put("activated_at", nowIsoTimestamp());
                    if (savedKey.length() > 0 && !savedKey.startsWith("DEVICE-")) {
                        body.put("license_key", savedKey);
                    }
                    java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                            new java.net.URL(CLOUDFLARE_WORKER_URL + "/activate").openConnection();
                    conn.setRequestMethod("POST");
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(8000);
                    conn.setDoOutput(true);
                    conn.setRequestProperty("Content-Type", "application/json");
                    java.io.OutputStream os = conn.getOutputStream();
                    os.write(body.toString().getBytes("UTF-8"));
                    os.close();

                    int code = conn.getResponseCode();
                    java.io.InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
                    if (is == null) return;
                    java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(is, "UTF-8"));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    br.close();
                    org.json.JSONObject resp = new org.json.JSONObject(sb.toString());
                    String status = resp.optString("status", "").toLowerCase(Locale.US);
                    String expiry = resp.optString("expiry_date", "");

                    boolean changed = false;
                    if (code >= 200 && code < 300 && resp.optBoolean("active", false) && isValidExpiryDate(expiry)) {
                        String keyToSave = (savedKey.length() > 0 && !savedKey.startsWith("DEVICE-"))
                                ? savedKey : ("DEVICE-" + deviceId);
                        String oldExp = prefs.getString(PREF_LICENSE_EXPIRY, "");
                        saveActivation(appCtx, keyToSave, expiry);
                        changed = !wasActive || !expiry.equals(oldExp);
                    } else if ("blocked".equals(status) || "paused".equals(status) || "revoked".equals(status)) {
                        clearActivation(appCtx, status);
                        changed = wasActive;
                    }

                    if (changed) {
                        final boolean nowActive = isActivatedLocally(appCtx);
                        new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                            public void run() {
                                if (!wasActive && nowActive) {
                                    String okMsg = Ui.t(appCtx,
                                            "Tech Vision Pro is now active!",
                                            "ನಿಮ್ಮ Tech Vision Pro ಆಟೋಮ್ಯಾಟಿಕ್ ಆಗಿ ಆಕ್ಟಿವೇಟ್ ಆಗಿದೆ!");
                                    try { Ui.toast(appCtx, okMsg); } catch (Throwable ignored) { }
                                    try { Ui.speakAnnouncement(appCtx, okMsg); } catch (Throwable ignored) { }
                                }
                                if (onStateChanged != null) onStateChanged.run();
                            }
                        });
                    }
                } catch (Throwable ignored) {
                    // Network error — keep existing local activation state untouched
                } finally {
                    syncInFlight = false;
                }
            }
        }.start();
    }

    static void clearActivation(Context context, String status) {
        context.getSharedPreferences("va", Context.MODE_PRIVATE).edit()
                .putBoolean(PREF_LICENSE_ACTIVE, false)
                .putString(PREF_LICENSE_STATUS, status == null ? "revoked" : status)
                .apply();
    }
}
