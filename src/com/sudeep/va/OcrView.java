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
import org.json.*;

/**
 * OCR Documents Reader & Paragraph-by-Paragraph Swipe View (Tech Vision v33.0):
 * - Matches Live Documents Reader format, layout, and controls:
 *     1. Language selector ordered English, Hindi, Kannada, Telugu, Tamil, Malayalam, ...
 *     2. Exact control order: Previous Page -> Rewind -> Play/Pause -> Fast Forward -> Next Paragraph -> Next Page
 *     3. Ask button (voice or text Q&A on document text)
 *     4. More Options -> Save to TXT, Save Audio / Download, Language, Voice, All/Swipe, Copy
 * - Screen-reader friendly (TalkBack / Jieshuo) scrollable & swipeable paragraph view.
 * - Close button strictly at Bottom Right (Gravity.BOTTOM | Gravity.END).
 * - Zero user-facing "Gemini" / "API Key" strings outside Main Settings.
 */
class OcrView {
    private static final String[] READ_LANG_LABELS = {
            "English", "Hindi (हिन्दी)", "Kannada (ಕನ್ನಡ)", "Telugu (తెలుగు)",
            "Tamil (தமிழ்)", "Malayalam (മലയാളം)", "Marathi (मराठी)",
            "Bengali (বাংলা)", "Gujarati (ગુજરાતી)", "Punjabi (ਪੰਜਾਬੀ)",
            "Odia (ଓଡ଼ିଆ)", "Urdu (اردو)", "Original (ಮೂಲ ಭಾಷೆ)"
    };
    private static final String[] READ_LANG_VALUES = {
            "English", "Hindi", "Kannada", "Telugu",
            "Tamil", "Malayalam", "Marathi",
            "Bengali", "Gujarati", "Punjabi",
            "Odia", "Urdu", "ORIGINAL"
    };

    private final Main a;
    private final Tools tools;
    private final String title;
    private final String originalText;
    private String activeText;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private final Map<String, String> translatedByLang = new HashMap<String, String>();
    private final List<DocReader.PageItem> pages = new ArrayList<DocReader.PageItem>();
    private final List<String> paragraphs = new ArrayList<String>();
    private int pageIndex, paraIndex, playToken;
    private boolean showAll, paused = true, closed, loadingAudio, translating;
    private MediaPlayer mediaPlayer;
    private OfflineVoiceEngine offlineVoice;
    private VoiceTranscriber transcriber;
    private int loadedParaKey = -1;
    private final Map<Integer, File> audioCache = new HashMap<Integer, File>();

    private TextView statusView, paraBadge;
    private LinearLayout layoutContainer;
    private Button playPauseBtn, langChipBtn;
    private ScrollView bodyScroll;
    private GestureDetector gestureDetector;
    private View.OnTouchListener readerTouchForwarder;
    private final Runnable childTapAction = new Runnable() {
        public void run() {
            if (isTouchExplorationOn()) {
                if (!paused) pauseAudio();
                else playOrResume();
            }
        }
    };

