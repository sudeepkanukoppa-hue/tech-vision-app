package com.sudeep.va;
import android.media.*;
import android.os.*;
import android.util.Base64;
import java.io.*;
import java.util.Random;
import java.util.concurrent.*;
import javax.net.ssl.*;
import org.json.*;

class Live {
    interface Listener { void ready(); void heard(); void turnDone(); void tools(JSONArray calls); void failed(String why); }
    volatile boolean open = true;
    private volatile long playUntil;
    boolean quiet() { return System.currentTimeMillis() >= playUntil; }
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final LinkedBlockingQueue<String> outbox = new LinkedBlockingQueue<String>(240);
    private final LinkedBlockingQueue<byte[]> speaker = new LinkedBlockingQueue<byte[]>();
    private volatile SSLSocket socket;
    private OutputStream out;
    private final Listener listener;
    private final Random rng = new Random();

    private final String voice;
    private volatile boolean muted, flush;
    private volatile long mutedAt;
    volatile boolean micEnabled = true;

    /** Stops the current sentence, and drops the rest of an answer that is still on its way. */
    void cut(boolean answerPending) {
        if (answerPending || !quiet()) { muted = answerPending; mutedAt = System.currentTimeMillis(); }
        speaker.clear();
        flush = true;
        playUntil = 0;
    }

    Live(final String key, final String instruction, final String tools, String voiceName, Listener l) {
        this(key, instruction, tools, voiceName, true, l);
    }

    Live(final String key, final String instruction, final String tools, String voiceName, boolean useMic, Listener l) {
        listener = l;
        voice = (voiceName == null || voiceName.length() == 0 || "Device TTS".equals(voiceName)) ? "Aoede" : voiceName;
        micEnabled = useMic;
        new Thread() { public void run() { receive(key, instruction, tools); } }.start();
    }

    void send(String json) { if (open) outbox.offer(json); }

    void sendFrame(byte[] jpeg) {
        if (!open || jpeg == null || jpeg.length == 0) return;
        // Avoid backing up the audio queue with stale frames
        if (outbox.remainingCapacity() < 40) return;
        outbox.offer("{\"realtimeInput\":{\"video\":{\"mimeType\":\"image/jpeg\",\"data\":\""
                + Base64.encodeToString(jpeg, Base64.NO_WRAP) + "\"}}}");
    }

    void sendText(String text) {
        if (!open || text == null || text.length() == 0) return;
        try {
            outbox.offer(new JSONObject().put("realtimeInput", new JSONObject().put("text", text)).toString());
        } catch (JSONException ignored) { }
    }

