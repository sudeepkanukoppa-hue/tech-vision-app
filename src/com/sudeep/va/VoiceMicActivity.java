package com.sudeep.va;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Lightweight translucent foreground Activity for Voice Typer (Tech Vision v29.0).
 *
 * Why this exists:
 * Android 12-17+ silently block microphone capture (AudioRecord returns zeros and
 * SpeechRecognizer returns ERROR_INSUFFICIENT_PERMISSIONS / ERROR_CLIENT) when started
 * from a background Service while another app (e.g., WhatsApp) is on screen.
 * Launching this tiny translucent Activity puts Tech Vision into Android's real top
 * foreground state for the duration of recording, keeps the user's app visible behind
 * it, and calls finish() immediately on Stop so focus returns straight back to the
 * EditText for instant auto-paste!
 */
public class VoiceMicActivity extends Activity {
    private static final int REQ_MIC = 9021;
    private static volatile VoiceMicActivity current;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private VoiceTranscriber transcriber;
    private TextView statusTv;
    private Button actionBtn;
    private boolean finished;
    private boolean srFallbackDone;

    static boolean isActive() {
        return current != null && !current.isFinishing() && !current.finished;
    }

    static boolean stopActive() {
        final VoiceMicActivity act = current;
        if (act == null || act.isFinishing() || act.finished) return false;
        act.runOnUiThread(new Runnable() {
            public void run() {
                if (act.transcriber != null && act.transcriber.isRecording()) {
                    act.transcriber.stopAndTranscribe(act.listener);
                } else {
                    act.cancelAndClose();
                }
            }
        });
        return true;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        overridePendingTransition(0, 0);
        current = this;

        // Keep window compact, transparent, and non-dimming so the user's app stays visible behind it
        getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);

