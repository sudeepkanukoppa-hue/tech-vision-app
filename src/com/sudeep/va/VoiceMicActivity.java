package com.sudeep.va;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;

/**
 * Single-Mode Continuous Voice Typer (Tech Vision v30.0):
 * - Uses Android's built-in SpeechRecognizer as the sole, reliable voice input method
 *   (no confusing dual modes!).
 * - Runs continuously inside a translucent top-foreground Activity so Android 12-17+
 *   never block microphone capture, automatically restarting listening between pauses
 *   until the user explicitly taps Stop ("ನಿಲ್ಲಿಸಿ").
 * - Combines all finalized chunks + any trailing partial words on Stop, finishes cleanly
 *   so focus returns to the Edit Box, saves to Clipboard, auto-pastes if focused,
 *   reads back EVERYTHING written aloud FIRST, and THEN announces "Saved to clipboard"
 *   ("ಕ್ಲಿಪ್‌ಬೋರ್ಡ್‌ನಲ್ಲಿ ಸೇವ್ ಆಗಿದೆ")!
 */
public class VoiceMicActivity extends Activity {
    private static final int REQ_MIC = 9021;
    private static volatile VoiceMicActivity current;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final StringBuilder accumulated = new StringBuilder();
    private String lastPartial = "";
    private SpeechRecognizer recognizer;
    private TextView statusTv;
    private Button stopBtn;
    private boolean userStopped;
    private boolean finished;
    private boolean listeningNow;

    static boolean isActive() {
        return current != null && !current.isFinishing() && !current.finished;
    }

    static boolean stopActive() {
        final VoiceMicActivity act = current;
        if (act == null || act.isFinishing() || act.finished) return false;
        act.runOnUiThread(new Runnable() {
            public void run() {
                act.stopAndDeliver();
            }
        });
        return true;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        overridePendingTransition(0, 0);
        current = this;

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
        startContinuousSession();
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
        statusTv.setText(Ui.t(this, "🎤 Listening continuously...", "🎤 ನಿರಂತರವಾಗಿ ಕೇಳುತ್ತಿದೆ..."));
        statusTv.setTextColor(Color.WHITE);
        statusTv.setTextSize(13);
        statusTv.setMaxWidth(Ui.dp(this, 195));
        statusTv.setMaxLines(2);
        statusTv.setPadding(0, 0, Ui.dp(this, 8), 0);
        pill.addView(statusTv);

        stopBtn = Ui.styledButton(this, "■ " + Ui.t(this, "Stop", "ನಿಲ್ಲಿಸಿ"),
                0xFFC62828, Color.WHITE, new Runnable() {
                    public void run() { stopAndDeliver(); }
                });
        stopBtn.setContentDescription(Ui.t(this, "Stop and save voice typing", "ನಿಲ್ಲಿಸಿ ಮತ್ತು ಸೇವ್ ಮಾಡಿ"));
        stopBtn.setTextSize(12);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.rightMargin = Ui.dp(this, 6);
        pill.addView(stopBtn, sp);

        Button closeBtn = Ui.closeButton(this, "✕ " + Ui.t(this, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(this, "Cancel Voice Input", "ವಾಯ್ಸ್ ಇನ್ಪುಟ್ ರದ್ದು"),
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
                startContinuousSession();
            } else {
                Ui.toast(this, Ui.t(this, "Allow microphone permission first", "ಮೊದಲು ಮೈಕ್ರೋಫೋನ್ ಅನುಮತಿ ನೀಡಿ"));
                closeNow();
            }
        }
    }

