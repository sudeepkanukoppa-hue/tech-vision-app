package com.sudeep.va;

import android.app.Activity;
import android.app.AlertDialog;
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
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Accessible OCR & processing progress dialog with:
 *  - Soft ambient sound + "Mute Sound" / "Unmute Sound" toggle button
 *  - "Cancel" button to stop active OCR / processing at any time
 *  - Live "Estimated time remaining" timer (does not spam TalkBack every second)
 */
class UploadMusic {
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static volatile boolean playing;
    private static volatile boolean muted;
    private static volatile boolean cancelled;
    private static volatile long startedAtMs;
    private static volatile long estimatedTotalMs;
    private static volatile int doneUnits;
    private static volatile int totalUnits;
    private static volatile Runnable onCancelCb;

    private static Thread musicThread;
    private static AudioTrack track;
    private static AlertDialog dialog;
    private static TextView statusTv;
    private static TextView soundTv;
    private static TextView etaTv;
    private static Button muteBtn;
    private static Activity hostActivity;

    private static final Runnable etaTicker = new Runnable() {
        public void run() {
            if (!playing) return;
            updateEtaView();
            UI.postDelayed(this, 1000L);
        }
    };

    static boolean isCancelled() {
        return cancelled;
    }

    static synchronized void show(final Activity a, final String message) {
        show(a, message, null);
    }

