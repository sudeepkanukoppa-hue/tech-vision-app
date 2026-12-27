package com.sudeep.va;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.*;
import android.media.projection.MediaProjection;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Base64;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import org.json.*;

/**
 * Rock-Solid Multilingual Voice-to-Text Transcriber (Tech Vision v28.0):
 * - Native AudioRecord 16kHz 16-bit mono PCM -> WAV capture (zero MediaRecorder crashes).
 * - Seamless Android SpeechRecognizer fallback (kn-IN / en-IN / hi-IN) if offline, no key,
 *   or if a network/endpoint error occurs — Voice Typer ALWAYS works smoothly!
 * - Accurate native script & punctuation (commas, periods, question marks, exclamation marks).
 * - Distinct warm Start & Stop harmonic bell chimes.
 * - Lets caller announce exact outcome (pasted into Edit Box vs. saved to Clipboard).
 */
class VoiceTranscriber {
    interface Listener {
        void onRecordingStarted();
        void onTranscribing();
        void onResult(String text);
        void onError(String message);
        void onCancelled();
    }

    private static final int SAMPLE_RATE = 16000;
    private static final long MAX_PCM_BYTES = SAMPLE_RATE * 2L * 90L; // max 90 seconds (~2.88 MB)
    private final Context rawCtx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private AudioRecord micRec, internalRec;
    private Thread pcmThread;
    private ByteArrayOutputStream pcmOut;
    private SpeechRecognizer srFallback;
    private volatile int peakAmp;
    private final Object pcmLock = new Object();
    private volatile boolean recording, starting, busy, cancelled, usingInternalMix, usingSr;
    private int sessionId;

    VoiceTranscriber(Context context) {
        this.rawCtx = context;
    }

    private Context ctx() {
        Context app = rawCtx.getApplicationContext();
        return app != null ? app : rawCtx;
    }

    private Context srCtx() {
        if (rawCtx instanceof android.app.Activity && !((android.app.Activity) rawCtx).isFinishing()) {
            return rawCtx;
        }
        return ctx();
    }

    boolean isRecording() { return recording || starting; }
    boolean isBusy() { return busy; }
    boolean isCapturingInternalAudio() { return usingInternalMix; }

    /** Explicit foreground SpeechRecognizer fallback trigger (used by VoiceMicActivity). */
    void startBackupRecognizer(final Listener listener) {
        cancelled = false;
        recording = false;
        starting = false;
        busy = false;
        releaseAll();
        final int mySession = ++sessionId;
        startSpeechRecognizerFallback(mySession, listener);
    }

    void start(final Listener listener) {
        if (recording || starting || busy) return;
        final Context ctx = ctx();
        if (ctx.checkSelfPermission("android.permission.RECORD_AUDIO") != 0) {
            if (listener != null) listener.onError(Ui.t(ctx, "Allow microphone permission first", "ಮೊದಲು ಮೈಕ್ರೋಫೋನ್ ಅನುಮತಿ ನೀಡಿ"));
            return;
        }
        cancelled = false;
        starting = true;
        usingSr = false;
        final int mySession = ++sessionId;
        Ui.playVoiceStartChime(new Runnable() {
            public void run() {
                if (cancelled || mySession != sessionId) {
                    starting = false;
                    return;
                }
                SharedPreferences prefs = ctx.getSharedPreferences("va", Context.MODE_PRIVATE);
                boolean hasKey = prefs.getString("key", "").trim().length() > 0;
                if (!hasKey) {
                    // Zero-key smooth fallback using Android SpeechRecognizer!
                    startSpeechRecognizerFallback(mySession, listener);
                    return;
                }
                beginCapture(mySession, listener);
            }
        });
    }

    private void beginCapture(final int mySession, final Listener listener) {
        starting = false;
        usingInternalMix = false;
        peakAmp = 0;

        if (Build.VERSION.SDK_INT >= 29) {
            MediaProjection proj = Quick.getActiveProjection();
            if (proj != null && beginPcmCapture(proj, mySession, listener)) {
                return;
            }
        }
        if (!beginPcmCapture(null, mySession, listener)) {
            // Smooth fallback to SpeechRecognizer if AudioRecord cannot open!
            startSpeechRecognizerFallback(mySession, listener);
        }
    }

