package com.sudeep.va;

import android.media.*;
import android.os.*;
import android.util.Base64;
import java.io.*;
import java.util.Random;
import java.util.concurrent.*;
import javax.net.ssl.*;
import org.json.*;

/**
 * Real-time Bidirectional Live WebSocket Client (Tech Vision v27.0):
 * - Auto-fallback across supported BidiGenerateContent live models.
 * - Live outputAudioTranscription callback so DocReader shows & saves spoken text live.
 * - Real-time AudioTrack Pause/Resume, Speed control, and rolling PCM buffer for instant
 *   Rewind (-10s) and Fast-Forward (+10s) directly inside the live audio stream!
 * - Direct image frame + prompt streaming for instant PDF screen-share reading.
 * - Dynamic mic toggle so reading stays echo-free while Live Mic Q&A is 1 tap away.
 */
class Live {
    interface Listener {
        void ready();
        void heard();
        void turnDone();
        void tools(JSONArray calls);
        void failed(String why);
    }

    interface TranscriptListener {
        void onOutputTranscript(String text);
    }

    private static final String[] LIVE_MODELS = {
        "models/gemini-2.5-flash-native-audio-preview-12-2025",
        "models/gemini-2.5-flash-native-audio-preview-09-2025",
        "models/gemini-live-1",
        "models/gemini-4-live",
        "models/gemini-3.1-flash-live-preview"
    };

    private static final int SAMPLE_RATE = 24000;
    private static final int BYTES_PER_SEC = SAMPLE_RATE * 2; // 48,000 bytes/sec (16-bit mono PCM)
    private static final int MAX_HISTORY_BYTES = BYTES_PER_SEC * 180; // 180 seconds rolling PCM (~8.6 MB)

    volatile boolean open = true;
    private volatile long playUntil;
    boolean quiet() { return System.currentTimeMillis() >= playUntil && !isPaused(); }
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final LinkedBlockingQueue<String> outbox = new LinkedBlockingQueue<String>(240);
    private volatile SSLSocket socket;
    private OutputStream out;
    private final Listener listener;
    private volatile TranscriptListener transcriptListener;
    private final Random rng = new Random();

    private final String voice;
    private volatile String activeModel = "";
    private volatile boolean muted, flush, paused, audioThreadsStarted, gotAudio, serverTurnComplete, turnNotified;
    private volatile long mutedAt, serverTurnDoneAt, lastAudioAt, staleDropUntilMs;
    private volatile float playbackSpeed = 1.0f;
    volatile boolean micEnabled = true;
    private volatile boolean lowLatencyMode = false;

    boolean hasReceivedAudio() { return gotAudio; }
    long lastAudioAt() { return lastAudioAt; }

    /**
     * Enables instant zero-lag mode (Walking Assistant & Object Finder only):
     * - Drops stale queued video frames so only the newest live frame is sent.
     * - Uses tiny 50ms pre-buffer so first spoken word plays immediately.
     * - Immediately interrupts AudioTrack mid-word on turn / cut().
     * Leaves DocReader (lowLatencyMode = false) 100% untouched.
     */
    void setLowLatencyMode(boolean enabled) {
        this.lowLatencyMode = enabled;
    }

    private void dropQueuedVideoFrames() {
        try {
            java.util.Iterator<String> it = outbox.iterator();
            while (it.hasNext()) {
                String item = it.next();
                if (item != null && (item.startsWith("{\"realtimeInput\":{\"video\":")
                        || item.startsWith("__TV_DELAY_"))) {
                    it.remove();
                }
            }
        } catch (Throwable ignored) { }
    }

    // Rolling PCM buffer for real-time Pause / Play / Rewind (-10s) / Fast-Forward (+10s)
    private final Object pcmLock = new Object();
    private byte[] history = new byte[0];
    private int historyWritePos = 0; // total valid bytes in history
    private int readCursor = 0;      // current playback byte position inside history
    private volatile AudioTrack activeTrack;

    void setTranscriptListener(TranscriptListener tl) {
        this.transcriptListener = tl;
    }

    void setMicEnabled(boolean enabled) {
        this.micEnabled = enabled;
    }

