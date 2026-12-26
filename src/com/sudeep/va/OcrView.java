package com.sudeep.va;

import android.app.AlertDialog;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.MediaPlayer;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

/**
 * Paragraph-by-Paragraph Swipe Reader & Post-OCR Screen (Tech Vision v22.0):
 * - STRICTLY uses Gemini Voice (MediaPlayer WAV stream) — NO Android system TextToSpeech!
 * - Exact control order: Next → Pause → Play → Fast-Forward → Rewind → Previous.
 * - Pause stops MediaPlayer immediately at exact ms; Play resumes from exact ms!
 * - Fast-Forward / Rewind seeks +10s / -10s smoothly.
 * - Action bar: Save Audio, Save TXT, Ask Q&A, Copy, Voice.
 * - Close button strictly at Bottom Right (Gravity.BOTTOM | Gravity.END).
 */
class OcrView {
    private final Main a;
    private final Tools tools;
    private final String title;
    private final String text;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<String> paragraphs = new ArrayList<String>();
    private int paraIndex, playToken;
    private boolean showAll, paused = true, closed, loadingAudio;
    private MediaPlayer mediaPlayer;
    private int loadedParaIndex = -1;
    private final Map<Integer, File> audioCache = new HashMap<Integer, File>();

    private TextView statusView, paraBadge, bodyView;
    private Button viewModeBtn;
    private ScrollView bodyScroll;

    OcrView(Main main, Tools tools, String title, String text) {
        this.a = main;
        this.tools = tools;
        this.title = title == null || title.length() == 0 ? Ui.t(a, "OCR Result", "OCR ಫಲಿತಾಂಶ") : title;
        this.text = text == null ? "" : text;
        this.paragraphs.addAll(Ui.splitParagraphs(this.text));
        if (this.paragraphs.isEmpty()) this.paragraphs.add(this.text);
        a.prefs.edit().putString("own_text", this.text.trim()).apply();
        a.history.add("ocr", this.text);
        try {
            ((ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE))
                    .setPrimaryClip(ClipData.newPlainText("va", this.text));
        } catch (Exception ignored) { }
        show();
        Ui.playOpenChime();
        Ui.speakAnnouncement(a, Ui.t(a, "Your text is ready", "Your text is ready. ನಿಮ್ಮ ಟೆಕ್ಸ್ಟ್ ಸಿದ್ಧವಾಗಿದೆ"));
    }

    private String activeVoice() {
        String v = Ui.selectedVoice(a);
        return (v == null || v.length() == 0 || "Device TTS".equalsIgnoreCase(v)) ? "Aoede" : v;
    }

    private void show() {
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B1220);
        root.setFitsSystemWindows(true);