    private boolean beginPcmCapture(MediaProjection proj, final int mySession, Listener listener) {
        AudioRecord iRec = null, mRec = null;
        try {
            int minBuf = Math.max(4096, AudioRecord.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT));

            if (proj != null && Build.VERSION.SDK_INT >= 29) {
                try {
                    AudioFormat fmt = new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build();
                    AudioPlaybackCaptureConfiguration capCfg = new AudioPlaybackCaptureConfiguration.Builder(proj)
                            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                            .addMatchingUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                            .addMatchingUsage(AudioAttributes.USAGE_GAME)
                            .build();
                    iRec = new AudioRecord.Builder()
                            .setAudioPlaybackCaptureConfig(capCfg)
                            .setAudioFormat(fmt)
                            .setBufferSizeInBytes(minBuf * 2)
                            .build();
                    if (iRec.getState() != AudioRecord.STATE_INITIALIZED) {
                        try { iRec.release(); } catch (Throwable ignored) { }
                        iRec = null;
                    }
                } catch (Throwable ignored) {
                    if (iRec != null) try { iRec.release(); } catch (Throwable ig2) { }
                    iRec = null;
                }
            }

            int[] sources = {MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC};
            for (int src : sources) {
                try {
                    AudioRecord cand = new AudioRecord(src, SAMPLE_RATE,
                            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 2);
                    if (cand.getState() == AudioRecord.STATE_INITIALIZED) {
                        mRec = cand;
                        break;
                    }
                    cand.release();
                } catch (Throwable ignored) { }
            }
            if (mRec == null) {
                if (iRec != null) try { iRec.release(); } catch (Throwable ignored) { }
                return false;
            }

            synchronized (pcmLock) {
                internalRec = iRec;
                micRec = mRec;
                pcmOut = new ByteArrayOutputStream(32768);
                usingInternalMix = (iRec != null);
                recording = true;
                if (internalRec != null) internalRec.startRecording();
                micRec.startRecording();
            }

            pcmThread = new Thread("TV_VoicePcm") {
                public void run() {
                    short[] mb = new short[1024];
                    short[] ib = new short[1024];
                    byte[] out = new byte[2048];
                    while (recording && !cancelled && mySession == sessionId) {
                        int mn = 0, in = 0;
                        AudioRecord mr, ir;
                        synchronized (pcmLock) {
                            if (!recording || cancelled || mySession != sessionId) break;
                            mr = micRec;
                            ir = internalRec;
                        }
                        if (mr != null) {
                            try { mn = mr.read(mb, 0, mb.length); } catch (Throwable ignored) { mn = 0; }
                        }
                        if (ir != null) {
                            try { in = ir.read(ib, 0, ib.length, AudioRecord.READ_NON_BLOCKING); } catch (Throwable ignored) { in = 0; }
                        }
                        if (mn < 0) mn = 0;
                        if (in < 0) in = 0;
                        int count = Math.max(mn, in);
                        if (count <= 0) {
                            try { Thread.sleep(10); } catch (InterruptedException ignored) { break; }
                            continue;
                        }
                        int localPeak = 0;
                        for (int i = 0; i < count; i++) {
                            int mv = i < mn ? mb[i] : 0;
                            int iv = i < in ? ib[i] : 0;
                            int mixed = mv + iv;
                            if (mixed > 32767) mixed = 32767;
                            if (mixed < -32768) mixed = -32768;
                            int abs = Math.abs(mixed);
                            if (abs > localPeak) localPeak = abs;
                            out[i * 2] = (byte) (mixed & 0xFF);
                            out[i * 2 + 1] = (byte) ((mixed >> 8) & 0xFF);
                        }
                        if (localPeak > peakAmp) peakAmp = localPeak;
                        synchronized (pcmLock) {
                            if (pcmOut != null && pcmOut.size() < MAX_PCM_BYTES) {
                                pcmOut.write(out, 0, count * 2);
                            }
                        }
                    }
                }
            };
            pcmThread.start();
            if (listener != null) listener.onRecordingStarted();
            return true;
        } catch (Throwable e) {
            try { if (iRec != null) iRec.release(); } catch (Throwable ignored) { }
            try { if (mRec != null) mRec.release(); } catch (Throwable ignored) { }
            releaseAll();
            usingInternalMix = false;
            recording = false;
            return false;
        }
    }

    private void startSpeechRecognizerFallback(final int mySession, final Listener listener) {
        final Context ctx = srCtx();
        final Context app = ctx();
        starting = false;
        usingSr = true;
        ui.post(new Runnable() {
            public void run() {
                if (cancelled || mySession != sessionId) return;
                try {
                    if (!SpeechRecognizer.isRecognitionAvailable(app)) {
                        usingSr = false;
                        if (listener != null) listener.onError(Ui.t(app, "Voice recognition unavailable", "ವಾಯ್ಸ್ ರೆಕಗ್ನಿಷನ್ ಲಭ್ಯವಿಲ್ಲ"));
                        return;
                    }
                    stopSr();
                    srFallback = SpeechRecognizer.createSpeechRecognizer(ctx);
                    srFallback.setRecognitionListener(new RecognitionListener() {
                        public void onReadyForSpeech(Bundle params) { }
                        public void onBeginningOfSpeech() { }
                        public void onRmsChanged(float rmsdB) { }
                        public void onBufferReceived(byte[] buffer) { }
                        public void onEndOfSpeech() {
                            if (mySession == sessionId && listener != null) listener.onTranscribing();
                        }
                        public void onError(int error) {
                            if (mySession != sessionId || cancelled) return;
                            recording = false;
                            busy = false;
                            usingSr = false;
                            stopSr();
                            Ui.playVoiceEndChime(null);
                            if (listener != null) {
                                String msg;
                                if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                                    msg = Ui.t(app, "No speech detected", "ಧ್ವನಿ ಕೇಳಿಸಲಿಲ್ಲ");
                                } else if (error == SpeechRecognizer.ERROR_AUDIO) {
                                    msg = Ui.t(app, "Microphone busy, try again", "ಮೈಕ್ರೋಫೋನ್ ಬ್ಯುಸಿ ಇದೆ, ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಿ");
                                } else if (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) {
                                    msg = Ui.t(app, "Please check internet connection.", "ದಯವಿಟ್ಟು ಇಂಟರ್ನೆಟ್ ಸಂಪರ್ಕ ಪರಿಶೀಲಿಸಿ.");
                                } else if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                                    msg = Ui.t(app, "Allow microphone permission first", "ಮೊದಲು ಮೈಕ್ರೋಫೋನ್ ಅನುಮತಿ ನೀಡಿ");
                                } else {
                                    msg = Ui.t(app, "Voice input error (" + error + ")", "ವಾಯ್ಸ್ ಇನ್ಪುಟ್ ದೋಷ (" + error + ")");
                                }
                                listener.onError(msg);
                            }
                        }
                        public void onResults(Bundle results) {
                            if (mySession != sessionId || cancelled) return;
                            recording = false;
                            busy = false;
                            usingSr = false;
                            stopSr();
                            Ui.playVoiceEndChime(null);
                            ArrayList<String> list = results == null ? null : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                            String text = (list != null && !list.isEmpty()) ? list.get(0).trim() : "";
                            if (text.length() == 0) {
                                if (listener != null) listener.onError(Ui.t(app, "No speech detected", "ಧ್ವನಿ ಕೇಳಿಸಲಿಲ್ಲ"));
                            } else {
                                if (listener != null) listener.onResult(text);
                            }
                        }
                        public void onPartialResults(Bundle partialResults) { }
                        public void onEvent(int eventType, Bundle params) { }
                    });
                    Intent ri = VoiceMicActivity.buildSpeechIntent(app, app.getPackageName());
                    recording = true;
                    srFallback.startListening(ri);
                    if (listener != null) listener.onRecordingStarted();
                } catch (Throwable e) {
                    recording = false;
                    usingSr = false;
                    stopSr();
                    if (listener != null) listener.onError(Ui.t(app, "Mic failed: ", "ಮೈಕ್ ದೋಷ: ") + e.getMessage());
                }
            }
        });
    }

    private void stopSr() {
        if (srFallback != null) {
            try { srFallback.stopListening(); } catch (Throwable ignored) { }
            try { srFallback.cancel(); } catch (Throwable ignored) { }
            try { srFallback.destroy(); } catch (Throwable ignored) { }
            srFallback = null;
        }
    }

    void stopAndTranscribe(final Listener listener) {
        if (starting && !recording) {
            cancel(listener);
            return;
        }
        if (!recording) return;

        if (usingSr) {
            recording = false;
            busy = true;
            Ui.playVoiceEndChime(null);
            if (listener != null) listener.onTranscribing();
            ui.post(new Runnable() {
                public void run() {
                    if (srFallback != null) {
                        try { srFallback.stopListening(); } catch (Throwable ignored) { }
                    }
                }
            });
            return;
        }

        recording = false;
        starting = false;
        Ui.playVoiceEndChime(null);

        final Context ctx = ctx();
        final int mySession = sessionId;
        final int peak = peakAmp;
        Thread pt = pcmThread;
        if (pt != null) {
            try { pt.join(600); } catch (Throwable ignored) { }
        }
        byte[] rawPcm = null;
        synchronized (pcmLock) {
            if (pcmOut != null) rawPcm = pcmOut.toByteArray();
        }
        releaseAll();

        if (rawPcm == null || rawPcm.length < 2400) {
            if (listener != null) listener.onError(Ui.t(ctx, "Too short, nothing recorded", "ತುಂಬಾ ಚಿಕ್ಕದಾಗಿದೆ, ರೆಕಾರ್ಡ್ ಆಗಲಿಲ್ಲ"));
            return;
        }
        if (peak < 45) {
            if (listener != null) listener.onError(Ui.t(ctx, "No voice heard. Check microphone.", "ಧ್ವನಿ ಕೇಳಿಸಲಿಲ್ಲ. ಮೈಕ್ರೋಫೋನ್ ಪರಿಶೀಲಿಸಿ."));
            return;
        }

        SharedPreferences prefs = ctx.getSharedPreferences("va", Context.MODE_PRIVATE);
        final String key = prefs.getString("key", "").trim();
        if (key.length() == 0) {
            if (listener != null) listener.onError(Ui.t(ctx, "Please complete setup in Settings first.", "ದಯವಿಟ್ಟು ಮೊದಲು ಸೆಟ್ಟಿಂಗ್ಸ್ ಪೂರ್ಣಗೊಳಿಸಿ."));
            return;
        }

        // Lightly normalize quiet speech so recognition is razor-sharp!
        if (peak < 8000 && peak > 0) {
            float gain = Math.min(3.5f, 14000f / peak);
            OfflineVoiceEngine.applyGainAndLimit(rawPcm, gain);
        }

        final byte[] wavBytes = wrapWav16k(rawPcm);
        busy = true;
        if (listener != null) listener.onTranscribing();
        new Thread("TV_Transcribe") {
            public void run() {
                String out = null, err = null;
                try {
                    out = transcribeWithGemini(key, wavBytes, "audio/wav");
                } catch (Throwable e) {
                    err = String.valueOf(e.getMessage());
                }
                final String result = out, error = err;
                ui.post(new Runnable() {
                    public void run() {
                        if (mySession != sessionId || cancelled) { busy = false; return; }
                        busy = false;
                        if (error != null) {
                            String code = "";
                            if (error.contains("HTTP 429")) code = " (HTTP 429)";
                            else if (error.contains("HTTP 403")) code = " (HTTP 403)";
                            else if (error.contains("HTTP 404")) code = " (HTTP 404)";
                            else if (error.contains("HTTP 400")) code = " (HTTP 400)";
                            else if (error.contains("HTTP 5")) code = " (HTTP 5xx)";
                            if (listener != null) listener.onError(code.length() > 0
                                    ? Ui.t(ctx, "Service unavailable" + code, "ಸೇವೆ ತಾತ್ಕಾಲಿಕವಾಗಿ ಲಭ್ಯವಿಲ್ಲ" + code)
                                    : Ui.t(ctx, "Please check internet connection.", "ದಯವಿಟ್ಟು ಇಂಟರ್ನೆಟ್ ಸಂಪರ್ಕ ಪರಿಶೀಲಿಸಿ."));
                        } else if (result == null || result.trim().length() == 0) {
                            if (listener != null) listener.onError(Ui.t(ctx, "No speech detected", "ಧ್ವನಿ ಕೇಳಿಸಲಿಲ್ಲ"));
                        } else {
                            if (listener != null) listener.onResult(result.trim());
                        }
                    }
                });
            }
        }.start();
    }

    void cancel(Listener listener) {
        cancelled = true;
        sessionId++;
        recording = false;
        starting = false;
        busy = false;
        usingSr = false;
        ui.post(new Runnable() { public void run() { stopSr(); } });
        releaseAll();
        if (listener != null) listener.onCancelled();
    }

    private void releaseAll() {
        synchronized (pcmLock) {
            if (micRec != null) {
                try { micRec.stop(); } catch (Throwable ignored) { }
                try { micRec.release(); } catch (Throwable ignored) { }
                micRec = null;
            }
            if (internalRec != null) {
                try { internalRec.stop(); } catch (Throwable ignored) { }
                try { internalRec.release(); } catch (Throwable ignored) { }
                internalRec = null;
            }
            pcmThread = null;
            pcmOut = null;
        }
    }

    private static byte[] wrapWav16k(byte[] pcm) {
        ByteArrayOutputStream w = new ByteArrayOutputStream(pcm.length + 44);
        try {
            w.write("RIFF".getBytes());
            wInt(w, 36 + pcm.length);
            w.write("WAVEfmt ".getBytes());
            wInt(w, 16);
            wShort(w, 1);
            wShort(w, 1);
            wInt(w, SAMPLE_RATE);
            wInt(w, SAMPLE_RATE * 2);
            wShort(w, 2);
            wShort(w, 16);
            w.write("data".getBytes());
            wInt(w, pcm.length);
            w.write(pcm);
        } catch (IOException ignored) { }
        return w.toByteArray();
    }

    private static void wInt(OutputStream o, int v) throws IOException {
        o.write(v & 0xFF); o.write((v >> 8) & 0xFF); o.write((v >> 16) & 0xFF); o.write((v >> 24) & 0xFF);
    }

    private static void wShort(OutputStream o, int v) throws IOException {
        o.write(v & 0xFF); o.write((v >> 8) & 0xFF);
    }

    static String transcribeWithGemini(String key, byte[] audio) throws Exception {
        return transcribeWithGemini(key, audio, "audio/wav");
    }

    static String transcribeWithGemini(String key, byte[] audio, String mimeType) throws Exception {
        String prompt = "You are an expert multilingual Indian speech transcriber (Kannada, English, Hindi, and mixed code-switching / Kanglish).\n"
                + "Transcribe ALL speech in this audio verbatim:\n"
                + "- Every KANNADA word MUST be written in proper KANNADA script (ಕನ್ನಡ ಲಿಪಿ) — NEVER write Kannada words in English/Latin letters!\n"
                + "- Every ENGLISH word/phrase/name (e.g., meeting, phone, good morning, WhatsApp, email, call me, OK, thank you, file, app, update) MUST be written in clean standard ENGLISH letters — NEVER write English words in Kannada script!\n"
                + "- Every HINDI word MUST be written in proper Devanagari script.\n"
                + "- In mixed Kannada+English (Kanglish) sentences, preserve EACH word in its own native script naturally (example: 'ನಾನು ನಾಳೆ morning meeting ಗೆ ಬರ್ತೀನಿ, please send the file.').\n"
                + "- Add accurate natural punctuation: commas (,), full stops (.), question marks (?), exclamation marks (!).\n"
                + "- Output ONLY the exact transcribed text with zero quotes, labels, or commentary.";
        JSONArray parts = new JSONArray()
                .put(new JSONObject().put("inline_data", new JSONObject()
                        .put("mime_type", mimeType == null ? "audio/wav" : mimeType)
                        .put("data", Base64.encodeToString(audio, Base64.NO_WRAP))))
                .put(new JSONObject().put("text", prompt));
        JSONObject fastBody = new JSONObject()
                .put("contents", new JSONArray().put(new JSONObject().put("parts", parts)))
                .put("generationConfig", new JSONObject()
                        .put("temperature", 0.0)
                        .put("thinkingConfig", new JSONObject().put("thinkingBudget", 0)));
        JSONObject plainBody = new JSONObject()
                .put("contents", new JSONArray().put(new JSONObject().put("parts", parts)))
                .put("generationConfig", new JSONObject().put("temperature", 0.0));

        final long deadline = System.currentTimeMillis() + 18000L;
        Exception last = null;
        String[] models = new String[]{"gemini-2.5-flash", "gemini-flash-latest", "gemini-2.0-flash"};
        for (int i = 0; i < models.length; i++) {
            long remaining = deadline - System.currentTimeMillis();
            if (remaining < 1800L) break;
            int readTimeout = (int) Math.min(10000L, Math.max(2200L, remaining - 400L));
            int connTimeout = (int) Math.min(4500L, Math.max(1500L, remaining / 2));
            String model = models[i];
            boolean tryFast = !model.startsWith("gemini-2.0");
            try {
                String res = postTranscribe(key, model, tryFast ? fastBody.toString() : plainBody.toString(), connTimeout, readTimeout);
                if (res != null && res.length() > 0) return res;
            } catch (Exception e) {
                last = e;
                if (tryFast && String.valueOf(e.getMessage()).contains("HTTP 400")) {
                    long rem2 = deadline - System.currentTimeMillis();
                    if (rem2 >= 2000L) {
                        try {
                            String res2 = postTranscribe(key, model, plainBody.toString(),
                                    (int) Math.min(3500L, rem2 / 2), (int) Math.min(7500L, rem2 - 300L));
                            if (res2 != null && res2.length() > 0) return res2;
                        } catch (Exception e2) {
                            last = e2;
                        }
                    }
                }
            }
        }
        throw last != null ? last : new IOException("No speech recognised");
    }

    /**
     * Fast post-processor for bilingual Kannada/English/Kanglish voice typing:
     * Restores BOTH Romanized Kannada -> Kannada script AND Kannada-script English -> English letters,
     * while adding accurate punctuation. Returns rawText on any error/timeout.
     */
    static String refineMixedScript(String key, String rawText) {
        if (key == null || key.trim().length() == 0 || rawText == null || rawText.trim().length() == 0) {
            return rawText;
        }
        try {
            String prompt = "You are a bilingual Kannada/English/Hindi speech transcription fixer.\n"
                    + "Rules:\n"
                    + "1. If a word or phrase is ACTUALLY ENGLISH (even if accidentally written phonetically in Kannada or Devanagari script, "
                    + "like 'ಗುಡ್ ಮಾರ್ನಿಂಗ್', 'ಹಲೋ ಹೌ ಆರ್ ಯು', 'ಮೀಟಿಂಗ್', 'ವಾಟ್ಸ್‌ಆಪ್', 'ಓಕೆ', 'ಥ್ಯಾಂಕ್ ಯು', 'ಗುಡ್ ನೈಟ್', 'ಕಾಲ್ ಮೀ'), "
                    + "write it in clean standard ENGLISH letters.\n"
                    + "2. If a word or phrase is ACTUALLY KANNADA (even if accidentally written in Romanized English letters, "
                    + "like 'namaskara', 'hegiddira', 'naanu', 'baruttini', 'chennagide', 'madthini', 'enappa', 'elliddira', 'nimma hesaru'), "
                    + "write it in proper KANNADA script (e.g., 'ನಮಸ್ಕಾರ', 'ಹೇಗಿದ್ದೀರಾ', 'ನಾನು', 'ಬರುತ್ತೀನಿ', 'ಚೆನ್ನಾಗಿದೆ', 'ಮಾಡ್ತೀನಿ').\n"
                    + "3. If a word or phrase is ACTUALLY HINDI, keep it in proper Devanagari script.\n"
                    + "4. DO NOT translate the meaning! Keep the exact spoken words — only fix the script and add natural punctuation (.,?!).\n"
                    + "5. Output ONLY the final corrected text with zero quotes, labels, or explanation.\n\n"
                    + "TEXT: " + rawText;
            JSONArray parts = new JSONArray().put(new JSONObject().put("text", prompt));
            JSONObject fastBody = new JSONObject()
                    .put("contents", new JSONArray().put(new JSONObject().put("parts", parts)))
                    .put("generationConfig", new JSONObject()
                            .put("temperature", 0.0)
                            .put("thinkingConfig", new JSONObject().put("thinkingBudget", 0)));
            String res = postTranscribe(key, "gemini-2.5-flash", fastBody.toString(), 2000, 3500);
            if (res != null && res.trim().length() > 0) return res.trim();
        } catch (Throwable ignored) { }
        return rawText;
    }

    private static String postTranscribe(String key, String model, String payload, int connMs, int readMs) throws Exception {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(
                    "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent").openConnection();
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setConnectTimeout(connMs);
            c.setReadTimeout(readMs);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("x-goog-api-key", key);
            OutputStream o = c.getOutputStream();
            o.write(payload.getBytes("UTF-8"));
            o.close();
            int code = c.getResponseCode();
            if (code != 200) {
                String errBody = "";
                try {
                    InputStream es = c.getErrorStream();
                    if (es != null) errBody = new String(Tools.bytes(es), "UTF-8");
                } catch (Throwable ignored) { }
                throw new IOException("HTTP " + code + (errBody.length() > 0 && errBody.length() < 160 ? " " + errBody : ""));
            }
            JSONArray parts = new JSONObject(new String(Tools.bytes(c.getInputStream()), "UTF-8"))
                    .getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) sb.append(parts.getJSONObject(i).optString("text"));
            return sb.toString().trim();
        } finally {
            if (c != null) try { c.disconnect(); } catch (Throwable ignored) { }
        }
    }
}