    boolean isPaused() { return paused; }

    /** Instant real-time AudioTrack pause inside the live session. */
    void pausePlayback() {
        paused = true;
        AudioTrack t = activeTrack;
        if (t != null) {
            try { t.pause(); } catch (Throwable ignored) { }
        }
    }

    /** Instant real-time AudioTrack resume from the exact millisecond. */
    void resumePlayback() {
        paused = false;
        AudioTrack t = activeTrack;
        if (t != null) {
            try { t.play(); } catch (Throwable ignored) { }
        }
    }

    void setPlaybackSpeed(float speed) {
        playbackSpeed = Math.max(0.5f, Math.min(2.5f, speed));
        applySpeed(activeTrack);
    }

    private void applySpeed(AudioTrack t) {
        if (t == null || Build.VERSION.SDK_INT < 23) return;
        try {
            PlaybackParams pp = t.getPlaybackParams();
            pp.setSpeed(playbackSpeed);
            t.setPlaybackParams(pp);
        } catch (Throwable ignored) { }
    }

    /**
     * Seeks inside the live rolling PCM buffer.
     * Negative deltaSec rewinds immediately; positive deltaSec skips ahead immediately.
     * Returns true if seek moved inside buffered audio, false if already at the live edge.
     */
    boolean seekSeconds(int deltaSec) {
        int deltaBytes = deltaSec * BYTES_PER_SEC;
        // Align to 2-byte PCM sample boundary
        deltaBytes &= ~1;
        synchronized (pcmLock) {
            if (historyWritePos == 0) return false;
            if (deltaBytes > 0 && readCursor >= historyWritePos - BYTES_PER_SEC / 2) {
                return false; // already at live edge -> caller can send [FAST FORWARD] command!
            }
            int target = readCursor + deltaBytes;
            if (target < 0) target = 0;
            if (target > historyWritePos) target = historyWritePos;
            readCursor = target;
        }
        flush = true;
        AudioTrack t = activeTrack;
        if (t != null) {
            try {
                t.pause();
                t.flush();
                if (!paused) t.play();
            } catch (Throwable ignored) { }
        }
        return true;
    }

    /** Stops the current sentence and clears buffered PCM (used on page change / camera turn / barge-in). */
    void cut(boolean answerPending) {
        muted = answerPending;
        long now = System.currentTimeMillis();
        if (answerPending) mutedAt = now;
        if (lowLatencyMode) {
            // Brief drop window kills trailing old-turn WebSocket audio chunks immediately after camera turn
            staleDropUntilMs = now + 900L;
            dropQueuedVideoFrames();
        }
        synchronized (pcmLock) {
            history = new byte[0];
            historyWritePos = 0;
            readCursor = 0;
        }
        serverTurnComplete = false;
        turnNotified = false;
        flush = true;
        playUntil = 0;
        if (lowLatencyMode) {
            AudioTrack t = activeTrack;
            if (t != null) {
                try {
                    t.pause();
                    t.flush();
                } catch (Throwable ignored) { }
            }
        }
    }

    Live(final String key, final String instruction, final String tools, String voiceName, Listener l) {
        this(key, instruction, tools, voiceName, true, l);
    }

    Live(final String key, final String instruction, final String tools, String voiceName, boolean useMic, Listener l) {
        listener = l;
        voice = (voiceName == null || voiceName.length() == 0 || "Device TTS".equals(voiceName)) ? "Aoede" : voiceName;
        micEnabled = useMic;
        new Thread("TV_LiveWs") {
            public void run() { receiveWithFallback(key, instruction, tools); }
        }.start();
    }

    void send(String json) { if (open) outbox.offer(json); }

    void sendFrame(byte[] jpeg) {
        if (!open || jpeg == null || jpeg.length == 0) return;
        if (lowLatencyMode) {
            dropQueuedVideoFrames();
        } else if (outbox.remainingCapacity() < 30) {
            return;
        }
        outbox.offer("{\"realtimeInput\":{\"video\":{\"mimeType\":\"image/jpeg\",\"data\":\""
                + Base64.encodeToString(jpeg, Base64.NO_WRAP) + "\"}}}");
    }