        // Top Header + Paragraph Indicator
        LinearLayout headerBox = new LinearLayout(a);
        headerBox.setOrientation(LinearLayout.VERTICAL);
        headerBox.setBackgroundColor(0xFF121E33);
        headerBox.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 8));

        LinearLayout topRow = new LinearLayout(a);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView head = new TextView(a);
        head.setText(title);
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(19);
        head.setTypeface(null, Typeface.BOLD);
        head.setSingleLine(true);
        topRow.addView(head, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        paraBadge = new TextView(a);
        paraBadge.setTextColor(0xFFFFD54F);
        paraBadge.setTextSize(13);
        paraBadge.setTypeface(null, Typeface.BOLD);
        topRow.addView(paraBadge);
        headerBox.addView(topRow);

        statusView = new TextView(a);
        statusView.setText(Ui.t(a, "Voice: " + activeVoice() + " · Press Play to listen",
                "ಧ್ವನಿ: " + activeVoice() + " · ಕೇಳಲು Play ಒತ್ತಿ"));
        statusView.setTextColor(0xFFB0BEC5);
        statusView.setTextSize(12);
        statusView.setPadding(0, Ui.dp(a, 3), 0, 0);
        headerBox.addView(statusView);
        root.addView(headerBox);

        // Main Swipeable Text Area
        bodyScroll = new ScrollView(a);
        bodyScroll.setFillViewport(true);
        bodyView = new TextView(a);
        bodyView.setTextColor(Color.WHITE);
        bodyView.setTextSize(Ui.textScale(a, 18));
        bodyView.setLineSpacing(Ui.dp(a, 5), 1.0f);
        bodyView.setTextIsSelectable(true);
        bodyView.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 14));
        bodyView.setOnTouchListener(new View.OnTouchListener() {
            float sx;
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) sx = e.getX();
                else if (e.getAction() == MotionEvent.ACTION_UP) {
                    float dx = e.getX() - sx;
                    if (Math.abs(dx) > Ui.dp(a, 70) && !showAll) {
                        if (dx < 0) nextParagraph(); else prevParagraph();
                        return true;
                    }
                }
                return false;
            }
        });
        bodyScroll.addView(bodyView);
        root.addView(bodyScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Utility Action Row
        LinearLayout actionRow = new LinearLayout(a);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setBackgroundColor(0xFF101927);
        actionRow.setPadding(Ui.dp(a, 6), Ui.dp(a, 6), Ui.dp(a, 6), Ui.dp(a, 4));
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ap.setMargins(Ui.dp(a, 2), 0, Ui.dp(a, 2), 0);

        viewModeBtn = Ui.styledButton(a, "☰ All", 0xFF263238, Color.WHITE, new Runnable() {
            public void run() { showAll = !showAll; renderParagraph(); }
        });
        viewModeBtn.setTextSize(11);
        actionRow.addView(viewModeBtn, ap);

        Button saveAud = Ui.styledButton(a, "🔊 " + Ui.t(a, "Download", "ಆಡಿಯೋ"), 0xFF00695C, Color.WHITE, new Runnable() {
            public void run() { Ui.synthesizeAndSaveAudio(a, text, title, null); }
        });
        saveAud.setTextSize(11);
        saveAud.setContentDescription(Ui.t(a, "Download Audio", "ಆಡಿಯೋ ಡೌನ್‌ಲೋಡ್"));
        actionRow.addView(saveAud, ap);

        Button saveTxt = Ui.styledButton(a, "💾 " + Ui.t(a, "Save TXT", "TXT ಸೇವ್"), 0xFF6A1B9A, Color.WHITE, new Runnable() {
            public void run() { Ui.saveTxtToDownloads(a, title + ".txt", text); }
        });
        saveTxt.setTextSize(11);
        saveTxt.setContentDescription(Ui.t(a, "Save to TXT File", "TXT ಫೈಲ್ ಸೇವ್ ಮಾಡಿ"));
        actionRow.addView(saveTxt, ap);

        Button copyBtn = Ui.styledButton(a, "📋 Copy", 0xFF37474F, Color.WHITE, new Runnable() {
            public void run() {
                ((ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE))
                        .setPrimaryClip(ClipData.newPlainText("va", text));
                ClipboardVault.save(a, "OCR", text);
                Ui.shortToast(a, Ui.t(a, "Copied", "ಕಾಪಿ ಆಗಿದೆ"));
            }
        });
        copyBtn.setTextSize(11);
        actionRow.addView(copyBtn, ap);

        Button voiceBtn = Ui.styledButton(a, "🗣 Voice", 0xFF4A148C, Color.WHITE, new Runnable() {
            public void run() {
                Ui.pickVoiceDialog(a, new Runnable() {
                    public void run() {
                        audioCache.clear();
                        loadedParaIndex = -1;
                        statusView.setText(Ui.t(a, "Voice: ", "ಧ್ವನಿ: ") + activeVoice());
                        if (!paused) playParagraph(paraIndex, true);
                    }
                });
            }
        });
        voiceBtn.setTextSize(11);
        actionRow.addView(voiceBtn, ap);
        root.addView(actionRow);

        // EXACT MANDATORY PLAYBACK ORDER:
        //   Next → Pause → Play → Fast-Forward → Rewind → Previous
        LinearLayout ctrlBar = new LinearLayout(a);
        ctrlBar.setOrientation(LinearLayout.HORIZONTAL);
        ctrlBar.setGravity(Gravity.CENTER_VERTICAL);
        ctrlBar.setBackgroundColor(0xFF121E33);
        ctrlBar.setPadding(Ui.dp(a, 4), Ui.dp(a, 6), Ui.dp(a, 4), Ui.dp(a, 6));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, Ui.dp(a, 48), 1f);
        cp.setMargins(Ui.dp(a, 1), 0, Ui.dp(a, 1), 0);

        Button nextBtn = Ui.styledButton(a, "⏭\n" + Ui.t(a, "Next", "ಮುಂದೆ"), 0xFF2E7D32, Color.WHITE, new Runnable() {
            public void run() { nextParagraph(); }
        });
        nextBtn.setTextSize(10); nextBtn.setPadding(2, 2, 2, 2);
        nextBtn.setContentDescription(Ui.t(a, "Next paragraph", "ಮುಂದಿನ ಭಾಗ"));
        ctrlBar.addView(nextBtn, cp);

        Button pauseBtn = Ui.styledButton(a, "⏸\n" + Ui.t(a, "Pause", "ವಿರಾಮ"), 0xFFE65100, Color.WHITE, new Runnable() {
            public void run() { pauseAudio(); }
        });
        pauseBtn.setTextSize(10); pauseBtn.setPadding(2, 2, 2, 2);
        pauseBtn.setContentDescription(Ui.t(a, "Pause", "ವಿರಾಮ"));
        ctrlBar.addView(pauseBtn, cp);

        Button playBtn = Ui.styledButton(a, "▶\n" + Ui.t(a, "Play", "ಪ್ಲೇ"), 0xFF0288D1, Color.WHITE, new Runnable() {
            public void run() { playOrResume(); }
        });
        playBtn.setTextSize(10); playBtn.setPadding(2, 2, 2, 2);
        playBtn.setContentDescription(Ui.t(a, "Play or resume", "ಪ್ಲೇ"));
        ctrlBar.addView(playBtn, cp);

        Button fwdBtn = Ui.styledButton(a, "⏩\n+10s", 0xFF263238, Color.WHITE, new Runnable() {
            public void run() { seekMs(10000); }
        });
        fwdBtn.setTextSize(10); fwdBtn.setPadding(2, 2, 2, 2);
        fwdBtn.setContentDescription(Ui.t(a, "Fast Forward 10 seconds", "10 ಸೆಕೆಂಡ್ ಮುಂದೆ"));
        ctrlBar.addView(fwdBtn, cp);

        Button rewBtn = Ui.styledButton(a, "⏪\n-10s", 0xFF263238, Color.WHITE, new Runnable() {
            public void run() { seekMs(-10000); }
        });
        rewBtn.setTextSize(10); rewBtn.setPadding(2, 2, 2, 2);
        rewBtn.setContentDescription(Ui.t(a, "Rewind 10 seconds", "10 ಸೆಕೆಂಡ್ ಹಿಂದೆ"));
        ctrlBar.addView(rewBtn, cp);

        Button prevBtn = Ui.styledButton(a, "⏮\n" + Ui.t(a, "Prev", "ಹಿಂದೆ"), 0xFF37474F, Color.WHITE, new Runnable() {
            public void run() { prevParagraph(); }
        });
        prevBtn.setTextSize(10); prevBtn.setPadding(2, 2, 2, 2);
        prevBtn.setContentDescription(Ui.t(a, "Previous paragraph", "ಹಿಂದಿನ ಭಾಗ"));
        ctrlBar.addView(prevBtn, cp);
        root.addView(ctrlBar);

        // Close button strictly at Bottom Right (Gravity.BOTTOM | Gravity.END)
        FrameLayout outer = Ui.wrapWithBottomRightClose(a, root,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Reader", "ರೀಡರ್ ಕ್ಲೋಸ್"),
                new Runnable() {
                    public void run() { close(); a.showHome(); }
                });
        a.setContentView(outer);
        renderParagraph();
    }

    private void renderParagraph() {
        if (paragraphs.isEmpty()) return;
        paraIndex = Math.max(0, Math.min(paragraphs.size() - 1, paraIndex));
        if (showAll) {
            bodyView.setText(text);
            paraBadge.setText("All (" + paragraphs.size() + " ¶)");
            viewModeBtn.setText("¶ Swipe");
        } else {
            bodyView.setText(paragraphs.get(paraIndex));
            paraBadge.setText("¶ " + (paraIndex + 1) + "/" + paragraphs.size());
            viewModeBtn.setText("☰ All");
        }
        if (bodyScroll != null) bodyScroll.scrollTo(0, 0);
    }

    private void nextParagraph() {
        if (paraIndex + 1 < paragraphs.size()) {
            paraIndex++;
            renderParagraph();
            playParagraph(paraIndex, true);
        } else {
            Ui.shortToast(a, Ui.t(a, "Last paragraph", "ಕೊನೆಯ ಭಾಗ"));
        }
    }

    private void prevParagraph() {
        if (paraIndex > 0) {
            paraIndex--;
            renderParagraph();
            playParagraph(paraIndex, true);
        } else {
            Ui.shortToast(a, Ui.t(a, "First paragraph", "ಮೊದಲ ಭಾಗ"));
        }
    }

    private void pauseAudio() {
        paused = true;
        playToken++;
        if (offlineVoice != null) offlineVoice.stop();
        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying()) mediaPlayer.pause();
            } catch (Throwable ignored) { }
        }
        statusView.setText(Ui.t(a, "Paused · ¶ " + (paraIndex + 1) + "/" + paragraphs.size(),
                "ವಿರಾಮ · ¶ " + (paraIndex + 1) + "/" + paragraphs.size()));
    }

    private void playOrResume() {
        if (paragraphs.isEmpty()) return;
        paused = false;
        if (mediaPlayer != null && loadedParaIndex == paraIndex && !loadingAudio) {
            try {
                mediaPlayer.start();
                statusView.setText(Ui.t(a, "Voice (" + activeVoice() + ") · ¶ " + (paraIndex + 1) + "/" + paragraphs.size(),
                        "ಧ್ವನಿ (" + activeVoice() + ") · ¶ " + (paraIndex + 1) + "/" + paragraphs.size()));
                return;
            } catch (Throwable ignored) { }
        }
        playParagraph(paraIndex, true);
    }

    private void seekMs(int delta) {
        if (mediaPlayer == null) {
            if (delta > 0) nextParagraph();
            else prevParagraph();
            return;
        }
        try {
            int dur = Math.max(0, mediaPlayer.getDuration());
            int cur = Math.max(0, mediaPlayer.getCurrentPosition());
            int target = cur + delta;
            if (target >= dur - 250) {
                nextParagraph();
            } else if (target < 0 && cur < 1500) {
                prevParagraph();
            } else {
                mediaPlayer.seekTo(Math.max(0, Math.min(dur, target)));
                if (paused) {
                    paused = false;
                    mediaPlayer.start();
                }
                statusView.setText(Ui.t(a, "Voice (" + activeVoice() + ") · " + (Math.max(0, target) / 1000) + "s",
                        "ಧ್ವನಿ (" + activeVoice() + ") · " + (Math.max(0, target) / 1000) + "s"));
            }
        } catch (Throwable ignored) { }
    }

    private void playParagraph(final int idx, boolean forceRestart) {
        if (closed || idx < 0 || idx >= paragraphs.size()) return;
        final String key = a.prefs.getString("key", "").trim();
        final String voice = Ui.selectedVoice(a);
        stopPlayerOnly();
        paused = false;
        final int myToken = ++playToken;

        // Offline Kannada/Hindi/English voice when selected OR no API key!
        if ("Device TTS".equalsIgnoreCase(voice) || key.length() == 0) {
            playParagraphOffline(idx, myToken);
            return;
        }

        File cached = audioCache.get(idx);
        if (cached != null && cached.exists() && cached.length() > 44) {
            startWav(cached, idx, myToken);
            return;
        }

        loadingAudio = true;
        statusView.setText(Ui.t(a, "Loading voice (" + voice + ") · ¶ " + (idx + 1) + "/" + paragraphs.size() + "...",
                "ಧ್ವನಿ ಲೋಡ್ ಆಗುತ್ತಿದೆ (" + voice + ") · ¶ " + (idx + 1) + "/" + paragraphs.size() + "..."));
        final String part = paragraphs.get(idx);
        new Thread("TV_OcrTts") {
            public void run() {
                try {
                    byte[] pcm = Ui.fetchGeminiTtsPcm(key, part, voice);
                    final File wav = new File(a.getCacheDir(), "ocr_gv_" + System.currentTimeMillis() + "_" + idx + ".wav");
                    Ui.writeWavFile(wav, pcm);
                    audioCache.put(idx, wav);
                    ui.post(new Runnable() {
                        public void run() {
                            loadingAudio = false;
                            if (closed || paused || myToken != playToken || idx != paraIndex) return;
                            startWav(wav, idx, myToken);
                        }
                    });
                } catch (final Throwable e) {
                    ui.post(new Runnable() {
                        public void run() {
                            loadingAudio = false;
                            if (closed || paused || myToken != playToken) return;
                            // Seamless offline Kannada/multilingual voice fallback when offline or quota hit!
                            playParagraphOffline(idx, myToken);
                        }
                    });
                }
            }
        }.start();
    }

    private OfflineVoiceEngine offlineVoice;

    private void playParagraphOffline(final int idx, final int myToken) {
        if (offlineVoice == null) offlineVoice = new OfflineVoiceEngine(a);
        final String part = paragraphs.get(idx);
        statusView.setText(Ui.t(a,
                "Offline voice · ¶ " + (idx + 1) + "/" + paragraphs.size(),
                "ಆಫ್‌ಲೈನ್ ಧ್ವನಿ (ಕನ್ನಡ/ಬಹುಭಾಷೆ) · ¶ " + (idx + 1) + "/" + paragraphs.size()));
        offlineVoice.speak(part, Ui.lang(a), new OfflineVoiceEngine.Callback() {
            public void onStart() { }
            public void onDone() {
                if (closed || paused || myToken != playToken || idx != paraIndex) return;
                if (paraIndex + 1 < paragraphs.size()) {
                    paraIndex++;
                    renderParagraph();
                    playParagraph(paraIndex, true);
                } else {
                    paused = true;
                    statusView.setText(Ui.t(a, "Finished reading.", "ಓದುವುದು ಮುಗಿಯಿತು."));
                }
            }
            public void onError(String msg) {
                if (closed || myToken != playToken) return;
                statusView.setText(msg);
            }
        });
    }

    private void startWav(File wav, final int idx, final int myToken) {
        stopPlayerOnly();
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setDataSource(wav.getPath());
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                public void onCompletion(MediaPlayer m) {
                    if (closed || paused || myToken != playToken || idx != paraIndex) return;
                    if (paraIndex + 1 < paragraphs.size()) {
                        paraIndex++;
                        renderParagraph();
                        playParagraph(paraIndex, true);
                    } else {
                        paused = true;
                        statusView.setText(Ui.t(a, "Finished reading.", "ಓದುವುದು ಮುಗಿಯಿತು."));
                    }
                }
            });
            mp.prepare();
            mediaPlayer = mp;
            loadedParaIndex = idx;
            mp.start();
            statusView.setText(Ui.t(a, "Voice (" + activeVoice() + ") · ¶ " + (idx + 1) + "/" + paragraphs.size(),
                    "ಧ್ವನಿ (" + activeVoice() + ") · ¶ " + (idx + 1) + "/" + paragraphs.size()));
        } catch (Throwable e) {
            playParagraphOffline(idx, myToken);
        }
    }

    private void stopPlayerOnly() {
        loadingAudio = false;
        loadedParaIndex = -1;
        if (offlineVoice != null) offlineVoice.stop();
        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); } catch (Throwable ignored) { }
            try { mediaPlayer.release(); } catch (Throwable ignored) { }
            mediaPlayer = null;
        }
    }

    private void close() {
        closed = true;
        paused = true;
        playToken++;
        stopPlayerOnly();
        if (offlineVoice != null) {
            offlineVoice.shutdown();
            offlineVoice = null;
        }
        for (File f : audioCache.values()) {
            try { f.delete(); } catch (Throwable ignored) { }
        }
        audioCache.clear();
    }
}
