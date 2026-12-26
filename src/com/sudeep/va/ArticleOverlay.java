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
    private Button playPauseBtn, voiceBtn;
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

        // Row 1: EXACT ORDER — Next → Pause → Play → Fast-Forward → Rewind → Previous
        LinearLayout row1 = new LinearLayout(ctx);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPadding(0, Ui.dp(ctx, 8), 0, 0);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, Ui.dp(ctx, 44), 1f);
        bp.setMargins(Ui.dp(ctx, 1), 0, Ui.dp(ctx, 1), 0);

        Button nextB = Ui.styledButton(ctx, "⏭\n" + Ui.t(ctx, "Next", "ಮುಂದೆ"), 0xFF2E7D32, Color.WHITE, new Runnable() {
            public void run() { nextItem(); }
        });
        nextB.setTextSize(9); nextB.setPadding(1, 2, 1, 2);
        row1.addView(nextB, bp);

        Button pauseB = Ui.styledButton(ctx, "⏸\n" + Ui.t(ctx, "Pause", "ವಿರಾಮ"), 0xFFE65100, Color.WHITE, new Runnable() {
            public void run() { pauseOnly(); }
        });
        pauseB.setTextSize(9); pauseB.setPadding(1, 2, 1, 2);
        row1.addView(pauseB, bp);

        playPauseBtn = Ui.styledButton(ctx, "▶\n" + Ui.t(ctx, "Play", "ಪ್ಲೇ"), 0xFF0277BD, Color.WHITE, new Runnable() {
            public void run() { playOrResumeOnly(); }
        });
        playPauseBtn.setTextSize(9); playPauseBtn.setPadding(1, 2, 1, 2);
        row1.addView(playPauseBtn, bp);

        Button fwd = Ui.styledButton(ctx, "⏩\nFwd", 0xFF263238, Color.WHITE, new Runnable() {
            public void run() { forward(); }
        });
        fwd.setTextSize(9); fwd.setPadding(1, 2, 1, 2);
        fwd.setContentDescription(Ui.t(ctx, "Fast-Forward", "ಫಾಸ್ಟ್ ಫಾರ್ವರ್ಡ್"));
        row1.addView(fwd, bp);

        Button rew = Ui.styledButton(ctx, "⏪\nRew", 0xFF263238, Color.WHITE, new Runnable() {
            public void run() { rewind(); }
        });
        rew.setTextSize(9); rew.setPadding(1, 2, 1, 2);
        rew.setContentDescription(Ui.t(ctx, "Rewind", "ರಿವೈಂಡ್"));
        row1.addView(rew, bp);

        Button prevB = Ui.styledButton(ctx, "⏮\n" + Ui.t(ctx, "Prev", "ಹಿಂದೆ"), 0xFF37474F, Color.WHITE, new Runnable() {
            public void run() { rewind(); }
        });
        prevB.setTextSize(9); prevB.setPadding(1, 2, 1, 2);
        row1.addView(prevB, bp);
        root.addView(row1);

        // Row 2: Voice Selection, Save to TXT, Download (Audio)
        LinearLayout row2 = new LinearLayout(ctx);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, Ui.dp(ctx, 5), 0, 0);
        LinearLayout.LayoutParams r2p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        r2p.setMargins(Ui.dp(ctx, 2), 0, Ui.dp(ctx, 2), 0);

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

        Button saveTxt = Ui.styledButton(ctx, "📄 " + Ui.t(ctx, "Save TXT", "TXT ಸೇವ್"), 0xFF6A1B9A, Color.WHITE, new Runnable() {
            public void run() { saveTxt(); }
        });
        saveTxt.setTextSize(11);
        row2.addView(saveTxt, r2p);

        Button saveAudio = Ui.styledButton(ctx, "⬇ " + Ui.t(ctx, "Download", "ಡೌನ್‌ಲೋಡ್"), 0xFF00695C, Color.WHITE, new Runnable() {
            public void run() { downloadAudio(); }
        });
        saveAudio.setTextSize(11);
        saveAudio.setContentDescription(Ui.t(ctx, "Download Audio", "ಆಡಿಯೋ ಡೌನ್‌ಲೋಡ್"));
        row2.addView(saveAudio, r2p);
        root.addView(row2);

        // Row 3: Cancel + Close strictly at Bottom Right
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
        paused = true; // IMPORTANT: No Auto-TTS! Text is displayed first!
        stopSpeech();
        chunks.clear();
        chunkIndex = 0;
        currentFullText = "";
        titleView.setText(Ui.t(ctx, "Analyzing article...", "ಆರ್ಟಿಕಲ್ ವಿಶ್ಲೇಷಿಸುತ್ತಿದೆ..."));
        statusView.setText(Ui.t(ctx, "Fetching content (no auto-audio)...", "ಮಾಹಿತಿ ತರುತ್ತಿದೆ..."));
        bodyView.setText(item.length() > 300 ? item.substring(0, 300) + "..." : item);
        playPauseBtn.setText("▶ " + Ui.t(ctx, "Play", "ಪ್ಲೇ"));

        final String key = ctx.getSharedPreferences("va", Context.MODE_PRIVATE).getString("key", "");
        final String lang = Ui.lang(ctx);
        new Thread() {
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
                            chunks.clear();
                            chunks.addAll(splitSentences(currentFullText));
                            chunkIndex = 0;
                            paused = true; // STAY PAUSED — wait for user to tap Play!
                            playPauseBtn.setText("▶ " + Ui.t(ctx, "Play", "ಪ್ಲೇ"));
                            statusView.setText(Ui.t(ctx,
                                    "Your article is ready, you can read or swipe. Press Play to listen.",
                                    "Your article is ready, ನೀವು ಓದಬಹುದು, ಸ್ವೈಪ್ ಮಾಡಬಹುದು. ಕೇಳಲು Play ಒತ್ತಿ."));
                            Ui.playOpenChime();
                            announceArticleReady(myGen);
                        }
                    });
                } catch (final Throwable e) {
                    ui.post(new Runnable() {
                        public void run() {
                            if (closed || myGen != generation) return;
                            fetching = false;
                            statusView.setText(Ui.t(ctx, "Failed: ", "ವಿಫಲವಾಗಿದೆ: ") + e.getMessage());
                        }
                    });
                }
            }
        }.start();
    }

    private void announceArticleReady(final int myGen) {
        final String key = ctx.getSharedPreferences("va", Context.MODE_PRIVATE).getString("key", "").trim();
        if (key.length() == 0) return;
        final String voice = Ui.selectedVoice(ctx);
        final String msg = Ui.t(ctx,
                "Your article is ready, you can read and swipe.",
                "Your article is ready, ನೀವು ಓದಬಹುದು, ಸ್ವೈಪ್ ಮಾಡಬಹುದು.");
        new Thread("TV_ArtReadyVoice") {
            public void run() {
                try {
                    byte[] pcm = Ui.fetchGeminiTtsPcm(key, msg, voice);
                    final File wav = new File(ctx.getCacheDir(), "art_ready_" + System.currentTimeMillis() + ".wav");
                    Ui.writeWavFile(wav, pcm);
                    ui.post(new Runnable() {
                        public void run() {
                            if (closed || myGen != generation || !paused) { wav.delete(); return; }
                            try {
                                final MediaPlayer mp = new MediaPlayer();
                                mp.setDataSource(wav.getPath());
                                mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                                    public void onCompletion(MediaPlayer m) {
                                        try { m.release(); } catch (Throwable ignored) { }
                                        wav.delete();
                                    }
                                });
                                mp.prepare();
                                mp.start();
                            } catch (Throwable ignored) {
                                wav.delete();
                            }
                        }
                    });
                } catch (Throwable ignored) { }
            }
        }.start();
    }

    private void speakCurrentChunk() {
        if (closed || paused || chunks.isEmpty() || chunkIndex < 0 || chunkIndex >= chunks.size()) return;
        stopSpeech();
        final int mySession = ++playSession;
        final int myChunk = chunkIndex;
        final String voice = Ui.selectedVoice(ctx);
        final String key = ctx.getSharedPreferences("va", Context.MODE_PRIVATE).getString("key", "");
        playPauseBtn.setText("⏸ " + Ui.t(ctx, "Pause", "ವಿರಾಮ"));
        statusView.setText(Ui.t(ctx,
                "Playing " + (myChunk + 1) + "/" + chunks.size() + " (" + voice + ")",
                "ಭಾಗ " + (myChunk + 1) + "/" + chunks.size() + " (" + voice + ")"));

        stopSpeech();
        if (key.length() > 0 && !"Device TTS".equals(voice)) {
            new Thread() {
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
                                speakWithDeviceTts(chunks.get(myChunk), mySession);
                            }
                        });
                    }
                }
            }.start();
        } else {
            speakWithDeviceTts(chunks.get(myChunk), mySession);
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
            speakWithDeviceTts(chunks.get(chunkIndex), mySession);
        }
    }

    private void speakWithDeviceTts(final String text, final int mySession) {
        // System TextToSpeech banned in readers per v22.0 — strictly Gemini Voice / MediaPlayer!
        paused = true;
        if (statusView != null) {
            statusView.setText(Ui.t(ctx,
                    "Please complete setup in Settings first.",
                    "ದಯವಿಟ್ಟು ಮೊದಲು ಸೆಟ್ಟಿಂಗ್ಸ್ ಪೂರ್ಣಗೊಳಿಸಿ."));
        }
    }

    private void advanceAfterChunk() {
        if (chunkIndex + 1 < chunks.size()) {
            chunkIndex++;
            speakCurrentChunk();
        } else {
            paused = true;
            statusView.setText(Ui.t(ctx, "Finished. Press Next or Close.", "ಮುಗಿಯಿತು. ಮುಂದಿನದು ಅಥವಾ ಕ್ಲೋಸ್ ಒತ್ತಿ."));
        }
    }

    private void pauseOnly() {
        paused = true;
        playSession++;
        if (mediaPlayer != null) {
            try { if (mediaPlayer.isPlaying()) mediaPlayer.pause(); } catch (Throwable ignored) { }
        }
        statusView.setText(Ui.t(ctx, "Paused", "ವಿರಾಮ") + " (" + (chunkIndex + 1) + "/" + Math.max(1, chunks.size()) + ")");
    }

    private void playOrResumeOnly() {
        if (chunks.isEmpty()) {
            if (!fetching && currentFullText.length() > 0) chunks.addAll(splitSentences(currentFullText));
            else return;
        }
        paused = false;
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
        chunkIndex = Math.max(0, chunkIndex - 1);
        paused = false;
        stopSpeech();
        speakCurrentChunk();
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