    void sendText(String text) {
        if (!open || text == null || text.length() == 0) return;
        try {
            outbox.offer(new JSONObject().put("realtimeInput", new JSONObject().put("text", text)).toString());
        } catch (JSONException ignored) { }
    }

    /** Streams a PDF/document image frame together with its immediate instruction (zero REST OCR delay). */
    void sendImageAndPrompt(byte[] jpeg, String prompt) {
        if (!open) return;
        muted = false;
        staleDropUntilMs = 0L;
        serverTurnComplete = false;
        turnNotified = false;
        if (lowLatencyMode) dropQueuedVideoFrames();
        if (jpeg != null && jpeg.length > 0 && activeModel != null && activeModel.contains("2.5")) {
            // Atomic same-turn binding: image bytes + text instruction arrive together -> ZERO race condition!
            try {
                JSONArray parts = new JSONArray()
                        .put(new JSONObject().put("inlineData", new JSONObject()
                                .put("mimeType", "image/jpeg")
                                .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))))
                        .put(new JSONObject().put("text", prompt == null ? "" : prompt));
                JSONObject msg = new JSONObject().put("clientContent", new JSONObject()
                        .put("turns", new JSONArray().put(new JSONObject()
                                .put("role", "user")
                                .put("parts", parts)))
                        .put("turnComplete", true));
                outbox.offer(msg.toString());
                return;
            } catch (JSONException ignored) { }
        }
        if (lowLatencyMode) {
            // Zero-lag Direct Human Eye Live Mode: 1 fresh frame + immediate prompt (ZERO 700ms delay!)
            if (jpeg != null && jpeg.length > 0) sendFrame(jpeg);
            if (prompt != null && prompt.length() > 0) sendText(prompt);
            return;
        }
        // Fallback for streaming-only Live models (gemini-live-1 / gemini-4-live / 3.1): send two confirming frames
        if (jpeg != null && jpeg.length > 0) {
            sendFrame(jpeg);
            outbox.offer("__TV_DELAY_350__");
            sendFrame(jpeg);
            outbox.offer("__TV_DELAY_350__");
        }
        if (prompt != null && prompt.length() > 0) {
            sendText(prompt);
        }
    }

    void close() {
        open = false;
        final SSLSocket s = socket;
        AudioTrack t = activeTrack;
        if (t != null) {
            try { t.pause(); t.flush(); } catch (Throwable ignored) { }
        }
        new Thread() { public void run() { try { if (s != null) s.close(); } catch (IOException ignored) { } } }.start();
    }

    private synchronized void frame(byte[] data, int opcode) throws IOException {
        if (out == null) return;
        ByteArrayOutputStream f = new ByteArrayOutputStream(data.length + 14);
        int n = data.length;
        f.write(128 + opcode);
        if (n < 126) f.write(128 + n);
        else if (n < 65536) { f.write(254); f.write(n >> 8); f.write(n & 255); }
        else { f.write(255); for (int i = 7; i >= 0; i--) f.write((int) (((long) n >> (8 * i)) & 255)); }
        byte[] mask = new byte[4];
        rng.nextBytes(mask);
        f.write(mask);
        byte[] masked = new byte[n];
        for (int i = 0; i < n; i++) masked[i] = (byte) (data[i] ^ mask[i & 3]);
        f.write(masked);
        out.write(f.toByteArray());
        out.flush();
    }

    private void fail(final String why) {
        if (!open) return;
        close();
        ui.post(new Runnable() { public void run() { listener.failed(why); } });
    }

    private static final class TrialLimitException extends IOException {
        TrialLimitException(String msg) { super(msg); }
    }

    private void receiveWithFallback(String key, String instruction, String tools) {
        String lastErr = "Connection failed";
        for (String model : LIVE_MODELS) {
            if (!open) return;
            activeModel = model;
            try {
                boolean gotSetup = receiveOnce(key, model, instruction, tools);
                if (!open) return;
                if (gotSetup && gotAudio) return;
            } catch (TrialLimitException e) {
                fail(String.valueOf(e.getMessage()));
                return;
            } catch (Exception e) {
                lastErr = String.valueOf(e.getMessage());
                if (gotAudio) {
                    fail(lastErr);
                    return;
                }
                // Model rejected setup or dropped before producing any audio -> try next live model
                try { if (socket != null) socket.close(); } catch (Throwable ignored) { }
            }
        }
        fail(lastErr);
    }

    private boolean receiveOnce(String key, String model, String instruction, String tools) throws Exception {
        android.content.Context ctx = VaApp.context();
        String ownKey = FlavorConfig.USE_PLAY_BYOK ? AiProxy.getOwnKey(ctx) : "";
        boolean useDirectGemini = FlavorConfig.USE_PLAY_BYOK && ownKey.length() > 0;
        boolean usePlayTrial = FlavorConfig.USE_PLAY_BYOK && !useDirectGemini;

        if (usePlayTrial && !LicenseManager.isPlayTrialAvailableLocally(ctx)) {
            final android.content.Context uiCtx = ctx;
            ui.post(new Runnable() {
                public void run() {
                    LicenseManager.requireProAccess(uiCtx);
                }
            });
            throw new TrialLimitException(LicenseManager.needGeminiKeyMsg(ctx));
        }
        if (!FlavorConfig.USE_PLAY_BYOK && !LicenseManager.isActivatedLocally(ctx)) {
            throw new IOException(Ui.t(ctx, LicenseManager.MSG_INVALID_LICENSE_EN, LicenseManager.MSG_INVALID_LICENSE_KN));
        }
        String host = useDirectGemini
                ? "generativelanguage.googleapis.com"
                : new java.net.URL(LicenseManager.CLOUDFLARE_WORKER_URL).getHost();
        socket = (SSLSocket) SSLSocketFactory.getDefault().createSocket(host, 443);
        try { socket.setTcpNoDelay(true); } catch (Throwable ignored) { }
        SSLParameters p = socket.getSSLParameters();
        p.setEndpointIdentificationAlgorithm("HTTPS");
        socket.setSSLParameters(p);
        socket.startHandshake();
        out = socket.getOutputStream();
        DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        String path = "/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent";
        String headers;
        if (useDirectGemini) {
            path += "?key=" + ownKey;
            headers = "GET " + path + " HTTP/1.1\r\nHost: " + host + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n";
        } else if (usePlayTrial) {
            path += "?trial=play";
            headers = "GET " + path + " HTTP/1.1\r\nHost: " + host + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "X-Trial-Mode: play\r\n"
                    + "X-Device-ID: " + LicenseManager.getDeviceId(ctx) + "\r\n";
        } else {
            String licenseKey = ctx.getSharedPreferences("va", android.content.Context.MODE_PRIVATE)
                    .getString(LicenseManager.PREF_LICENSE_KEY, "");
            headers = "GET " + path + " HTTP/1.1\r\nHost: " + host + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "X-License-Key: " + licenseKey + "\r\n"
                    + "X-Device-ID: " + LicenseManager.getDeviceId(ctx) + "\r\n";
        }
        out.write((headers
                + "Sec-WebSocket-Key: dmlzaW9uYXNzaXN0YW50MQ==\r\nSec-WebSocket-Version: 13\r\n\r\n").getBytes("UTF-8"));
        String status = in.readLine();
        if (status == null || !status.contains("101")) {
            int httpCode = AiProxy.parseHttpStatus(status);
            String errBody = AiProxy.readWsErrorBody(in);
            if (usePlayTrial && LicenseManager.checkAndHandleTrialError(ctx, httpCode, errBody)) {
                String reason = errBody.toLowerCase(java.util.Locale.US).contains("daily_limit_reached")
                        ? "daily_limit_reached" : "trial_expired";
                throw new TrialLimitException(LicenseManager.trialLimitMsg(ctx, reason));
            }
            if (usePlayTrial && (httpCode == 401 || httpCode == 503)) {
                throw new TrialLimitException(Ui.t(ctx,
                        "Free trial server is temporarily unavailable. Enter your own Google Gemini API Key in Settings to continue immediately.",
                        "ಉಚಿತ ಟ್ರಯಲ್ ಸರ್ವರ್ ತಾತ್ಕಾಲಿಕವಾಗಿ ಲಭ್ಯವಿಲ್ಲ. ತಕ್ಷಣ ಮುಂದುವರಿಸಲು ಸೆಟ್ಟಿಂಗ್ಸ್‌ನಲ್ಲಿ ನಿಮ್ಮದೇ Google Gemini API Key ಎಂಟ್ರಿ ಮಾಡಿ."));
            }
            throw new IOException(String.valueOf(status));
        }
        long trialSessionMs = LicenseManager.PLAY_TRIAL_WS_SESSION_MS;
        String line;
        while ((line = in.readLine()) != null && line.length() > 0) {
            String header = line.toLowerCase(java.util.Locale.US);
            if (usePlayTrial && header.startsWith("x-trial-session-seconds:")) {
                try {
                    long seconds = Long.parseLong(line.substring(line.indexOf(':') + 1).trim());
                    if (seconds > 0) trialSessionMs = seconds * 1000L;
                } catch (NumberFormatException ignored) { }
            }
        }
        if (usePlayTrial) {
            final android.content.Context capCtx = ctx;
            final SSLSocket capSocket = socket;
            final long capMs = trialSessionMs;
            ui.postDelayed(new Runnable() {
                public void run() {
                    if (open && socket == capSocket && !LicenseManager.hasOwnApiKey(capCtx)) {
                        close();
                        LicenseManager.promptForGeminiApiKey(capCtx);
                    }
                }
            }, capMs);
        }

        JSONObject setup = new JSONObject()
                .put("model", model)
                .put("generationConfig", new JSONObject()
                        .put("responseModalities", new JSONArray().put("AUDIO"))
                        .put("speechConfig", new JSONObject()
                                .put("voiceConfig", new JSONObject()
                                        .put("prebuiltVoiceConfig", new JSONObject().put("voiceName", voice)))))
                .put("inputAudioTranscription", new JSONObject())
                .put("outputAudioTranscription", new JSONObject())
                .put("systemInstruction", new JSONObject()
                        .put("parts", new JSONArray().put(new JSONObject().put("text", instruction))));
        if (tools != null && tools.trim().length() > 2) {
            setup.put("tools", new JSONArray(tools));
        }
        frame(new JSONObject().put("setup", setup).toString().getBytes("UTF-8"), 1);

        boolean gotSetup = false;
        ByteArrayOutputStream message = new ByteArrayOutputStream();
        while (open) {
            int first = in.readUnsignedByte();
            long n = in.readUnsignedByte() & 127;
            if (n == 126) n = in.readUnsignedShort();
            else if (n == 127) n = in.readLong();
            if (n < 0 || n > 16000000) throw new IOException("Bad frame");
            byte[] data = new byte[(int) n];
            in.readFully(data);
            int op = first & 15;
            if (op == 8) {
                String closeReason = n > 2 ? new String(data, 2, (int) n - 2, "UTF-8") : "";
                if (usePlayTrial && closeReason.contains("trial_time_limit")) {
                    close();
                    ui.post(new Runnable() {
                        public void run() {
                            LicenseManager.promptForGeminiApiKey(ctx);
                        }
                    });
                    return gotSetup;
                }
                throw new IOException("Server closed: " + closeReason);
            }
            if (op == 9) frame(data, 10);
            if (op > 2) continue;
            message.write(data);
            if ((first & 128) == 0) continue;
            JSONObject obj = new JSONObject(message.toString("UTF-8"));
            message.reset();
            if (obj.has("setupComplete")) gotSetup = true;
            handle(obj);
        }
        return gotSetup;
    }

    private void appendPcm(byte[] pcm) {
        if (pcm == null || pcm.length == 0) return;
        synchronized (pcmLock) {
            // Trim oldest half if buffer exceeds 180 seconds
            if (historyWritePos + pcm.length > MAX_HISTORY_BYTES) {
                int drop = Math.min(historyWritePos, MAX_HISTORY_BYTES / 2);
                drop &= ~1;
                int keep = historyWritePos - drop;
                byte[] next = new byte[Math.max(keep + pcm.length, 65536)];
                if (keep > 0) System.arraycopy(history, drop, next, 0, keep);
                history = next;
                historyWritePos = keep;
                readCursor = Math.max(0, readCursor - drop);
            } else if (historyWritePos + pcm.length > history.length) {
                int newCap = Math.max(historyWritePos + pcm.length, Math.max(65536, history.length * 2));
                if (newCap > MAX_HISTORY_BYTES) newCap = MAX_HISTORY_BYTES;
                byte[] next = new byte[Math.max(newCap, historyWritePos + pcm.length)];
                if (historyWritePos > 0) System.arraycopy(history, 0, next, 0, historyWritePos);
                history = next;
            }
            System.arraycopy(pcm, 0, history, historyWritePos, pcm.length);
            historyWritePos += pcm.length;
        }
    }

    private void handle(JSONObject m) throws JSONException {
        if (m.has("setupComplete")) {
            if (!audioThreadsStarted) {
                audioThreadsStarted = true;
                startAudio();
            }
            ui.post(new Runnable() { public void run() { if (open) listener.ready(); } });
        }
        JSONObject call = m.optJSONObject("toolCall");
        if (call != null) {
            final JSONArray calls = call.getJSONArray("functionCalls");
            ui.post(new Runnable() { public void run() { if (open) listener.tools(calls); } });
        }
        JSONObject c = m.optJSONObject("serverContent");
        if (c == null) return;
        if (c.has("inputTranscription")) ui.post(new Runnable() { public void run() { listener.heard(); } });

        JSONObject outTr = c.optJSONObject("outputTranscription");
        if (outTr != null) {
            final String txt = outTr.optString("text", "");
            if (txt.length() > 0) {
                final TranscriptListener tl = transcriptListener;
                if (tl != null) ui.post(new Runnable() { public void run() { if (open) tl.onOutputTranscript(txt); } });
            }
        }

        if (c.optBoolean("interrupted")) {
            synchronized (pcmLock) {
                history = new byte[0];
                historyWritePos = 0;
                readCursor = 0;
            }
            flush = true;
            playUntil = 0;
            serverTurnComplete = false;
            turnNotified = false;
        }

        JSONObject turn = c.optJSONObject("modelTurn");
        JSONArray parts = turn == null ? null : turn.optJSONArray("parts");
        for (int i = 0; parts != null && i < parts.length(); i++) {
            JSONObject audio = parts.getJSONObject(i).optJSONObject("inlineData");
            long nowMs = System.currentTimeMillis();
            if (audio != null && (!muted || nowMs - mutedAt > 4000) && nowMs >= staleDropUntilMs) {
                byte[] pcm = Base64.decode(audio.getString("data"), Base64.DEFAULT);
                if (pcm != null && pcm.length > 0) {
                    gotAudio = true;
                    lastAudioAt = nowMs;
                    playUntil = Math.max(lastAudioAt, playUntil) + pcm.length / 48;
                    appendPcm(pcm);
                }
            }
        }

        if (c.optBoolean("turnComplete") || c.optBoolean("interrupted")) muted = false;
        if (c.optBoolean("turnComplete")) {
            serverTurnComplete = true;
            serverTurnDoneAt = System.currentTimeMillis();
        }
    }

    private void startAudio() {
        final android.content.Context ctx = VaApp.context();
        AudioRouter.beginLiveCommunication(ctx);
        new Thread("TV_LiveOut") {
            public void run() {
                try {
                    while (open) {
                        String s = outbox.poll(120, TimeUnit.MILLISECONDS);
                        if ("__TV_DELAY_350__".equals(s)) {
                            Thread.sleep(350);
                        } else if ("__TV_DELAY_450__".equals(s)) {
                            Thread.sleep(450);
                        } else if (s != null) {
                            frame(s.getBytes("UTF-8"), 1);
                        }
                    }
                } catch (Exception e) { fail(String.valueOf(e.getMessage())); }
            }
        }.start();

        new Thread("TV_LiveMic") {
            public void run() {
                AudioRecord rec = null;
                try {
                    byte[] buf = new byte[3200];
                    while (open) {
                        if (!micEnabled) {
                            if (rec != null) {
                                try { rec.stop(); rec.release(); } catch (Throwable ignored) { }
                                rec = null;
                            }
                            Thread.sleep(150);
                            continue;
                        }
                        if (rec == null) {
                            int size = Math.max(6400, AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT));
                            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size);
                            rec.startRecording();
                        }
                        int n = rec.read(buf, 0, buf.length);
                        if (n < 0) {
                            try { rec.release(); } catch (Throwable ignored) { }
                            rec = null;
                            if (!micEnabled) continue;
                            throw new IOException("error " + n);
                        }
                        if (micEnabled) {
                            Live.this.send("{\"realtimeInput\":{\"audio\":{\"mimeType\":\"audio/pcm;rate=16000\",\"data\":\""
                                    + Base64.encodeToString(buf, 0, n, Base64.NO_WRAP) + "\"}}}");
                        }
                    }
                } catch (Exception e) {
                    if (micEnabled) fail("Microphone: " + e.getMessage());
                } finally {
                    if (rec != null) try { rec.release(); } catch (Throwable ignored) { }
                }
            }
        }.start();

        new Thread("TV_LiveSpeaker") {
            public void run() {
                try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO); } catch (Throwable ignored) { }
                AudioTrack track = null;
                try {
                    final boolean extAudio = AudioRouter.isExternalAudioConnected(ctx);
                    track = AudioRouter.makeLiveAudioTrack(
                            SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, 4, extAudio ? 76800 : 57600, AudioTrack.MODE_STREAM);
                    activeTrack = track;
                    applySpeed(track);
                    boolean prebuffering = true;
                    byte[] chunk = new byte[9600];
                    while (open) {
                        if (flush) {
                            flush = false;
                            prebuffering = true;
                            try {
                                track.pause();
                                track.flush();
                            } catch (Throwable ignored) { }
                        }
                        if (paused) {
                            Thread.sleep(40);
                            continue;
                        }
                        // Slightly larger prebuffer on Bluetooth A2DP to prevent wireless packet stutter
                        int prebufBytes = lowLatencyMode
                                ? (extAudio ? 7200 : 4800)
                                : (extAudio ? 24000 : 16800);
                        int maxStep = lowLatencyMode ? (extAudio ? 4800 : 3200) : chunk.length;
                        long turnReleaseMs = lowLatencyMode ? 180 : 450;
                        int got = 0;
                        boolean drained = false;
                        int avail;
                        synchronized (pcmLock) {
                            avail = historyWritePos - readCursor;
                            if (prebuffering && !serverTurnComplete && avail < prebufBytes) {
                                drained = true;
                            } else if (avail > 0) {
                                prebuffering = false;
                                got = Math.min(maxStep, avail);
                                got &= ~1;
                                if (got > 0) {
                                    System.arraycopy(history, readCursor, chunk, 0, got);
                                    readCursor += got;
                                }
                            } else {
                                drained = true;
                            }
                        }
                        if (got > 0) {
                            if (!flush && !paused && open) {
                                try {
                                    if (track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) track.play();
                                } catch (Throwable ignored) { }
                                track.write(chunk, 0, got);
                            }
                            continue;
                        }
                        if (drained && !prebuffering && serverTurnComplete && !turnNotified
                                && System.currentTimeMillis() - serverTurnDoneAt > turnReleaseMs) {
                            turnNotified = true;
                            serverTurnComplete = false;
                            prebuffering = true;
                            ui.post(new Runnable() { public void run() { if (open) listener.turnDone(); } });
                        }
                        Thread.sleep(lowLatencyMode ? 6 : 15);
                    }
                } catch (InterruptedException ignored) {
                } catch (Throwable e) {
                    fail("Audio playback: " + e.getMessage());
                } finally {
                    activeTrack = null;
                    if (track != null) {
                        try { track.stop(); track.release(); } catch (Throwable ignored) { }
                    }
                    AudioRouter.abandonFocus(ctx);
                    AudioRouter.endLiveCommunication(ctx);
                }
            }
        }.start();
    }
}