    private void startContinuousSession() {
        if (finished) return;
        userStopped = false;
        accumulated.setLength(0);
        lastPartial = "";
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Ui.toast(this, Ui.t(this, "Voice recognition unavailable on this device", "ಈ ಫೋನ್‌ನಲ್ಲಿ ವಾಯ್ಸ್ ರೆಕಗ್ನಿಷನ್ ಲಭ್ಯವಿಲ್ಲ"));
            closeNow();
            return;
        }
        Quick.refreshVoiceButton(true, false);
        Ui.playVoiceStartChime(new Runnable() {
            public void run() {
                if (!finished && !userStopped) {
                    beginListenCycle();
                }
            }
        });
    }

    private final Runnable restartRunnable = new Runnable() {
        public void run() {
            if (!finished && !userStopped) {
                beginListenCycle();
            }
        }
    };

    private void beginListenCycle() {
        if (finished || userStopped) return;
        try {
            destroyRecognizer();
            recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(new RecognitionListener() {
                public void onReadyForSpeech(Bundle params) {
                    listeningNow = true;
                    updatePreviewStatus();
                }
                public void onBeginningOfSpeech() { }
                public void onRmsChanged(float rmsdB) { }
                public void onBufferReceived(byte[] buffer) { }
                public void onEndOfSpeech() { }
                public void onPartialResults(Bundle partialResults) {
                    if (finished) return;
                    ArrayList<String> list = partialResults == null ? null
                            : partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty()) {
                        String p = list.get(0) == null ? "" : list.get(0).trim();
                        if (p.length() > 0) {
                            lastPartial = p;
                            updatePreviewStatus();
                        }
                    }
                }
                public void onResults(Bundle results) {
                    listeningNow = false;
                    ArrayList<String> list = results == null ? null
                            : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    String chunk = (list != null && !list.isEmpty() && list.get(0) != null)
                            ? list.get(0).trim() : "";
                    if (chunk.length() == 0 && lastPartial.length() > 0) {
                        chunk = lastPartial;
                    }
                    lastPartial = "";
                    appendChunk(chunk);
                    updatePreviewStatus();
                    if (userStopped) {
                        finalizeAndDeliver();
                    } else if (!finished) {
                        // Seamlessly continue listening until user explicitly taps Stop!
                        ui.removeCallbacks(restartRunnable);
                        ui.postDelayed(restartRunnable, 130);
                    }
                }
                public void onError(int error) {
                    listeningNow = false;
                    if (userStopped) {
                        if (lastPartial.length() > 0) {
                            appendChunk(lastPartial);
                            lastPartial = "";
                        }
                        finalizeAndDeliver();
                        return;
                    }
                    if (finished) return;
                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        Ui.toast(VoiceMicActivity.this, Ui.t(VoiceMicActivity.this,
                                "Allow microphone permission first", "ಮೊದಲು ಮೈಕ್ರೋಫೋನ್ ಅನುಮತಿ ನೀಡಿ"));
                        closeNow();
                        return;
                    }
                    // Keep going continuously across pauses / no-match / busy errors until Stop!
                    ui.removeCallbacks(restartRunnable);
                    long delay = (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                            || error == SpeechRecognizer.ERROR_AUDIO) ? 420 : 180;
                    ui.postDelayed(restartRunnable, delay);
                }
                public void onEvent(int eventType, Bundle params) { }
            });

            String langPref = Ui.lang(this);
            String bcp = "Kannada".equals(langPref) ? "kn-IN"
                    : "Hindi".equals(langPref) ? "hi-IN" : "en-IN";
            Intent ri = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            ri.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            ri.putExtra(RecognizerIntent.EXTRA_LANGUAGE, bcp);
            ri.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, bcp);
            ri.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
            ri.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            ri.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L);
            ri.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L);
            ri.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            recognizer.startListening(ri);
        } catch (Throwable e) {
            if (!finished && !userStopped) {
                ui.removeCallbacks(restartRunnable);
                ui.postDelayed(restartRunnable, 500);
            }
        }
    }

    private void appendChunk(String chunk) {
        if (chunk == null) return;
        String clean = chunk.trim();
        if (clean.length() == 0) return;
        if (accumulated.length() > 0) accumulated.append(' ');
        accumulated.append(clean);
    }

    private void updatePreviewStatus() {
        if (statusTv == null) return;
        String combined = accumulated.toString();
        if (lastPartial.length() > 0) {
            combined = combined.length() > 0 ? combined + " " + lastPartial : lastPartial;
        }
        if (combined.length() == 0) {
            statusTv.setText(Ui.t(this, "🎤 Speak... tap Stop when done", "🎤 ಮಾತನಾಡಿ... ಮುಗಿದ ಮೇಲೆ ನಿಲ್ಲಿಸಿ ಒತ್ತಿ"));
        } else {
            String show = combined.length() > 56 ? "…" + combined.substring(combined.length() - 56) : combined;
            statusTv.setText("🎤 " + show);
        }
    }

    private void stopAndDeliver() {
        if (finished || userStopped) return;
        userStopped = true;
        ui.removeCallbacks(restartRunnable);
        if (stopBtn != null) stopBtn.setEnabled(false);
        Ui.playVoiceEndChime(null);

        if (lastPartial.length() > 0) {
            appendChunk(lastPartial);
            lastPartial = "";
        }
        // If actively listening, give recognizer up to 350ms to emit final chunk, else deliver immediately
        if (recognizer != null && listeningNow) {
            try { recognizer.stopListening(); } catch (Throwable ignored) { }
            ui.postDelayed(new Runnable() {
                public void run() {
                    if (!finished) finalizeAndDeliver();
                }
            }, 350);
        } else {
            finalizeAndDeliver();
        }
    }

    private void finalizeAndDeliver() {
        if (finished) return;
        ui.removeCallbacks(restartRunnable);
        destroyRecognizer();
        if (lastPartial.length() > 0) {
            appendChunk(lastPartial);
            lastPartial = "";
        }
        final String fullText = accumulated.toString().trim();
        closeNow();
        if (fullText.length() == 0) {
            Ui.speakAnnouncement(this, Ui.t(this, "No speech detected", "ಧ್ವನಿ ಕೇಳಿಸಲಿಲ್ಲ"));
            Ui.shortToast(this, Ui.t(this, "No speech detected", "ಧ್ವನಿ ಕೇಳಿಸಲಿಲ್ಲ"));
            return;
        }
        Quick.deliverVoiceResult(fullText);
    }

    private void cancelAndClose() {
        userStopped = true;
        ui.removeCallbacks(restartRunnable);
        destroyRecognizer();
        closeNow();
    }

    private void destroyRecognizer() {
        listeningNow = false;
        if (recognizer != null) {
            try { recognizer.stopListening(); } catch (Throwable ignored) { }
            try { recognizer.cancel(); } catch (Throwable ignored) { }
            try { recognizer.destroy(); } catch (Throwable ignored) { }
            recognizer = null;
        }
    }

    private void closeNow() {
        if (finished) return;
        finished = true;
        if (current == this) current = null;
        Quick.refreshVoiceButton(false, false);
        finish();
        overridePendingTransition(0, 0);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        stopAndDeliver();
    }

    @Override
    public void onBackPressed() {
        stopAndDeliver();
    }

    @Override
    protected void onDestroy() {
        if (current == this) current = null;
        ui.removeCallbacksAndMessages(null);
        destroyRecognizer();
        super.onDestroy();
    }
}
