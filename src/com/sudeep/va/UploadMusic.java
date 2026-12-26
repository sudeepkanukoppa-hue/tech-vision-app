package com.sudeep.va;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * Plays soft, gentle synthesized ambient music while any document/image/media file
 * is uploading or processing, and displays "ಅಪ್‌ಲೋಡ್ ಆಗುತ್ತಿದೆ, ದಯವಿಟ್ಟು ವೇಟ್ ಮಾಡಿ".
 * Automatically stops music and dismisses dialog cleanly when processing finishes.
 */
class UploadMusic {
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static volatile boolean playing;
    private static Thread musicThread;
    private static AudioTrack track;
    private static AlertDialog dialog;

    static synchronized void show(final Activity a, final String message) {
        stop();
        playing = true;
        final String text = (message != null && message.length() > 0)
                ? message
                : Ui.t(a, "Uploading, please wait...", "ಅಪ್‌ಲೋಡ್ ಆಗುತ್ತಿದೆ, ದಯವಿಟ್ಟು ವೇಟ್ ಮಾಡಿ...");

        UI.post(new Runnable() {
            public void run() {
                if (!playing || a == null || a.isFinishing()) return;
                try {
                    LinearLayout box = new LinearLayout(a);
                    box.setOrientation(LinearLayout.VERTICAL);
                    box.setGravity(Gravity.CENTER);
                    box.setPadding(Ui.dp(a, 24), Ui.dp(a, 24), Ui.dp(a, 24), Ui.dp(a, 20));
                    box.setBackgroundColor(0xFF0E1726);

                    ProgressBar pb = new ProgressBar(a);
                    box.addView(pb);

                    TextView tv = new TextView(a);
                    tv.setText(text);
                    tv.setTextColor(Color.WHITE);
                    tv.setTextSize(17);
                    tv.setTypeface(null, Typeface.BOLD);
                    tv.setGravity(Gravity.CENTER);
                    tv.setPadding(0, Ui.dp(a, 16), 0, Ui.dp(a, 6));
                    box.addView(tv);

                    TextView sub = new TextView(a);
                    sub.setText(Ui.t(a, "♪ Soft music playing while ready...", "♪ ಸಿದ್ಧವಾಗುವ ತನಕ ಸೌಮ್ಯ ಸಂಗೀತ ಬರುತ್ತಿದೆ..."));
                    sub.setTextColor(0xFF81D4FA);
                    sub.setTextSize(13);
                    sub.setGravity(Gravity.CENTER);
                    box.addView(sub);

                    dialog = new AlertDialog.Builder(a)
                            .setView(box)
                            .setCancelable(false)
                            .create();
                    dialog.show();
                } catch (Throwable ignored) { }
            }
        });

        startSoftAmbientLoop();
    }

    private static void startSoftAmbientLoop() {
        musicThread = new Thread("TV_UploadMusic") {
            public void run() {
                final int sr = 22050;
                // Gentle 4-chord ambient loop (C maj -> A min -> F maj -> G maj), 2s each
                double[][] chords = new double[][]{
                        {261.63, 329.63, 392.00},
                        {220.00, 261.63, 329.63},
                        {174.61, 220.00, 261.63},
                        {196.00, 246.94, 293.66}
                };
                int segSamples = sr * 2;
                int bufBytes = Math.max(4096, AudioTrack.getMinBufferSize(
                        sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT));
                AudioTrack at = null;
                try {
                    if (Build.VERSION.SDK_INT >= 21) {
                        AudioAttributes attrs = new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build();
                        AudioFormat fmt = new AudioFormat.Builder()
                                .setSampleRate(sr)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build();
                        at = new AudioTrack(attrs, fmt, bufBytes, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE);
                    } else {
                        at = new AudioTrack(AudioManager.STREAM_MUSIC, sr, AudioFormat.CHANNEL_OUT_MONO,
                                AudioFormat.ENCODING_PCM_16BIT, bufBytes, AudioTrack.MODE_STREAM);
                    }
                    track = at;
                    at.play();

                    short[] chunk = new short[1024];
                    int chordIdx = 0;
                    int posInSeg = 0;
                    while (playing) {
                        double[] notes = chords[chordIdx];
                        for (int i = 0; i < chunk.length && playing; i++) {
                            double t = (double) posInSeg / sr;
                            double env = Math.sin(Math.PI * Math.min(1.0, (double) posInSeg / segSamples));
                            // Gentle shimmer volume (~14%) so it never disturbs TalkBack
                            double sample = 0.0;
                            for (double f : notes) {
                                sample += Math.sin(2.0 * Math.PI * f * t);
                            }
                            double val = (sample / notes.length) * env * 0.14 * 32767.0;
                            chunk[i] = (short) val;
                            posInSeg++;
                            if (posInSeg >= segSamples) {
                                posInSeg = 0;
                                chordIdx = (chordIdx + 1) % chords.length;
                                notes = chords[chordIdx];
                            }
                        }
                        if (!playing) break;
                        at.write(chunk, 0, chunk.length);
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (at != null) {
                        try { at.stop(); } catch (Throwable ignored) { }
                        try { at.release(); } catch (Throwable ignored) { }
                    }
                    if (track == at) track = null;
                }
            }
        };
        musicThread.start();
    }

    static synchronized void stop() {
        playing = false;
        final AudioTrack at = track;
        track = null;
        if (at != null) {
            try { at.pause(); at.flush(); } catch (Throwable ignored) { }
        }
        final AlertDialog d = dialog;
        dialog = null;
        if (d != null) {
            UI.post(new Runnable() {
                public void run() {
                    try { if (d.isShowing()) d.dismiss(); } catch (Throwable ignored) { }
                }
            });
        }
    }
}
