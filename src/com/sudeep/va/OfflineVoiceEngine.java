package com.sudeep.va;

import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import java.util.*;

/**
 * Clean Offline Multilingual Voice Engine (Tech Vision v28.0):
 * - Automatically detects Kannada (kn-IN), Hindi (hi-IN), or English (en-IN/en-US) script
 *   per sentence/paragraph and selects the highest-quality LOCAL/OFFLINE voice installed
 *   on the device (prefers non-network voices so PDF OCR reads smoothly with zero internet!).
 * - Includes clean PCM volume normalization & soft-limiter for distortion-free speaker clarity.
 * - Includes text verbalization cleaner (strips markdown/OCR artifacts before speaking).
 * - Zero third-party branding or external links.
 */
class OfflineVoiceEngine {
    interface Callback {
        void onStart();
        void onDone();
        void onError(String msg);
    }

    private final Context ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextToSpeech tts;
    private volatile boolean ready, initializing, shutdown;
    private volatile float rate = 1.0f;
    private final List<Runnable> pendingInit = new ArrayList<Runnable>();
    private Callback activeCb;
    private String activeUtteranceId = "";

    OfflineVoiceEngine(Context context) {
        this.ctx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        init();
    }

    private synchronized void init() {
        if (initializing || ready || shutdown) return;
        initializing = true;
        try {
            tts = new TextToSpeech(ctx, new TextToSpeech.OnInitListener() {
                public void onInit(int status) {
                    initializing = false;
                    if (status == TextToSpeech.SUCCESS && !shutdown) {
                        ready = true;
                        try {
                            if (Build.VERSION.SDK_INT >= 21) {
                                tts.setAudioAttributes(new AudioAttributes.Builder()
                                        .setUsage(AudioAttributes.USAGE_MEDIA)
                                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                        .build());
                            }
                            tts.setSpeechRate(rate);
                            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                                public void onStart(final String id) {
                                    if (!id.equals(activeUtteranceId)) return;
                                    final Callback cb = activeCb;
                                    if (cb != null) ui.post(new Runnable() { public void run() { cb.onStart(); } });
                                }
                                public void onDone(final String id) {
                                    if (!id.equals(activeUtteranceId)) return;
                                    final Callback cb = activeCb;
                                    if (cb != null) ui.post(new Runnable() { public void run() { cb.onDone(); } });
                                }
                                public void onError(final String id) {
                                    if (!id.equals(activeUtteranceId)) return;
                                    final Callback cb = activeCb;
                                    if (cb != null) ui.post(new Runnable() { public void run() { cb.onError("Offline voice error"); } });
                                }
                            });
                        } catch (Throwable ignored) { }
                        List<Runnable> run;
                        synchronized (OfflineVoiceEngine.this) {
                            run = new ArrayList<Runnable>(pendingInit);
                            pendingInit.clear();
                        }
                        for (Runnable r : run) ui.post(r);
                    }
                }
            });
        } catch (Throwable e) {
            initializing = false;
        }
    }

    boolean isReady() { return ready && tts != null; }

    void setRate(float r) {
        rate = Math.max(0.5f, Math.min(2.2f, r));
        if (ready && tts != null) {
            try { tts.setSpeechRate(rate); } catch (Throwable ignored) { }
        }
    }

    /** Detects best Locale from text script (Kannada > Hindi > fallback preference). */
    static Locale detectLocale(String text, String langPref) {
        if (text != null) {
            int kn = 0, hi = 0;
            for (int i = 0; i < text.length() && i < 600; i++) {
                char c = text.charAt(i);
                if (c >= 0x0C80 && c <= 0x0CFF) kn++;
                else if (c >= 0x0900 && c <= 0x097F) hi++;
            }
            if (kn >= 3) return new Locale("kn", "IN");
            if (hi >= 3) return new Locale("hi", "IN");
        }
        String p = langPref == null ? "" : langPref.toLowerCase(Locale.US);
        if (p.contains("kannada") || p.contains("kn")) return new Locale("kn", "IN");
        if (p.contains("hindi") || p.contains("hi")) return new Locale("hi", "IN");
        return new Locale("en", "IN");
    }

    /** Selects the highest-quality local offline voice matching targetLocale. */
    private void applyBestOfflineVoice(Locale target) {
        if (tts == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 21) {
                Set<Voice> voices = tts.getVoices();
                if (voices != null && !voices.isEmpty()) {
                    Voice best = null;
                    int bestScore = -1;
                    String wantLang = target.getLanguage();
                    String wantCountry = target.getCountry();
                    for (Voice v : voices) {
                        if (v == null || v.getLocale() == null) continue;
                        if (!wantLang.equalsIgnoreCase(v.getLocale().getLanguage())) continue;
                        int score = 0;
                        if (!v.isNetworkConnectionRequired()) score += 100; // strongly prefer offline!
                        if (wantCountry.equalsIgnoreCase(v.getLocale().getCountry())) score += 20;
                        score += v.getQuality();
                        if (score > bestScore) {
                            bestScore = score;
                            best = v;
                        }
                    }
                    if (best != null) {
                        tts.setVoice(best);
                        return;
                    }
                }
            }
            int res = tts.setLanguage(target);
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.setLanguage(new Locale("en", "IN"));
            }
        } catch (Throwable ignored) { }
    }

    void speak(final String rawText, final String langPref, final Callback cb) {
        final String text = cleanForSpeech(rawText);
        if (text.length() == 0) {
            if (cb != null) cb.onDone();
            return;
        }
        Runnable task = new Runnable() {
            public void run() {
                if (shutdown || tts == null || !ready) {
                    if (cb != null) cb.onError(Ui.t(ctx, "Offline voice unavailable", "ಆಫ್‌ಲೈನ್ ಧ್ವನಿ ಲಭ್ಯವಿಲ್ಲ"));
                    return;
                }
                stop();
                Locale target = detectLocale(text, langPref);
                applyBestOfflineVoice(target);
                tts.setSpeechRate(rate);
                activeCb = cb;
                activeUtteranceId = "tv_off_" + System.currentTimeMillis();
                Bundle params = new Bundle();
                params.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC);
                params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f);
                int r = tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, activeUtteranceId);
                if (r != TextToSpeech.SUCCESS && cb != null) {
                    cb.onError(Ui.t(ctx, "Could not start offline voice", "ಆಫ್‌ಲೈನ್ ಧ್ವನಿ ಪ್ರಾರಂಭವಾಗಲಿಲ್ಲ"));
                }
            }
        };
        if (ready) ui.post(task);
        else {
            synchronized (this) { pendingInit.add(task); }
            init();
        }
    }

    void stop() {
        activeUtteranceId = "";
        activeCb = null;
        if (tts != null) {
            try { tts.stop(); } catch (Throwable ignored) { }
        }
    }

    void shutdown() {
        shutdown = true;
        stop();
        if (tts != null) {
            try { tts.shutdown(); } catch (Throwable ignored) { }
            tts = null;
        }
        ready = false;
    }

    /** Opens Android's built-in TTS voice data installer so user can download Kannada offline voice pack once. */
    static void openVoiceDataInstaller(Context c) {
        try {
            Intent i = new Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Throwable e) {
            try {
                Intent s = new Intent("com.android.settings.TTS_SETTINGS");
                s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(s);
            } catch (Throwable ignored) { }
        }
    }

    /** Cleans markdown, URLs, and stray OCR border symbols so speech sounds crisp and natural. */
    static String cleanForSpeech(String raw) {
        if (raw == null) return "";
        String s = raw.replace("\r", " ")
                .replaceAll("---\\s*Page\\s*\\d+\\s*---", " ")
                .replaceAll("={3,}", " ")
                .replaceAll("\\*{1,3}", "")
                .replaceAll("[_`~|^\\\\]+", " ")
                .replaceAll("[ \\t]{2,}", " ")
                .trim();
        return s;
    }

    /**
     * PCM16 gain & soft-limiter (prevents clipping while making voice loud and crisp
     * on both phone speakers and earphones).
     */
    static void applyGainAndLimit(byte[] pcm16Le, float gain) {
        if (pcm16Le == null || pcm16Le.length < 2 || Math.abs(gain - 1.0f) < 0.02f) return;
        for (int i = 0; i + 1 < pcm16Le.length; i += 2) {
            int sample = (short) ((pcm16Le[i] & 0xFF) | ((pcm16Le[i + 1] & 0xFF) << 8));
            float scaled = sample * gain;
            if (scaled > 30000f) scaled = 30000f + (scaled - 30000f) * 0.2f;
            else if (scaled < -30000f) scaled = -30000f + (scaled + 30000f) * 0.2f;
            int out = Math.max(-32767, Math.min(32767, Math.round(scaled)));
            pcm16Le[i] = (byte) (out & 0xFF);
            pcm16Le[i + 1] = (byte) ((out >> 8) & 0xFF);
        }
    }
}
