package com.sudeep.va;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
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
 * Single-Mode Continuous Bilingual Voice Typer (Tech Vision v34.0):
 * - Fixes English spoken in Kannada mode being forced into Kannada script!
 * - Includes a 1-tap Language Mode button right inside the floating pill:
 *     AUTO (KN+EN auto-detect + bilingual script cleanup) -> Kannada -> English -> Hindi.
 *   Switching language mid-dictation keeps all previously spoken words intact!
 * - Android 14+ uses native EXTRA_ENABLE_LANGUAGE_DETECTION + EXTRA_ENABLE_LANGUAGE_SWITCH
 *   with ["kn-IN", "en-IN", "hi-IN"], and AUTO mode also runs a fast bilingual script fixer
 *   so English words accidentally transliterated into Kannada script return to clean English!
 * - Saves to Clipboard, auto-pastes into focused Edit Box, reads back text, then announces saved.
 */
public class VoiceMicActivity extends Activity {
    private static final int REQ_MIC = 9021;
    private static final String PREF_VOICE_LANG = "voice_type_lang";
    private static final String[] MODE_VALUES = {"AUTO", "English", "Kannada", "Hindi"};
    private static final String[] MODE_LABELS = {"🌐 Auto", "🇬🇧 EN", "ಕನ್ನಡ", "हिन्दी"};
    private static volatile VoiceMicActivity current;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final StringBuilder accumulated = new StringBuilder();
    private String lastPartial = "";
    private SpeechRecognizer recognizer;
    private TextView statusTv;
    private Button stopBtn, langBtn;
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

    static String selectedVoiceMode(Context ctx) {
        SharedPreferences prefs = ctx.getSharedPreferences("va", Context.MODE_PRIVATE);
        String saved = prefs.getString(PREF_VOICE_LANG, "AUTO");
        if (saved == null || saved.trim().length() == 0) return "AUTO";
        return saved.trim();
    }

    private static String modeLabel(String mode) {
        for (int i = 0; i < MODE_VALUES.length; i++) {
            if (MODE_VALUES[i].equalsIgnoreCase(mode)) return MODE_LABELS[i];
        }
        return MODE_LABELS[0];
    }

