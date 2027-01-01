package com.sudeep.va;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Base64;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.*;
import org.json.*;

/**
 * Shared UI, localization, Android 12-17+ compat helpers, synthesized WhatsApp-style audio chimes,
 * voice selection, universal Save to TXT & Save to Audio (selected Gemini voice + TTS fallback),
 * and dual-column Vision prompt helpers.
 */
class Ui {
    static final int REQ_SAVE_TXT = 8;
    static final String[] ALL_VOICES = {"Aoede", "Kore", "Puck", "Charon", "Fenrir", "Leda", "Orus", "Zephyr", "Device TTS"};
    private static String pendingSaveText;
    private static String pendingSaveName;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static boolean isKn(Context c) {
        return "Kannada".equalsIgnoreCase(appLanguage(c));
    }

    static String appLanguage(Context c) {
        SharedPreferences p = c.getSharedPreferences("va", Context.MODE_PRIVATE);
        return p.getString("app_lang", p.getString("lang", "English"));
    }

    static String localizedString(Context c, int resId, String language) {
        Configuration config = new Configuration(c.getResources().getConfiguration());
        config.setLocale(localeFor(language));
        return c.createConfigurationContext(config).getString(resId);
    }

    static final String[] ALL_LANG_LABELS = {
            "ಕನ್ನಡ (Kannada)",
            "English",
            "हिन्दी (Hindi)",
            "தமிழ் (Tamil)",
            "తెలుగు (Telugu)",
            "മലയാളം (Malayalam)",
            "मराठी (Marathi)",
            "বাংলা (Bengali)",
            "ગુજરાતી (Gujarati)",
            "ਪੰਜਾਬੀ (Punjabi)",
            "ଓଡ଼ିଆ (Odia)",
            "অসমীয়া (Assamese)",
            "اردو (Urdu)",
            "कोंकणी (Konkani)",
            "ತುಳು (Tulu)",
            "नेपाली (Nepali)",
            "संस्कृतम् (Sanskrit)",
            "मैथिली (Maithili)",
            "मणिपुरी (Manipuri)",
            "कॉशुर (Kashmiri)",
            "डोगरी (Dogri)",
            "سنڌي (Sindhi)",
            "संताली (Santali)",
            "बोडो (Bodo)"
    };
    static final String[] ALL_LANG_VALUES = {
            "Kannada", "English", "Hindi", "Tamil", "Telugu", "Malayalam",
            "Marathi", "Bengali", "Gujarati", "Punjabi", "Odia", "Assamese",
            "Urdu", "Konkani", "Tulu", "Nepali", "Sanskrit", "Maithili",
            "Manipuri", "Kashmiri", "Dogri", "Sindhi", "Santali", "Bodo"
    };

    static String lang(Context c) {
        SharedPreferences p = c.getSharedPreferences("va", Context.MODE_PRIVATE);
        String l = p.getString("output_lang", p.getString("lang", "English"));
        if (l == null || l.trim().length() == 0) return "English";
        for (String v : ALL_LANG_VALUES) {
            if (v.equalsIgnoreCase(l.trim())) return v;
        }
        return l.trim();
    }

    static String langDisplay(Context c) {
        String cur = lang(c);
        for (int i = 0; i < ALL_LANG_VALUES.length; i++) {
            if (ALL_LANG_VALUES[i].equalsIgnoreCase(cur)) return ALL_LANG_LABELS[i];
        }
        return cur;
    }

    static String appLangDisplay(Context c) {
        return "Kannada".equalsIgnoreCase(appLanguage(c)) ? "ಕನ್ನಡ (Kannada)" : "English";
    }

    static String selectedVoice(Context c) {
        return c.getSharedPreferences("va", Context.MODE_PRIVATE).getString("voice", "Aoede");
    }

    static Locale locale(Context c) {
        return localeFor(lang(c));
    }

    static Locale localeFor(String langName) {
        if (langName == null) return new Locale("en", "IN");
        String l = langName.trim().toLowerCase(Locale.US);
        if (l.equals("kannada")) return new Locale("kn", "IN");
        if (l.equals("english")) return new Locale("en", "IN");
        if (l.equals("hindi")) return new Locale("hi", "IN");
        if (l.equals("tamil")) return new Locale("ta", "IN");
        if (l.equals("telugu")) return new Locale("te", "IN");
        if (l.equals("malayalam")) return new Locale("ml", "IN");
        if (l.equals("marathi")) return new Locale("mr", "IN");
        if (l.equals("bengali")) return new Locale("bn", "IN");
        if (l.equals("gujarati")) return new Locale("gu", "IN");
        if (l.equals("punjabi")) return new Locale("pa", "IN");
        if (l.equals("odia") || l.equals("oriya")) return new Locale("or", "IN");
        if (l.equals("assamese")) return new Locale("as", "IN");
        if (l.equals("urdu")) return new Locale("ur", "IN");
        if (l.equals("konkani")) return new Locale("kok", "IN");
        if (l.equals("tulu")) return new Locale("tcy", "IN");
        if (l.equals("nepali")) return new Locale("ne", "IN");
        if (l.equals("sanskrit")) return new Locale("sa", "IN");
        if (l.equals("maithili")) return new Locale("mai", "IN");
        if (l.equals("manipuri")) return new Locale("mni", "IN");
        if (l.equals("kashmiri")) return new Locale("ks", "IN");
        if (l.equals("dogri")) return new Locale("doi", "IN");
        if (l.equals("sindhi")) return new Locale("sd", "IN");
        if (l.equals("santali")) return new Locale("sat", "IN");
        if (l.equals("bodo")) return new Locale("brx", "IN");
        return new Locale("en", "IN");
    }

    static String t(Context c, String en, String kn) {
        return isKn(c) ? kn : en;
    }

    static String ocrMode(Context c) {
        return "online";
    }

    static void setOcrMode(Context c, String mode) {
        c.getSharedPreferences("va", Context.MODE_PRIVATE).edit().putString("ocr_mode", "online").apply();
    }

