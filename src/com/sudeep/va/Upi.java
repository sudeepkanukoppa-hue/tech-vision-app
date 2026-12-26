package com.sudeep.va;
import android.app.*;
import android.content.*;
import android.media.*;
import android.os.*;
import android.service.notification.*;
import android.util.Base64;
import java.io.*;
import java.net.*;
import java.util.regex.*;
import org.json.*;

/**
 * Reads aloud genuine "payment received" notifications from UPI apps, at full volume.
 * It only speaks the notification text the UPI app itself posted; it never invents or edits an amount.
 */
public class Upi extends NotificationListenerService {
    private static final String[] APPS = {"com.phonepe.app", "com.google.android.apps.nbu.paisa.user",
            "net.one97.paytm", "in.org.npci.upiapp", "com.dreamplug.androidapp"};
    private static final Pattern RECEIVED = Pattern.compile("(received|credited|credit of)", Pattern.CASE_INSENSITIVE);

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        SharedPreferences prefs = getSharedPreferences("va", MODE_PRIVATE);
        if (!prefs.getBoolean("upi_on", false)) return;
        boolean known = false;
        for (String p : APPS) if (p.equals(sbn.getPackageName())) known = true;
        if (!known) return;
        Bundle extra = sbn.getNotification().extras;
        String title = String.valueOf(extra.getCharSequence(android.app.Notification.EXTRA_TITLE, ""));
        String text = String.valueOf(extra.getCharSequence(android.app.Notification.EXTRA_TEXT, ""));
        String whole = (title + ". " + text).trim();
        if (whole.length() < 3 || !RECEIVED.matcher(whole).find()) return;
        speak(whole, prefs);
    }

    private void speak(final String text, final SharedPreferences prefs) {
        final String key = prefs.getString("key", "");
        final String lang = prefs.getString("upi_lang", prefs.getString("lang", "English"));
        final int volPercent = prefs.getInt("upi_vol", 100);
        final AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        final int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        final int old = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(old, max * volPercent / 100), 0);
        if (key.length() == 0) { fallback(text, lang); return; }
        new Thread() { public void run() {
            try {
                JSONObject body = new JSONObject().put("contents", new JSONArray().put(new JSONObject().put("parts", new JSONArray().put(
                                new JSONObject().put("text", "Say this payment notification naturally in " + lang + ": " + text)))))
                        .put("generationConfig", new JSONObject().put("responseModalities", new JSONArray().put("AUDIO"))
                                .put("speechConfig", new JSONObject().put("voiceConfig", new JSONObject().put("prebuiltVoiceConfig",
                                        new JSONObject().put("voiceName", prefs.getString("voice", "Aoede"))))));
                HttpURLConnection c = (HttpURLConnection) new URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash-tts:generateContent").openConnection();
                c.setDoOutput(true);
                c.setConnectTimeout(8000);
                c.setReadTimeout(15000);
                c.setRequestProperty("Content-Type", "application/json");
                c.setRequestProperty("x-goog-api-key", key);
                OutputStream o = c.getOutputStream();
                o.write(body.toString().getBytes("UTF-8"));
                o.close();
                if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
                byte[] respBytes = Tools.bytes(c.getInputStream());
                byte[] pcm = Base64.decode(new JSONObject(new String(respBytes, "UTF-8")).getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getJSONObject("inlineData").getString("data"), Base64.DEFAULT);
                AudioTrack t = new AudioTrack(AudioManager.STREAM_MUSIC, 24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                        Math.max(pcm.length, AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)), AudioTrack.MODE_STATIC);
                t.write(pcm, 0, pcm.length);
                t.play();
                Thread.sleep(pcm.length / 48 + 400);
                t.release();
                am.setStreamVolume(AudioManager.STREAM_MUSIC, old, 0);
            } catch (Exception e) { fallback(text, lang); }
        } }.start();
    }
    /** Used when there is no API key yet, or the network call fails: the phone's own voice still announces it. */
    private void fallback(String text, String lang) {
        final android.speech.tts.TextToSpeech[] tts = new android.speech.tts.TextToSpeech[1];
        tts[0] = new android.speech.tts.TextToSpeech(this, new android.speech.tts.TextToSpeech.OnInitListener() {
            public void onInit(int status) {
                if (status == android.speech.tts.TextToSpeech.SUCCESS) tts[0].speak(text, android.speech.tts.TextToSpeech.QUEUE_ADD, null, "upi");
            }
        });
    }
}