    static synchronized void show(final Activity a, final String message, final Runnable onCancel) {
        stop();
        playing = true;
        muted = false;
        cancelled = false;
        startedAtMs = System.currentTimeMillis();
        estimatedTotalMs = 0L;
        doneUnits = 0;
        totalUnits = 0;
        onCancelCb = onCancel;
        hostActivity = a;

        final String text = (message != null && message.length() > 0)
                ? message
                : Ui.t(a, "Uploading, please wait...", "ಅಪ್‌ಲೋಡ್ ಆಗುತ್ತಿದೆ, ದಯವಿಟ್ಟು ವೇಟ್ ಮಾಡಿ...");

        UI.post(new Runnable() {
            public void run() {
                if (!playing || a == null || a.isFinishing()) return;
                if (Build.VERSION.SDK_INT >= 17 && a.isDestroyed()) return;
                try {
                    LinearLayout box = new LinearLayout(a);
                    box.setOrientation(LinearLayout.VERTICAL);
                    box.setGravity(Gravity.CENTER);
                    box.setPadding(Ui.dp(a, 22), Ui.dp(a, 22), Ui.dp(a, 22), Ui.dp(a, 18));
                    box.setBackgroundColor(0xFF0E1726);

                    ProgressBar pb = new ProgressBar(a);
                    box.addView(pb);

                    statusTv = new TextView(a);
                    statusTv.setText(text);
                    statusTv.setTextColor(Color.WHITE);
                    statusTv.setTextSize(17);
                    statusTv.setTypeface(null, Typeface.BOLD);
                    statusTv.setGravity(Gravity.CENTER);
                    statusTv.setPadding(0, Ui.dp(a, 14), 0, Ui.dp(a, 6));
                    box.addView(statusTv);

                    etaTv = new TextView(a);
                    etaTv.setText(str(a, R.string.ocr_eta_calculating, "Estimated time remaining: Calculating…"));
                    etaTv.setTextColor(0xFFFFD54F);
                    etaTv.setTextSize(14);
                    etaTv.setTypeface(null, Typeface.BOLD);
                    etaTv.setGravity(Gravity.CENTER);
                    etaTv.setPadding(0, Ui.dp(a, 2), 0, Ui.dp(a, 4));
                    // Prevent per-second timer updates from interrupting TalkBack focus on buttons
                    etaTv.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
                    box.addView(etaTv);

                    soundTv = new TextView(a);
                    soundTv.setText(str(a, R.string.ocr_sound_playing, "♪ Soft music playing while ready…"));
                    soundTv.setTextColor(0xFF81D4FA);
                    soundTv.setTextSize(13);
                    soundTv.setGravity(Gravity.CENTER);
                    soundTv.setPadding(0, 0, 0, Ui.dp(a, 14));
                    box.addView(soundTv);

                    LinearLayout btnRow = new LinearLayout(a);
                    btnRow.setOrientation(LinearLayout.HORIZONTAL);
                    btnRow.setGravity(Gravity.CENTER);

                    muteBtn = Ui.styledButton(a,
                            str(a, R.string.ocr_mute_sound, "Mute Sound"),
                            0xFF1E3A5F, Color.WHITE,
                            new Runnable() {
                                public void run() { toggleMute(); }
                            });
                    muteBtn.setTextSize(14);
                    muteBtn.setMinimumHeight(Ui.dp(a, 48));
                    muteBtn.setContentDescription(str(a, R.string.ocr_mute_sound, "Mute Sound"));
                    LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    mp.rightMargin = Ui.dp(a, 6);
                    btnRow.addView(muteBtn, mp);

                    Button cancelBtn = Ui.styledButton(a,
                            str(a, R.string.ocr_cancel, "Cancel"),
                            0xFFB71C1C, Color.WHITE,
                            new Runnable() {
                                public void run() { cancelByUser(); }
                            });
                    cancelBtn.setTextSize(14);
                    cancelBtn.setMinimumHeight(Ui.dp(a, 48));
                    cancelBtn.setContentDescription(str(a, R.string.ocr_cancel, "Cancel"));
                    LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    cp.leftMargin = Ui.dp(a, 6);
                    btnRow.addView(cancelBtn, cp);

                    box.addView(btnRow, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                    dialog = new AlertDialog.Builder(a)
                            .setView(box)
                            .setCancelable(false)
                            .create();
                    dialog.show();
                    UI.removeCallbacks(etaTicker);
                    UI.postDelayed(etaTicker, 1000L);
                } catch (Throwable ignored) { }
            }
        });

        startSoftAmbientLoop();
    }

    static void setEstimatedDurationMs(long totalMs) {
        if (totalMs > 0L) estimatedTotalMs = totalMs;
        UI.post(new Runnable() { public void run() { updateEtaView(); } });
    }

    static void setMessage(final String msg) {
        if (msg == null) return;
        UI.post(new Runnable() {
            public void run() {
                if (playing && statusTv != null) statusTv.setText(msg);
            }
        });
    }

    static void setProgress(final int done, final int total) {
        doneUnits = Math.max(0, done);
        totalUnits = Math.max(0, total);
        UI.post(new Runnable() {
            public void run() {
                updateEtaView();
            }
        });
    }

    private static void toggleMute() {
        muted = !muted;
        if (muted) {
            final AudioTrack at = track;
            if (at != null) {
                try { at.pause(); at.flush(); } catch (Throwable ignored) { }
            }
        }
        Activity a = hostActivity;
        if (muteBtn != null && a != null) {
            String label = muted
                    ? str(a, R.string.ocr_unmute_sound, "Unmute Sound")
                    : str(a, R.string.ocr_mute_sound, "Mute Sound");
            muteBtn.setText(label);
            muteBtn.setContentDescription(label);
        }
        if (soundTv != null && a != null) {
            soundTv.setText(muted
                    ? str(a, R.string.ocr_sound_muted, "Sound muted")
                    : str(a, R.string.ocr_sound_playing, "♪ Soft music playing while ready…"));
        }
    }

    private static void cancelByUser() {
        cancelled = true;
        final Runnable cb = onCancelCb;
        onCancelCb = null;
        final Activity a = hostActivity;
        if (a != null) {
            try {
                Toast.makeText(a, str(a, R.string.ocr_cancelled_toast, "Cancelled"), Toast.LENGTH_SHORT).show();
            } catch (Throwable ignored) { }
        }
        stop();
        if (cb != null) {
            try { cb.run(); } catch (Throwable ignored) { }
        }
    }

    private static void updateEtaView() {
        Activity a = hostActivity;
        if (!playing || etaTv == null || a == null) return;
        long elapsed = Math.max(0L, System.currentTimeMillis() - startedAtMs);
        long remMs = -1L;

        if (totalUnits > 0 && doneUnits > 0 && doneUnits <= totalUnits) {
            long avgPerUnit = Math.max(400L, elapsed / doneUnits);
            remMs = avgPerUnit * (totalUnits - doneUnits);
        } else if (estimatedTotalMs > 0L) {
            remMs = Math.max(1000L, estimatedTotalMs - elapsed);
        }

        if (remMs < 0L) {
            etaTv.setText(str(a, R.string.ocr_eta_calculating, "Estimated time remaining: Calculating…"));
            return;
        }
        int totalSec = (int) Math.max(1L, (remMs + 999L) / 1000L);
        if (totalSec >= 60) {
            int min = totalSec / 60;
            int sec = totalSec % 60;
            etaTv.setText(String.format(
                    str(a, R.string.ocr_eta_minutes, "Estimated time remaining: ~%1$dm %2$ds"),
                    Integer.valueOf(min), Integer.valueOf(sec)));
        } else {
            etaTv.setText(String.format(
                    str(a, R.string.ocr_eta_seconds, "Estimated time remaining: ~%1$ds"),
                    Integer.valueOf(totalSec)));
        }
    }

    private static String str(Activity a, int resId, String fallback) {
        if (a == null) return fallback;
        try {
            return Ui.localizedString(a, resId, Ui.appLanguage(a));
        } catch (Throwable ignored) {
            try { return a.getString(resId); } catch (Throwable ig2) { return fallback; }
        }
    }

    private static void startSoftAmbientLoop() {
        musicThread = new Thread("TV_UploadMusic") {
            public void run() {
                final int sr = 22050;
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
                    if (!muted) at.play();

                    short[] chunk = new short[1024];
                    int chordIdx = 0;
                    int posInSeg = 0;
                    while (playing) {
                        if (muted) {
                            Thread.sleep(100L);
                            continue;
                        }
                        if (at.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
                            try { at.play(); } catch (Throwable ignored) { }
                        }
                        double[] notes = chords[chordIdx];
                        for (int i = 0; i < chunk.length && playing && !muted; i++) {
                            double t = (double) posInSeg / sr;
                            double env = Math.sin(Math.PI * Math.min(1.0, (double) posInSeg / segSamples));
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
                        if (!playing || muted) continue;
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
        UI.removeCallbacks(etaTicker);
        final AudioTrack at = track;
        track = null;
        if (at != null) {
            try { at.pause(); at.flush(); } catch (Throwable ignored) { }
        }
        final AlertDialog d = dialog;
        dialog = null;
        statusTv = null;
        soundTv = null;
        etaTv = null;
        muteBtn = null;
        hostActivity = null;
        onCancelCb = null;
        if (d != null) {
            UI.post(new Runnable() {
                public void run() {
                    try { if (d.isShowing()) d.dismiss(); } catch (Throwable ignored) { }
                }
            });
        }
    }
}