    static void pickLanguageDialog(final Context c, final Runnable onChanged) {
        final String[] labels = { "English", "ಕನ್ನಡ (Kannada)" };
        final String[] values = { "English", "Kannada" };
        String current = appLanguage(c);
        int checked = "Kannada".equalsIgnoreCase(current) ? 1 : 0;
        new AlertDialog.Builder(c)
                .setTitle(t(c, "App Language", "ಆ್ಯಪ್ ಭಾಷೆ"))
                .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        c.getSharedPreferences("va", Context.MODE_PRIVATE).edit().putString("app_lang", values[i]).apply();
                        shortToast(c, labels[i]);
                        d.dismiss();
                        if (onChanged != null) onChanged.run();
                    }
                })
                .setNegativeButton(t(c, "Close", "ಕ್ಲೋಸ್"), null)
                .show();
    }

    static void pickOutputLanguageDialog(final Context c, final Runnable onChanged) {
        String current = lang(c);
        int checked = 0;
        for (int i = 0; i < ALL_LANG_VALUES.length; i++) {
            if (ALL_LANG_VALUES[i].equalsIgnoreCase(current)) { checked = i; break; }
        }
        new AlertDialog.Builder(c)
                .setTitle(t(c, "AI / Spoken Output Language", "AI / ಧ್ವನಿ ಉತ್ತರದ ಭಾಷೆ"))
                .setSingleChoiceItems(ALL_LANG_LABELS, checked, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        c.getSharedPreferences("va", Context.MODE_PRIVATE).edit()
                                .putString("output_lang", ALL_LANG_VALUES[i])
                                .putString("doc_live_lang", ALL_LANG_VALUES[i])
                                .putBoolean("doc_live_lang_chosen", true)
                                .apply();
                        shortToast(c, ALL_LANG_LABELS[i]);
                        d.dismiss();
                        if (onChanged != null) onChanged.run();
                    }
                })
                .setNegativeButton(t(c, "Close", "ಕ್ಲೋಸ್"), null)
                .show();
    }

    // ---- Accessibility, Theme, Sound & Notification Preferences ----
    static boolean highContrast(Context c) {
        return c.getSharedPreferences("va", Context.MODE_PRIVATE).getBoolean("high_contrast", false);
    }
    static void setHighContrast(Context c, boolean on) {
        c.getSharedPreferences("va", Context.MODE_PRIVATE).edit().putBoolean("high_contrast", on).apply();
    }
    static boolean largeText(Context c) {
        return c.getSharedPreferences("va", Context.MODE_PRIVATE).getBoolean("large_text", false);
    }
    static void setLargeText(Context c, boolean on) {
        c.getSharedPreferences("va", Context.MODE_PRIVATE).edit().putBoolean("large_text", on).apply();
    }
    static String screenLayout(Context c) {
        return c.getSharedPreferences("va", Context.MODE_PRIVATE).getString("screen_layout", "Standard");
    }
    static void setScreenLayout(Context c, String layout) {
        c.getSharedPreferences("va", Context.MODE_PRIVATE).edit().putString("screen_layout", layout).apply();
    }
    /** "System" (default), "Light", or "Dark" */
    static String appTheme(Context c) {
        return c.getSharedPreferences("va", Context.MODE_PRIVATE).getString("app_theme", "System");
    }
    static void setAppTheme(Context c, String theme) {
        c.getSharedPreferences("va", Context.MODE_PRIVATE).edit().putString("app_theme", theme).apply();
    }
    static boolean isDarkUi(Context c) {
        String th = appTheme(c);
        if ("Light".equalsIgnoreCase(th)) return false;
        if ("Dark".equalsIgnoreCase(th)) return true;
        int mode = c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return mode != android.content.res.Configuration.UI_MODE_NIGHT_NO;
    }
    static int bgColor(Context c) {
        if (highContrast(c)) return Color.BLACK;
        return isDarkUi(c) ? 0xFF0B1220 : 0xFFF4F7FB;
    }
    static int cardColor(Context c) {
        if (highContrast(c)) return 0xFF000000;
        return isDarkUi(c) ? 0xFF121E33 : Color.WHITE;
    }
    static int textColor(Context c) {
        if (highContrast(c)) return 0xFFFFFF00;
        return isDarkUi(c) ? Color.WHITE : 0xFF0D1B2A;
    }
    static int subTextColor(Context c) {
        if (highContrast(c)) return Color.WHITE;
        return isDarkUi(c) ? 0xFFCFD8DC : 0xFF455A64;
    }
    static int strokeColor(Context c) {
        if (highContrast(c)) return 0xFFFFFF00;
        return isDarkUi(c) ? 0x5529B6F6 : 0x440288D1;
    }
    static float textScale(Context c, float baseSp) {
        float mul = largeText(c) ? 1.25f : 1.0f;
        String lay = screenLayout(c);
        if ("Extra Large".equalsIgnoreCase(lay)) mul *= 1.12f;
        else if ("Compact".equalsIgnoreCase(lay)) mul *= 0.94f;
        return baseSp * mul;
    }
    static boolean globalSoundOn(Context c) {
        return c.getSharedPreferences("va", Context.MODE_PRIVATE).getBoolean("global_sound", true);
    }
    static void setGlobalSound(Context c, boolean on) {
        c.getSharedPreferences("va", Context.MODE_PRIVATE).edit().putBoolean("global_sound", on).apply();
    }
    static boolean notifSoundOn(Context c) {
        return c.getSharedPreferences("va", Context.MODE_PRIVATE).getBoolean("notif_sound", true);
    }
    static void setNotifSound(Context c, boolean on) {
        c.getSharedPreferences("va", Context.MODE_PRIVATE).edit().putBoolean("notif_sound", on).apply();
    }
    static boolean notifVibrateOn(Context c) {
        return c.getSharedPreferences("va", Context.MODE_PRIVATE).getBoolean("notif_vibrate", true);
    }
    static void setNotifVibrate(Context c, boolean on) {
        c.getSharedPreferences("va", Context.MODE_PRIVATE).edit().putBoolean("notif_vibrate", on).apply();
    }

    /** Attach a crisp leading vector drawable icon with TalkBack-friendly padding. */
    static void applyIcon(Context c, TextView v, int iconResId) {
        if (c == null || v == null || iconResId == 0) return;
        try {
            android.graphics.drawable.Drawable d = c.getResources().getDrawable(iconResId, c.getTheme());
            if (d != null) {
                int sz = dp(c, 22);
                d.setBounds(0, 0, sz, sz);
                v.setCompoundDrawables(d, null, null, null);
                v.setCompoundDrawablePadding(dp(c, 12));
            }
        } catch (Throwable ignored) { }
    }

    /** Configure TTS for maximum clarity & loudness on speakerphone and earphones via STREAM_MUSIC. */
    static void applyLoudSpeechAttributes(TextToSpeech tts) {
        if (tts == null) return;
        try {
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build();
            tts.setAudioAttributes(attrs);
        } catch (Throwable ignored) { }
    }

    static Bundle loudTtsParams() {
        Bundle b = new Bundle();
        b.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC);
        b.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f);
        return b;
    }

    private static AudioFocusRequest lastFocusReq;

    /** Returns true if TalkBack or Jieshuo (Commentary Screen Reader) is enabled. */
    static boolean isScreenReaderActive(Context c) {
        if (c == null) return false;
        try {
            String enabled = Settings.Secure.getString(
                    c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null) return false;
            String low = enabled.toLowerCase(Locale.US);
            return low.contains("talkback") || low.contains("jieshuo")
                    || low.contains("talkman") || low.contains("commentary");
        } catch (Throwable ignored) {
            return false;
        }
    }

    static void requestSpeechAudioFocus(Context c) {
        // Never fight TalkBack or Jieshuo for audio focus!
        if (isScreenReaderActive(c)) return;
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build();
                lastFocusReq = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(attrs)
                        .setAcceptsDelayedFocusGain(false)
                        .setWillPauseWhenDucked(false)
                        .build();
                am.requestAudioFocus(lastFocusReq);
            } else {
                am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
            }
        } catch (Throwable ignored) { }
    }

    static void abandonAudioFocus(Context c) {
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            if (Build.VERSION.SDK_INT >= 26 && lastFocusReq != null) {
                am.abandonAudioFocusRequest(lastFocusReq);
                lastFocusReq = null;
            }
        } catch (Throwable ignored) { }
    }

    static void pulseVibrate(Context c, int ms) {
        if (!notifVibrateOn(c)) return;
        try {
            Vibrator v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            else v.vibrate(ms);
        } catch (Throwable ignored) { }
    }

    private static TextToSpeech oneShotTts;
    static void speakAnnouncement(final Context c, final String message) {
        if (c == null || message == null || message.trim().length() == 0) return;
        final Context appCtx = c.getApplicationContext();
        MAIN.post(new Runnable() {
            public void run() {
                try {
                    if (oneShotTts != null) {
                        try { oneShotTts.stop(); oneShotTts.shutdown(); } catch (Throwable ignored) { }
                        oneShotTts = null;
                    }
                    final TextToSpeech[] holder = new TextToSpeech[1];
                    holder[0] = new TextToSpeech(appCtx, new TextToSpeech.OnInitListener() {
                        public void onInit(int status) {
                            TextToSpeech tts = holder[0];
                            if (tts == null || status != TextToSpeech.SUCCESS) return;
                            try {
                                applyLoudSpeechAttributes(tts);
                                requestSpeechAudioFocus(appCtx);
                                tts.setLanguage(locale(appCtx));
                                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                                    public void onStart(String id) { }
                                    public void onError(String id) {
                                        abandonAudioFocus(appCtx);
                                        try { tts.shutdown(); } catch (Throwable ignored) { }
                                        if (oneShotTts == tts) oneShotTts = null;
                                    }
                                    public void onDone(String id) {
                                        abandonAudioFocus(appCtx);
                                        try { tts.shutdown(); } catch (Throwable ignored) { }
                                        if (oneShotTts == tts) oneShotTts = null;
                                    }
                                });
                                tts.speak(message, TextToSpeech.QUEUE_FLUSH, loudTtsParams(), "tv_ann_" + System.currentTimeMillis());
                            } catch (Throwable ignored) {
                                abandonAudioFocus(appCtx);
                                try { tts.shutdown(); } catch (Throwable ignored2) { }
                            }
                        }
                    });
                    oneShotTts = holder[0];
                } catch (Throwable ignored) { }
            }
        });
    }

    static void speakAnnouncementWithLocale(final Context c, final String message, final Locale targetLocale) {
        if (c == null || message == null || message.trim().length() == 0) return;
        final Context appCtx = c.getApplicationContext();
        MAIN.post(new Runnable() {
            public void run() {
                try {
                    if (oneShotTts != null) {
                        try { oneShotTts.stop(); oneShotTts.shutdown(); } catch (Throwable ignored) { }
                        oneShotTts = null;
                    }
                    final TextToSpeech[] holder = new TextToSpeech[1];
                    holder[0] = new TextToSpeech(appCtx, new TextToSpeech.OnInitListener() {
                        public void onInit(int status) {
                            TextToSpeech tts = holder[0];
                            if (tts == null || status != TextToSpeech.SUCCESS) return;
                            try {
                                applyLoudSpeechAttributes(tts);
                                requestSpeechAudioFocus(appCtx);
                                tts.setLanguage(targetLocale != null ? targetLocale : locale(appCtx));
                                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                                    public void onStart(String id) { }
                                    public void onError(String id) {
                                        abandonAudioFocus(appCtx);
                                        try { tts.shutdown(); } catch (Throwable ignored) { }
                                        if (oneShotTts == tts) oneShotTts = null;
                                    }
                                    public void onDone(String id) {
                                        abandonAudioFocus(appCtx);
                                        try { tts.shutdown(); } catch (Throwable ignored) { }
                                        if (oneShotTts == tts) oneShotTts = null;
                                    }
                                });
                                tts.speak(message, TextToSpeech.QUEUE_FLUSH, loudTtsParams(), "tv_loc_" + System.currentTimeMillis());
                            } catch (Throwable ignored) {
                                abandonAudioFocus(appCtx);
                                try { tts.shutdown(); } catch (Throwable ignored2) { }
                            }
                        }
                    });
                    oneShotTts = holder[0];
                } catch (Throwable ignored) { }
            }
        });
    }

    /** Speaks firstText completely, then speaks secondText (and optional chime) right after it finishes. */
    static void speakAnnouncementSequence(final Context c, final String firstText, final String secondText, final boolean chimeBeforeSecond) {
        if (c == null) return;
        final String aText = firstText == null ? "" : firstText.trim();
        final String bText = secondText == null ? "" : secondText.trim();
        if (aText.length() == 0) {
            if (bText.length() > 0) {
                if (chimeBeforeSecond) playClipboardSavedChime();
                speakAnnouncement(c, bText);
            }
            return;
        }
        final Context appCtx = c.getApplicationContext();
        MAIN.post(new Runnable() {
            public void run() {
                try {
                    if (oneShotTts != null) {
                        try { oneShotTts.stop(); oneShotTts.shutdown(); } catch (Throwable ignored) { }
                        oneShotTts = null;
                    }
                    final TextToSpeech[] holder = new TextToSpeech[1];
                    final String id1 = "tv_seq1_" + System.currentTimeMillis();
                    final String id2 = "tv_seq2_" + System.currentTimeMillis();
                    holder[0] = new TextToSpeech(appCtx, new TextToSpeech.OnInitListener() {
                        public void onInit(int status) {
                            TextToSpeech tts = holder[0];
                            if (tts == null || status != TextToSpeech.SUCCESS) return;
                            try {
                                applyLoudSpeechAttributes(tts);
                                requestSpeechAudioFocus(appCtx);
                                tts.setLanguage(OfflineVoiceEngine.detectLocale(aText, lang(appCtx)));
                                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                                    public void onStart(String id) { }
                                    public void onError(String id) {
                                        if (id2.equals(id) || bText.length() == 0) {
                                            abandonAudioFocus(appCtx);
                                            try { tts.shutdown(); } catch (Throwable ignored) { }
                                            if (oneShotTts == tts) oneShotTts = null;
                                        }
                                    }
                                    public void onDone(String id) {
                                        if (id1.equals(id) && bText.length() > 0) {
                                            if (chimeBeforeSecond) playClipboardSavedChime();
                                            MAIN.post(new Runnable() {
                                                public void run() {
                                                    try {
                                                        tts.setLanguage(locale(appCtx));
                                                        tts.speak(bText, TextToSpeech.QUEUE_FLUSH, loudTtsParams(), id2);
                                                    } catch (Throwable ignored) {
                                                        abandonAudioFocus(appCtx);
                                                        try { tts.shutdown(); } catch (Throwable ignored2) { }
                                                        if (oneShotTts == tts) oneShotTts = null;
                                                    }
                                                }
                                            });
                                        } else {
                                            abandonAudioFocus(appCtx);
                                            try { tts.shutdown(); } catch (Throwable ignored) { }
                                            if (oneShotTts == tts) oneShotTts = null;
                                        }
                                    }
                                });
                                tts.speak(aText, TextToSpeech.QUEUE_FLUSH, loudTtsParams(), id1);
                            } catch (Throwable ignored) {
                                abandonAudioFocus(appCtx);
                                try { tts.shutdown(); } catch (Throwable ignored2) { }
                            }
                        }
                    });
                    oneShotTts = holder[0];
                } catch (Throwable ignored) { }
            }
        });
    }

    static List<String> splitParagraphs(String text) {
        List<String> out = new ArrayList<String>();
        if (text == null) return out;
        String norm = text.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (norm.length() == 0) return out;
        String[] blocks = norm.split("\\n\\s*\\n+");
        for (String b : blocks) {
            String trimmed = b.trim();
            if (trimmed.length() == 0) continue;
            if (trimmed.length() <= 650) {
                out.add(trimmed);
            } else {
                // Split extra-long paragraphs by sentence so swiping stays comfortable
                for (int at = 0; at < trimmed.length(); ) {
                    int end = Math.min(trimmed.length(), at + 520);
                    if (end < trimmed.length()) {
                        int cut = Math.max(trimmed.lastIndexOf(". ", end),
                                Math.max(trimmed.lastIndexOf("\n", end),
                                        Math.max(trimmed.lastIndexOf("। ", end), trimmed.lastIndexOf("? ", end))));
                        if (cut <= at) cut = trimmed.lastIndexOf(' ', end);
                        if (cut > at) end = cut + 1;
                    }
                    String part = trimmed.substring(at, end).trim();
                    if (part.length() > 0) out.add(part);
                    at = end;
                }
            }
        }
        if (out.isEmpty()) out.add(norm);
        return out;
    }

    static boolean isAccessibilityEnabled(Context c) {
        if (Assist.running != null) return true;
        try {
            String enabled = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null) return false;
            String pkg = c.getPackageName();
            return enabled.contains(pkg + "/") || enabled.contains(pkg + ".Assist");
        } catch (Throwable e) {
            return false;
        }
    }

    static boolean hasOverlayPermission(Context c) {
        if (Build.VERSION.SDK_INT < 23) return true;
        try { return Settings.canDrawOverlays(c); } catch (Throwable e) { return false; }
    }

    /** Android 12 (API 31)+ compatible MediaRecorder factory. */
    static MediaRecorder makeMediaRecorder(Context c) {
        if (Build.VERSION.SDK_INT >= 31) {
            return new MediaRecorder(c);
        }
        return new MediaRecorder();
    }

    /** Modern AudioTrack builder compatible with Android 7–17+ (CONTENT_TYPE_SPEECH + safe buffer). */
    static AudioTrack makeAudioTrack(int sampleRate, int channelMask, int minBytes, int mode) {
        int mult = (mode == AudioTrack.MODE_STREAM) ? 4 : 1;
        return AudioRouter.makeSpeechAudioTrack(sampleRate, channelMask, mult, minBytes, mode);
    }

    static void toast(final Context c, final String msg) {
        MAIN.post(new Runnable() {
            public void run() {
                try { Toast.makeText(c.getApplicationContext(), msg, Toast.LENGTH_LONG).show(); }
                catch (Throwable ignored) { }
            }
        });
    }

    static void shortToast(final Context c, final String msg) {
        MAIN.post(new Runnable() {
            public void run() {
                try { Toast.makeText(c.getApplicationContext(), msg, Toast.LENGTH_SHORT).show(); }
                catch (Throwable ignored) { }
            }
        });
    }

    static GradientDrawable round(int fillColor, int radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    static GradientDrawable roundStroke(int fillColor, int strokeColor, int strokeDp, int radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dp(c, radiusDp));
        d.setStroke(dp(c, strokeDp), strokeColor);
        return d;
    }

    static Button styledButton(Context c, String text, int bgColor, int textColor, final Runnable onClick) {
        Button b = new Button(c);
        b.setText(text);
        b.setContentDescription(text);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTextColor(textColor);
        b.setBackground(round(bgColor, 10, c));
        int px = dp(c, 10), py = dp(c, 8);
        b.setPadding(px, py, px, py);
        b.setMinHeight(dp(c, 46));
        b.setMinimumWidth(dp(c, 46));
        if (onClick != null) {
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { onClick.run(); }
            });
        }
        return b;
    }

    static Button closeButton(Context c, String label, String desc, final Runnable onClick) {
        Button b = styledButton(c, label, 0xFFC62828, Color.WHITE, onClick);
        b.setContentDescription(desc);
        b.setTextSize(15);
        b.setElevation(dp(c, 6));
        return b;
    }

    /**
     * Wraps any sub-menu screen with:
     * - Bottom-Left: "Main Menu / Home" button (min 48dp x 48dp)
     * - Bottom-Right: "Back" button (min 48dp x 48dp)
     * with exact TalkBack / Jieshuo contentDescriptions.
     */
    static FrameLayout wrapWithAccessibleNav(Context c, View content, final Runnable onBack, final Runnable onHome) {
        FrameLayout root = new FrameLayout(c);
        root.setBackgroundColor(0xFF0B1220);
        root.setFitsSystemWindows(true);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        cp.bottomMargin = dp(c, 74);
        root.addView(content, cp);

        LinearLayout bottomBar = new LinearLayout(c);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setBackgroundColor(0xFF0F172A);
        bottomBar.setPadding(dp(c, 10), dp(c, 8), dp(c, 10), dp(c, 10));

        Button homeBtn = new Button(c);
        homeBtn.setText("🏠 " + t(c, "Main Menu / Home", "ಮುಖ್ಯ ಮೆನು"));
        homeBtn.setAllCaps(false);
        homeBtn.setTextSize(14);
        homeBtn.setTextColor(0xFF4FC3F7);
        homeBtn.setBackground(roundStroke(0xFF1E3A5F, 0xFF4FC3F7, 1, 12, c));
        homeBtn.setMinimumWidth(dp(c, 48));
        homeBtn.setMinimumHeight(dp(c, 48));
        homeBtn.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8));
        homeBtn.setContentDescription(t(c, "Go to Main Menu", "ಮುಖ್ಯ ಮೆನುಗೆ ಹೋಗಿ"));
        homeBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { if (onHome != null) onHome.run(); }
        });

        Button backBtn = new Button(c);
        backBtn.setText("← " + t(c, "Back", "ಹಿಂದೆ"));
        backBtn.setAllCaps(false);
        backBtn.setTextSize(15);
        backBtn.setTextColor(0xFFFFCDD2);
        backBtn.setBackground(roundStroke(0xFF3E2723, 0xFFEF5350, 1, 12, c));
        backBtn.setMinimumWidth(dp(c, 48));
        backBtn.setMinimumHeight(dp(c, 48));
        backBtn.setPadding(dp(c, 18), dp(c, 8), dp(c, 18), dp(c, 8));
        backBtn.setContentDescription(t(c, "Back to previous menu", "ಹಿಂದಿನ ಮೆನುಗೆ ಹೋಗಿ"));
        backBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { if (onBack != null) onBack.run(); }
        });

        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(0, dp(c, 50), 1f);
        hp.rightMargin = dp(c, 8);
        bottomBar.addView(homeBtn, hp);

        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, dp(c, 50), 1f);
        bp.leftMargin = dp(c, 8);
        bottomBar.addView(backBtn, bp);

        FrameLayout.LayoutParams barParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        root.addView(bottomBar, barParams);
        return root;
    }

    /**
     * Mandatory Google Play AccessibilityService Prominent Disclosure Dialog.
     * High-contrast, screen-recording-ready rounded card with dimmed background,
     * Accessibility icon, 4 clear sections inside ScrollView, and highlighted action buttons.
     * Opens Accessibility Settings ONLY when the user taps "Agree & Continue".
     * Declining never crashes and leaves Walking Assistant, Location Finder, Documents Reader working.
     */
    static void showAccessibilityDisclosure(final Context c, final Runnable onAgreed) {
        if (c == null) return;
        final String s1Title = "Why we need it";
        final String s1Body = "Tech Vision uses the Android AccessibilityService API solely as an accessibility tool to assist visually impaired and PwD users.";
        final String s2Title = "What it does";
        final String s2Body = "Reads on-screen content aloud, describes interface elements, and performs user-requested actions (such as Live Assistant and screen reading).";
        final String s3Title = "Screen Content & Privacy";
        final String s3Body = "While Live Assistant is active, current screen content may be sent over an encrypted connection to Google's Gemini AI to generate your requested spoken guidance. Tech Vision does not intentionally save screen content as a file. Never expose passwords, OTPs, or payment details.";
        final String s4Title = "Your Control";
        final String s4Body = "You can decline or turn this off anytime in Android Settings \u2192 Accessibility. Other features (Walking Assistant, Location Finder, Document Reader) still work without it.";

        try {
            if (c instanceof android.app.Activity) {
                android.app.Activity act = (android.app.Activity) c;
                if (act.isFinishing()) return;
                if (Build.VERSION.SDK_INT >= 17 && act.isDestroyed()) return;
            }

            final android.app.Dialog dialog = new android.app.Dialog(c);
            dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
            dialog.setCancelable(true);
            dialog.setCanceledOnTouchOutside(true);

            // Outer high-contrast rounded card with clear luminous border & subtle elevation
            LinearLayout card = new LinearLayout(c);
            card.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setColor(0xFF0B1626);
            cardBg.setCornerRadius(dp(c, 22));
            cardBg.setStroke(dp(c, 2), 0xFF4FC3F7);
            card.setBackground(cardBg);
            card.setPadding(dp(c, 20), dp(c, 20), dp(c, 20), dp(c, 18));
            if (Build.VERSION.SDK_INT >= 21) card.setElevation(dp(c, 18));

            // 1. Header: Accessibility Icon badge + Bold Title
            LinearLayout header = new LinearLayout(c);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setPadding(0, 0, 0, dp(c, 14));

            android.widget.FrameLayout iconBadge = new android.widget.FrameLayout(c);
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setShape(GradientDrawable.OVAL);
            badgeBg.setColor(0xFF1565C0);
            badgeBg.setStroke(dp(c, 2), 0xFF81D4FA);
            iconBadge.setBackground(badgeBg);
            ImageView iconView = new ImageView(c);
            iconView.setImageResource(R.drawable.ic_access);
            if (Build.VERSION.SDK_INT >= 21) {
                iconView.setImageTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
            }
            iconView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            android.widget.FrameLayout.LayoutParams ivp = new android.widget.FrameLayout.LayoutParams(dp(c, 30), dp(c, 30));
            ivp.gravity = Gravity.CENTER;
            iconBadge.addView(iconView, ivp);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(c, 52), dp(c, 52));
            bp.rightMargin = dp(c, 14);
            header.addView(iconBadge, bp);

            LinearLayout titleCol = new LinearLayout(c);
            titleCol.setOrientation(LinearLayout.VERTICAL);
            TextView titleTv = new TextView(c);
            titleTv.setText("Accessibility Service Disclosure");
            titleTv.setTextColor(Color.WHITE);
            titleTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 20);
            titleTv.setTypeface(null, android.graphics.Typeface.BOLD);
            titleTv.setLineSpacing(dp(c, 2), 1.02f);
            titleTv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            if (Build.VERSION.SDK_INT >= 28) titleTv.setAccessibilityHeading(true);
            titleCol.addView(titleTv);

            TextView subTv = new TextView(c);
            subTv.setText("Tech Vision \u2022 Official Accessibility Tool");
            subTv.setTextColor(0xFF81D4FA);
            subTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f);
            subTv.setPadding(0, dp(c, 2), 0, 0);
            titleCol.addView(subTv);
            header.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            card.addView(header);

            // Crisp divider under header
            View divider = new View(c);
            divider.setBackgroundColor(0xFF2B4A73);
            LinearLayout.LayoutParams divP = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 1));
            divP.bottomMargin = dp(c, 14);
            card.addView(divider, divP);

            // 2. Scrollable 4-section body with crisp spacing & high contrast
            // Cap max height at 50% of screen so header & both buttons always remain visible,
            // while still snugly wrapping content on tall screens without collapsing.
            final int maxScrollH = (int) (c.getResources().getDisplayMetrics().heightPixels * 0.50f);
            ScrollView scroll = new ScrollView(c) {
                @Override
                protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                    int mode = MeasureSpec.getMode(heightMeasureSpec);
                    int size = MeasureSpec.getSize(heightMeasureSpec);
                    int cap = (mode == MeasureSpec.UNSPECIFIED) ? maxScrollH : Math.min(maxScrollH, size);
                    super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST));
                }
            };
            scroll.setVerticalScrollBarEnabled(true);
            scroll.setScrollbarFadingEnabled(false);
            LinearLayout sectionsBox = new LinearLayout(c);
            sectionsBox.setOrientation(LinearLayout.VERTICAL);

            String[] titles = { s1Title, s2Title, s3Title, s4Title };
            String[] bodies = { s1Body, s2Body, s3Body, s4Body };
            int[] headingColors = { 0xFF4FC3F7, 0xFF81C784, 0xFFFFD54F, 0xFFCE93D8 };

            for (int i = 0; i < titles.length; i++) {
                LinearLayout secCard = new LinearLayout(c);
                secCard.setOrientation(LinearLayout.VERTICAL);
                GradientDrawable secBg = new GradientDrawable();
                secBg.setColor(0xFF13243B);
                secBg.setCornerRadius(dp(c, 12));
                secBg.setStroke(dp(c, 1), 0xFF29466E);
                secCard.setBackground(secBg);
                secCard.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
                secCard.setFocusable(true);
                secCard.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                secCard.setContentDescription(titles[i] + ". " + bodies[i]);

                TextView hTv = new TextView(c);
                hTv.setText(titles[i]);
                hTv.setTextColor(headingColors[i]);
                hTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15);
                hTv.setTypeface(null, android.graphics.Typeface.BOLD);
                hTv.setPadding(0, 0, 0, dp(c, 4));
                hTv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                secCard.addView(hTv);

                TextView bTv = new TextView(c);
                bTv.setText(bodies[i]);
                bTv.setTextColor(0xFFF5F7FA);
                bTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
                bTv.setLineSpacing(dp(c, 3), 1.08f);
                bTv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                secCard.addView(bTv);

                LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                sp.bottomMargin = (i == titles.length - 1) ? dp(c, 4) : dp(c, 10);
                sectionsBox.addView(secCard, sp);
            }
            scroll.addView(sectionsBox);

            LinearLayout.LayoutParams scrollP = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            scrollP.bottomMargin = dp(c, 16);
            card.addView(scroll, scrollP);

            // 3. Highlighted Primary Action Button: Agree & Continue
            Button agreeBtn = new Button(c);
            agreeBtn.setAllCaps(false);
            agreeBtn.setText("Agree & Continue");
            agreeBtn.setTextColor(Color.WHITE);
            agreeBtn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16);
            agreeBtn.setTypeface(null, android.graphics.Typeface.BOLD);
            agreeBtn.setMinimumHeight(dp(c, 54));
            GradientDrawable agreeBg = new GradientDrawable();
            agreeBg.setColor(0xFF1565C0);
            agreeBg.setCornerRadius(dp(c, 14));
            agreeBg.setStroke(dp(c, 2), 0xFF81D4FA);
            agreeBtn.setBackground(agreeBg);
            if (Build.VERSION.SDK_INT >= 21) agreeBtn.setElevation(dp(c, 4));
            agreeBtn.setContentDescription("Agree and Continue. Opens Android Accessibility Settings so you can enable Tech Vision.");
            agreeBtn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    try {
                        c.getSharedPreferences("va", Context.MODE_PRIVATE).edit()
                                .putBoolean("accessibility_disclosed", true).apply();
                    } catch (Throwable ignored) { }
                    try { dialog.dismiss(); } catch (Throwable ignored) { }
                    if (onAgreed != null) onAgreed.run();
                }
            });
            LinearLayout.LayoutParams agreeP = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 54));
            agreeP.bottomMargin = dp(c, 10);
            card.addView(agreeBtn, agreeP);

            // 4. Outlined Neutral Action Button: Cancel / Decline
            Button cancelBtn = new Button(c);
            cancelBtn.setAllCaps(false);
            cancelBtn.setText("Cancel / Decline");
            cancelBtn.setTextColor(0xFFECEFF1);
            cancelBtn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15);
            cancelBtn.setTypeface(null, android.graphics.Typeface.BOLD);
            cancelBtn.setMinimumHeight(dp(c, 50));
            GradientDrawable cancelBg = new GradientDrawable();
            cancelBg.setColor(0xFF0E1D31);
            cancelBg.setCornerRadius(dp(c, 14));
            cancelBg.setStroke(dp(c, 2), 0xFF90A4AE);
            cancelBtn.setBackground(cancelBg);
            cancelBtn.setContentDescription("Cancel or Decline. Closes this disclosure; Walking Assistant, Location Finder, and Document Reader still work.");
            cancelBtn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    try { dialog.dismiss(); } catch (Throwable ignored) { }
                    shortToast(c, t(c,
                            "Accessibility declined. Walking Assistant, Location Finder & Document Reader still work.",
                            "\u0c86\u0c95\u0ccd\u0cb8\u0cc6\u0cb8\u0cbf\u0cac\u0cbf\u0cb2\u0cbf\u0c9f\u0cbf \u0ca8\u0cbf\u0cb0\u0cbe\u0c95\u0cb0\u0cbf\u0cb8\u0cb2\u0cbe\u0c97\u0cbf\u0ca6\u0cc6. Walking Assistant, Location Finder \u0cae\u0ca4\u0ccd\u0ca4\u0cc1 Document Reader \u0c8e\u0c82\u0ca6\u0cbf\u0ca8\u0c82\u0ca4\u0cc6 \u0c95\u0cc6\u0cb2\u0cb8 \u0cae\u0cbe\u0ca1\u0cc1\u0ca4\u0ccd\u0ca4\u0cb5\u0cc6."));
                }
            });
            card.addView(cancelBtn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 50)));

            // Wrap card with outer margin so it floats cleanly in the center of the screen
            android.widget.FrameLayout wrapper = new android.widget.FrameLayout(c);
            wrapper.setBackgroundColor(Color.TRANSPARENT);
            wrapper.setPadding(dp(c, 12), dp(c, 16), dp(c, 12), dp(c, 16));
            android.widget.FrameLayout.LayoutParams cardLp = new android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cardLp.gravity = Gravity.CENTER;
            wrapper.addView(card, cardLp);

            dialog.setContentView(wrapper);
            android.view.Window win = dialog.getWindow();
            if (win != null) {
                win.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
                win.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                android.view.WindowManager.LayoutParams lp = win.getAttributes();
                lp.dimAmount = 0.78f;
                int screenW = c.getResources().getDisplayMetrics().widthPixels;
                lp.width = Math.min((int) (screenW * 0.94f), dp(c, 540));
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                lp.gravity = Gravity.CENTER;
                win.setAttributes(lp);
            }
            dialog.show();

            // Announce heading + core disclosure for TalkBack / Jieshuo
            titleTv.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED);
            speakAnnouncement(c, "Accessibility Service Disclosure. "
                    + s1Title + ": " + s1Body + " "
                    + s2Title + ": " + s2Body + " "
                    + s3Title + ": " + s3Body + " "
                    + s4Title + ": " + s4Body);
        } catch (Throwable ignored) { }
    }

    /** Clears saved API key / license data and local history (Google Play Data Deletion support). */
    static void clearLocalUserData(Context c) {
        if (c == null) return;
        c.getSharedPreferences("va", Context.MODE_PRIVATE).edit()
                .remove("key")
                .remove(LicenseManager.PREF_LICENSE_ACTIVE)
                .remove(LicenseManager.PREF_LICENSE_KEY)
                .remove(LicenseManager.PREF_LICENSE_EXPIRY)
                .remove(LicenseManager.PREF_LICENSE_STATUS)
                .apply();
    }

    /** Wraps any content view with a consistent Bottom-Right Close button (Gravity.BOTTOM | Gravity.END). */
    static FrameLayout wrapWithBottomRightClose(Context c, View content, String closeLabel, String closeDesc, Runnable onClose) {
        FrameLayout root = new FrameLayout(c);
        root.setBackgroundColor(0xFF101418);
        root.setFitsSystemWindows(true);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        cp.bottomMargin = dp(c, 74);
        root.addView(content, cp);

        LinearLayout bottomBar = new LinearLayout(c);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        bottomBar.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 12));
        Button close = closeButton(c, closeLabel, closeDesc, onClose);
        bottomBar.addView(close, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams barParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        root.addView(bottomBar, barParams);
        return root;
    }

    static int navBarHeight(Context c) {
        int id = c.getResources().getIdentifier("navigation_bar_height", "dimen", "android");
        if (id > 0) return c.getResources().getDimensionPixelSize(id);
        return dp(c, 48);
    }

    // =========================================================================
    // Distinct Synthesized Sound Effects (WhatsApp-style Start/End, Open, Tick)
    // =========================================================================

    private static void playPcmNotes(final double[] freqs, final int[] dursMs, final double volume, final Runnable after) {
        new Thread("TV_Chime") {
            public void run() {
                final int sr = 24000;
                int totalSamples = 0;
                for (int d : dursMs) totalSamples += sr * d / 1000;
                byte[] pcm = new byte[totalSamples * 2];
                int offset = 0;
                for (int n = 0; n < freqs.length; n++) {
                    int count = sr * dursMs[n] / 1000;
                    double freq = freqs[n];
                    double durSec = Math.max(0.02, dursMs[n] / 1000.0);
                    int fadeIn = Math.max(1, Math.min(count / 4, sr * 6 / 1000));
                    for (int i = 0; i < count; i++) {
                        double t = (double) i / sr;
                        double env = (i < fadeIn) ? (0.5 - 0.5 * Math.cos(Math.PI * i / fadeIn)) : 1.0;
                        double sample = 0;
                        if (freq > 0) {
                            double w = 2.0 * Math.PI * freq * t;
                            double h1 = Math.sin(w) * Math.exp(-t * 4.2 / durSec);
                            double h2 = 0.22 * Math.sin(w * 2.76) * Math.exp(-t * 8.5 / durSec);
                            double h3 = 0.06 * Math.sin(w * 5.4) * Math.exp(-t * 14.0 / durSec);
                            sample = (h1 + h2 + h3) * env * volume;
                        }
                        short s = (short) Math.max(-32767, Math.min(32767, Math.round(sample * 32767)));
                        int p = (offset + i) * 2;
                        pcm[p] = (byte) (s & 0xFF);
                        pcm[p + 1] = (byte) ((s >> 8) & 0xFF);
                    }
                    offset += count;
                }
                AudioTrack track = null;
                try {
                    int buf = Math.max(pcm.length, AudioTrack.getMinBufferSize(sr,
                            AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT));
                    track = makeAudioTrack(sr, AudioFormat.CHANNEL_OUT_MONO, buf, AudioTrack.MODE_STATIC);
                    track.write(pcm, 0, pcm.length);
                    track.play();
                    Thread.sleep(totalSamples * 1000L / sr + 55);
                } catch (Throwable ignored) {
                } finally {
                    if (track != null) {
                        try { track.stop(); track.release(); } catch (Throwable ignored) { }
                    }
                }
                if (after != null) MAIN.post(after);
            }
        }.start();
    }

    /** Crisp rising harmonic START bell chime for Voice Typer. */
    static void playVoiceStartChime(Runnable after) {
        playPcmNotes(new double[]{587.3, 0, 880.0}, new int[]{75, 22, 115}, 0.56, after);
    }

    /** Distinct warm falling harmonic STOP bell chime for Voice Typer. */
    static void playVoiceEndChime(Runnable after) {
        playPcmNotes(new double[]{987.8, 0, 523.3}, new int[]{75, 22, 130}, 0.56, after);
    }

    /** Bright 3-note bell chime when text is saved to Clipboard (no Edit Box focused). */
    static void playClipboardSavedChime() {
        playPcmNotes(new double[]{659.3, 784.0, 1046.5}, new int[]{60, 60, 120}, 0.52, null);
    }

    /** Distinct bright ascending pop/chime when Live Assistant or reader completes. */
    static void playOpenChime() {
        playPcmNotes(new double[]{523.3, 659.3, 1046.5}, new int[]{50, 50, 105}, 0.48, null);
    }

    /** Clear celebratory chime for correct Quiz Master answer. */
    static void playCorrectChime() {
        playPcmNotes(new double[]{523.3, 659.3, 784.0, 1046.5}, new int[]{55, 55, 65, 130}, 0.48, null);
    }

    /** Distinct low gentle buzz chime for wrong Quiz Master answer. */
    static void playWrongChime() {
        playPcmNotes(new double[]{329.6, 0, 246.9}, new int[]{95, 30, 160}, 0.46, null);
    }

    /** Gentle soft typing/processing tick played subtly while Live Assistant is working. */
    static void playSoftTypingTick() {
        playPcmNotes(new double[]{1180.0}, new int[]{18}, 0.12, null);
    }

    static void beep(final int toneType, final int durationMs, final Runnable after) {
        new Thread() {
            public void run() {
                ToneGenerator tg = null;
                try {
                    tg = new ToneGenerator(AudioManager.STREAM_MUSIC, 65);
                    tg.startTone(toneType, durationMs);
                    Thread.sleep(durationMs + 25);
                } catch (Throwable ignored) {
                } finally {
                    if (tg != null) {
                        try { tg.release(); } catch (Throwable ignored) { }
                    }
                }
                if (after != null) MAIN.post(after);
            }
        }.start();
    }

    // =========================================================================
    // Reusable Voice Selection Dialog (Gemini voices + Device TTS)
    // =========================================================================

    static void pickVoiceDialog(final Context c, final Runnable onPicked) {
        final String[] current = {selectedVoice(c)};
        final java.util.List<RadioButton> radios = new java.util.ArrayList<RadioButton>();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, 10), dp(c, 8), dp(c, 10), dp(c, 8));

        final Runnable refresh = new Runnable() {
            public void run() {
                for (RadioButton rb : radios) {
                    String name = String.valueOf(rb.getTag());
                    boolean sel = name.equals(current[0]);
                    rb.setChecked(sel);
                    rb.setContentDescription(name + ", " + (sel ? "Checked" : "Not Checked"));
                }
            }
        };

        for (final String v : ALL_VOICES) {
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(c, 6), dp(c, 4), dp(c, 6), dp(c, 4));

            final RadioButton rb = new RadioButton(c);
            rb.setTag(v);
            rb.setText(v);
            rb.setTextSize(16);
            boolean sel = v.equals(current[0]);
            rb.setChecked(sel);
            rb.setContentDescription(v + ", " + (sel ? "Checked" : "Not Checked"));
            rb.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) {
                    current[0] = v;
                    c.getSharedPreferences("va", Context.MODE_PRIVATE).edit().putString("voice", v).apply();
                    refresh.run();
                    shortToast(c, v + " " + t(c, "Checked", "ಆಯ್ಕೆಯಾಗಿದೆ"));
                    if (onPicked != null) onPicked.run();
                }
            });
            radios.add(rb);
            row.addView(rb, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button listenBtn = styledButton(c, "🔊 " + t(c, "Listen", "ಕೇಳಿಸಿ"), 0xFF0277BD, Color.WHITE, new Runnable() {
                public void run() {
                    if ("Device TTS".equals(v)) {
                        speakAnnouncement(c, t(c, "Hello, I am your guide.", "ನಮಸ್ಕಾರ, ನಾನು ನಿಮ್ಮ ಮಾರ್ಗದರ್ಶಿ."));
                        return;
                    }
                    final String key = c.getSharedPreferences("va", Context.MODE_PRIVATE).getString("key", "").trim();
                    if (!LicenseManager.requireProAccess(c)) return;
                    shortToast(c, t(c, "Loading sample...", "ಸ್ಯಾಂಪಲ್ ಬರುತ್ತಿದೆ..."));
                    final String line = t(c, "Hello, I am your guide.", "ನಮಸ್ಕಾರ, ನಾನು ನಿಮ್ಮ ಮಾರ್ಗದರ್ಶಿ.");
                    new Thread("TV_VoicePreview") {
                        public void run() {
                            try {
                                byte[] pcm = fetchGeminiTtsPcm(key, line, v);
                                AudioTrack at = makeAudioTrack(24000, AudioFormat.CHANNEL_OUT_MONO, pcm.length, AudioTrack.MODE_STATIC);
                                at.write(pcm, 0, pcm.length);
                                at.play();
                                Thread.sleep(pcm.length / 48 + 300);
                                at.release();
                            } catch (final Throwable e) {
                                new Handler(Looper.getMainLooper()).post(new Runnable() {
                                    public void run() { toast(c, "Voice sample failed: " + e.getMessage()); }
                                });
                            }
                        }
                    }.start();
                }
            });
            listenBtn.setContentDescription(t(c, "Listen to ", "ಧ್ವನಿ ಕೇಳಿ ") + v);
            listenBtn.setTextSize(12);
            listenBtn.setPadding(dp(c, 10), dp(c, 6), dp(c, 10), dp(c, 6));
            row.addView(listenBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            box.addView(row);
        }

        ScrollView sv = new ScrollView(c);
        sv.addView(box);
        try {
            AlertDialog dlg = new AlertDialog.Builder(c)
                    .setTitle(t(c, "Select Voice", "ಧ್ವನಿ ಆಯ್ಕೆಮಾಡಿ"))
                    .setView(sv)
                    .setNegativeButton(t(c, "Close", "ಕ್ಲೋಸ್"), null)
                    .create();
            if (!(c instanceof Activity) && dlg.getWindow() != null) {
                dlg.getWindow().setType(Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE);
            }
            dlg.show();
        } catch (Throwable e) {
            toast(c, t(c, "Open Voice Settings in app to change voice", "ಧ್ವನಿ ಬದಲಿಸಲು ಆ್ಯಪ್ ಸೆಟ್ಟಿಂಗ್ಸ್ ತೆರೆಯಿರಿ"));
        }
    }

    // =========================================================================
    // Universal Save to TXT (Internal Storage + SAF / MediaStore Downloads)
    // =========================================================================

    static File saveTxtInternal(Context c, String baseName, String text) {
        try {
            File dir = new File(c.getFilesDir(), "saved_txt");
            if (!dir.exists()) dir.mkdirs();
            String safe = sanitizeFileName(baseName);
            if (!safe.toLowerCase().endsWith(".txt")) safe += ".txt";
            File f = new File(dir, safe);
            FileOutputStream fos = new FileOutputStream(f);
            fos.write(text.getBytes("UTF-8"));
            fos.flush();
            fos.close();
            return f;
        } catch (Throwable e) {
            return null;
        }
    }

    static void saveTxtWithSaf(Activity a, String fileName, String text) {
        if (text == null || text.trim().length() == 0) {
            toast(a, t(a, "Nothing to save", "ಸೇವ್ ಮಾಡಲು ಟೆಕ್ಸ್ಟ್ ಇಲ್ಲ"));
            return;
        }
        String safeName = sanitizeFileName(fileName);
        if (!safeName.toLowerCase().endsWith(".txt")) safeName += ".txt";
        // Always save a copy in internal storage immediately!
        saveTxtInternal(a, safeName, text);
        pendingSaveText = text;
        pendingSaveName = safeName;
        try {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_TITLE, safeName);
            a.startActivityForResult(intent, REQ_SAVE_TXT);
        } catch (Throwable e) {
            saveTxtToDownloads(a, safeName, text);
            pendingSaveText = null;
        }
    }

    static void onSafResult(Context c, Uri uri) {
        String text = pendingSaveText;
        String name = pendingSaveName;
        pendingSaveText = null;
        pendingSaveName = null;
        if (uri == null || text == null) return;
        try {
            OutputStream out = c.getContentResolver().openOutputStream(uri);
            if (out == null) throw new IOException("Cannot open destination");
            out.write(text.getBytes("UTF-8"));
            out.flush();
            out.close();
            String savedMsg = t(c,
                    "TXT file downloaded and saved in " + (name == null ? "selected folder" : name),
                    "TXT ಫೈಲ್ ಡೌನ್‌ಲೋಡ್ ಆಗಿದೆ ಮತ್ತು ಸೇವ್ ಆಗಿದೆ: " + (name == null ? "ಆಯ್ಕೆ ಮಾಡಿದ ಫೋಲ್ಡರ್" : name));
            toast(c, savedMsg);
            speakAnnouncement(c, savedMsg);
        } catch (Throwable e) {
            if (name != null) saveTxtToDownloads(c, name, text);
            else toast(c, t(c, "Save failed: ", "ಸೇವ್ ವಿಫಲವಾಗಿದೆ: ") + e.getMessage());
        }
    }

    static void saveTxtToDownloads(Context c, String fileName, String text) {
        if (text == null || text.trim().length() == 0) {
            toast(c, t(c, "Nothing to save", "ಸೇವ್ ಮಾಡಲು ಟೆಕ್ಸ್ಟ್ ಇಲ್ಲ"));
            return;
        }
        String safe = sanitizeFileName(fileName);
        if (!safe.toLowerCase().endsWith(".txt")) safe += ".txt";
        saveTxtInternal(c, safe, text);
        try {
            saveBytesToDownloads(c, safe, "text/plain", text.getBytes("UTF-8"));
            String screenMsg = t(c,
                    "TXT file downloaded and saved in Downloads/TechVision folder: " + safe,
                    "TXT ಫೈಲ್ ಡೌನ್‌ಲೋಡ್ ಆಗಿದೆ. ಫೋಲ್ಡರ್: Downloads/TechVision/" + safe);
            String ttsMsg = t(c,
                    "TXT file downloaded and saved in Downloads TechVision folder",
                    "TXT ಫೈಲ್ ಡೌನ್‌ಲೋಡ್ ಆಗಿದೆ ಮತ್ತು Downloads TechVision ಫೋಲ್ಡರ್‌ನಲ್ಲಿ ಸೇವ್ ಆಗಿದೆ");
            toast(c, screenMsg);
            speakAnnouncement(c, ttsMsg);
        } catch (Throwable e) {
            String msg = t(c,
                    "TXT file saved in internal storage folder: " + safe,
                    "TXT ಫೈಲ್ ಇಂಟರ್ನಲ್ ಸ್ಟೋರೇಜ್‌ನಲ್ಲಿ ಸೇವ್ ಆಗಿದೆ: " + safe);
            toast(c, msg);
            speakAnnouncement(c, msg);
        }
    }

    static Uri saveBytesToDownloads(Context c, String displayName, String mimeType, byte[] data) throws IOException {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mimeType);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/TechVision");
            Uri uri = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IOException("MediaStore insert returned null");
            OutputStream out = c.getContentResolver().openOutputStream(uri);
            if (out == null) throw new IOException("Cannot open MediaStore stream");
            out.write(data);
            out.flush();
            out.close();
            return uri;
        } else {
            File dir = c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) dir = c.getFilesDir();
            File sub = new File(dir, "TechVision");
            if (!sub.exists()) sub.mkdirs();
            File f = new File(sub, displayName);
            FileOutputStream out = new FileOutputStream(f);
            out.write(data);
            out.flush();
            out.close();
            return Uri.fromFile(f);
        }
    }

    static String saveImageToPictures(Context c, String displayName, byte[] jpegData) throws IOException {
        String safe = sanitizeFileName(displayName);
        if (!safe.toLowerCase().endsWith(".jpg")) safe += ".jpg";
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, safe);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/TechVision");
            Uri uri = c.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IOException("MediaStore image insert returned null");
            OutputStream out = c.getContentResolver().openOutputStream(uri);
            if (out == null) throw new IOException("Cannot open image stream");
            out.write(jpegData);
            out.flush();
            out.close();
            return "Pictures/TechVision/" + safe;
        } else {
            File dir = c.getExternalFilesDir(Environment.DIRECTORY_PICTURES);
            if (dir == null) dir = c.getFilesDir();
            File sub = new File(dir, "TechVision");
            if (!sub.exists()) sub.mkdirs();
            File f = new File(sub, safe);
            FileOutputStream out = new FileOutputStream(f);
            out.write(jpegData);
            out.flush();
            out.close();
            return f.getAbsolutePath();
        }
    }

    static void saveFileToDownloads(Context c, File src, String displayName, String mimeType) throws IOException {
        FileInputStream in = new FileInputStream(src);
        byte[] data = Tools.bytes(in);
        saveBytesToDownloads(c, displayName, mimeType, data);
    }

    static String sanitizeFileName(String raw) {
        if (raw == null || raw.trim().length() == 0) return "TechVision_" + System.currentTimeMillis();
        String s = raw.trim().replaceAll("[\\\\/:*?\"<>|\\r\\n]+", "_");
        if (s.length() > 72) s = s.substring(0, 72);
        return s.length() == 0 ? "TechVision_" + System.currentTimeMillis() : s;
    }

    // =========================================================================
    // Universal Save to Audio (selected Gemini Voice first, TTS fallback)
    // =========================================================================

    interface AudioSaveCallback {
        void onSaved(String fileName);
        void onError(String message);
    }

    static byte[] fetchGeminiTtsPcm(String apiKey, String text, String voiceName) throws Exception {
        String v = (voiceName == null || voiceName.length() == 0 || "Device TTS".equals(voiceName)) ? "Aoede" : voiceName;
        JSONObject body = new JSONObject()
                .put("contents", new JSONArray().put(new JSONObject().put("parts",
                        new JSONArray().put(new JSONObject().put("text", text)))))
                .put("generationConfig", new JSONObject()
                        .put("temperature", 1.0)
                        .put("responseModalities", new JSONArray().put("AUDIO"))
                        .put("speechConfig", new JSONObject()
                                .put("voiceConfig", new JSONObject()
                                        .put("prebuiltVoiceConfig", new JSONObject().put("voiceName", v)))));
        String[] ttsModels = {"gemini-3.8-flash-tts", "gemini-3.8-flash-lite-tts", "gemini-2.5-flash-preview-tts"};
        Exception last = null;
        for (String model : ttsModels) {
            HttpURLConnection c = null;
            try {
                c = AiProxy.open(VaApp.context(), model, 10000, 25000);
                AiProxy.write(c, body.toString().getBytes("UTF-8"));
                int code = AiProxy.checkStatus(VaApp.context(), c);
                if (code == 429 || code == 402) throw new IOException("HTTP " + code);
                if (code != 200) throw new IOException("HTTP " + code);
                String resp = new String(Tools.bytes(c.getInputStream()), "UTF-8");
                String b64 = new JSONObject(resp).getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
                        .getJSONObject("inlineData").getString("data");
                byte[] pcm = Base64.decode(b64, Base64.DEFAULT);
                OfflineVoiceEngine.applyGainAndLimit(pcm, 1.15f);
                return pcm;
            } catch (Exception e) {
                last = e;
                String em = String.valueOf(e.getMessage());
                if (FlavorConfig.USE_PLAY_BYOK && (em.contains("HTTP 429") || em.contains("HTTP 402"))) break;
            } finally {
                if (c != null) try { c.disconnect(); } catch (Throwable ignored) { }
            }
        }
        throw last != null ? last : new IOException("Voice stream unavailable");
    }

    static void writeWavFile(File f, byte[] pcm24kMono16) throws IOException {
        OutputStream w = new BufferedOutputStream(new FileOutputStream(f));
        w.write("RIFF".getBytes());
        writeLe32Stream(w, 36 + pcm24kMono16.length);
        w.write("WAVEfmt ".getBytes());
        writeLe32Stream(w, 16);
        writeLe16Stream(w, 1);
        writeLe16Stream(w, 1);
        writeLe32Stream(w, 24000);
        writeLe32Stream(w, 48000);
        writeLe16Stream(w, 2);
        writeLe16Stream(w, 16);
        w.write("data".getBytes());
        writeLe32Stream(w, pcm24kMono16.length);
        w.write(pcm24kMono16);
        w.flush();
        w.close();
    }

    private static void writeLe32Stream(OutputStream o, int v) throws IOException {
        o.write(v & 0xFF); o.write((v >> 8) & 0xFF); o.write((v >> 16) & 0xFF); o.write((v >> 24) & 0xFF);
    }

    private static void writeLe16Stream(OutputStream o, int v) throws IOException {
        o.write(v & 0xFF); o.write((v >> 8) & 0xFF);
    }

    /**
     * Saves audio in the user's selected voice (Gemini Voice WAV saved to internal storage + Downloads).
     * Automatically falls back to Android TextToSpeech.synthesizeToFile() if Device TTS is selected or Gemini fails.
     */
    static void synthesizeAndSaveAudio(final Context c, final String text, final String baseName, final AudioSaveCallback cb) {
        if (text == null || text.trim().length() == 0) {
            if (cb != null) cb.onError(t(c, "No text to save", "ಸೇವ್ ಮಾಡಲು ಟೆಕ್ಸ್ಟ್ ಇಲ್ಲ"));
            return;
        }
        final Context appCtx = c.getApplicationContext();
        final String voice = selectedVoice(appCtx);
        final String key = appCtx.getSharedPreferences("va", Context.MODE_PRIVATE).getString("key", "");
        final String safeName = sanitizeFileName(baseName) + ".wav";

        toast(appCtx, t(appCtx, "Saving audio (" + voice + ")...", "ಆಡಿಯೋ ಸೇವ್ ಆಗುತ್ತಿದೆ (" + voice + ")..."));

        if (LicenseManager.hasProAccess(appCtx) && !"Device TTS".equals(voice)) {
            new Thread("TV_AudioExport") {
                public void run() {
                    try {
                        List<String> parts = splitForTts(text, 1600);
                        ByteArrayOutputStream all = new ByteArrayOutputStream();
                        for (String p : parts) {
                            byte[] pcm = null;
                            Throwable last = null;
                            for (int attempt = 0; attempt < 2 && pcm == null; attempt++) {
                                try {
                                    pcm = fetchGeminiTtsPcm(key, p, voice);
                                } catch (Throwable e) {
                                    last = e;
                                    try { Thread.sleep(350); } catch (InterruptedException ignored) { }
                                }
                            }
                            if (pcm == null) throw (last != null ? last : new IOException("Voice export failed"));
                            all.write(pcm);
                        }
                        File dir = new File(appCtx.getFilesDir(), "saved_audio");
                        if (!dir.exists()) dir.mkdirs();
                        File internal = new File(dir, safeName);
                        writeWavFile(internal, all.toByteArray());
                        try { saveFileToDownloads(appCtx, internal, safeName, "audio/wav"); } catch (Throwable ignored) { }
                        MAIN.post(new Runnable() {
                            public void run() {
                                String msg = t(appCtx,
                                        "Audio saved in Downloads/TechVision: " + safeName,
                                        "ಆಡಿಯೋ Downloads/TechVision ಫೋಲ್ಡರ್‌ನಲ್ಲಿ ಸೇವ್ ಆಗಿದೆ: " + safeName);
                                toast(appCtx, msg);
                                if (cb != null) cb.onSaved(safeName);
                            }
                        });
                    } catch (final Throwable e) {
                        MAIN.post(new Runnable() {
                            public void run() {
                                String err = t(appCtx,
                                        "Audio download failed. Please check internet connection.",
                                        "ಆಡಿಯೋ ಡೌನ್‌ಲೋಡ್ ವಿಫಲವಾಗಿದೆ. ಇಂಟರ್ನೆಟ್ ಪರಿಶೀಲಿಸಿ.");
                                toast(appCtx, err);
                                if (cb != null) cb.onError(err);
                            }
                        });
                    }
                }
            }.start();
        } else {
            synthesizeWithDeviceTts(appCtx, text, safeName, cb);
        }
    }

    private static void synthesizeWithDeviceTts(final Context appCtx, final String text, final String safeName, final AudioSaveCallback cb) {
        final List<String> parts = splitForTts(text, 3500);
        final TextToSpeech[] holder = new TextToSpeech[1];
        holder[0] = new TextToSpeech(appCtx, new TextToSpeech.OnInitListener() {
            public void onInit(int status) {
                final TextToSpeech tts = holder[0];
                if (status != TextToSpeech.SUCCESS) {
                    MAIN.post(new Runnable() {
                        public void run() { if (cb != null) cb.onError(t(appCtx, "TTS unavailable", "TTS ಲಭ್ಯವಿಲ್ಲ")); }
                    });
                    return;
                }
                try {
                    tts.setLanguage(locale(appCtx));
                    final File outDir = new File(appCtx.getCacheDir(), "tts_export_" + System.currentTimeMillis());
                    outDir.mkdirs();
                    final List<File> wavParts = new ArrayList<File>();
                    final int[] nextIdx = {0};
                    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        public void onStart(String id) { }
                        public void onError(String id) {
                            cleanup(outDir);
                            try { tts.shutdown(); } catch (Throwable ignored) { }
                            MAIN.post(new Runnable() {
                                public void run() { if (cb != null) cb.onError(t(appCtx, "Audio synthesis failed", "ಆಡಿಯೋ ರಚನೆ ವಿಫಲವಾಗಿದೆ")); }
                            });
                        }
                        public void onDone(String id) {
                            if (nextIdx[0] < parts.size()) {
                                int idx = nextIdx[0]++;
                                File f = new File(outDir, "p_" + idx + ".wav");
                                wavParts.add(f);
                                int res = tts.synthesizeToFile(parts.get(idx), new Bundle(), f, "syn_" + idx);
                                if (res != TextToSpeech.SUCCESS) onError("syn_" + idx);
                                return;
                            }
                            try {
                                File internalDir = new File(appCtx.getFilesDir(), "saved_audio");
                                if (!internalDir.exists()) internalDir.mkdirs();
                                File dest = new File(internalDir, safeName);
                                if (wavParts.size() == 1) {
                                    FileInputStream in = new FileInputStream(wavParts.get(0));
                                    FileOutputStream fos = new FileOutputStream(dest);
                                    fos.write(Tools.bytes(in));
                                    fos.close();
                                } else {
                                    mergeWavFiles(wavParts, dest);
                                }
                                try { saveFileToDownloads(appCtx, dest, safeName, "audio/wav"); } catch (Throwable ignored) { }
                                cleanup(outDir);
                                tts.shutdown();
                                MAIN.post(new Runnable() {
                                    public void run() {
                                        toast(appCtx, t(appCtx, "Audio saved: ", "ಆಡಿಯೋ ಸೇವ್ ಆಗಿದೆ: ") + safeName);
                                        if (cb != null) cb.onSaved(safeName);
                                    }
                                });
                            } catch (final Throwable e) {
                                cleanup(outDir);
                                try { tts.shutdown(); } catch (Throwable ignored) { }
                                MAIN.post(new Runnable() {
                                    public void run() { if (cb != null) cb.onError(String.valueOf(e.getMessage())); }
                                });
                            }
                        }
                    });
                    int idx = nextIdx[0]++;
                    File f0 = new File(outDir, "p_" + idx + ".wav");
                    wavParts.add(f0);
                    int r = tts.synthesizeToFile(parts.get(idx), new Bundle(), f0, "syn_" + idx);
                    if (r != TextToSpeech.SUCCESS) {
                        cleanup(outDir);
                        tts.shutdown();
                        if (cb != null) cb.onError(t(appCtx, "synthesizeToFile failed", "ಆಡಿಯೋ ರಚನೆ ವಿಫಲವಾಗಿದೆ"));
                    }
                } catch (final Throwable e) {
                    try { tts.shutdown(); } catch (Throwable ignored) { }
                    MAIN.post(new Runnable() {
                        public void run() { if (cb != null) cb.onError(String.valueOf(e.getMessage())); }
                    });
                }
            }
        });
    }

    static List<String> splitForTts(String text, int maxLen) {
        List<String> out = new ArrayList<String>();
        String t = text.trim();
        for (int at = 0; at < t.length(); ) {
            int end = Math.min(t.length(), at + maxLen);
            if (end < t.length()) {
                int cut = Math.max(t.lastIndexOf('\n', end), Math.max(t.lastIndexOf(". ", end), t.lastIndexOf("। ", end)));
                if (cut <= at) cut = t.lastIndexOf(' ', end);
                if (cut > at) end = cut + 1;
            }
            String s = t.substring(at, end).trim();
            if (s.length() > 0) out.add(s);
            at = end;
        }
        if (out.isEmpty()) out.add(t);
        return out;
    }

    private static void mergeWavFiles(List<File> files, File out) throws IOException {
        if (files.isEmpty()) return;
        byte[] header = new byte[44];
        ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        boolean gotHeader = false;
        for (File f : files) {
            if (!f.exists() || f.length() <= 44) continue;
            FileInputStream in = new FileInputStream(f);
            byte[] h = new byte[44];
            if (in.read(h) == 44) {
                if (!gotHeader) { System.arraycopy(h, 0, header, 0, 44); gotHeader = true; }
                byte[] buf = new byte[8192];
                for (int r; (r = in.read(buf)) > 0; ) pcm.write(buf, 0, r);
            }
            in.close();
        }
        byte[] data = pcm.toByteArray();
        if (!gotHeader) throw new IOException("No valid WAV audio generated");
        writeLe32(header, 4, data.length + 36);
        writeLe32(header, 40, data.length);
        FileOutputStream fos = new FileOutputStream(out);
        fos.write(header);
        fos.write(data);
        fos.flush();
        fos.close();
    }

    private static void writeLe32(byte[] buf, int off, int val) {
        buf[off] = (byte) (val & 0xFF);
        buf[off + 1] = (byte) ((val >> 8) & 0xFF);
        buf[off + 2] = (byte) ((val >> 16) & 0xFF);
        buf[off + 3] = (byte) ((val >> 24) & 0xFF);
    }

    private static void cleanup(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] children = dir.listFiles();
        if (children != null) for (File c : children) c.delete();
        dir.delete();
    }

    static String dualColumnVisionPrompt(String language, String taskPrefix) {
        return taskPrefix + " Carefully inspect the visual layout FIRST. "
                + "If this image or page has TWO or more columns, split panels, side-by-side boxes, newspaper layout, tables, or distinct left/right sections: "
                + "DO NOT mix lines horizontally across columns! "
                + "Divide and separate each section cleanly with clear headings in " + language + " "
                + "(for example: \"--- Section 1 (Left Column) ---\" then read ALL of Section 1 completely from top to bottom, "
                + "followed by \"--- Section 2 (Right Column) ---\" and read ALL of Section 2 completely from top to bottom; in Kannada use \"--- ವಿಭಾಗ 1 (ಎಡ ಭಾಗ) ---\" and \"--- ವಿಭಾಗ 2 (ಬಲ ಭಾಗ) ---\"). "
                + "If it is a single column, extract cleanly in natural reading order. Start directly with the content — do not add introductory sentences or markdown code block fences. Reply in " + language + ". Do not skip content.";
    }
}
