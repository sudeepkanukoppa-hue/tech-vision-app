package com.sudeep.va;

import android.content.*;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.media.MediaPlayer;
import android.os.*;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.*;

/**
 * Floating overlay Article Reader (never opens Main activity).
 * Requirement 3:
 *  - NO Auto-TTS: fetches & analyzes the article first and displays ONLY the text.
 *  - Controls: Play/Pause, Fast Forward, Rewind, Voice Selection, Save to TXT, Save to Audio,
 *    Next (queued articles), Cancel, and Bottom-Right Close (Gravity.BOTTOM | Gravity.END).
 *  - Plays in the user's selected Gemini Voice (with instant device TTS fallback if offline/no key).
 */
class ArticleOverlay {
    private final Context ctx;
    private final WindowManager wm;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Db db;
    private LinearLayout root;
    private TextView titleView, statusView, bodyView;
    private Button playPauseBtn, voiceBtn, togglePlayerBtn;
    private LinearLayout mediaPlayerBox;
    private boolean playerVisible;
    private TextToSpeech tts;
    private MediaPlayer mediaPlayer;
    private boolean ttsReady, paused = true, closed, fetching;
    private int generation;
    private int playSession;

    private final List<String> chunks = new ArrayList<String>();
    private int chunkIndex;
    private String currentTitle = "";
    private String currentFullText = "";
    private List<Db.Row> queueRows = new ArrayList<Db.Row>();
    private int queueIndex = -1;

    ArticleOverlay(Context context) {
        this.ctx = context;
        this.wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        this.db = new Db(context);
    }

    boolean isShowing() { return root != null; }

    void openAndRead(String rawItem) {
        if (rawItem == null || rawItem.trim().length() < 3) {
            Ui.toast(ctx, Ui.t(ctx, "Copy an article or link first", "ಮೊದಲು ಆರ್ಟಿಕಲ್ ಅಥವಾ ಲಿಂಕ್ ಕಾಪಿ ಮಾಡಿ"));
            return;
        }
        String trimmed = rawItem.trim();
        db.addArticle(trimmed);
        queueRows = db.list("articles", "text", "hash");
        queueIndex = 0;
        for (int i = 0; i < queueRows.size(); i++) {
            if (trimmed.equals(queueRows.get(i).a)) { queueIndex = i; break; }
        }
        ensureOverlay();
        loadItem(trimmed);
    }