    /** Builds a SpeechRecognizer Intent honoring AUTO (KN+EN+HI) or explicit language choice. */
    static Intent buildSpeechIntent(Context ctx, String callingPackage) {
        String mode = selectedVoiceMode(ctx);
        String appLang = Ui.lang(ctx);
        Intent ri = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        ri.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        ri.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, callingPackage);
        ri.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        ri.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L);
        ri.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L);
        ri.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);

        if ("English".equalsIgnoreCase(mode)) {
            ri.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN");
            ri.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "en-IN");
            ri.putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, true);
        } else if ("Kannada".equalsIgnoreCase(mode)) {
            ri.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "kn-IN");
            ri.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "kn-IN");
        } else if ("Hindi".equalsIgnoreCase(mode)) {
            ri.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN");
            ri.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "hi-IN");
        } else {
            // AUTO mode: enable native bilingual detection & switching between Kannada, English, and Hindi!
            String primary = "Kannada".equals(appLang) ? "kn-IN" : "Hindi".equals(appLang) ? "hi-IN" : "en-IN";
            String[] allowed = new String[]{"kn-IN", "en-IN", "hi-IN"};
            ArrayList<String> allowedList = new ArrayList<String>();
            allowedList.add("kn-IN");
            allowedList.add("en-IN");
            allowedList.add("hi-IN");
            ri.putExtra(RecognizerIntent.EXTRA_LANGUAGE, primary);
            ri.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, primary);
            ri.putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", allowed);
            ri.putExtra("android.speech.extra.ENABLE_LANGUAGE_DETECTION", true);
            ri.putStringArrayListExtra("android.speech.extra.LANGUAGE_DETECTION_ALLOWED_LANGUAGES", allowedList);
            ri.putExtra("android.speech.extra.ENABLE_LANGUAGE_SWITCH", "high_precision");
            if (Build.VERSION.SDK_INT >= 34) {
                try {
                    ri.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true);
                    ri.putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, allowedList);
                    ri.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_HIGH_PRECISION);
                } catch (Throwable ignored) { }
            }
        }
        return ri;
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
        pill.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        if (Build.VERSION.SDK_INT >= 21) pill.setElevation(Ui.dp(this, 8));

        statusTv = new TextView(this);
        statusTv.setText(Ui.t(this, "🎤 Listening...", "🎤 ಕೇಳುತ್ತಿದೆ..."));
        statusTv.setTextColor(Color.WHITE);
        statusTv.setTextSize(12);
        statusTv.setMaxWidth(Ui.dp(this, 145));
        statusTv.setMaxLines(2);
        statusTv.setPadding(0, 0, Ui.dp(this, 6), 0);
        pill.addView(statusTv);

        // 1-tap Voice Typing Language Toggle (Auto / EN / Kannada / Hindi) — preserves already spoken words!
        langBtn = Ui.styledButton(this, modeLabel(selectedVoiceMode(this)),
                0xFF1E3A5F, 0xFF4FC3F7, new Runnable() {
                    public void run() { cycleVoiceLang(); }
                });
        langBtn.setTextSize(11);
        langBtn.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
        langBtn.setContentDescription(Ui.t(this, "Switch voice typing language: Auto, English, Kannada, or Hindi",
                "ವಾಯ್ಸ್ ಟೈಪಿಂಗ್ ಭಾಷೆ ಬದಲಿಸಿ: ಆಟೋ, ಇಂಗ್ಲಿಷ್, ಕನ್ನಡ, ಅಥವಾ ಹಿಂದಿ"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Ui.dp(this, 6);
        pill.addView(langBtn, lp);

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
        fp.rightMargin = Ui.dp(this, 10);
        fp.bottomMargin = Ui.navBarHeight(this) + Ui.dp(this, 16);
        root.addView(pill, fp);

        setContentView(root);
    }

    private void cycleVoiceLang() {
        String cur = selectedVoiceMode(this);
        int idx = 0;
        for (int i = 0; i < MODE_VALUES.length; i++) {
            if (MODE_VALUES[i].equalsIgnoreCase(cur)) { idx = i; break; }
        }
        int next = (idx + 1) % MODE_VALUES.length;
        String nextVal = MODE_VALUES[next];
        getSharedPreferences("va", Context.MODE_PRIVATE).edit().putString(PREF_VOICE_LANG, nextVal).apply();
        if (langBtn != null) langBtn.setText(MODE_LABELS[next]);

        // Preserve any trailing words spoken so far before restarting recognizer in the new language
        if (lastPartial.length() > 0) {
            appendChunk(lastPartial);
            lastPartial = "";
        }
        String spokenName = "AUTO".equals(nextVal) ? Ui.t(this, "Auto Kannada and English", "ಆಟೋ ಕನ್ನಡ ಮತ್ತು ಇಂಗ್ಲಿಷ್") : nextVal;
        Ui.shortToast(this, Ui.t(this, "Voice language: ", "ವಾಯ್ಸ್ ಭಾಷೆ: ") + spokenName);
        if (!finished && !userStopped) {
            ui.removeCallbacks(restartRunnable);
            destroyRecognizer();
            ui.postDelayed(restartRunnable, 120);
        }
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
                    ui.removeCallbacks(restartRunnable);
                    long delay = (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                            || error == SpeechRecognizer.ERROR_AUDIO) ? 420 : 180;
                    ui.postDelayed(restartRunnable, delay);
                }
                public void onEvent(int eventType, Bundle params) { }
            });

            recognizer.startListening(buildSpeechIntent(this, getPackageName()));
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
            statusTv.setText(Ui.t(this, "🎤 Speak... tap Stop", "🎤 ಮಾತನಾಡಿ... ನಿಲ್ಲಿಸಿ ಒತ್ತಿ"));
        } else {
            String show = combined.length() > 48 ? "…" + combined.substring(combined.length() - 48) : combined;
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
        final String mode = selectedVoiceMode(this);
        final String apiKey = getSharedPreferences("va", Context.MODE_PRIVATE).getString("key", "").trim();
        final Context appCtx = getApplicationContext();
        closeNow();
        if (fullText.length() == 0) {
            Ui.speakAnnouncement(appCtx, Ui.t(appCtx, "No speech detected", "ಧ್ವನಿ ಕೇಳಿಸಲಿಲ್ಲ"));
            Ui.shortToast(appCtx, Ui.t(appCtx, "No speech detected", "ಧ್ವನಿ ಕೇಳಿಸಲಿಲ್ಲ"));
            return;
        }
        // In AUTO mode (when key is set), restore English words that Android transliterated into Kannada script
        // and add accurate punctuation — falling back silently to raw fullText if offline/slow!
        if ("AUTO".equalsIgnoreCase(mode) && apiKey.length() > 0) {
            new Thread("TV_VoiceScriptFix") {
                public void run() {
                    final String fixed = VoiceTranscriber.refineMixedScript(apiKey, fullText);
                    new Handler(Looper.getMainLooper()).post(new Runnable() {
                        public void run() {
                            Quick.deliverVoiceResult(fixed);
                        }
                    });
                }
            }.start();
        } else {
            Quick.deliverVoiceResult(fullText);
        }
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
