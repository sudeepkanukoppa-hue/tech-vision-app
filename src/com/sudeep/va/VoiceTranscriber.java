package com.sudeep.va;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.*;
import android.media.projection.MediaProjection;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.*;

/**
 * Fast multilingual voice-to-text transcriber with automatic punctuation.
 * Tech Vision v17 enhancements:
 * - Distinct WhatsApp-style rising Start chime and falling End/Send chime.
 * - Android 10+ (API 29+) Internal Audio Recognition via AudioPlaybackCaptureConfiguration
 *   (captures WhatsApp voice messages / YouTube playback audio mixed with Microphone when
 *   MediaProjection is active!). Gracefully falls back to Mic-only AAC if unavailable.
 * - Plays ready notification chime + announces "Text is ready" when transcription completes.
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
    private final Context rawCtx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private MediaRecorder recorder;
    private AudioRecord micRec, internalRec;
    private Thread pcmThread;
    private ByteArrayOutputStream mixedPcm;
    private File audioFile;
    private String currentMime = "audio/aac";
    private final Object pcmLock = new Object();
    private volatile boolean recording, starting, busy, cancelled, usingInternalMix;
    private long recordingStartedAt;
    private int sessionId;

    VoiceTranscriber(Context context) {
        this.rawCtx = context;
    }

    private Context ctx() {
        Context app = rawCtx.getApplicationContext();
        return app != null ? app : rawCtx;
    }

    boolean isRecording() { return recording || starting; }
    boolean isBusy() { return busy; }
    boolean isCapturingInternalAudio() { return usingInternalMix; }

    void start(final Listener listener) {
        if (recording || starting || busy) return;
        Context ctx = ctx();
        if (ctx.checkSelfPermission("android.permission.RECORD_AUDIO") != 0) {
            if (listener != null) listener.onError(Ui.t(ctx, "Allow microphone permission first", "ಮೊದಲು ಮೈಕ್ರೋಫೋನ್ ಅನುಮತಿ ನೀಡಿ"));
            return;
        }
        SharedPreferences prefs = ctx.getSharedPreferences("va", Context.MODE_PRIVATE);
        if (prefs.getString("key", "").trim().length() == 0) {
            if (listener != null) listener.onError(Ui.t(ctx,
                    "Please complete setup in Settings first.",
                    "ದಯವಿಟ್ಟು ಮೊದಲು ಸೆಟ್ಟಿಂಗ್ಸ್ ಪೂರ್ಣಗೊಳಿಸಿ."));
            return;
        }
        cancelled = false;
        starting = true;
        final int mySession = ++sessionId;
        Ui.playVoiceStartChime(new Runnable() {
            public void run() {
                if (cancelled || mySession != sessionId) {
                    starting = false;
                    return;
                }
                beginCapture(mySession, listener);
            }
        });
    }

    private void beginCapture(final int mySession, Listener listener) {
        Context ctx = ctx();
        starting = false;
        usingInternalMix = false;
        currentMime = "audio/aac";

        // Attempt Android 10+ (API 29+) Microphone + Internal Playback Audio mix when MediaProjection is active!
        if (Build.VERSION.SDK_INT >= 29) {
            MediaProjection proj = Quick.getActiveProjection();
            if (proj != null && beginMixedPcmCapture(proj, mySession, listener)) {
                return;
            }
        }

        // Standard fast Mic-only AAC fallback
        try {
            audioFile = new File(ctx.getCacheDir(), "tv_voice_" + mySession + ".aac");
            if (audioFile.exists()) audioFile.delete();
            MediaRecorder r = Ui.makeMediaRecorder(ctx);
            r.setAudioSource(MediaRecorder.AudioSource.MIC);
            r.setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS);
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            r.setAudioSamplingRate(SAMPLE_RATE);
            r.setAudioEncodingBitRate(24000);
            r.setMaxDuration(180000);
            r.setOutputFile(audioFile.getPath());
            r.prepare();
            r.start();
            recorder = r;
            recordingStartedAt = System.currentTimeMillis();
            recording = true;
            if (listener != null) listener.onRecordingStarted();
        } catch (Throwable e) {
            releaseAll();
            recording = false;
            if (listener != null) listener.onError(Ui.t(ctx, "Mic failed: ", "ಮೈಕ್ ಪ್ರಾರಂಭವಾಗಲಿಲ್ಲ: ") + e.getMessage());
        }
    }

    private boolean beginMixedPcmCapture(MediaProjection proj, final int mySession, Listener listener) {
        if (Build.VERSION.SDK_INT < 29) return false;
        AudioRecord iRec = null, mRec = null;
        try {
            int minBuf = Math.max(4096, AudioRecord.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT));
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

            mRec = new AudioRecord(
                    MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 2);

            if (iRec.getState() != AudioRecord.STATE_INITIALIZED || mRec.getState() != AudioRecord.STATE_INITIALIZED) {
                try { iRec.release(); } catch (Throwable ignored) { }
                try { mRec.release(); } catch (Throwable ignored) { }
                return false;
            }

            synchronized (pcmLock) {
                internalRec = iRec;
                micRec = mRec;
                mixedPcm = new ByteArrayOutputStream();
                currentMime = "audio/wav";
                usingInternalMix = true;
                recordingStartedAt = System.currentTimeMillis();
                recording = true;
                internalRec.startRecording();
                micRec.startRecording();
            }

            pcmThread = new Thread("TV_AudioMix") {
                public void run() {
                    short[] mb = new short[1024];
                    short[] ib = new short[1024];
                    byte[] out = new byte[2048];
                    long maxBytes = SAMPLE_RATE * 2L * 120L; // up to 2 minutes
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
                        for (int i = 0; i < count; i++) {
                            int mv = i < mn ? mb[i] : 0;
                            int iv = i < in ? ib[i] : 0;
                            int mixed = mv + iv;
                            if (mixed > 32767) mixed = 32767;
                            if (mixed < -32768) mixed = -32768;
                            out[i * 2] = (byte) (mixed & 0xFF);
                            out[i * 2 + 1] = (byte) ((mixed >> 8) & 0xFF);
                        }
                        synchronized (pcmLock) {
                            if (mixedPcm != null && mixedPcm.size() < maxBytes) {
                                mixedPcm.write(out, 0, count * 2);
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

    void stopAndTranscribe(final Listener listener) {
        if (starting && !recording) {
            cancel(listener);
            return;
        }
        if (!recording) return;
        recording = false;
        starting = false;
        Ui.playVoiceEndChime(null);

        final Context ctx = ctx();
        final int mySession = sessionId;
        final boolean wasMixed = usingInternalMix;
        final String mime = currentMime;
        final File target = audioFile;
        byte[] capturedBytes = null;

        if (wasMixed) {
            Thread pt = pcmThread;
            if (pt != null) {
                try { pt.join(500); } catch (Throwable ignored) { }
            }
            synchronized (pcmLock) {
                if (mixedPcm != null && mixedPcm.size() >= 1600) {
                    capturedBytes = wrapWav16k(mixedPcm.toByteArray());
                }
            }
            releaseAll();
        } else {
            long elapsed = System.currentTimeMillis() - recordingStartedAt;
            try {
                if (recorder != null && elapsed >= 180) recorder.stop();
            } catch (Throwable ignored) { }
            releaseAll();
            if (target != null && target.exists() && target.length() >= 700) {
                try { capturedBytes = Tools.bytes(new FileInputStream(target)); } catch (Throwable ignored) { }
            }
            if (target != null) try { target.delete(); } catch (Throwable ignored) { }
        }

        if (capturedBytes == null || capturedBytes.length < 700) {
            if (listener != null) listener.onError(Ui.t(ctx, "Too short, nothing recorded", "ತುಂಬಾ ಚಿಕ್ಕದಾಗಿದೆ, ರೆಕಾರ್ಡ್ ಆಗಲಿಲ್ಲ"));
            return;
        }

        SharedPreferences prefs = ctx.getSharedPreferences("va", Context.MODE_PRIVATE);
        final String key = prefs.getString("key", "").trim();
        if (key.length() == 0) {
            if (listener != null) listener.onError(Ui.t(ctx, "Please complete setup in Settings first.", "ದಯವಿಟ್ಟು ಮೊದಲು ಸೆಟ್ಟಿಂಗ್ಸ್ ಪೂರ್ಣಗೊಳಿಸಿ."));
            return;
        }

        final byte[] payloadAudio = capturedBytes;
        busy = true;
        if (listener != null) listener.onTranscribing();
        new Thread("TV_Transcribe") {
            public void run() {
                String out = null, err = null;
                try {
                    out = transcribeWithGemini(key, payloadAudio, mime);
                } catch (Throwable e) {
                    err = String.valueOf(e.getMessage());
                }
                final String result = out, error = err;
                ui.post(new Runnable() {
                    public void run() {
                        if (mySession != sessionId || cancelled) { busy = false; return; }
                        busy = false;
                        if (error != null) {
                            if (listener != null) listener.onError(error);
                        } else if (result == null || result.trim().length() == 0) {
                            if (listener != null) listener.onError(Ui.t(ctx, "No speech detected", "ಧ್ವನಿ ಕೇಳಿಸಲಿಲ್ಲ"));
                        } else {
                            // Notify user that text is ready & saved to clipboard!
                            Ui.playOpenChime();
                            Ui.speakAnnouncement(ctx, Ui.t(ctx,
                                    "Your text is ready, saved to your clipboard",
                                    "Your text is ready, saved to your clipboard. ನಿಮ್ಮ ಟೆಕ್ಸ್ಟ್ ಸಿದ್ಧವಾಗಿದೆ, ಕ್ಲಿಪ್‌ಬೋರ್ಡ್‌ನಲ್ಲಿ ಸೇವ್ ಆಗಿದೆ"));
                            if (listener != null) listener.onResult(result);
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
        releaseAll();
        if (audioFile != null) { try { audioFile.delete(); } catch (Throwable ignored) { } }
        if (listener != null) listener.onCancelled();
    }

    private void releaseAll() {
        synchronized (pcmLock) {
            if (recorder != null) {
                try { recorder.release(); } catch (Throwable ignored) { }
                recorder = null;
            }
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
            mixedPcm = null;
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
        return transcribeWithGemini(key, audio, "audio/aac");
    }

    static String transcribeWithGemini(String key, byte[] audio, String mimeType) throws Exception {
        String prompt = "Transcribe accurately ALL speech in this audio (Kannada kn-IN, English en-IN/en-US, Hindi hi-IN, or mixed), "
                + "using native script (Kannada in Kannada script, English in English, Hindi in Devanagari). "
                + "Add natural punctuation (.,?!). "
                + "Output ONLY the exact transcribed text with zero commentary or quotes.";
        JSONArray parts = new JSONArray()
                .put(new JSONObject().put("inline_data", new JSONObject()
                        .put("mime_type", mimeType == null ? "audio/aac" : mimeType)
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

        // Strict sub-10 second total budget after Stop!
        final long deadline = System.currentTimeMillis() + 9200L;
        Exception last = null;
        String[] models = new String[]{"gemini-2.5-flash", "gemini-flash-latest", "gemini-2.0-flash"};
        for (int i = 0; i < models.length; i++) {
            long remaining = deadline - System.currentTimeMillis();
            if (remaining < 1200L) break;
            int readTimeout = (int) Math.min(6200L, Math.max(1500L, remaining - 300L));
            int connTimeout = (int) Math.min(3500L, Math.max(1200L, remaining / 2));
            String model = models[i];
            boolean tryFast = !model.startsWith("gemini-2.0");
            try {
                String res = postTranscribe(key, model, tryFast ? fastBody.toString() : plainBody.toString(), connTimeout, readTimeout);
                if (res != null && res.length() > 0) return res;
            } catch (Exception e) {
                last = e;
                // Retry once without thinkingConfig if the endpoint rejected it with HTTP 400
                if (tryFast && String.valueOf(e.getMessage()).contains("HTTP 400")) {
                    long rem2 = deadline - System.currentTimeMillis();
                    if (rem2 >= 1500L) {
                        try {
                            String res2 = postTranscribe(key, model, plainBody.toString(),
                                    (int) Math.min(2500L, rem2 / 2), (int) Math.min(5000L, rem2 - 200L));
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

    private static String postTranscribe(String key, String model, String payload, int connMs, int readMs) throws Exception {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(
                    "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent").openConnection();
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