        buildPillUi();

        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission("android.permission.RECORD_AUDIO") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.RECORD_AUDIO"}, REQ_MIC);
            return;
        }
        startCaptureNow();
    }

    private void buildPillUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.TRANSPARENT);

        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        pill.setBackground(Ui.roundStroke(0xF01B1B24, 0x99FFFFFF, 1, 16, this));
        pill.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        if (Build.VERSION.SDK_INT >= 21) pill.setElevation(Ui.dp(this, 8));

        statusTv = new TextView(this);
        statusTv.setText(Ui.t(this, "🎤 Starting mic...", "🎤 ಮೈಕ್ ಆರಂಭವಾಗುತ್ತಿದೆ..."));
        statusTv.setTextColor(Color.WHITE);
        statusTv.setTextSize(13);
        statusTv.setMaxWidth(Ui.dp(this, 175));
        statusTv.setPadding(0, 0, Ui.dp(this, 8), 0);
        pill.addView(statusTv);

        actionBtn = Ui.styledButton(this, "■ " + Ui.t(this, "Stop", "ನಿಲ್ಲಿಸಿ"),
                0xFFC62828, Color.WHITE, new Runnable() {
                    public void run() {
                        if (transcriber != null && transcriber.isRecording()) {
                            transcriber.stopAndTranscribe(listener);
                        }
                    }
                });
        actionBtn.setTextSize(12);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.rightMargin = Ui.dp(this, 6);
        pill.addView(actionBtn, sp);

        // Close button strictly at bottom-right end of the pill
        Button closeBtn = Ui.closeButton(this, "✕ " + Ui.t(this, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(this, "Close Voice Input", "ವಾಯ್ಸ್ ಇನ್ಪುಟ್ ಕ್ಲೋಸ್"),
                new Runnable() { public void run() { cancelAndClose(); } });
        closeBtn.setTextSize(12);
        pill.addView(closeBtn);

        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        fp.rightMargin = Ui.dp(this, 12);
        fp.bottomMargin = Ui.navBarHeight(this) + Ui.dp(this, 16);
        root.addView(pill, fp);

        setContentView(root);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MIC) {
            if (grantResults != null && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startCaptureNow();
            } else {
                Ui.toast(this, Ui.t(this, "Allow microphone permission first", "ಮೊದಲು ಮೈಕ್ರೋಫೋನ್ ಅನುಮತಿ ನೀಡಿ"));
                closeNow();
            }
        }
    }

    private void startCaptureNow() {
        if (finished) return;
        // Safely promote Quick foreground service mic type while we are in real top foreground!
        try {
            Quick.updateFgTypes(Quick.getActiveProjection() != null,
                    Assist.running != null && Assist.running.isLive(), true);
        } catch (Throwable ignored) { }

        transcriber = new VoiceTranscriber(this);
        transcriber.start(listener);
        Quick.refreshVoiceButton(true, false);
    }

    private final VoiceTranscriber.Listener listener = new VoiceTranscriber.Listener() {
        public void onRecordingStarted() {
            if (finished) return;
            String lbl = transcriber != null && transcriber.isCapturingInternalAudio()
                    ? Ui.t(VoiceMicActivity.this, "🎤 Mic + Audio...", "🎤 ಮೈಕ್ + ಆಡಿಯೋ...")
                    : Ui.t(VoiceMicActivity.this, "🎤 Speak now...", "🎤 ಈಗ ಮಾತನಾಡಿ...");
            statusTv.setText(lbl);
            actionBtn.setEnabled(true);
            actionBtn.setText("■ " + Ui.t(VoiceMicActivity.this, "Stop", "ನಿಲ್ಲಿಸಿ"));
            Quick.refreshVoiceButton(true, false);
        }

        public void onTranscribing() {
            if (finished) return;
            statusTv.setText(Ui.t(VoiceMicActivity.this, "⏳ Converting...", "⏳ ಪರಿವರ್ತಿಸುತ್ತಿದೆ..."));
            actionBtn.setEnabled(false);
            Quick.refreshVoiceButton(false, true);
        }

        public void onResult(final String text) {
            if (finished) return;
            closeNow();
            // Deliver text AFTER finish() so focus returns to WhatsApp/EditText before ACTION_PASTE!
            Quick.deliverVoiceResult(text);
        }

        public void onError(String message) {
            if (finished) return;
            // If primary capture got silence or errored once, try built-in SpeechRecognizer while foreground!
            if (!srFallbackDone && transcriber != null
                    && message != null
                    && (message.contains("No voice") || message.contains("ಧ್ವನಿ ಕೇಳಿಸಲಿಲ್ಲ")
                    || message.contains("Too short") || message.contains("ಚಿಕ್ಕದಾಗಿದೆ")
                    || message.contains("check internet") || message.contains("ಇಂಟರ್ನೆಟ್")
                    || message.contains("HTTP "))) {
                srFallbackDone = true;
                statusTv.setText(Ui.t(VoiceMicActivity.this, "🎤 Listening (backup)...", "🎤 ಮತ್ತೆ ಕೇಳುತ್ತಿದೆ..."));
                Ui.shortToast(VoiceMicActivity.this, message);
                transcriber.startBackupRecognizer(listener);
                return;
            }
            Ui.toast(VoiceMicActivity.this, Ui.t(VoiceMicActivity.this, "Voice typing: ", "ವಾಯ್ಸ್ ಟೈಪಿಂಗ್: ") + message);
            closeNow();
        }

        public void onCancelled() {
            closeNow();
        }
    };

    private void cancelAndClose() {
        if (transcriber != null) {
            transcriber.cancel(null);
        }
        closeNow();
    }

    private void closeNow() {
        if (finished) return;
        finished = true;
        if (current == this) current = null;
        Quick.refreshVoiceButton(false, false);
        try {
            Quick.updateFgTypes(Quick.getActiveProjection() != null,
                    Assist.running != null && Assist.running.isLive(),
                    Assist.running != null && Assist.running.isLive());
        } catch (Throwable ignored) { }
        finish();
        overridePendingTransition(0, 0);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (transcriber != null && transcriber.isRecording()) {
            transcriber.stopAndTranscribe(listener);
        }
    }

    @Override
    public void onBackPressed() {
        cancelAndClose();
    }

    @Override
    protected void onDestroy() {
        if (current == this) current = null;
        if (transcriber != null && !finished) {
            transcriber.cancel(null);
        }
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