    private void ensureOverlay() {
        if (root != null) return;
        closed = false;
        int w = Math.min(ctx.getResources().getDisplayMetrics().widthPixels - Ui.dp(ctx, 20), Ui.dp(ctx, 400));
        int h = Math.min(ctx.getResources().getDisplayMetrics().heightPixels * 2 / 3, Ui.dp(ctx, 470));

        root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Ui.roundStroke(0xF5151C24, 0xFF29B6F6, 1, 14, ctx));
        root.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 10), Ui.dp(ctx, 12), Ui.dp(ctx, 10));

        // Draggable header
        titleView = new TextView(ctx);
        titleView.setText(Ui.t(ctx, "Article Reader", "ಆರ್ಟಿಕಲ್ ರೀಡರ್"));
        titleView.setTextColor(0xFF4FC3F7);
        titleView.setTextSize(16);
        titleView.setTypeface(null, android.graphics.Typeface.BOLD);
        titleView.setMaxLines(2);
        root.addView(titleView);

        statusView = new TextView(ctx);
        statusView.setTextColor(0xFFB0BEC5);
        statusView.setTextSize(12);
        statusView.setPadding(0, Ui.dp(ctx, 2), 0, Ui.dp(ctx, 6));
        root.addView(statusView);

        // Scrollable text view with paragraph swipe support
        final ScrollView sv = new ScrollView(ctx);
        sv.setBackground(Ui.roundStroke(0xFF10161D, 0x33FFFFFF, 1, 8, ctx));
        bodyView = new TextView(ctx);
        bodyView.setTextColor(Color.WHITE);
        bodyView.setTextSize(15);
        bodyView.setLineSpacing(Ui.dp(ctx, 3), 1.0f);
        bodyView.setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 10), Ui.dp(ctx, 10), Ui.dp(ctx, 10));
        bodyView.setFocusable(true);
        bodyView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        bodyView.setContentDescription(Ui.t(ctx, "Article text. Swipe left or right to navigate.", "ಆರ್ಟಿಕಲ್ ಟೆಕ್ಸ್ಟ್. ಓದಲು ಮತ್ತು ಮುಂದೆ ಹೋಗಲು ಸ್ವೈಪ್ ಮಾಡಿ."));
        sv.addView(bodyView);
        final GestureDetector swipe = new GestureDetector(ctx, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null || e2 == null || chunks.isEmpty()) return false;
                float dx = e2.getX() - e1.getX();
                float dy = e2.getY() - e1.getY();
                if (Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > Ui.dp(ctx, 40)) {
                    if (dx < 0) forward();
                    else rewind();
                    return true;
                }
                return false;
            }
        });
        View.OnTouchListener st = new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent ev) { swipe.onTouchEvent(ev); return false; }
        };
        sv.setOnTouchListener(st);
        bodyView.setOnTouchListener(st);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Collapsible Media Player Toggle Row (starts HIDDEN — text-first experience!)
        LinearLayout toggleRow = new LinearLayout(ctx);
        toggleRow.setOrientation(LinearLayout.HORIZONTAL);
        toggleRow.setPadding(0, Ui.dp(ctx, 6), 0, 0);
        LinearLayout.LayoutParams tgp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tgp.rightMargin = Ui.dp(ctx, 6);

        togglePlayerBtn = Ui.styledButton(ctx, "🎵 " + Ui.t(ctx, "Show Media Player", "ಮೀಡಿಯಾ ಪ್ಲೇಯರ್ ತೋರಿಸಿ"), 0xFF1E3A5F, 0xFF4FC3F7, new Runnable() {
            public void run() {
                playerVisible = !playerVisible;
                if (mediaPlayerBox != null) mediaPlayerBox.setVisibility(playerVisible ? View.VISIBLE : View.GONE);
                togglePlayerBtn.setText(playerVisible
                        ? "🔽 " + Ui.t(ctx, "Hide Media Player", "ಮೀಡಿಯಾ ಪ್ಲೇಯರ್ ಮರೆಮಾಡಿ")
                        : "🎵 " + Ui.t(ctx, "Show Media Player", "ಮೀಡಿಯಾ ಪ್ಲೇಯರ್ ತೋರಿಸಿ"));
                togglePlayerBtn.setContentDescription(togglePlayerBtn.getText());
            }
        });
        togglePlayerBtn.setTextSize(12);
        togglePlayerBtn.setContentDescription(Ui.t(ctx, "Show Media Player", "ಮೀಡಿಯಾ ಪ್ಲೇಯರ್ ತೋರಿಸಿ"));
        toggleRow.addView(togglePlayerBtn, tgp);

        Button askBtn = Ui.styledButton(ctx, "❓ " + Ui.t(ctx, "Ask", "ಪ್ರಶ್ನೆ"), 0xFFE65100, Color.WHITE, new Runnable() {
            public void run() { openAskQuestionDialog(); }
        });
        askBtn.setTextSize(12);
        askBtn.setContentDescription(Ui.t(ctx, "Ask a question about this article", "ಈ ಆರ್ಟಿಕಲ್ ಬಗ್ಗೆ ಪ್ರಶ್ನೆ ಕೇಳಿ"));
        toggleRow.addView(askBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(toggleRow);

        // Collapsible Media Player Box — HIDDEN by default until user taps "Show Media Player"
        mediaPlayerBox = new LinearLayout(ctx);
        mediaPlayerBox.setOrientation(LinearLayout.VERTICAL);
        mediaPlayerBox.setVisibility(View.GONE);
        mediaPlayerBox.setBackground(Ui.roundStroke(0xFF101927, 0x4429B6F6, 1, 10, ctx));
        mediaPlayerBox.setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 6), Ui.dp(ctx, 4), Ui.dp(ctx, 6));
        LinearLayout.LayoutParams mbp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mbp.topMargin = Ui.dp(ctx, 5);

        // EXACT 7 CONTROLS:
        //   (1) Previous Page -> (2) Rewind -> (3) Play/Pause -> (4) Fast Forward -> (5) Next Page -> (6) Save to Audio -> (7) Save to Text
        LinearLayout row1 = new LinearLayout(ctx);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, Ui.dp(ctx, 44), 1f);
        bp.setMargins(Ui.dp(ctx, 1), 0, Ui.dp(ctx, 1), 0);

        Button prevB = Ui.styledButton(ctx, "⏮\n" + Ui.t(ctx, "Prev", "ಹಿಂದೆ"), 0xFF37474F, Color.WHITE, new Runnable() {
            public void run() { prevPageOrItem(); }
        });
        prevB.setTextSize(9); prevB.setPadding(1, 2, 1, 2);
        prevB.setContentDescription(Ui.t(ctx, "Previous Page", "ಹಿಂದಿನ ಪುಟ"));
        row1.addView(prevB, bp);

        Button rew = Ui.styledButton(ctx, "⏪\nRew", 0xFF263238, Color.WHITE, new Runnable() {
            public void run() { rewind(); }
        });
        rew.setTextSize(9); rew.setPadding(1, 2, 1, 2);
        rew.setContentDescription(Ui.t(ctx, "Rewind", "ರಿವೈಂಡ್"));
        row1.addView(rew, bp);

        playPauseBtn = Ui.styledButton(ctx, "▶\n" + Ui.t(ctx, "Play", "ಪ್ಲೇ"), 0xFF0277BD, Color.WHITE, new Runnable() {
            public void run() { playOrResumeOnly(); }
        });
        playPauseBtn.setTextSize(9); playPauseBtn.setPadding(1, 2, 1, 2);
        playPauseBtn.setContentDescription(Ui.t(ctx, "Play or Pause", "ಪ್ಲೇ ಅಥವಾ ಪಾಸ್"));
        row1.addView(playPauseBtn, bp);

        Button fwd = Ui.styledButton(ctx, "⏩\nFwd", 0xFF263238, Color.WHITE, new Runnable() {
            public void run() { forward(); }
        });
        fwd.setTextSize(9); fwd.setPadding(1, 2, 1, 2);
        fwd.setContentDescription(Ui.t(ctx, "Fast Forward", "ಫಾಸ್ಟ್ ಫಾರ್ವರ್ಡ್"));
        row1.addView(fwd, bp);

        Button nextB = Ui.styledButton(ctx, "⏭\n" + Ui.t(ctx, "Next", "ಮುಂದೆ"), 0xFF2E7D32, Color.WHITE, new Runnable() {
            public void run() { nextItem(); }
        });
        nextB.setTextSize(9); nextB.setPadding(1, 2, 1, 2);
        nextB.setContentDescription(Ui.t(ctx, "Next Page", "ಮುಂದಿನ ಪುಟ"));
        row1.addView(nextB, bp);
        mediaPlayerBox.addView(row1);

        LinearLayout row2 = new LinearLayout(ctx);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, Ui.dp(ctx, 5), 0, 0);
        LinearLayout.LayoutParams r2p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        r2p.setMargins(Ui.dp(ctx, 2), 0, Ui.dp(ctx, 2), 0);

        Button saveAudio = Ui.styledButton(ctx, "⬇ " + Ui.t(ctx, "Audio", "ಆಡಿಯೋ"), 0xFF00695C, Color.WHITE, new Runnable() {
            public void run() { downloadAudio(); }
        });
        saveAudio.setTextSize(11);
        saveAudio.setContentDescription(Ui.t(ctx, "Save to Audio / Download", "ಆಡಿಯೋ ಸೇವ್ / ಡೌನ್‌ಲೋಡ್"));
        row2.addView(saveAudio, r2p);

        Button saveTxt = Ui.styledButton(ctx, "📄 " + Ui.t(ctx, "Save TXT", "TXT ಸೇವ್"), 0xFF6A1B9A, Color.WHITE, new Runnable() {
            public void run() { saveTxt(); }
        });
        saveTxt.setTextSize(11);
        saveTxt.setContentDescription(Ui.t(ctx, "Save to Text / Download Text", "ಟೆಕ್ಸ್ಟ್ ಸೇವ್ / ಡೌನ್‌ಲೋಡ್"));
        row2.addView(saveTxt, r2p);

        voiceBtn = Ui.styledButton(ctx, "🔊 " + shortVoice(), 0xFF4A148C, Color.WHITE, new Runnable() {
            public void run() {
                Ui.pickVoiceDialog(ctx, new Runnable() {
                    public void run() {
                        if (voiceBtn != null) voiceBtn.setText("🔊 " + shortVoice());
                        if (!paused && !chunks.isEmpty()) speakCurrentChunk();
                    }
                });
            }
        });
        voiceBtn.setTextSize(11);
        voiceBtn.setContentDescription(Ui.t(ctx, "Select Voice", "ಧ್ವನಿ ಬದಲಿಸಿ"));
        row2.addView(voiceBtn, r2p);
        mediaPlayerBox.addView(row2);
        root.addView(mediaPlayerBox, mbp);

        // Bottom Bar: Cancel + Close strictly at Bottom Right
        LinearLayout row3 = new LinearLayout(ctx);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        row3.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        row3.setPadding(0, Ui.dp(ctx, 5), 0, 0);

        Button cancel = Ui.styledButton(ctx, Ui.t(ctx, "Cancel", "ರದ್ದು"), 0xFF6D4C41, Color.WHITE, new Runnable() {
            public void run() { cancelCurrent(); }
        });
        cancel.setTextSize(12);
        LinearLayout.LayoutParams cnp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cnp.rightMargin = Ui.dp(ctx, 8);
        row3.addView(cancel, cnp);

        Button close = Ui.closeButton(ctx, "✕ " + Ui.t(ctx, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(ctx, "Close Article Reader", "ಆರ್ಟಿಕಲ್ ರೀಡರ್ ಕ್ಲೋಸ್"),
                new Runnable() { public void run() { close(); } });
        close.setTextSize(13);
        row3.addView(close);
        root.addView(row3);

        final WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                w, h,
                Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.BOTTOM | Gravity.END;
        p.x = Ui.dp(ctx, 10);
        p.y = Ui.navBarHeight(ctx) + Ui.dp(ctx, 10);

        titleView.setOnTouchListener(new View.OnTouchListener() {
            float sx, sy; int ox, oy;
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    sx = e.getRawX(); sy = e.getRawY(); ox = p.x; oy = p.y; return true;
                } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    p.x = Math.max(0, ox - (int) (e.getRawX() - sx));
                    p.y = Math.max(0, oy - (int) (e.getRawY() - sy));
                    try { wm.updateViewLayout(root, p); } catch (Throwable ignored) { }
                    return true;
                }
                return false;
            }
        });

        try {
            wm.addView(root, p);
        } catch (Throwable e) {
            root = null;
            Ui.toast(ctx, Ui.t(ctx, "Overlay error: ", "ಓವರ್‌ಲೇ ದೋಷ: ") + e.getMessage());
        }
    }

    private String shortVoice() {
        String v = Ui.selectedVoice(ctx);
        return v.equals("Device TTS") ? "TTS" : v;
    }

    private void loadItem(final String item) {
        final int myGen = ++generation;
        fetching = true;
        paused = true; // NO auto-play! Show analyzed text first until user taps Play.
        stopSpeech();
        chunks.clear();
        chunkIndex = 0;
        currentFullText = "";
        titleView.setText(Ui.t(ctx, "Loading article...", "ಆರ್ಟಿಕಲ್ ಲೋಡ್ ಆಗುತ್ತಿದೆ..."));
        statusView.setText(Ui.t(ctx, "Analyzing fast...", "ವೇಗವಾಗಿ ವಿಶ್ಲೇಷಿಸುತ್ತಿದೆ..."));
        bodyView.setText(item.length() > 300 ? item.substring(0, 300) + "..." : item);
        playPauseBtn.setText("▶\n" + Ui.t(ctx, "Play", "ಪ್ಲೇ"));

        final String key = ctx.getSharedPreferences("va", Context.MODE_PRIVATE).getString("key", "");
        final String lang = Ui.lang(ctx);
        new Thread("TV_ArtLoad") {
            public void run() {
                try {
                    final ArticleFetcher.ArticleResult res = ArticleFetcher.fetchAndResearch(item, key, lang);
                    db.addHistory("article", res.title + "\n" + res.text);
                    ui.post(new Runnable() {
                        public void run() {
                            if (closed || myGen != generation) return;
                            fetching = false;
                            currentTitle = res.title;
                            currentFullText = res.text;
                            titleView.setText(currentTitle);
                            bodyView.setText(currentFullText);
                            bodyView.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED);
                            chunks.clear();
                            chunks.addAll(splitSentences(currentFullText));
                            chunkIndex = 0;
                            paused = true; // Show text first — play voice ONLY when Play is pressed!
                            playPauseBtn.setText("▶\n" + Ui.t(ctx, "Play", "ಪ್ಲೇ"));
                            statusView.setText(Ui.t(ctx,
                                    "Ready — swipe to read text, or tap Show Media Player to listen.",
                                    "ಸಿದ್ಧವಾಗಿದೆ — ಓದಲು ಸ್ವೈಪ್ ಮಾಡಿ, ಕೇಳಲು ಮೀಡಿಯಾ ಪ್ಲೇಯರ್ ತೋರಿಸಿ."));
                            playSpecialChime();
                        }
                    });
                } catch (final Throwable e) {
                    ui.post(new Runnable() {
                        public void run() {
                            if (closed || myGen != generation) return;
                            fetching = false;
                            paused = true;
                            playPauseBtn.setText("▶\n" + Ui.t(ctx, "Play", "ಪ್ಲೇ"));
                            statusView.setText(Ui.t(ctx, "Failed: ", "ವಿಫಲವಾಗಿದೆ: ") + e.getMessage());
                        }
                    });
                }
            }
        }.start();
    }

    // ---- Synthesized sound effects matching user's Article Reader script ----
    private void playSynthWav(final String fileName, final double[][] notes, final double totalSec, final double echoDelay, final double echoGain) {
        new Thread("TV_ArtSynth") {
            public void run() {
                try {
                    File f = new File(ctx.getCacheDir(), fileName);
                    if (!(f.exists() && f.length() > 100)) {
                        int sr = 24000;
                        int total = (int) Math.floor(sr * totalSec);
                        double[] buf = new double[total];
                        for (double[] n : notes) {
                            double f0 = n[0], f1 = n[1], st = n[2], len = n[3], decay = n[4];
                            boolean bell = n[5] > 0.5;
                            int s0 = (int) Math.floor(st * sr);
                            int cnt = (int) Math.floor(len * sr);
                            for (int k = 0; k < cnt; k++) {
                                int idx = s0 + k;
                                if (idx < total) {
                                    double t = (double) k / sr;
                                    double phase = 2.0 * Math.PI * (f0 * t + (f1 - f0) * t * t / (2.0 * len));
                                    double env = Math.min(1.0, t / 0.004) * Math.exp(-t * decay);
                                    double w = Math.sin(phase);
                                    if (bell) {
                                        w += 0.45 * Math.sin(phase * 2.76) * Math.exp(-t * 4.0)
                                                + 0.20 * Math.sin(phase * 0.5) * Math.exp(-t * 3.0);
                                    }
                                    buf[idx] += w * env * 0.28;
                                }
                            }
                        }
                        if (echoDelay > 0) {
                            int d = (int) Math.floor(sr * echoDelay);
                            for (int i = d; i < total; i++) buf[i] += echoGain * buf[i - d];
                        }
                        byte[] pcm = new byte[total * 2];
                        for (int i = 0; i < total; i++) {
                            double v = Math.max(-1.0, Math.min(1.0, buf[i]));
                            int s = (int) Math.floor(v * 32767.0);
                            pcm[i * 2] = (byte) (s & 0xFF);
                            pcm[i * 2 + 1] = (byte) ((s >> 8) & 0xFF);
                        }
                        Ui.writeWavFile(f, pcm);
                    }
                    final MediaPlayer mp = new MediaPlayer();
                    mp.setDataSource(f.getPath());
                    mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                        public void onCompletion(MediaPlayer m) { try { m.release(); } catch (Throwable ignored) { } }
                    });
                    mp.prepare();
                    mp.start();
                } catch (Throwable ignored) { }
            }
        }.start();
    }

    private void playSpecialChime() {
        playSynthWav("tv_art_chime_v2.wav", new double[][]{
                {1046.5, 1046.5, 0.00, 0.80, 5.0, 1},
                {1318.5, 1318.5, 0.11, 0.80, 5.0, 1},
                {1568.0, 1568.0, 0.22, 0.80, 5.0, 1},
                {2093.0, 2093.0, 0.36, 1.10, 5.0, 1}
        }, 1.5, 0.16, 0.35);
    }

    private void playAskSound() {
        playSynthWav("tv_art_ask_v2.wav", new double[][]{
                {988.0, 988.0, 0.00, 0.10, 20.0, 0},
                {1319.0, 1319.0, 0.08, 0.14, 16.0, 0}
        }, 0.35, 0.0, 0.0);
    }

    private void playSendSound() {
        playSynthWav("tv_art_send_v2.wav", new double[][]{
                {500.0, 1800.0, 0.00, 0.17, 5.0, 0},
                {1568.0, 1568.0, 0.16, 0.14, 22.0, 1}
        }, 0.45, 0.0, 0.0);
    }

    private void openAskQuestionDialog() {
        if (currentFullText == null || currentFullText.trim().length() == 0) {
            Ui.toast(ctx, Ui.t(ctx, "No article loaded yet", "ಇನ್ನೂ ಆರ್ಟಿಕಲ್ ಲೋಡ್ ಆಗಿಲ್ಲ"));
            return;
        }
        pauseOnly();
        playAskSound();
        try {
            final EditText et = new EditText(ctx);
            et.setHint(Ui.t(ctx, "Type your question about this article", "ಈ ಆರ್ಟಿಕಲ್ ಬಗ್ಗೆ ನಿಮ್ಮ ಪ್ರಶ್ನೆ ಟೈಪ್ ಮಾಡಿ"));
            et.setContentDescription(Ui.t(ctx, "Question input field", "ಪ್ರಶ್ನೆ ಇನ್ಪುಟ್ ಬಾಕ್ಸ್"));
            android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(ctx)
                    .setTitle(Ui.t(ctx, "Ask About This Article", "ಆರ್ಟಿಕಲ್ ಬಗ್ಗೆ ಪ್ರಶ್ನೆ ಕೇಳಿ"))
                    .setView(et)
                    .setPositiveButton(Ui.t(ctx, "Send", "ಕಳುಹಿಸಿ"), new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            String q = et.getText().toString().trim();
                            if (q.length() == 0) return;
                            playSendSound();
                            runArticleQuestion(q);
                        }
                    })
                    .setNegativeButton(Ui.t(ctx, "Cancel", "ರದ್ದು"), null)
                    .create();
            if (dlg.getWindow() != null) {
                dlg.getWindow().setType(Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE);
            }
            dlg.show();
        } catch (Throwable e) {
            Ui.toast(ctx, Ui.t(ctx, "Could not open question box", "ಪ್ರಶ್ನೆ ಬಾಕ್ಸ್ ತೆರೆಯಲು ಸಾಧ್ಯವಾಗಲಿಲ್ಲ"));
        }
    }

    private void runArticleQuestion(final String question) {
        final int myGen = ++generation;
        final String baseText = currentFullText;
        final String key = ctx.getSharedPreferences("va", Context.MODE_PRIVATE).getString("key", "");
        final String lang = Ui.lang(ctx);
        statusView.setText(Ui.t(ctx, "Thinking...", "ಆಲೋಚಿಸುತ್ತಿದೆ..."));
        new Thread("TV_ArtQA") {
            public void run() {
                try {
                    final String ans = ArticleFetcher.askAboutArticle(baseText, question, key, lang);
                    ui.post(new Runnable() {
                        public void run() {
                            if (closed || myGen != generation) return;
                            playSpecialChime();
                            currentFullText = ans;
                            titleView.setText(Ui.t(ctx, "Answer", "ಉತ್ತರ"));
                            bodyView.setText(ans);
                            chunks.clear();
                            chunks.addAll(splitSentences(ans));
                            chunkIndex = 0;
                            paused = true;
                            playPauseBtn.setText("▶\n" + Ui.t(ctx, "Play", "ಪ್ಲೇ"));
                            statusView.setText(Ui.t(ctx,
                                    "Answer ready — swipe to read or tap Play.",
                                    "ಉತ್ತರ ಸಿದ್ಧವಾಗಿದೆ — ಓದಲು ಸ್ವೈಪ್ ಮಾಡಿ ಅಥವಾ Play ಒತ್ತಿ."));
                        }
                    });
                } catch (final Throwable e) {
                    ui.post(new Runnable() {
                        public void run() {
                            if (closed || myGen != generation) return;
                            statusView.setText(Ui.t(ctx, "Error: ", "ದೋಷ: ") + e.getMessage());
                        }
                    });
                }
            }
        }.start();
    }

    private OfflineVoiceEngine offlineVoice;

    private OfflineVoiceEngine ensureOfflineVoice() {
        if (offlineVoice == null) offlineVoice = new OfflineVoiceEngine(ctx);
        return offlineVoice;
    }

    private void speakCurrentChunk() {
        if (closed || paused || chunks.isEmpty() || chunkIndex < 0 || chunkIndex >= chunks.size()) return;
        stopSpeech();
        final int mySession = ++playSession;
        final int myChunk = chunkIndex;
        final String voice = Ui.selectedVoice(ctx);
        final String key = ctx.getSharedPreferences("va", Context.MODE_PRIVATE).getString("key", "");
        playPauseBtn.setText("⏸\n" + Ui.t(ctx, "Pause", "ವಿರಾಮ"));
        statusView.setText(Ui.t(ctx,
                "Playing ¶ " + (myChunk + 1) + "/" + chunks.size() + " (" + voice + ")",
                "ಭಾಗ " + (myChunk + 1) + "/" + chunks.size() + " (" + voice + ")"));

        if (LicenseManager.hasProAccess(ctx) && !"Device TTS".equals(voice)) {
            new Thread("TV_ArtVoice") {
                public void run() {
                    try {
                        byte[] pcm = Ui.fetchGeminiTtsPcm(key, chunks.get(myChunk), voice);
                        final File wav = new File(ctx.getCacheDir(), "art_play_" + mySession + ".wav");
                        Ui.writeWavFile(wav, pcm);
                        ui.post(new Runnable() {
                            public void run() {
                                if (closed || paused || mySession != playSession) { wav.delete(); return; }
                                playWav(wav, mySession);
                            }
                        });
                    } catch (Throwable e) {
                        ui.post(new Runnable() {
                            public void run() {
                                if (closed || paused || mySession != playSession) return;
                                speakOffline(chunks.get(myChunk), mySession);
                            }
                        });
                    }
                }
            }.start();
        } else {
            speakOffline(chunks.get(myChunk), mySession);
        }
    }

    private void playWav(final File wav, final int mySession) {
        try {
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setDataSource(wav.getPath());
            mediaPlayer.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                public void onCompletion(MediaPlayer mp) {
                    wav.delete();
                    if (closed || paused || mySession != playSession) return;
                    advanceAfterChunk();
                }
            });
            mediaPlayer.prepare();
            mediaPlayer.start();
        } catch (Throwable e) {
            wav.delete();
            speakOffline(chunks.get(chunkIndex), mySession);
        }
    }

    private void speakOffline(final String text, final int mySession) {
        statusView.setText(Ui.t(ctx,
                "Offline voice ¶ " + (chunkIndex + 1) + "/" + chunks.size(),
                "ಆಫ್‌ಲೈನ್ ಧ್ವನಿ · ಭಾಗ " + (chunkIndex + 1) + "/" + chunks.size()));
        ensureOfflineVoice().speak(text, Ui.lang(ctx), new OfflineVoiceEngine.Callback() {
            public void onStart() { }
            public void onDone() {
                if (closed || paused || mySession != playSession) return;
                advanceAfterChunk();
            }
            public void onError(String msg) {
                if (closed || mySession != playSession) return;
                paused = true;
                playPauseBtn.setText("▶\n" + Ui.t(ctx, "Play", "ಪ್ಲೇ"));
                statusView.setText(msg);
            }
        });
    }

    private void advanceAfterChunk() {
        if (chunkIndex + 1 < chunks.size()) {
            chunkIndex++;
            speakCurrentChunk();
        } else {
            paused = true;
            playPauseBtn.setText("▶\n" + Ui.t(ctx, "Play", "ಪ್ಲೇ"));
            statusView.setText(Ui.t(ctx, "Finished. Press Next or Close.", "ಮುಗಿಯಿತು. ಮುಂದಿನದು ಅಥವಾ ಕ್ಲೋಸ್ ಒತ್ತಿ."));
        }
    }

    private void pauseOnly() {
        paused = true;
        playSession++;
        if (mediaPlayer != null) {
            try { if (mediaPlayer.isPlaying()) mediaPlayer.pause(); } catch (Throwable ignored) { }
        }
        if (offlineVoice != null) offlineVoice.stop();
        playPauseBtn.setText("▶\n" + Ui.t(ctx, "Play", "ಪ್ಲೇ"));
        statusView.setText(Ui.t(ctx, "Paused", "ವಿರಾಮ") + " (" + (chunkIndex + 1) + "/" + Math.max(1, chunks.size()) + ")");
    }

    private void playOrResumeOnly() {
        if (chunks.isEmpty()) {
            if (!fetching && currentFullText.length() > 0) chunks.addAll(splitSentences(currentFullText));
            else return;
        }
        if (!paused) {
            pauseOnly();
            return;
        }
        paused = false;
        playPauseBtn.setText("⏸\n" + Ui.t(ctx, "Pause", "ವಿರಾಮ"));
        if (mediaPlayer != null) {
            try {
                mediaPlayer.start();
                statusView.setText(Ui.t(ctx, "Playing ", "ಪ್ಲೇ ಆಗುತ್ತಿದೆ ") + (chunkIndex + 1) + "/" + chunks.size());
                return;
            } catch (Throwable ignored) { }
        }
        speakCurrentChunk();
    }

    private void forward() {
        if (chunks.isEmpty()) return;
        chunkIndex = Math.min(chunks.size() - 1, chunkIndex + 1);
        paused = false;
        stopSpeech();
        speakCurrentChunk();
    }

    private void rewind() {
        if (chunks.isEmpty()) return;
        if (mediaPlayer != null) {
            try {
                int cur = Math.max(0, mediaPlayer.getCurrentPosition());
                if (cur > 2000) {
                    mediaPlayer.seekTo(Math.max(0, cur - 10000));
                    paused = false;
                    mediaPlayer.start();
                    playPauseBtn.setText("⏸\n" + Ui.t(ctx, "Pause", "ವಿರಾಮ"));
                    statusView.setText(Ui.t(ctx, "⏪ -10s", "⏪ -10s"));
                    return;
                }
            } catch (Throwable ignored) { }
        }
        chunkIndex = Math.max(0, chunkIndex - 1);
        paused = false;
        stopSpeech();
        speakCurrentChunk();
    }

    private void prevPageOrItem() {
        if (queueRows.size() > 1 && chunkIndex <= 0) {
            queueIndex = (queueIndex - 1 + queueRows.size()) % queueRows.size();
            loadItem(queueRows.get(queueIndex).a);
        } else {
            rewind();
        }
    }

    private void nextItem() {
        if (queueRows.size() > 1) {
            queueIndex = (queueIndex + 1) % queueRows.size();
            loadItem(queueRows.get(queueIndex).a);
        } else {
            forward();
        }
    }

    private void saveTxt() {
        if (currentFullText.length() == 0) {
            Ui.shortToast(ctx, Ui.t(ctx, "Wait for article to load", "ಆರ್ಟಿಕಲ್ ಲೋಡ್ ಆಗುವವರೆಗೆ ಕಾಯಿರಿ"));
            return;
        }
        String base = "Article_" + (currentTitle.length() > 0 ? currentTitle : String.valueOf(System.currentTimeMillis()));
        Ui.saveTxtToDownloads(ctx, base + ".txt", currentFullText);
    }

    private void downloadAudio() {
        if (currentFullText.length() == 0) {
            Ui.shortToast(ctx, Ui.t(ctx, "Wait for article to load", "ಆರ್ಟಿಕಲ್ ಲೋಡ್ ಆಗುವವರೆಗೆ ಕಾಯಿರಿ"));
            return;
        }
        String base = "Article_" + (currentTitle.length() > 0 ? currentTitle : String.valueOf(System.currentTimeMillis()));
        Ui.synthesizeAndSaveAudio(ctx, currentFullText, base, new Ui.AudioSaveCallback() {
            public void onSaved(String fileName) {
                if (!closed && statusView != null) {
                    statusView.setText(Ui.t(ctx, "Audio saved: ", "ಆಡಿಯೋ ಸೇವ್ ಆಗಿದೆ: ") + fileName);
                }
            }
            public void onError(String message) {
                Ui.toast(ctx, Ui.t(ctx, "Audio save failed: ", "ಆಡಿಯೋ ಸೇವ್ ವಿಫಲ: ") + message);
            }
        });
    }

    private void cancelCurrent() {
        generation++;
        playSession++;
        fetching = false;
        paused = true;
        stopSpeech();
        if (statusView != null) statusView.setText(Ui.t(ctx, "Cancelled", "ರದ್ದುಮಾಡಲಾಗಿದೆ"));
        if (playPauseBtn != null) playPauseBtn.setText("▶ " + Ui.t(ctx, "Play", "ಪ್ಲೇ"));
    }

    private void stopSpeech() {
        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); mediaPlayer.release(); } catch (Throwable ignored) { }
            mediaPlayer = null;
        }
        if (offlineVoice != null) offlineVoice.stop();
        if (tts != null) {
            try { tts.stop(); } catch (Throwable ignored) { }
        }
    }

    void close() {
        closed = true;
        generation++;
        playSession++;
        fetching = false;
        paused = true;
        stopSpeech();
        if (offlineVoice != null) {
            offlineVoice.shutdown();
            offlineVoice = null;
        }
        if (tts != null) {
            try { tts.shutdown(); } catch (Throwable ignored) { }
            tts = null;
            ttsReady = false;
        }
        if (root != null) {
            try { wm.removeView(root); } catch (Throwable ignored) { }
            root = null;
        }
    }

    private static List<String> splitSentences(String text) {
        List<String> out = new ArrayList<String>();
        String[] raw = text.split("(?<=[.!?।\\n])\\s+");
        StringBuilder buf = new StringBuilder();
        for (String r : raw) {
            String s = r.trim();
            if (s.length() == 0) continue;
            if (buf.length() + s.length() > 380 && buf.length() > 0) {
                out.add(buf.toString().trim());
                buf.setLength(0);
            }
            if (buf.length() > 0) buf.append(' ');
            buf.append(s);
            if (buf.length() >= 280) {
                out.add(buf.toString().trim());
                buf.setLength(0);
            }
        }
        if (buf.length() > 0) out.add(buf.toString().trim());
        if (out.isEmpty() && text.trim().length() > 0) out.add(text.trim());
        return out;
    }
}