    void close() {
        open = false;
        final SSLSocket s = socket;
        new Thread() { public void run() { try { if (s != null) s.close(); } catch (IOException e) { } } }.start();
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

    private void receive(String key, String instruction, String tools) {
        try {
            String host = "generativelanguage.googleapis.com";
            socket = (SSLSocket) SSLSocketFactory.getDefault().createSocket(host, 443);
            SSLParameters p = socket.getSSLParameters();
            p.setEndpointIdentificationAlgorithm("HTTPS");
            socket.setSSLParameters(p);
            socket.startHandshake();
            out = socket.getOutputStream();
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            out.write(("GET /ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=" + key
                    + " HTTP/1.1\r\nHost: " + host + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: dmlzaW9uYXNzaXN0YW50MQ==\r\nSec-WebSocket-Version: 13\r\n\r\n").getBytes("UTF-8"));
            String status = in.readLine();
            if (status == null || !status.contains("101")) throw new IOException(String.valueOf(status));
            String line;
            while ((line = in.readLine()) != null && line.length() > 0) { }
            JSONObject setup = new JSONObject().put("model", "models/gemini-4-live")
                    .put("generationConfig", new JSONObject().put("responseModalities", new JSONArray().put("AUDIO"))
                            .put("speechConfig", new JSONObject().put("voiceConfig", new JSONObject().put("prebuiltVoiceConfig",
                                    new JSONObject().put("voiceName", voice)))))
                    .put("inputAudioTranscription", new JSONObject())
                    .put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", instruction))));
            if (tools != null && tools.trim().length() > 2) {
                setup.put("tools", new JSONArray(tools));
            }
            frame(new JSONObject().put("setup", setup).toString().getBytes("UTF-8"), 1);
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
                if (op == 8) throw new IOException("Server closed: " + (n > 2 ? new String(data, 2, (int) n - 2, "UTF-8") : ""));
                if (op == 9) frame(data, 10);
                if (op > 2) continue;
                message.write(data);
                if ((first & 128) == 0) continue;
                handle(new JSONObject(message.toString("UTF-8")));
                message.reset();
            }
        } catch (Exception e) { fail(String.valueOf(e.getMessage())); }
    }

    private void handle(JSONObject m) throws JSONException {
        if (m.has("setupComplete")) {
            startAudio();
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
        if (c.optBoolean("interrupted")) { speaker.clear(); flush = true; playUntil = 0; }
        JSONObject turn = c.optJSONObject("modelTurn");
        JSONArray parts = turn == null ? null : turn.optJSONArray("parts");
        for (int i = 0; parts != null && i < parts.length(); i++) {
            JSONObject audio = parts.getJSONObject(i).optJSONObject("inlineData");
            if (audio != null && (!muted || System.currentTimeMillis() - mutedAt > 5000)) {
                byte[] pcm = Base64.decode(audio.getString("data"), Base64.DEFAULT);
                playUntil = Math.max(System.currentTimeMillis(), playUntil) + pcm.length / 48;
                speaker.offer(pcm);
            }
        }
        if (c.optBoolean("turnComplete") || c.optBoolean("interrupted")) muted = false;
        if (c.optBoolean("turnComplete")) ui.post(new Runnable() { public void run() { listener.turnDone(); } });
    }

    private void startAudio() {
        new Thread() { public void run() {
            try {
                while (open) {
                    String s = outbox.poll(120, TimeUnit.MILLISECONDS);
                    if (s != null) frame(s.getBytes("UTF-8"), 1);
                }
            } catch (Exception e) { fail(String.valueOf(e.getMessage())); }
        } }.start();
        new Thread() { public void run() {
            AudioRecord rec = null;
            try {
                int size = Math.max(6400, AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT));
                rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size);
                rec.startRecording();
                byte[] buf = new byte[3200];
                while (open) {
                    int n = rec.read(buf, 0, buf.length);
                    if (n < 0) throw new IOException("error " + n);
                    if (micEnabled) {
                        Live.this.send("{\"realtimeInput\":{\"audio\":{\"mimeType\":\"audio/pcm;rate=16000\",\"data\":\"" + Base64.encodeToString(buf, 0, n, Base64.NO_WRAP) + "\"}}}");
                    }
                }
            } catch (Exception e) {
                if (micEnabled) fail("Microphone: " + e.getMessage());
            }
            finally { if (rec != null) try { rec.release(); } catch (Throwable ignored) { } }
        } }.start();
        new Thread() { public void run() {
            int minBuf = AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int bufSize = Math.max(24000, 4 * minBuf);
            AudioTrack track = Ui.makeAudioTrack(24000, AudioFormat.CHANNEL_OUT_MONO, bufSize, AudioTrack.MODE_STREAM);
            track.play();
            ByteArrayOutputStream prebuf = new ByteArrayOutputStream();
            boolean needPrebuf = true;
            long lastChunkAt = 0;
            try {
                while (open) {
                    byte[] pcm = speaker.poll(120, TimeUnit.MILLISECONDS);
                    if (flush) {
                        flush = false;
                        prebuf.reset();
                        needPrebuf = true;
                        try { track.pause(); track.flush(); track.play(); } catch (Throwable ignored) { }
                    }
                    if (pcm == null) {
                        if (prebuf.size() > 0 && System.currentTimeMillis() - lastChunkAt > 140) {
                            byte[] rest = prebuf.toByteArray();
                            prebuf.reset();
                            for (int at = 0; at < rest.length && !flush && open; at += 4800) {
                                track.write(rest, at, Math.min(4800, rest.length - at));
                            }
                        }
                        if (System.currentTimeMillis() - lastChunkAt > 600) needPrebuf = true;
                        continue;
                    }
                    lastChunkAt = System.currentTimeMillis();
                    if (needPrebuf) {
                        prebuf.write(pcm, 0, pcm.length);
                        // Buffer ~120 ms (5760 bytes @ 24kHz 16-bit mono) before playback for smooth, stutter-free audio
                        if (prebuf.size() < 5760 && speaker.isEmpty()) continue;
                        byte[] initial = prebuf.toByteArray();
                        prebuf.reset();
                        needPrebuf = false;
                        for (int at = 0; at < initial.length && !flush && open; at += 4800) {
                            track.write(initial, at, Math.min(4800, initial.length - at));
                        }
                    } else {
                        for (int at = 0; at < pcm.length && !flush && open; at += 4800) {
                            track.write(pcm, at, Math.min(4800, pcm.length - at));
                        }
                    }
                }
            } catch (InterruptedException e) { }
            finally { try { track.stop(); track.release(); } catch (Throwable ignored) { } }
        } }.start();
    }
}