    private boolean isTouchExplorationOn() {
        try {
            android.view.accessibility.AccessibilityManager am =
                    (android.view.accessibility.AccessibilityManager) a.getSystemService(Context.ACCESSIBILITY_SERVICE);
            return am != null && am.isTouchExplorationEnabled();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private String bookmarkId() {
        return "ocr:" + title;
    }

    OcrView(Main main, Tools tools, String title, String text) {
        this.a = main;
        this.tools = tools;
        this.title = title == null || title.length() == 0 ? Ui.t(a, "OCR Result", "OCR ಫಲಿತಾಂಶ") : title;
        this.originalText = text == null ? "" : text;
        this.activeText = this.originalText;
        translatedByLang.put("ORIGINAL", this.originalText);

        rebuildPagination(this.activeText);
        a.prefs.edit().putString("own_text", this.originalText.trim()).apply();
        a.history.add("ocr", this.originalText);
        try {
            ((ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE))
                    .setPrimaryClip(ClipData.newPlainText("va", this.originalText));
        } catch (Exception ignored) { }

        show();
        Ui.playOpenChime();
        String wantLang = readingLang();
        if (!"ORIGINAL".equalsIgnoreCase(wantLang)
                && !DocReaderHelper.matchesTargetScript(this.originalText, wantLang)
                && LicenseManager.hasProAccess(a)) {
            applyLanguage(wantLang, wantLang);
        } else {
            Ui.speakAnnouncement(a, Ui.t(a, "Your text is ready", "Your text is ready. ನಿಮ್ಮ ಟೆಕ್ಸ್ಟ್ ಸಿದ್ಧವಾಗಿದೆ"));
        }
    }

    private String readingLang() {
        String saved = a.prefs.getString("ocr_read_lang", "");
        if (saved != null && saved.trim().length() > 0) return saved.trim();
        String docSaved = a.prefs.getString("doc_live_lang", "");
        if (docSaved != null && docSaved.trim().length() > 0) return docSaved.trim();
        return "ORIGINAL";
    }

    private String readingLangShort() {
        String v = readingLang();
        if ("ORIGINAL".equals(v)) return Ui.t(a, "Orig", "ಮೂಲ");
        if (v.length() > 7) return v.substring(0, 7);
        return v;
    }

    private String activeVoice() {
        String v = Ui.selectedVoice(a);
        return (v == null || v.length() == 0 || "Device TTS".equalsIgnoreCase(v)) ? "Aoede" : v;
    }

    private int paraKey() {
        return pageIndex * 10000 + paraIndex;
    }

    private void rebuildPagination(String src) {
        pages.clear();
        String safe = src == null ? "" : src.trim();
        if (safe.length() > 0) {
            pages.addAll(DocReader.paginateText(safe, 2400));
        }
        if (pages.isEmpty()) {
            pages.add(new DocReader.PageItem("Page 1", safe));
        }
        pageIndex = 0;
        paraIndex = 0;
        loadCurrentPageParagraphs();
    }

    private void loadCurrentPageParagraphs() {
        paragraphs.clear();
        if (pages.isEmpty()) return;
        pageIndex = Math.max(0, Math.min(pages.size() - 1, pageIndex));
        String pt = pages.get(pageIndex).text;
        paragraphs.addAll(Ui.splitParagraphs(pt));
        if (paragraphs.isEmpty()) paragraphs.add(pt);
        paraIndex = Math.max(0, Math.min(paragraphs.size() - 1, paraIndex));
    }

    private void show() {
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B1220);
        root.setFitsSystemWindows(true);

        // Top Header + Page/Paragraph Badge + Language Selector Chip
        LinearLayout headerBox = new LinearLayout(a);
        headerBox.setOrientation(LinearLayout.VERTICAL);
        headerBox.setBackgroundColor(0xFF121E33);
        headerBox.setPadding(Ui.dp(a, 12), Ui.dp(a, 10), Ui.dp(a, 12), Ui.dp(a, 8));

        LinearLayout topRow = new LinearLayout(a);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView head = new TextView(a);
        head.setText(title);
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(17);
        head.setTypeface(null, Typeface.BOLD);
        head.setSingleLine(true);
        topRow.addView(head, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        langChipBtn = Ui.styledButton(a, "🌐 " + readingLangShort(), 0xFF1E3A5F, 0xFF4FC3F7, new Runnable() {
            public void run() { pickReadingLanguage(); }
        });
        langChipBtn.setTextSize(11);
        langChipBtn.setPadding(Ui.dp(a, 8), Ui.dp(a, 4), Ui.dp(a, 8), Ui.dp(a, 4));
        langChipBtn.setContentDescription(Ui.t(a, "Select reading language", "ಓದುವ ಭಾಷೆ ಆಯ್ಕೆಮಾಡಿ"));
        LinearLayout.LayoutParams lcp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lcp.rightMargin = Ui.dp(a, 6);
        topRow.addView(langChipBtn, lcp);

        paraBadge = new TextView(a);
        paraBadge.setTextColor(0xFFFFD54F);
        paraBadge.setTextSize(12);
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

        // Main Swipeable Text Area (TalkBack / Jieshuo friendly, Paragraph / Line / Word modes)
        bodyScroll = new ScrollView(a);
        bodyScroll.setFillViewport(true);
        layoutContainer = new LinearLayout(a);
        layoutContainer.setOrientation(LinearLayout.VERTICAL);
        layoutContainer.setPadding(Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 14));
        layoutContainer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        gestureDetector = new GestureDetector(a, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (!paused) pauseAudio();
                else playOrResume();
                return true;
            }
        });
        readerTouchForwarder = new View.OnTouchListener() {
            float sx, sy;
            final int slop = android.view.ViewConfiguration.get(a).getScaledTouchSlop();
            public boolean onTouch(View v, MotionEvent e) {
                if (gestureDetector != null && gestureDetector.onTouchEvent(e)) {
                    return true;
                }
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    sx = e.getX();
                    sy = e.getY();
                } else if (e.getAction() == MotionEvent.ACTION_MOVE && !paused) {
                    if (Math.abs(e.getX() - sx) > slop * 2 || Math.abs(e.getY() - sy) > slop * 2) {
                        pauseAudio();
                    }
                } else if (e.getAction() == MotionEvent.ACTION_UP) {
                    float dx = e.getX() - sx;
                    float dy = e.getY() - sy;
                    if (Math.abs(dx) > Ui.dp(a, 70) && Math.abs(dx) > Math.abs(dy) * 1.5f
                            && !showAll && DocReaderHelper.LAYOUT_PARAGRAPH.equals(DocReaderHelper.getReadingLayout(a))) {
                        if (dx < 0) nextParagraph(false); else prevParagraph(false);
                        return true;
                    }
                }
                return false;
            }
        };
        bodyScroll.setOnTouchListener(readerTouchForwarder);
        layoutContainer.setOnTouchListener(readerTouchForwarder);
        bodyScroll.addView(layoutContainer);
        root.addView(bodyScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom Controls Row 1 — EXACT ORDER matching Live Documents Reader:
        //   1. Previous Page -> 2. Rewind -> 3. Play/Pause -> 4. Fast Forward -> 5. Next Paragraph -> 6. Next Page
        LinearLayout ctrlBar = new LinearLayout(a);
        ctrlBar.setOrientation(LinearLayout.HORIZONTAL);
        ctrlBar.setGravity(Gravity.CENTER_VERTICAL);
        ctrlBar.setBackgroundColor(0xFF121E33);
        ctrlBar.setPadding(Ui.dp(a, 3), Ui.dp(a, 6), Ui.dp(a, 3), Ui.dp(a, 4));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, Ui.dp(a, 50), 1f);
        cp.setMargins(Ui.dp(a, 1), 0, Ui.dp(a, 1), 0);

        Button prevBtn = Ui.styledButton(a, "⏮\n" + Ui.t(a, "Prev", "ಹಿಂದೆ"), 0xFF37474F, Color.WHITE, new Runnable() {
            public void run() { goToPage(pageIndex - 1, !paused); }
        });
        prevBtn.setTextSize(9); prevBtn.setPadding(1, 2, 1, 2);
        prevBtn.setContentDescription(Ui.localizedString(a, R.string.doc_prev_page_cd, Ui.appLanguage(a)));
        ctrlBar.addView(prevBtn, cp);

        Button rewBtn = Ui.styledButton(a, "⏪\n-10s", 0xFF263238, Color.WHITE, new Runnable() {
            public void run() { seekMs(-10000); }
        });
        rewBtn.setTextSize(9); rewBtn.setPadding(1, 2, 1, 2);
        rewBtn.setContentDescription(Ui.localizedString(a, R.string.doc_rewind_cd, Ui.appLanguage(a)));
        ctrlBar.addView(rewBtn, cp);

        playPauseBtn = Ui.styledButton(a, "▶\n" + Ui.localizedString(a, R.string.doc_play, Ui.appLanguage(a)), 0xFF0288D1, Color.WHITE, new Runnable() {
            public void run() {
                if (!paused) pauseAudio();
                else playOrResume();
            }
        });
        playPauseBtn.setTextSize(9); playPauseBtn.setPadding(1, 2, 1, 2);
        playPauseBtn.setContentDescription(Ui.localizedString(a, R.string.doc_play_pause_cd, Ui.appLanguage(a)));
        ctrlBar.addView(playPauseBtn, cp);

        Button fwdBtn = Ui.styledButton(a, "⏩\n+10s", 0xFF263238, Color.WHITE, new Runnable() {
            public void run() { seekMs(10000); }
        });
        fwdBtn.setTextSize(9); fwdBtn.setPadding(1, 2, 1, 2);
        fwdBtn.setContentDescription(Ui.localizedString(a, R.string.doc_forward_cd, Ui.appLanguage(a)));
        ctrlBar.addView(fwdBtn, cp);

        Button nextParaBtn = Ui.styledButton(a, "¶\n" + Ui.t(a, "Para", "ಪ್ಯಾರಾ"), 0xFF00695C, Color.WHITE, new Runnable() {
            public void run() { nextParagraph(!paused); }
        });
        nextParaBtn.setTextSize(9); nextParaBtn.setPadding(1, 2, 1, 2);
        nextParaBtn.setContentDescription(Ui.localizedString(a, R.string.doc_next_para_cd, Ui.appLanguage(a)));
        ctrlBar.addView(nextParaBtn, cp);

        Button nextBtn = Ui.styledButton(a, "⏭\n" + Ui.t(a, "Next", "ಮುಂದೆ"), 0xFF2E7D32, Color.WHITE, new Runnable() {
            public void run() { goToPage(pageIndex + 1, !paused); }
        });
        nextBtn.setTextSize(9); nextBtn.setPadding(1, 2, 1, 2);
        nextBtn.setContentDescription(Ui.localizedString(a, R.string.doc_next_page_cd, Ui.appLanguage(a)));
        ctrlBar.addView(nextBtn, cp);
        root.addView(ctrlBar);

        // Bottom Controls Row 2: Ask + More Options (Save TXT, Save Audio, Language, Voice, All/Swipe, Copy)
        LinearLayout row2 = new LinearLayout(a);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setBackgroundColor(0xFF101927);
        row2.setPadding(Ui.dp(a, 6), Ui.dp(a, 4), Ui.dp(a, 6), Ui.dp(a, 6));
        LinearLayout.LayoutParams r2p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        r2p.setMargins(Ui.dp(a, 3), 0, Ui.dp(a, 3), 0);

        Button askBtn = Ui.styledButton(a, "❓ " + Ui.t(a, "Ask", "ಪ್ರಶ್ನೆ"), 0xFFE65100, Color.WHITE, new Runnable() {
            public void run() { openQaDialog(); }
        });
        askBtn.setTextSize(12);
        askBtn.setContentDescription(Ui.t(a, "Ask a question about this document", "ಈ ಡಾಕ್ಯುಮೆಂಟ್ ಬಗ್ಗೆ ಪ್ರಶ್ನೆ ಕೇಳಿ"));
        row2.addView(askBtn, r2p);

        Button guideBtn = Ui.styledButton(a, "📖 " + Ui.localizedString(a, R.string.doc_guide_btn, Ui.appLanguage(a)), 0xFF00695C, Color.WHITE, new Runnable() {
            public void run() { DocReaderHelper.showUserGuide(a); }
        });
        guideBtn.setTextSize(12);
        guideBtn.setContentDescription(Ui.localizedString(a, R.string.doc_guide_btn_cd, Ui.appLanguage(a)));
        row2.addView(guideBtn, r2p);

        Button moreBtn = Ui.styledButton(a, "⋮ " + Ui.t(a, "More Options", "ಹೆಚ್ಚಿನ ಆಯ್ಕೆಗಳು"), 0xFF4A148C, Color.WHITE, new Runnable() {
            public void run() { openMoreOptions(); }
        });
        moreBtn.setTextSize(12);
        moreBtn.setContentDescription(Ui.t(a, "More Options: Settings, Download Text, Download Audio, Bookmark, User Guide",
                "ಹೆಚ್ಚಿನ ಆಯ್ಕೆಗಳು: ಸೆಟ್ಟಿಂಗ್ಸ್, TXT, ಆಡಿಯೋ, ಬುಕ್‌ಮಾರ್ಕ್, ಯೂಸರ್ ಗೈಡ್"));
        row2.addView(moreBtn, r2p);
        root.addView(row2);

        // Close button strictly at Bottom Right (Gravity.BOTTOM | Gravity.END)
        FrameLayout outer = Ui.wrapWithBottomRightClose(a, root,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Reader", "ರೀಡರ್ ಕ್ಲೋಸ್"),
                new Runnable() {
                    public void run() { close(); a.showHome(); }
                });
        a.setContentView(outer);
        renderParagraph();
        updatePlayPauseUi();
    }

    private void updatePlayPauseUi() {
        if (playPauseBtn == null) return;
        playPauseBtn.setText(!paused ? "⏸\n" + Ui.t(a, "Pause", "ಪಾಸ್") : "▶\n" + Ui.t(a, "Play", "ಪ್ಲೇ"));
        playPauseBtn.setBackground(Ui.round(!paused ? 0xFFE65100 : 0xFF0288D1, 10, a));
        playPauseBtn.setContentDescription(!paused ? Ui.t(a, "Pause", "ಪಾಸ್") : Ui.t(a, "Play", "ಪ್ಲೇ"));
    }

    private void openMoreOptions() {
        final String appLang = Ui.appLanguage(a);
        boolean marked = DocReaderHelper.isBookmarked(a, bookmarkId());
        String layoutName = DocReaderHelper.layoutLabel(a, DocReaderHelper.getReadingLayout(a));
        String[] opts = {
                "⚙ " + Ui.localizedString(a, R.string.doc_more_settings, appLang) + ": " + layoutName,
                "💾 " + Ui.localizedString(a, R.string.doc_more_download_txt, appLang),
                "🔊 " + Ui.localizedString(a, R.string.doc_more_download_audio, appLang),
                (marked ? "★ " : "☆ ") + Ui.localizedString(a,
                        marked ? R.string.doc_more_bookmarked : R.string.doc_more_bookmark, appLang),
                "📖 " + Ui.localizedString(a, R.string.doc_more_user_guide, appLang),
                "🌐 " + Ui.t(a, "Language: " + readingLangShort(), "ಭಾಷೆ: " + readingLangShort()),
                "🗣 " + Ui.t(a, "Voice: " + activeVoice(), "ಧ್ವನಿ: " + activeVoice()),
                showAll ? ("¶ " + Ui.t(a, "Paragraph Swipe View", "ಪ್ಯಾರಾಗ್ರಾಫ್ ಸ್ವೈಪ್ ವೀಕ್ಷಣೆ"))
                        : ("☰ " + Ui.t(a, "Show Full Text", "ಪೂರ್ಣ ಟೆಕ್ಸ್ಟ್ ತೋರಿಸಿ")),
                "📋 " + Ui.t(a, "Copy All Text", "ಎಲ್ಲಾ ಟೆಕ್ಸ್ಟ್ ಕಾಪಿ ಮಾಡಿ")
        };
        new AlertDialog.Builder(a)
                .setTitle(Ui.t(a, "More Options", "ಹೆಚ್ಚಿನ ಆಯ್ಕೆಗಳು"))
                .setItems(opts, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            DocReaderHelper.showLayoutSettings(a, new Runnable() {
                                public void run() { renderParagraph(); }
                            });
                        } else if (which == 1) {
                            Ui.saveTxtToDownloads(a, title + ".txt", activeText);
                        } else if (which == 2) {
                            Ui.synthesizeAndSaveAudio(a, activeText, title, null);
                        } else if (which == 3) {
                            DocReaderHelper.toggleBookmark(a, bookmarkId(), title, pageIndex + 1);
                        } else if (which == 4) {
                            DocReaderHelper.showUserGuide(a);
                        } else if (which == 5) {
                            pickReadingLanguage();
                        } else if (which == 6) {
                            Ui.pickVoiceDialog(a, new Runnable() {
                                public void run() {
                                    audioCache.clear();
                                    loadedParaKey = -1;
                                    statusView.setText(Ui.t(a, "Voice: ", "ಧ್ವನಿ: ") + activeVoice());
                                    if (!paused) playParagraph(paraIndex, true);
                                }
                            });
                        } else if (which == 7) {
                            showAll = !showAll;
                            renderParagraph();
                        } else if (which == 8) {
                            ((ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE))
                                    .setPrimaryClip(ClipData.newPlainText("va", activeText));
                            ClipboardVault.save(a, "OCR", activeText);
                            Ui.shortToast(a, Ui.t(a, "Copied", "ಕಾಪಿ ಆಗಿದೆ"));
                        }
                    }
                })
                .setNegativeButton(Ui.t(a, "Close", "ಕ್ಲೋಸ್"), null)
                .show();
    }

    private void pickReadingLanguage() {
        String current = readingLang();
        int checked = 0;
        for (int i = 0; i < READ_LANG_VALUES.length; i++) {
            if (READ_LANG_VALUES[i].equalsIgnoreCase(current)) { checked = i; break; }
        }
        new AlertDialog.Builder(a)
                .setTitle(Ui.t(a, "Select Reading Language", "ಓದುವ ಭಾಷೆ ಆಯ್ಕೆಮಾಡಿ"))
                .setSingleChoiceItems(READ_LANG_LABELS, checked, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        String chosen = READ_LANG_VALUES[which];
                        d.dismiss();
                        applyLanguage(chosen, READ_LANG_LABELS[which]);
                    }
                })
                .setNegativeButton(Ui.t(a, "Close", "ಕ್ಲೋಸ್"), null)
                .show();
    }

    private void applyLanguage(final String langVal, final String label) {
        a.prefs.edit().putString("ocr_read_lang", langVal).apply();
        if (langChipBtn != null) langChipBtn.setText("🌐 " + readingLangShort());
        pauseAudio();
        clearAudioCache();

        String cached = translatedByLang.get(langVal);
        if (cached != null) {
            activeText = cached;
            rebuildPagination(activeText);
            renderParagraph();
            statusView.setText(Ui.t(a, "Language: " + label, "ಭಾಷೆ: " + label));
            return;
        }
        if (!LicenseManager.requireProAccess(a)) {
            Ui.shortToast(a, Ui.t(a, "Translation requires setup in Settings; showing original text.",
                    "ಅನುವಾದಕ್ಕಾಗಿ ಸೆಟ್ಟಿಂಗ್ಸ್ ಪೂರ್ಣಗೊಳಿಸಿ; ಮೂಲ ಟೆಕ್ಸ್ಟ್ ತೋರಿಸಲಾಗುತ್ತಿದೆ."));
            return;
        }
        if (translating) return;
        translating = true;
        try {
            statusView.setText(String.format(
                    Ui.localizedString(a, R.string.doc_translating, Ui.appLanguage(a)), langVal));
        } catch (Throwable ignored) {
            statusView.setText(Ui.t(a, "Translating to " + langVal + "...", langVal + " ಭಾಷೆಗೆ ಅನುವಾದವಾಗುತ್ತಿದೆ..."));
        }
        new Thread("TV_OcrLang") {
            public void run() {
                String out = null, err = null;
                try {
                    String prompt = "Translate the following document text faithfully and completely into " + langVal
                            + ". Preserve headings, numbers, bullet points, and paragraph breaks. Output ONLY the translated text:\n\n"
                            + originalText;
                    JSONArray parts = new JSONArray().put(new JSONObject().put("text", prompt));
                    out = tools.generatePublic(parts, false);
                } catch (Throwable e) {
                    err = String.valueOf(e.getMessage());
                }
                final String finalOut = out, finalErr = err;
                ui.post(new Runnable() {
                    public void run() {
                        translating = false;
                        if (closed) return;
                        if (finalErr != null || finalOut == null || finalOut.trim().length() == 0) {
                            statusView.setText(Ui.t(a, "Could not translate: ", "ಅನುವಾದ ವಿಫಲವಾಗಿದೆ: ") + finalErr);
                            return;
                        }
                        translatedByLang.put(langVal, finalOut.trim());
                        activeText = finalOut.trim();
                        rebuildPagination(activeText);
                        renderParagraph();
                        statusView.setText(Ui.t(a, "Language: " + label + " · Press Play", "ಭಾಷೆ: " + label + " · Play ಒತ್ತಿ"));
                    }
                });
            }
        }.start();
    }

    private void renderParagraph() {
        if (paragraphs.isEmpty() || layoutContainer == null) return;
        paraIndex = Math.max(0, Math.min(paragraphs.size() - 1, paraIndex));
        String mode = DocReaderHelper.getReadingLayout(a);
        String textToShow;
        if (showAll) {
            textToShow = activeText;
            paraBadge.setText("P" + (pageIndex + 1) + "/" + pages.size() + " · All");
        } else if (DocReaderHelper.LAYOUT_PARAGRAPH.equals(mode)) {
            textToShow = paragraphs.get(paraIndex);
            paraBadge.setText("P" + (pageIndex + 1) + "/" + pages.size() + " · ¶" + (paraIndex + 1) + "/" + paragraphs.size());
        } else {
            // In Line or Word layout mode, show the full current page so TalkBack/Jieshuo can swipe line-by-line or word-by-word!
            textToShow = pages.isEmpty() ? paragraphs.get(paraIndex) : pages.get(pageIndex).text;
            paraBadge.setText("P" + (pageIndex + 1) + "/" + pages.size() + " · " + DocReaderHelper.layoutLabel(a, mode));
        }
        DocReaderHelper.populateLayout(a, layoutContainer, textToShow, mode, 0, readerTouchForwarder, childTapAction);
        if (bodyScroll != null) bodyScroll.scrollTo(0, 0);
    }

    private void goToPage(int idx, boolean autoPlay) {
        if (pages.isEmpty()) return;
        if (idx < 0) { Ui.shortToast(a, Ui.t(a, "First page", "ಮೊದಲ ಪುಟ")); return; }
        if (idx >= pages.size()) { Ui.shortToast(a, Ui.t(a, "Last page", "ಕೊನೆಯ ಪುಟ")); return; }
        stopPlayerOnly();
        pageIndex = idx;
        paraIndex = 0;
        loadCurrentPageParagraphs();
        renderParagraph();
        if (autoPlay) playParagraph(paraIndex, true);
        else {
            paused = true;
            updatePlayPauseUi();
            statusView.setText(Ui.t(a, "Page " + (pageIndex + 1) + "/" + pages.size(),
                    "ಪೇಜ್ " + (pageIndex + 1) + "/" + pages.size()));
        }
    }

    private void nextParagraph(boolean autoPlay) {
        if (paraIndex + 1 < paragraphs.size()) {
            paraIndex++;
            renderParagraph();
            if (autoPlay) playParagraph(paraIndex, true);
        } else if (pageIndex + 1 < pages.size()) {
            goToPage(pageIndex + 1, autoPlay);
        } else {
            Ui.shortToast(a, Ui.t(a, "Last paragraph", "ಕೊನೆಯ ಪ್ಯಾರಾಗ್ರಾಫ್"));
        }
    }

    private void prevParagraph(boolean autoPlay) {
        if (paraIndex > 0) {
            paraIndex--;
            renderParagraph();
            if (autoPlay) playParagraph(paraIndex, true);
        } else if (pageIndex > 0) {
            pageIndex--;
            loadCurrentPageParagraphs();
            paraIndex = Math.max(0, paragraphs.size() - 1);
            renderParagraph();
            if (autoPlay) playParagraph(paraIndex, true);
        } else {
            Ui.shortToast(a, Ui.t(a, "First paragraph", "ಮೊದಲ ಪ್ಯಾರಾಗ್ರಾಫ್"));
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
        updatePlayPauseUi();
        statusView.setText(Ui.t(a, "Paused · P" + (pageIndex + 1) + "/" + pages.size() + " ¶" + (paraIndex + 1) + "/" + paragraphs.size(),
                "ವಿರಾಮ · ಪೇಜ್ " + (pageIndex + 1) + "/" + pages.size() + " ¶" + (paraIndex + 1) + "/" + paragraphs.size()));
    }

    private void playOrResume() {
        if (paragraphs.isEmpty()) return;
        paused = false;
        updatePlayPauseUi();
        if (mediaPlayer != null && loadedParaKey == paraKey() && !loadingAudio) {
            try {
                mediaPlayer.start();
                statusView.setText(Ui.t(a, "Voice (" + activeVoice() + ") · ¶" + (paraIndex + 1) + "/" + paragraphs.size(),
                        "ಧ್ವನಿ (" + activeVoice() + ") · ¶" + (paraIndex + 1) + "/" + paragraphs.size()));
                return;
            } catch (Throwable ignored) { }
        }
        playParagraph(paraIndex, true);
    }

    private void seekMs(int delta) {
        if (mediaPlayer == null) {
            if (delta > 0) nextParagraph(!paused);
            else prevParagraph(!paused);
            return;
        }
        try {
            int dur = Math.max(0, mediaPlayer.getDuration());
            int cur = Math.max(0, mediaPlayer.getCurrentPosition());
            int target = cur + delta;
            if (target >= dur - 250) {
                nextParagraph(true);
            } else if (target < 0 && cur < 1500) {
                prevParagraph(true);
            } else {
                mediaPlayer.seekTo(Math.max(0, Math.min(dur, target)));
                if (paused) {
                    paused = false;
                    updatePlayPauseUi();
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
        updatePlayPauseUi();
        final int myToken = ++playToken;
        final int cacheKey = pageIndex * 10000 + idx;

        if ("Device TTS".equalsIgnoreCase(voice)
                || (!LicenseManager.hasOwnApiKey(a) && !LicenseManager.isActivatedLocally(a))) {
            playParagraphOffline(idx, myToken);
            return;
        }

        File cached = audioCache.get(cacheKey);
        if (cached != null && cached.exists() && cached.length() > 44) {
            startWav(cached, idx, cacheKey, myToken);
            return;
        }

        loadingAudio = true;
        statusView.setText(Ui.t(a, "Loading voice (" + voice + ") · ¶" + (idx + 1) + "/" + paragraphs.size() + "...",
                "ಧ್ವನಿ ಲೋಡ್ ಆಗುತ್ತಿದೆ (" + voice + ") · ¶" + (idx + 1) + "/" + paragraphs.size() + "..."));
        final String part = paragraphs.get(idx);
        new Thread("TV_OcrTts") {
            public void run() {
                try {
                    byte[] pcm = Ui.fetchGeminiTtsPcm(key, part, voice);
                    final File wav = new File(a.getCacheDir(), "ocr_gv_" + System.currentTimeMillis() + "_" + cacheKey + ".wav");
                    Ui.writeWavFile(wav, pcm);
                    audioCache.put(cacheKey, wav);
                    ui.post(new Runnable() {
                        public void run() {
                            loadingAudio = false;
                            if (closed || paused || myToken != playToken || idx != paraIndex) return;
                            startWav(wav, idx, cacheKey, myToken);
                        }
                    });
                } catch (final Throwable e) {
                    ui.post(new Runnable() {
                        public void run() {
                            loadingAudio = false;
                            if (closed || paused || myToken != playToken) return;
                            playParagraphOffline(idx, myToken);
                        }
                    });
                }
            }
        }.start();
    }

    private void playParagraphOffline(final int idx, final int myToken) {
        if (offlineVoice == null) offlineVoice = new OfflineVoiceEngine(a);
        final String part = paragraphs.get(idx);
        String offLang = "ORIGINAL".equals(readingLang()) ? Ui.lang(a) : readingLang();
        statusView.setText(Ui.t(a,
                "Offline voice · ¶" + (idx + 1) + "/" + paragraphs.size(),
                "ಆಫ್‌ಲೈನ್ ಧ್ವನಿ · ¶" + (idx + 1) + "/" + paragraphs.size()));
        offlineVoice.speak(part, offLang, new OfflineVoiceEngine.Callback() {
            public void onStart() { }
            public void onDone() {
                if (closed || paused || myToken != playToken || idx != paraIndex) return;
                if (paraIndex + 1 < paragraphs.size()) {
                    paraIndex++;
                    renderParagraph();
                    playParagraph(paraIndex, true);
                } else if (pageIndex + 1 < pages.size()) {
                    goToPage(pageIndex + 1, true);
                } else {
                    paused = true;
                    updatePlayPauseUi();
                    statusView.setText(Ui.t(a, "Finished reading.", "ಓದುವುದು ಮುಗಿಯಿತು."));
                }
            }
            public void onError(String msg) {
                if (closed || myToken != playToken) return;
                paused = true;
                updatePlayPauseUi();
                statusView.setText(msg);
            }
        });
    }

    private void startWav(File wav, final int idx, int cacheKey, final int myToken) {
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
                    } else if (pageIndex + 1 < pages.size()) {
                        goToPage(pageIndex + 1, true);
                    } else {
                        paused = true;
                        updatePlayPauseUi();
                        statusView.setText(Ui.t(a, "Finished reading.", "ಓದುವುದು ಮುಗಿಯಿತು."));
                    }
                }
            });
            mp.prepare();
            mediaPlayer = mp;
            loadedParaKey = cacheKey;
            mp.start();
            statusView.setText(Ui.t(a, "Voice (" + activeVoice() + ") · ¶" + (idx + 1) + "/" + paragraphs.size(),
                    "ಧ್ವನಿ (" + activeVoice() + ") · ¶" + (idx + 1) + "/" + paragraphs.size()));
        } catch (Throwable e) {
            playParagraphOffline(idx, myToken);
        }
    }

    // ---- Ask Q&A Dialog ----
    private void openQaDialog() {
        pauseAudio();
        String[] opts = {
                "🎤 " + Ui.t(a, "Ask by Voice", "ಧ್ವನಿಯಲ್ಲಿ ಪ್ರಶ್ನೆ ಕೇಳಿ"),
                "⌨ " + Ui.t(a, "Type Question", "ಪ್ರಶ್ನೆ ಟೈಪ್ ಮಾಡಿ")
        };
        new AlertDialog.Builder(a)
                .setTitle(Ui.t(a, "Document Q&A", "ಡಾಕ್ಯುಮೆಂಟ್ ಪ್ರಶ್ನೋತ್ತರ"))
                .setItems(opts, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        if (i == 0) askQaByVoice();
                        else askQaByTyping();
                    }
                })
                .setNegativeButton(Ui.t(a, "Close", "ಕ್ಲೋಸ್"), null)
                .show();
    }

    private void askQaByVoice() {
        if (transcriber == null) transcriber = new VoiceTranscriber(a);
        final AlertDialog[] dlg = new AlertDialog[1];
        final VoiceTranscriber.Listener vl = new VoiceTranscriber.Listener() {
            public void onRecordingStarted() {
                Ui.shortToast(a, Ui.t(a, "Speak your question now...", "ಈಗ ನಿಮ್ಮ ಪ್ರಶ್ನೆ ಕೇಳಿ..."));
            }
            public void onTranscribing() {
                if (dlg[0] != null) dlg[0].setTitle(Ui.t(a, "Processing question...", "ಪ್ರಶ್ನೆ ಪರಿಶೀಲಿಸುತ್ತಿದೆ..."));
            }
            public void onResult(String q) {
                if (dlg[0] != null) dlg[0].dismiss();
                answerQuestion(q);
            }
            public void onError(String message) {
                if (dlg[0] != null) dlg[0].dismiss();
                Ui.toast(a, message);
            }
            public void onCancelled() {
                if (dlg[0] != null) dlg[0].dismiss();
            }
        };
        dlg[0] = new AlertDialog.Builder(a)
                .setTitle(Ui.t(a, "Listening to your question...", "ನಿಮ್ಮ ಪ್ರಶ್ನೆ ಕೇಳುತ್ತಿದೆ..."))
                .setCancelable(false)
                .setPositiveButton(Ui.t(a, "Ask Now", "ಉತ್ತರ ಪಡೆಯಿರಿ"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) { transcriber.stopAndTranscribe(vl); }
                })
                .setNegativeButton(Ui.t(a, "Cancel", "ರದ್ದು"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) { transcriber.cancel(vl); }
                })
                .show();
        transcriber.start(vl);
    }

    private void askQaByTyping() {
        final EditText input = new EditText(a);
        input.setHint(Ui.t(a, "Ask anything about this document...", "ಈ ಡಾಕ್ಯುಮೆಂಟ್ ಬಗ್ಗೆ ಏನಾದರೂ ಕೇಳಿ..."));
        new AlertDialog.Builder(a)
                .setTitle(Ui.t(a, "Ask Document Question", "ಪ್ರಶ್ನೆ ಕೇಳಿ"))
                .setView(input)
                .setPositiveButton(Ui.t(a, "Ask", "ಕೇಳಿ"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        String q = input.getText().toString().trim();
                        if (q.length() > 0) answerQuestion(q);
                    }
                })
                .setNegativeButton(Ui.t(a, "Cancel", "ರದ್ದು"), null)
                .show();
    }

    private void answerQuestion(final String question) {
        if (!LicenseManager.requireProAccess(a)) return;
        final String targetLang = "ORIGINAL".equals(readingLang()) ? Ui.lang(a) : readingLang();
        statusView.setText(Ui.t(a, "Finding answer...", "ಉತ್ತರ ಹುಡುಕುತ್ತಿದೆ..."));
        new Thread("TV_OcrQA") {
            public void run() {
                String ans = null, err = null;
                try {
                    String prompt = "Answer strictly based on this document text in " + targetLang
                            + ".\n\nTEXT:\n" + activeText + "\n\nQUESTION: " + question;
                    JSONArray parts = new JSONArray().put(new JSONObject().put("text", prompt));
                    ans = tools.generatePublic(parts, false);
                } catch (Throwable e) {
                    err = String.valueOf(e.getMessage());
                }
                final String finalAns = ans, finalErr = err;
                ui.post(new Runnable() {
                    public void run() {
                        if (closed) return;
                        if (finalErr != null || finalAns == null || finalAns.trim().length() == 0) {
                            statusView.setText(Ui.t(a, "Q&A error: ", "ದೋಷ: ") + finalErr);
                            return;
                        }
                        statusView.setText(Ui.t(a, "Answer ready", "ಉತ್ತರ ಸಿದ್ಧವಾಗಿದೆ"));
                        showQaAnswerDialog(question, finalAns.trim());
                    }
                });
            }
        }.start();
    }

    private void showQaAnswerDialog(final String q, final String ans) {
        Ui.playOpenChime();
        ScrollView sv = new ScrollView(a);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(a, 14), Ui.dp(a, 10), Ui.dp(a, 14), Ui.dp(a, 10));
        TextView qv = new TextView(a);
        qv.setText("Q: " + q);
        qv.setTextColor(0xFF4FC3F7);
        qv.setTextSize(15);
        qv.setTypeface(null, Typeface.BOLD);
        box.addView(qv);
        TextView av = new TextView(a);
        av.setText(ans);
        av.setTextSize(17);
        av.setTextIsSelectable(true);
        av.setPadding(0, Ui.dp(a, 8), 0, Ui.dp(a, 8));
        box.addView(av);
        sv.addView(box);
        new AlertDialog.Builder(a)
                .setTitle(Ui.t(a, "Answer", "ಉತ್ತರ"))
                .setView(sv)
                .setPositiveButton(Ui.t(a, "Save TXT", "TXT ಸೇವ್"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        Ui.saveTxtToDownloads(a, title + "_QA.txt", "Q: " + q + "\n\nA: " + ans);
                    }
                })
                .setNegativeButton(Ui.t(a, "Close", "ಕ್ಲೋಸ್"), null)
                .show();
    }

    private void stopPlayerOnly() {
        loadingAudio = false;
        loadedParaKey = -1;
        if (offlineVoice != null) offlineVoice.stop();
        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); } catch (Throwable ignored) { }
            try { mediaPlayer.release(); } catch (Throwable ignored) { }
            mediaPlayer = null;
        }
    }

    private void clearAudioCache() {
        for (File f : audioCache.values()) {
            try { f.delete(); } catch (Throwable ignored) { }
        }
        audioCache.clear();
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
        if (transcriber != null) transcriber.cancel(null);
        clearAudioCache();
    }
}
