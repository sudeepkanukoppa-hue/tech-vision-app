package com.sudeep.va;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.*;
import android.util.Base64;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import org.json.*;

/**
 * Direct Live Document & Media Reader (Tech Vision v27.0):
 * - Opens PDF pages directly as visual frames into the Live WebSocket session (like direct
 *   screen-sharing of the document itself — ZERO Android MediaProjection popup and ZERO
 *   wait for REST OCR before reading starts!).
 * - All playback controls execute directly inside the Live audio stream:
 *     * Pause / Play: instant AudioTrack pause & resume right on the millisecond!
 *     * Rewind (-10s): instant replay from the live rolling PCM buffer!
 *     * Fast-Forward (+10s): skips ahead inside buffer or sends [FAST FORWARD] live!
 *     * Next Page / Previous Page: flushes old audio immediately (zero double reading)
 *       and streams the new PDF page directly to Live!
 *     * Voice Selection: switches voice live and re-streams current page immediately!
 *     * Live Mic toggle: speak questions anytime directly into the live session!
 *     * Save to TXT: saves live transcript / document text to Downloads/TechVision/!
 * - Zero user-facing "Gemini" / "API Key" strings outside Main Settings.
 * - Close button strictly at Bottom Right (Gravity.BOTTOM | Gravity.END).
 */
class DocReader {
    static class PageItem {
        final String heading;
        final String text;
        PageItem(String heading, String text) {
            this.heading = heading == null ? "" : heading;
            this.text = text == null ? "" : text;
        }
    }

    private static final float[] SPEEDS = {1.0f, 1.25f, 1.5f, 2.0f, 0.85f};
    private final Main a;
    private final Tools tools;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final String docTitle;

    // PDF mode
    private Uri sourcePdfUri;
    private ParcelFileDescriptor pfd;
    private PdfRenderer pdf;
    private int pageCount;
    private Bitmap currentPdfBmp;
    private byte[] currentPdfJpeg;
    private final Map<Integer, String> pageTextCache = new HashMap<Integer, String>();
    private final StringBuilder liveTranscript = new StringBuilder();
    private final StringBuilder rawPrefixBuf = new StringBuilder();
    private boolean prefixChecked;

    // Text/Media pages mode
    private List<PageItem> pages;
    private byte[] directMediaData;
    private String directMediaMime;

    static final int STATE_IDLE = 0;
    static final int STATE_PLAYING = 1;
    static final int STATE_PAUSED = 2;
    static final int STATE_STOPPED = 3;
    private static volatile DocReader activeInstance;

    private final java.util.concurrent.ExecutorService pdfExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor(new java.util.concurrent.ThreadFactory() {
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "TV_DocPdfWorker");
                    t.setPriority(Thread.NORM_PRIORITY - 1);
                    return t;
                }
            });

    private volatile int state = STATE_IDLE;
    private volatile int pageIndex, speedIdx, activeToken;
    private Live liveReader;
    private OfflineVoiceEngine offlineVoice;
    private volatile boolean liveReady, liveMicOn, playing, closed, fallbackMode;
    private VoiceTranscriber transcriber;
    private volatile MediaPlayer qaPlayer, fallbackPlayer;
    private List<String> fallbackChunks = new ArrayList<String>();
    private int fallbackChunkIdx;
    private Runnable pageWatchdog;

    static void pauseActive() {
        final DocReader r = activeInstance;
        if (r != null && !r.closed && r.state == STATE_PLAYING) {
            r.ui.post(new Runnable() { public void run() { r.pauseReading(); } });
        }
    }

    static void closeActive() {
        final DocReader r = activeInstance;
        if (r != null && !r.closed) {
            r.ui.post(new Runnable() { public void run() { r.close(); } });
        }
    }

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
    private TextView headerView, statusView, bodyView;
    private LinearLayout paragraphContainer;
    private ScrollView readerScroll;
    private long lastParaRenderMs = 0L;
    private long ignoreScrollUntilMs = 0L;
    private String pendingRenderText = "";
    private Runnable pendingRenderRunnable;
    private GestureDetector readerGestureDetector;
    private View.OnTouchListener readerTouchForwarder;
    private final Runnable childTapAction = new Runnable() {
        public void run() {
            if (isTouchExplorationOn()) {
                if (playing) pauseReading();
                else resumeReading();
            }
        }
    };
    private ImageView previewImg;
    private Button playPauseBtn;
    private int paraIndex;
    private List<String> pageParagraphs = new ArrayList<String>();

    private boolean isTouchExplorationOn() {
        try {
            android.view.accessibility.AccessibilityManager am =
                    (android.view.accessibility.AccessibilityManager) a.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE);
            return am != null && am.isTouchExplorationEnabled();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private String bookmarkId() {
        if (sourcePdfUri != null) return "pdf:" + sourcePdfUri.toString();
        return "doc:" + docTitle;
    }

    private String currentTextForDisplay() {
        String cached = pageTextCache.get(pageIndex);
        if (cached != null && cached.trim().length() > 0) return cached.trim();
        StringBuilder sb = new StringBuilder();
        if (liveTranscript.length() > 0) sb.append(liveTranscript);
        if (rawPrefixBuf.length() > 0 && !isRefusalPrefix(rawPrefixBuf.toString())) sb.append(rawPrefixBuf);
        return sb.toString().trim();
    }

    private static boolean isRefusalPrefix(String soFar) {
        if (soFar == null) return false;
        String lower = soFar.toLowerCase(Locale.US);
        return soFar.contains("ಏನು ಕಾಣಿಸ್ತಾ ಇಲ್ಲ") || soFar.contains("ಏನೂ ಕಾಣಿಸುತ್ತಿಲ್ಲ")
                || soFar.contains("ಏನು ಕಾಣಿಸುತ್ತಿಲ್ಲ") || soFar.contains("ಏನೂ ಕಾಣಿಸ್ತಾ ಇಲ್ಲ")
                || soFar.contains("ಕಾಣಿಸುತ್ತಿಲ್ಲ") || soFar.contains("ಕಾಣಿಸ್ತಾ ಇಲ್ಲ")
                || soFar.contains("ಖಾಲಿ ಪುಟ")
                || lower.contains("nothing is visible") || lower.contains("cannot see anything")
                || lower.contains("can't see anything") || lower.contains("blank page")
                || lower.contains("empty page") || lower.contains("nothing visible");
    }

    private String readingLang() {
        String saved = a.prefs.getString("doc_live_lang", "");
        if (saved == null || saved.trim().length() == 0) return Ui.lang(a);
        return saved.trim();
    }

    private String readingLangShort() {
        String v = readingLang();
        if ("ORIGINAL".equals(v)) return Ui.t(a, "Orig", "ಮೂಲ");
        if (v.length() > 6) return v.substring(0, 6);
        return v;
    }

    private String readingLangDirective() {
        String v = readingLang();
        if ("ORIGINAL".equals(v)) {
            return "Read ALL text verbatim in the document's own original language without translating.";
        }
        return "MANDATORY TRANSLATION RULE: The user chose " + v + ". Even if the document is written in English, Hindi, or ANY other language, "
                + "you MUST accurately TRANSLATE EVERY heading, line, number, table, and paragraph and SPEAK 100% fluently in " + v
                + " (never read English sentences aloud in English when " + v + " is selected!). "
                + "Output your spoken transcript strictly in " + v + " script as well!";
    }

    static String readingLangDisplay(Main a) {
        String saved = a.prefs.getString("doc_live_lang", "");
        if (saved == null || saved.trim().length() == 0) return Ui.langDisplay(a);
        for (int i = 0; i < READ_LANG_VALUES.length; i++) {
            if (READ_LANG_VALUES[i].equalsIgnoreCase(saved.trim())) return READ_LANG_LABELS[i];
        }
        return saved.trim();
    }

    static void pickLanguageFromSettings(final Main a, final Runnable onPicked) {
        String current = a.prefs.getString("doc_live_lang", "English");
        int checked = 0;
        for (int i = 0; i < READ_LANG_VALUES.length; i++) {
            if (READ_LANG_VALUES[i].equalsIgnoreCase(current)) { checked = i; break; }
        }
        new AlertDialog.Builder(a)
                .setTitle(Ui.t(a, "Live Documents Reader Language", "ಲೈವ್ ಡಾಕ್ಯುಮೆಂಟ್ಸ್ ರೀಡರ್ ಭಾಷೆ"))
                .setSingleChoiceItems(READ_LANG_LABELS, checked, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        a.prefs.edit()
                                .putString("doc_live_lang", READ_LANG_VALUES[which])
                                .putBoolean("doc_live_lang_chosen", true)
                                .apply();
                        d.dismiss();
                        Ui.shortToast(a, Ui.t(a,
                                "Live reader language: " + READ_LANG_LABELS[which],
                                "ಲೈವ್ ರೀಡರ್ ಭಾಷೆ: " + READ_LANG_LABELS[which]));
                        if (onPicked != null) onPicked.run();
                    }
                })
                .setNegativeButton(Ui.t(a, "Close", "ಕ್ಲೋಸ್"), null)
                .show();
    }

    private void startOrPromptFirstTime() {
        if (a.prefs.getBoolean("doc_live_lang_chosen", false)) {
            initLiveReader();
        } else {
            promptLanguageOnOpen();
        }
    }

    static void openPdf(final Main a, final Tools tools, final Uri uri, final String title) {
        if (!LicenseManager.requireProAccess(a)) return;
        closeActive();
        final DocReader r = new DocReader(a, tools, title);
        activeInstance = r;
        r.sourcePdfUri = uri;
        r.pageCount = 1;
        r.buildUi(true);
        if (r.headerView != null) r.headerView.setText(r.docTitle + " (Loading...)");
        if (r.statusView != null) {
            r.statusView.setText(Ui.t(a, "Opening PDF in background...", "PDF ತೆರೆಯಲಾಗುತ್ತಿದೆ..."));
        }
        try {
            r.pdfExecutor.execute(new Runnable() {
                public void run() {
                    if (r.closed) return;
                    final boolean ok = r.initPdf(uri);
                    if (!ok) {
                        r.ui.post(new Runnable() {
                            public void run() {
                                if (r.closed) return;
                                Ui.toast(a, Ui.t(a, "Could not open PDF file", "PDF ಫೈಲ್ ತೆರೆಯಲು ಸಾಧ್ಯವಾಗಲಿಲ್ಲ"));
                                r.close();
                                a.showHome();
                            }
                        });
                        return;
                    }
                    r.prepareCurrentPageVisualOnWorker(0, r.activeToken, new Runnable() {
                        public void run() {
                            if (r.closed) return;
                            r.startOrPromptFirstTime();
                        }
                    });
                }
            });
        } catch (Throwable e) {
            Ui.toast(a, Ui.t(a, "Could not open PDF file", "PDF ಫೈಲ್ ತೆರೆಯಲು ಸಾಧ್ಯವಾಗಲಿಲ್ಲ"));
            r.close();
        }
    }

    static void openPages(Main a, Tools tools, String title, List<PageItem> items) {
        if (items == null || items.isEmpty()) {
            Ui.toast(a, Ui.t(a, "Nothing to read", "ಓದಲು ಮಾಹಿತಿ ಇಲ್ಲ"));
            return;
        }
        if (!LicenseManager.requireProAccess(a)) return;
        closeActive();
        final DocReader r = new DocReader(a, tools, title);
        activeInstance = r;
        r.pages = items;
        r.pageCount = items.size();
        r.buildUi(false);
        r.showTextPage(0);
        r.startOrPromptFirstTime();
    }

    static void openMediaLive(final Main a, final Tools tools, final String title, final String mime, final byte[] data) {
        final String key = a.prefs.getString("key", "").trim();
        if (!LicenseManager.requireProAccess(a)) return;
        if (mime != null && mime.startsWith("image/")) {
            // Stream image directly into Live Reader without waiting for slow REST OCR!
            closeActive();
            DocReader r = new DocReader(a, tools, title);
            activeInstance = r;
            r.directMediaData = data;
            r.directMediaMime = mime;
            r.pageCount = 1;
            r.buildUi(true);
            try {
                Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length);
                if (b != null && r.previewImg != null) r.previewImg.setImageBitmap(b);
            } catch (Throwable ignored) { }
            r.startOrPromptFirstTime();
            return;
        }
        // Audio / Video -> prepare transcript then open live reader
        UploadMusic.show(a, Ui.t(a, "Uploading, please wait...", "ಅಪ್‌ಲೋಡ್ ಆಗುತ್ತಿದೆ, ದಯವಿಟ್ಟು ವೇಟ್ ಮಾಡಿ..."));
        new Thread("TV_LiveMediaPrep") {
            public void run() {
                String extracted = null;
                String err = null;
                try {
                    String prompt = mime != null && mime.startsWith("audio/")
                            ? "Transcribe and explain this audio clearly in " + Ui.lang(a) + "."
                            : "Describe this video in time order along with all spoken words in " + Ui.lang(a) + ".";
                    JSONArray parts = new JSONArray()
                            .put(new JSONObject().put("inline_data", new JSONObject()
                                    .put("mime_type", mime)
                                    .put("data", Base64.encodeToString(data, Base64.NO_WRAP))))
                            .put(new JSONObject().put("text", prompt));
                    extracted = tools.generatePublic(parts, false);
                } catch (Throwable e) {
                    err = String.valueOf(e.getMessage());
                }
                final String out = extracted;
                final String fail = err;
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    public void run() {
                        UploadMusic.stop();
                        if (fail != null || out == null || out.trim().length() == 0) {
                            Ui.toast(a, Ui.t(a, "Could not analyze file: ", "ಫೈಲ್ ವಿಶ್ಲೇಷಿಸಲಾಗಲಿಲ್ಲ: ") + fail);
                            return;
                        }
                        openPages(a, tools, title, paginateText(out, 2400));
                    }
                });
            }
        }.start();
    }

    static List<PageItem> paginateText(String text, int maxChars) {
        List<PageItem> out = new ArrayList<PageItem>();
        String t = text == null ? "" : text.trim();
        if (t.length() == 0) return out;
        int num = 1;
        for (int at = 0; at < t.length(); ) {
            int end = Math.min(t.length(), at + maxChars);
            if (end < t.length()) {
                int cut = Math.max(t.lastIndexOf("\n\n", end), Math.max(t.lastIndexOf('\n', end), t.lastIndexOf(". ", end)));
                if (cut <= at) cut = t.lastIndexOf(' ', end);
                if (cut > at) end = cut + 1;
            }
            String part = t.substring(at, end).trim();
            if (part.length() > 0) {
                out.add(new PageItem("Page " + num, part));
                num++;
            }
            at = end;
        }
        return out;
    }

    static List<String> splitChunks(String text) {
        List<String> out = new ArrayList<String>();
        if (text == null || text.trim().length() == 0) return out;
        String[] raw = text.split("(?<=[.!?।\\n])\\s+");
        StringBuilder buf = new StringBuilder();
        for (String r : raw) {
            String s = r.trim();
            if (s.length() == 0) continue;
            if (buf.length() + s.length() > 280 && buf.length() > 0) {
                out.add(buf.toString().trim());
                buf.setLength(0);
            }
            if (buf.length() > 0) buf.append(' ');
            buf.append(s);
            if (buf.length() >= 190) {
                out.add(buf.toString().trim());
                buf.setLength(0);
            }
        }
        if (buf.length() > 0) out.add(buf.toString().trim());
        if (out.isEmpty()) out.add(text.trim());
        return out;
    }

    private DocReader(Main a, Tools tools, String docTitle) {
        this.a = a;
        this.tools = tools;
        this.docTitle = docTitle == null || docTitle.length() == 0 ? Ui.t(a, "Document Reader", "ಡಾಕ್ಯುಮೆಂಟ್ ರೀಡರ್") : docTitle;
    }

    private String activeVoice() {
        String v = Ui.selectedVoice(a);
        return (v == null || v.length() == 0 || "Device TTS".equalsIgnoreCase(v)) ? "Aoede" : v;
    }

    private boolean initPdf(Uri uri) {
        try {
            pfd = a.getContentResolver().openFileDescriptor(uri, "r");
            if (pfd == null) return false;
            pdf = new PdfRenderer(pfd);
            pageCount = pdf.getPageCount();
            return pageCount > 0;
        } catch (Exception e) {
            closePdf();
            return false;
        }
    }

    private void buildUi(boolean showVisual) {
        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 4));
        content.setBackgroundColor(0xFF0B1220);

        headerView = new TextView(a);
        headerView.setText(docTitle + " (1 / " + pageCount + ")");
        headerView.setTextColor(0xFF4FC3F7);
        headerView.setTextSize(17);
        headerView.setTypeface(null, Typeface.BOLD);
        content.addView(headerView);

        statusView = new TextView(a);
        statusView.setText(Ui.t(a, "Connecting live reader...", "ಲೈವ್ ರೀಡರ್ ಕನೆಕ್ಟ್ ಆಗುತ್ತಿದೆ..."));
        statusView.setTextColor(0xFFB0BEC5);
        statusView.setTextSize(12);
        statusView.setPadding(0, Ui.dp(a, 2), 0, Ui.dp(a, 6));
        content.addView(statusView);

        // Scrollable paragraph/line/word accessible text (TOP) + PDF page preview below
        readerScroll = new ScrollView(a);
        readerScroll.setBackground(Ui.roundStroke(0xFF1A222B, 0x33FFFFFF, 1, 10, a));
        readerGestureDetector = new GestureDetector(a, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (playing) pauseReading();
                else resumeReading();
                return true;
            }
        });
        readerTouchForwarder = new View.OnTouchListener() {
            float downX, downY;
            final int touchSlop = android.view.ViewConfiguration.get(a).getScaledTouchSlop();
            public boolean onTouch(View v, android.view.MotionEvent e) {
                if (readerGestureDetector != null && readerGestureDetector.onTouchEvent(e)) {
                    return true;
                }
                if (e.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                    downX = e.getX();
                    downY = e.getY();
                } else if (e.getAction() == android.view.MotionEvent.ACTION_MOVE && playing
                        && System.currentTimeMillis() > ignoreScrollUntilMs) {
                    float dx = Math.abs(e.getX() - downX);
                    float dy = Math.abs(e.getY() - downY);
                    if (dx > touchSlop * 2 || dy > touchSlop * 2) {
                        pauseReading();
                    }
                }
                return false;
            }
        };
        readerScroll.setOnTouchListener(readerTouchForwarder);
        LinearLayout inner = new LinearLayout(a);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setPadding(Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10));
        inner.setOnTouchListener(readerTouchForwarder);

        // Paragraph / Line / Word accessible display ALWAYS visible at the TOP of the reader screen
        paragraphContainer = new LinearLayout(a);
        paragraphContainer.setOrientation(LinearLayout.VERTICAL);
        paragraphContainer.setOnTouchListener(readerTouchForwarder);
        inner.addView(paragraphContainer);

        bodyView = new TextView(a);
        bodyView.setVisibility(View.GONE);
        bodyView.setTextColor(Color.WHITE);
        bodyView.setTextSize(16);
        bodyView.setTextIsSelectable(true);
        bodyView.setFocusable(true);
        bodyView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        bodyView.setLineSpacing(Ui.dp(a, 4), 1.0f);
        inner.addView(bodyView);

        if (showVisual) {
            previewImg = new ImageView(a);
            previewImg.setAdjustViewBounds(true);
            previewImg.setMaxHeight(Ui.dp(a, 300));
            previewImg.setScaleType(ImageView.ScaleType.FIT_CENTER);
            previewImg.setPadding(0, Ui.dp(a, 8), 0, 0);
            previewImg.setOnTouchListener(readerTouchForwarder);
            inner.addView(previewImg);
        }

        readerScroll.addView(inner);
        content.addView(readerScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom Controls Row 1 — EXACT ORDER:
        //   1. Previous Page → 2. Rewind → 3. Play/Pause → 4. Fast Forward → 5. Next Paragraph → 6. Next Page
        LinearLayout row1 = new LinearLayout(a);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPadding(0, Ui.dp(a, 6), 0, 0);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, Ui.dp(a, 50), 1f);
        cp.setMargins(Ui.dp(a, 1), 0, Ui.dp(a, 1), 0);

        Button prevBtn = Ui.styledButton(a, "⏮\n" + Ui.t(a, "Prev", "ಹಿಂದೆ"), 0xFF37474F, Color.WHITE, new Runnable() {
            public void run() {
                if (pageIndex > 0) goToPage(pageIndex - 1, true);
                else Ui.shortToast(a, Ui.t(a, "First page", "ಮೊದಲ ಪೇಜ್"));
            }
        });
        prevBtn.setTextSize(9); prevBtn.setPadding(1, 2, 1, 2);
        prevBtn.setContentDescription(Ui.localizedString(a, R.string.doc_prev_page_cd, Ui.appLanguage(a)));
        row1.addView(prevBtn, cp);

        Button rewBtn = Ui.styledButton(a, "⏪\n-10s", 0xFF263238, Color.WHITE, new Runnable() {
            public void run() { rewind(); }
        });
        rewBtn.setTextSize(9); rewBtn.setPadding(1, 2, 1, 2);
        rewBtn.setContentDescription(Ui.localizedString(a, R.string.doc_rewind_cd, Ui.appLanguage(a)));
        row1.addView(rewBtn, cp);

        playPauseBtn = Ui.styledButton(a, "▶\n" + Ui.localizedString(a, R.string.doc_play, Ui.appLanguage(a)), 0xFF0288D1, Color.WHITE, new Runnable() {
            public void run() {
                if (playing) pauseReading();
                else resumeReading();
            }
        });
        playPauseBtn.setTextSize(9); playPauseBtn.setPadding(1, 2, 1, 2);
        playPauseBtn.setContentDescription(Ui.localizedString(a, R.string.doc_play_pause_cd, Ui.appLanguage(a)));
        row1.addView(playPauseBtn, cp);

        Button fwdBtn = Ui.styledButton(a, "⏩\n+10s", 0xFF263238, Color.WHITE, new Runnable() {
            public void run() { forward(); }
        });
        fwdBtn.setTextSize(9); fwdBtn.setPadding(1, 2, 1, 2);
        fwdBtn.setContentDescription(Ui.localizedString(a, R.string.doc_forward_cd, Ui.appLanguage(a)));
        row1.addView(fwdBtn, cp);

        Button nextParaBtn = Ui.styledButton(a, "¶\n" + Ui.t(a, "Para", "ಪ್ಯಾರಾ"), 0xFF00695C, Color.WHITE, new Runnable() {
            public void run() { nextParagraph(); }
        });
        nextParaBtn.setTextSize(9); nextParaBtn.setPadding(1, 2, 1, 2);
        nextParaBtn.setContentDescription(Ui.localizedString(a, R.string.doc_next_para_cd, Ui.appLanguage(a)));
        row1.addView(nextParaBtn, cp);

        Button nextBtn = Ui.styledButton(a, "⏭\n" + Ui.t(a, "Next", "ಮುಂದೆ"), 0xFF2E7D32, Color.WHITE, new Runnable() {
            public void run() {
                if (pageIndex + 1 < pageCount) goToPage(pageIndex + 1, true);
                else Ui.shortToast(a, Ui.t(a, "Last page", "ಕೊನೆಯ ಪೇಜ್"));
            }
        });
        nextBtn.setTextSize(9); nextBtn.setPadding(1, 2, 1, 2);
        nextBtn.setContentDescription(Ui.localizedString(a, R.string.doc_next_page_cd, Ui.appLanguage(a)));
        row1.addView(nextBtn, cp);
        content.addView(row1);

        // Bottom Controls Row 2: Ask + More Options (Save TXT / Save Audio / Language / Voice / Speed)
        LinearLayout row2 = new LinearLayout(a);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, Ui.dp(a, 5), 0, 6);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(Ui.dp(a, 3), 0, Ui.dp(a, 3), 0);

        Button askBtn = Ui.styledButton(a, "❓ " + Ui.t(a, "Ask", "ಪ್ರಶ್ನೆ"), 0xFFE65100, Color.WHITE, new Runnable() {
            public void run() { openQaDialog(); }
        });
        askBtn.setTextSize(12);
        askBtn.setContentDescription(Ui.t(a, "Ask question about document", "ಡಾಕ್ಯುಮೆಂಟ್ ಬಗ್ಗೆ ಪ್ರಶ್ನೆ ಕೇಳಿ"));
        row2.addView(askBtn, lp);

        Button stopBtn = Ui.styledButton(a, "⏹ " + Ui.t(a, "Stop", "ನಿಲ್ಲಿಸಿ"), 0xFFB71C1C, Color.WHITE, new Runnable() {
            public void run() { stopReading(); }
        });
        stopBtn.setTextSize(12);
        stopBtn.setContentDescription(Ui.t(a, "Stop reading immediately", "ತಕ್ಷಣ ಓದುವುದನ್ನು ನಿಲ್ಲಿಸಿ"));
        row2.addView(stopBtn, lp);

        Button guideBtn = Ui.styledButton(a, "📖 " + Ui.localizedString(a, R.string.doc_guide_btn, Ui.appLanguage(a)), 0xFF00695C, Color.WHITE, new Runnable() {
            public void run() { DocReaderHelper.showUserGuide(a); }
        });
        guideBtn.setTextSize(12);
        guideBtn.setContentDescription(Ui.localizedString(a, R.string.doc_guide_btn_cd, Ui.appLanguage(a)));
        row2.addView(guideBtn, lp);

        Button moreBtn = Ui.styledButton(a, "⋮ " + Ui.t(a, "More", "ಇನ್ನಷ್ಟು"), 0xFF4A148C, Color.WHITE, new Runnable() {
            public void run() { openMoreOptions(); }
        });
        moreBtn.setTextSize(12);
        moreBtn.setContentDescription(Ui.t(a, "More Options: Settings, Download Text, Download Audio, Bookmark, User Guide",
                "ಹೆಚ್ಚಿನ ಆಯ್ಕೆಗಳು: ಸೆಟ್ಟಿಂಗ್ಸ್, TXT, ಆಡಿಯೋ, ಬುಕ್‌ಮಾರ್ಕ್, ಯೂಸರ್ ಗೈಡ್"));
        row2.addView(moreBtn, lp);
        content.addView(row2);

        // Close strictly at Bottom Right (Gravity.BOTTOM | Gravity.END)
        FrameLayout root = Ui.wrapWithBottomRightClose(a, content,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Reader", "ರೀಡರ್ ಕ್ಲೋಸ್"),
                new Runnable() {
                    public void run() { close(); a.showHome(); }
                });
        a.setContentView(root);
    }

    private void renderParagraphViews(String text, boolean force) {
        if (paragraphContainer == null) return;
        final String safe = text == null ? "" : text;
        long now = System.currentTimeMillis();
        if (!force && (now - lastParaRenderMs) < 150L) {
            pendingRenderText = safe;
            if (pendingRenderRunnable == null) {
                long delay = Math.max(30L, 150L - (now - lastParaRenderMs));
                pendingRenderRunnable = new Runnable() {
                    public void run() {
                        pendingRenderRunnable = null;
                        if (!closed) {
                            renderParagraphViews(pendingRenderText, true);
                        }
                    }
                };
                ui.postDelayed(pendingRenderRunnable, delay);
            }
            return;
        }
        if (pendingRenderRunnable != null) {
            ui.removeCallbacks(pendingRenderRunnable);
            pendingRenderRunnable = null;
        }
        pendingRenderText = safe;
        lastParaRenderMs = now;

        String clean = safe.trim();
        if (bodyView != null) {
            bodyView.setText(clean);
            bodyView.setVisibility(View.GONE);
        }
        paragraphContainer.setVisibility(View.VISIBLE);
        if (clean.length() == 0) {
            paragraphContainer.removeAllViews();
            return;
        }
        pageParagraphs = Ui.splitParagraphs(clean);
        if (pageParagraphs.isEmpty()) pageParagraphs.add(clean);
        String mode = DocReaderHelper.getReadingLayout(a);
        DocReaderHelper.populateLayout(a, paragraphContainer, clean, mode, paraIndex,
                readerTouchForwarder, childTapAction);
    }

    private void updatePlayPauseUi() {
        if (playPauseBtn == null) return;
        String playLbl = Ui.localizedString(a, R.string.doc_play, Ui.appLanguage(a));
        String pauseLbl = Ui.localizedString(a, R.string.doc_pause, Ui.appLanguage(a));
        playPauseBtn.setText(playing ? "⏸\n" + pauseLbl : "▶\n" + playLbl);
        playPauseBtn.setBackground(Ui.round(playing ? 0xFFE65100 : 0xFF0288D1, 10, a));
        playPauseBtn.setContentDescription(playing ? pauseLbl : playLbl);
    }

    private void openMoreOptions() {
        final String appLang = Ui.appLanguage(a);
        boolean marked = DocReaderHelper.isBookmarked(a, bookmarkId());
        String layoutName = DocReaderHelper.layoutLabel(a, DocReaderHelper.getReadingLayout(a));
        String[] items = {
                "⚙ " + Ui.localizedString(a, R.string.doc_more_settings, appLang) + ": " + layoutName,
                "💾 " + Ui.localizedString(a, R.string.doc_more_download_txt, appLang),
                "🔊 " + Ui.localizedString(a, R.string.doc_more_download_audio, appLang),
                (marked ? "★ " : "☆ ") + Ui.localizedString(a,
                        marked ? R.string.doc_more_bookmarked : R.string.doc_more_bookmark, appLang),
                "📖 " + Ui.localizedString(a, R.string.doc_more_user_guide, appLang),
                "🌐 " + Ui.t(a, "Language: " + readingLangShort(), "ಭಾಷೆ: " + readingLangShort()),
                "🗣 " + Ui.t(a, "Voice: " + activeVoice(), "ಧ್ವನಿ: " + activeVoice()),
                "⚡ " + Ui.t(a, "Speed: " + SPEEDS[speedIdx] + "x", "ವೇಗ: " + SPEEDS[speedIdx] + "x"),
                (liveMicOn ? "🔴 " : "🎤 ") + Ui.t(a, "Live Mic: " + (liveMicOn ? "ON" : "OFF"), "ಲೈವ್ ಮೈಕ್: " + (liveMicOn ? "ಆನ್" : "ಆಫ್"))
        };
        new AlertDialog.Builder(a)
                .setTitle(Ui.t(a, "More Options", "ಹೆಚ್ಚಿನ ಆಯ್ಕೆಗಳು"))
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            DocReaderHelper.showLayoutSettings(a, new Runnable() {
                                public void run() {
                                    renderParagraphViews(currentTextForDisplay(), true);
                                }
                            });
                        } else if (which == 1) {
                            saveDocumentTxtWithMusic();
                        } else if (which == 2) {
                            String exportTxt = getLoadedTextAll();
                            if (exportTxt.trim().length() == 0) {
                                Ui.shortToast(a, Ui.t(a, "Nothing to download yet", "ಡೌನ್‌ಲೋಡ್ ಮಾಡಲು ಇನ್ನೂ ಮಾಹಿತಿ ಇಲ್ಲ"));
                                return;
                            }
                            UploadMusic.show(a, Ui.t(a, "Downloading voice audio, please wait...", "ಆಡಿಯೋ ಡೌನ್‌ಲೋಡ್ ಆಗುತ್ತಿದೆ, ದಯವಿಟ್ಟು ವೇಟ್ ಮಾಡಿ..."));
                            Ui.synthesizeAndSaveAudio(a, exportTxt, docTitle + "_p" + (pageIndex + 1), new Ui.AudioSaveCallback() {
                                public void onSaved(String fileName) { UploadMusic.stop(); }
                                public void onError(String message) { UploadMusic.stop(); }
                            });
                        } else if (which == 3) {
                            DocReaderHelper.toggleBookmark(a, bookmarkId(), docTitle, pageIndex + 1);
                        } else if (which == 4) {
                            DocReaderHelper.showUserGuide(a);
                        } else if (which == 5) {
                            pickReadingLanguage();
                        } else if (which == 6) {
                            Ui.pickVoiceDialog(a, new Runnable() {
                                public void run() {
                                    closeLiveReader();
                                    fallbackMode = false;
                                    initLiveReader();
                                }
                            });
                        } else if (which == 7) {
                            cycleSpeed();
                        } else if (which == 8) {
                            toggleLiveMic();
                        }
                    }
                })
                .setNegativeButton(Ui.t(a, "Close", "ಕ್ಲೋಸ್"), null)
                .show();
    }

    private void nextParagraph() {
        String txt = currentTextForDisplay();
        if (txt.length() == 0) {
            if (liveReady && liveReader != null && liveReader.open) {
                liveReader.sendText("[NEXT PARAGRAPH] Skip to the next paragraph on this page and keep reading in " + readingLang() + ".");
                statusView.setText(Ui.t(a, "Next paragraph...", "ಮುಂದಿನ ಪ್ಯಾರಾಗ್ರಾಫ್..."));
            } else if (pageIndex + 1 < pageCount) {
                goToPage(pageIndex + 1, true);
            }
            return;
        }
        pageParagraphs = Ui.splitParagraphs(txt);
        if (pageParagraphs.isEmpty()) return;
        if (paraIndex + 1 < pageParagraphs.size()) {
            paraIndex++;
            String p = pageParagraphs.get(paraIndex);
            renderParagraphViews(txt, true);
            statusView.setText(Ui.t(a, "Paragraph " + (paraIndex + 1) + "/" + pageParagraphs.size(),
                    "ಪ್ಯಾರಾಗ್ರಾಫ್ " + (paraIndex + 1) + "/" + pageParagraphs.size()));
            if (liveReady && liveReader != null && liveReader.open) {
                liveReader.cut(false);
                playing = true;
                updatePlayPauseUi();
                liveReader.resumePlayback();
                liveReader.sendText("[NEXT PARAGRAPH] " + readingLangDirective() + " Read this paragraph now:\n\n" + p);
            } else if (fallbackMode) {
                fallbackChunks = splitChunks(p);
                fallbackChunkIdx = 0;
                playing = true;
                updatePlayPauseUi();
                playFallbackChunk();
            }
        } else if (pageIndex + 1 < pageCount) {
            paraIndex = 0;
            goToPage(pageIndex + 1, true);
        } else {
            Ui.shortToast(a, Ui.t(a, "Last paragraph", "ಕೊನೆಯ ಪ್ಯಾರಾಗ್ರಾಫ್"));
        }
    }

    private void promptLanguageOnOpen() {
        String current = readingLang();
        int checked = 0;
        for (int i = 0; i < READ_LANG_VALUES.length; i++) {
            if (READ_LANG_VALUES[i].equalsIgnoreCase(current)) { checked = i; break; }
        }
        new AlertDialog.Builder(a)
                .setTitle(Ui.t(a, "Select Reading Language (One-time)", "ಓದುವ ಭಾಷೆ ಆಯ್ಕೆಮಾಡಿ (ಒಂದು ಬಾರಿ)"))
                .setSingleChoiceItems(READ_LANG_LABELS, checked, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        String chosen = READ_LANG_VALUES[which];
                        a.prefs.edit()
                                .putString("doc_live_lang", chosen)
                                .putBoolean("doc_live_lang_chosen", true)
                                .apply();
                        d.dismiss();
                        initLiveReader();
                    }
                })
                .setPositiveButton(Ui.t(a, "Start Reading", "ಓದಲು ಶುರು ಮಾಡಿ"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        a.prefs.edit()
                                .putString("doc_live_lang", readingLang())
                                .putBoolean("doc_live_lang_chosen", true)
                                .apply();
                        initLiveReader();
                    }
                })
                .setNegativeButton(Ui.t(a, "Close", "ಕ್ಲೋಸ್"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        playing = false;
                        updatePlayPauseUi();
                    }
                })
                .show();
    }

    private void toggleLiveMic() {
        liveMicOn = !liveMicOn;
        if (liveReader != null) liveReader.setMicEnabled(liveMicOn);
        Ui.shortToast(a, liveMicOn
                ? Ui.t(a, "Live mic ON — ask any question now", "ಲೈವ್ ಮೈಕ್ ಆನ್ — ಈಗ ಪ್ರಶ್ನೆ ಕೇಳಿ")
                : Ui.t(a, "Live mic muted for clear reading", "ಸ್ಪಷ್ಟ ಓದಿಗೆ ಮೈಕ್ ಮ್ಯೂಟ್ ಮಾಡಲಾಗಿದೆ"));
    }

    private void pickReadingLanguage() {
        String current = readingLang();
        int checked = 0;
        for (int i = 0; i < READ_LANG_VALUES.length; i++) {
            if (READ_LANG_VALUES[i].equalsIgnoreCase(current)) { checked = i; break; }
        }
        new AlertDialog.Builder(a)
                .setTitle(Ui.t(a, "Live Reading Language", "ಲೈವ್ ರೀಡಿಂಗ್ ಭಾಷೆ ಆಯ್ಕೆ"))
                .setSingleChoiceItems(READ_LANG_LABELS, checked, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        String chosen = READ_LANG_VALUES[which];
                        a.prefs.edit()
                                .putString("doc_live_lang", chosen)
                                .putBoolean("doc_live_lang_chosen", true)
                                .apply();
                        d.dismiss();
                        Ui.shortToast(a, Ui.t(a,
                                "Reading language: " + READ_LANG_LABELS[which],
                                "ಓದುವ ಭಾಷೆ: " + READ_LANG_LABELS[which]));
                        pageTextCache.remove(pageIndex);
                        paraIndex = 0;
                        closeLiveReader();
                        stopFallbackPlayer();
                        fallbackMode = false;
                        initLiveReader();
                    }
                })
                .setNegativeButton(Ui.t(a, "Close", "ಕ್ಲೋಸ್"), null)
                .show();
    }

    private void initLiveReader() {
        String key = a.prefs.getString("key", "").trim();
        if (!LicenseManager.hasProAccess(a)) {
            liveReady = false;
            return;
        }
        String voice = activeVoice();
        String targetLang = readingLang();
        String speakLang = "ORIGINAL".equals(targetLang) ? "the document's original language" : targetLang;
        String rules = "You are Tech Vision Live Document Reader for a blind listener. "
                + readingLangDirective() + " "
                + "STRICT RULE: Read and explain ONLY the document page image or text sent to you. "
                + "NEVER mention phone screens, menus, buttons, notifications, screen sharing, Gemini, API keys, or any other app. "
                + "CRITICAL: NEVER say 'I cannot see anything', 'nothing is visible', 'blank page', 'empty screen', 'ಏನು ಕಾಣಿಸ್ತಾ ಇಲ್ಲ', or 'ಖಾಲಿ ಪುಟ'. "
                + "If the top of the page has empty space, margins, borders, or decoration, SILENTLY skip straight down to the first visible readable heading, paragraph, or line and begin reading it immediately! "
                + "When you receive a document page image, read ALL visible content from top to bottom in " + speakLang + " without skipping headings, numbers, tables, or footnotes. "
                + "If the page has TWO columns or split boxes, read Column 1 (Left) completely top to bottom first, then Column 2 (Right) completely. "
                + "When you receive control tags like [FAST FORWARD], skip ahead about one paragraph and keep reading smoothly. "
                + "When you receive [PAUSE], stop speaking quietly. When you receive [PLAY], continue reading from where you stopped. "
                + "If the user speaks a question, pause reading immediately and answer clearly based strictly on the document in " + speakLang + ".";

        liveReady = false;
        playing = true;
        fallbackMode = false;
        updatePlayPauseUi();
        liveReader = new Live(key, rules, "[]", voice, liveMicOn, new Live.Listener() {
            public void ready() {
                if (closed) return;
                liveReady = true;
                stopFallbackPlayer();
                if (liveReader != null) liveReader.setPlaybackSpeed(SPEEDS[speedIdx]);
                updatePlayPauseUi();
                statusView.setText(Ui.t(a,
                        "Live (" + readingLangShort() + " · " + activeVoice() + ") · Page " + (pageIndex + 1) + "/" + pageCount,
                        "ಲೈವ್ (" + readingLangShort() + " · " + activeVoice() + ") · ಪೇಜ್ " + (pageIndex + 1) + "/" + pageCount));
                streamCurrentPageToLive();
            }
            public void heard() {
                if (!closed) {
                    ui.post(new Runnable() {
                        public void run() {
                            statusView.setText(Ui.t(a, "Listening to your live question...", "ನಿಮ್ಮ ಲೈವ್ ಪ್ರಶ್ನೆ ಕೇಳುತ್ತಿದೆ..."));
                        }
                    });
                }
            }
            public void turnDone() {
                if (closed || !playing || liveReader == null || liveReader.isPaused()) return;
                if (rawPrefixBuf.length() > 0 && !isRefusalPrefix(rawPrefixBuf.toString())) {
                    liveTranscript.append(rawPrefixBuf);
                }
                rawPrefixBuf.setLength(0);
                prefixChecked = true;
                String tr = liveTranscript.toString().trim();
                if (tr.length() > 0) {
                    pageTextCache.put(pageIndex, tr);
                    renderParagraphViews(tr, true);
                }
                if (pageIndex + 1 < pageCount) {
                    goToPage(pageIndex + 1, true);
                    return;
                }
                playing = false;
                state = STATE_STOPPED;
                updatePlayPauseUi();
                statusView.setText(String.format(
                        Ui.localizedString(a, R.string.doc_finished_all, Ui.appLanguage(a)),
                        Integer.valueOf(pageIndex + 1), Integer.valueOf(pageCount)));
            }
            public void tools(JSONArray calls) { }
            public void failed(String why) {
                liveReady = false;
                liveReader = null;
                if (!closed && playing) {
                    fallbackMode = true;
                    updatePlayPauseUi();
                    statusView.setText(Ui.t(a, "Switching to backup voice stream...", "ಬ್ಯಾಕಪ್ ಧ್ವನಿ ಸ್ಟ್ರೀಮ್‌ಗೆ ಬದಲಿಸುತ್ತಿದೆ..."));
                    startFallbackForCurrentPage();
                } else {
                    updatePlayPauseUi();
                }
            }
        });
        liveReader.setTranscriptListener(new Live.TranscriptListener() {
            public void onOutputTranscript(String text) {
                if (closed || text == null || text.length() == 0) return;
                if (!prefixChecked) {
                    rawPrefixBuf.append(text);
                    String soFar = rawPrefixBuf.toString();
                    if (isRefusalPrefix(soFar)) {
                        // Drop accidental preamble sentence until punctuation or newline
                        int cut = -1;
                        for (int k = 0; k < soFar.length(); k++) {
                            char ch = soFar.charAt(k);
                            if (ch == '.' || ch == '!' || ch == '\n') { cut = k + 1; break; }
                        }
                        if (cut > 0) {
                            String rest = soFar.substring(cut).trim();
                            rawPrefixBuf.setLength(0);
                            prefixChecked = true;
                            if (rest.length() > 0) {
                                liveTranscript.append(rest);
                                renderParagraphViews(liveTranscript.toString(), true);
                                pageTextCache.put(pageIndex, liveTranscript.toString().trim());
                            }
                        }
                        return;
                    }
                    if (soFar.length() >= 70 || soFar.indexOf('.') >= 0 || soFar.indexOf('\n') >= 0) {
                        prefixChecked = true;
                        liveTranscript.append(soFar);
                        rawPrefixBuf.setLength(0);
                        String full = liveTranscript.toString();
                        renderParagraphViews(full, true);
                        if (full.trim().length() > 0) pageTextCache.put(pageIndex, full.trim());
                    } else if (soFar.trim().length() >= 10) {
                        // Display clean initial text right away so the top reading area never stays stuck blank
                        renderParagraphViews(soFar, false);
                    }
                    return;
                }
                liveTranscript.append(text);
                String full = liveTranscript.toString();
                renderParagraphViews(full, text.indexOf('\n') >= 0);
                if (full.trim().length() > 0) pageTextCache.put(pageIndex, full.trim());
            }
        });
    }

    private void cancelWatchdog() {
        if (pageWatchdog != null) {
            ui.removeCallbacks(pageWatchdog);
            pageWatchdog = null;
        }
    }

    private void armWatchdog(final int tok, final int idx) {
        cancelWatchdog();
        pageWatchdog = new Runnable() {
            public void run() {
                if (closed || !playing || tok != activeToken || idx != pageIndex) return;
                long now = System.currentTimeMillis();
                boolean audioActive = (liveReader != null && liveReader.open && liveReader.hasReceivedAudio()
                        && (now - liveReader.lastAudioAt() < 5500L));
                if (audioActive) {
                    // Re-check periodically while reading so mid-page audio stalls never leave the screen silent!
                    ui.postDelayed(this, 3500L);
                    return;
                }
                // Live took >4.5s with no audio (even if text appeared on screen!) -> switch seamlessly to voiced backup queue!
                String tr = liveTranscript.toString().trim();
                if (tr.length() > 0) pageTextCache.put(idx, tr);
                fallbackMode = true;
                closeLiveReader();
                statusView.setText(Ui.t(a, "Reading document...", "ಡಾಕ್ಯುಮೆಂಟ್ ಓದುತ್ತಿದೆ..."));
                startFallbackForCurrentPage();
            }
        };
        ui.postDelayed(pageWatchdog, 4500L);
    }

    /** Directly shares the rendered PDF page image (auto-skipping blank pages & empty top margins) into Live! */
    private void streamCurrentPageToLive() {
        if (closed || !liveReady || liveReader == null || !liveReader.open) return;
        liveTranscript.setLength(0);
        rawPrefixBuf.setLength(0);
        prefixChecked = false;
        liveReader.cut(false);
        liveReader.resumePlayback();
        playing = true;
        state = STATE_PLAYING;
        updatePlayPauseUi();
        final int tok = ++activeToken;
        final String targetLang = readingLang();
        final String langInstruction = readingLangDirective();

        if (pdf != null) {
            if (currentPdfJpeg == null) {
                if (statusView != null) statusView.setText(Ui.t(a, "Preparing page " + (pageIndex + 1) + "...", "ಪೇಜ್ " + (pageIndex + 1) + " ಸಿದ್ಧವಾಗುತ್ತಿದೆ..."));
                pdfExecutor.execute(new Runnable() {
                    public void run() {
                        prepareCurrentPageVisualOnWorker(pageIndex, tok, new Runnable() {
                            public void run() {
                                if (closed || tok != activeToken || state != STATE_PLAYING) return;
                                streamCurrentPageToLive();
                            }
                        });
                    }
                });
                return;
            }
            String prompt = "[PAGE " + (pageIndex + 1) + " OF " + pageCount + "] "
                    + langInstruction + " "
                    + "Jump directly to the first visible readable heading, paragraph, or line on this page and read ALL text from top to bottom. "
                    + "DO NOT say that the page is blank, empty, or that nothing is visible — silently skip empty space and read the first real text immediately! "
                    + "If there are two columns or separate sections, read left completely then right completely.";
            statusView.setText(Ui.t(a,
                    "Live reading (" + readingLangShort() + " · " + activeVoice() + ") · Page " + (pageIndex + 1) + "/" + pageCount,
                    "ಲೈವ್ ಓದುತ್ತಿದೆ (" + readingLangShort() + " · " + activeVoice() + ") · ಪೇಜ್ " + (pageIndex + 1) + "/" + pageCount));
            liveReader.sendImageAndPrompt(currentPdfJpeg, prompt);
            armWatchdog(tok, pageIndex);
        } else if (directMediaData != null && directMediaMime != null && directMediaMime.startsWith("image/")) {
            String langForPrompt = "ORIGINAL".equals(targetLang) ? Ui.lang(a) : targetLang;
            String prompt = Ui.dualColumnVisionPrompt(langForPrompt,
                    langInstruction + " Jump directly to the first readable text and read ALL visible content clearly without saying nothing is visible.");
            statusView.setText(Ui.t(a, "Live reading (" + readingLangShort() + " · " + activeVoice() + ")",
                    "ಲೈವ್ ಓದುತ್ತಿದೆ (" + readingLangShort() + " · " + activeVoice() + ")"));
            liveReader.sendImageAndPrompt(directMediaData, prompt);
            armWatchdog(tok, pageIndex);
        } else if (pages != null && pageIndex < pages.size()) {
            PageItem item = pages.get(pageIndex);
            String full = item.heading.length() > 0 ? item.heading + "\n\n" + item.text : item.text;
            pageTextCache.put(pageIndex, full);
            liveTranscript.append(full);
            prefixChecked = true;
            statusView.setText(Ui.t(a,
                    "Live reading (" + readingLangShort() + " · " + activeVoice() + ") · Page " + (pageIndex + 1) + "/" + pageCount,
                    "ಲೈವ್ ಓದುತ್ತಿದೆ (" + readingLangShort() + " · " + activeVoice() + ") · ಪೇಜ್ " + (pageIndex + 1) + "/" + pageCount));
            liveReader.sendText("[PAGE " + (pageIndex + 1) + " OF " + pageCount + "] "
                    + langInstruction + " Read this content aloud clearly and completely:\n\n" + full);
            armWatchdog(tok, pageIndex);
        }
    }

    /** Runs strictly on pdfExecutor background thread — NEVER blocks UI! */
    private void prepareCurrentPageVisualOnWorker(int idx, final int tok, final Runnable onUiDone) {
        if (closed || pdf == null || idx < 0 || idx >= pageCount || tok != activeToken) return;
        // Auto-skip blank/empty leading pages so Live NEVER opens on a blank page!
        int target = idx;
        Bitmap bmp = null;
        while (target < pageCount && !closed && tok == activeToken) {
            Bitmap cand = renderPdfPage(target, 960);
            if (cand != null && (hasVisibleContent(cand) || target == pageCount - 1)) {
                bmp = cropTopWhitespace(cand);
                if (bmp != cand) cand.recycle();
                break;
            }
            if (cand != null) cand.recycle();
            target++;
        }
        if (closed || tok != activeToken) {
            if (bmp != null) try { bmp.recycle(); } catch (Throwable ignored) { }
            return;
        }
        byte[] jpeg = null;
        if (bmp != null) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream(65536);
            bmp.compress(Bitmap.CompressFormat.JPEG, 72, baos);
            jpeg = baos.toByteArray();
        }
        final int finalTarget = target;
        final Bitmap finalBmp = bmp;
        final byte[] finalJpeg = jpeg;
        ui.post(new Runnable() {
            public void run() {
                if (closed || tok != activeToken) {
                    if (finalBmp != null) try { finalBmp.recycle(); } catch (Throwable ignored) { }
                    return;
                }
                if (currentPdfBmp != null && currentPdfBmp != finalBmp) {
                    try { currentPdfBmp.recycle(); } catch (Throwable ignored) { }
                }
                pageIndex = finalTarget;
                currentPdfBmp = finalBmp;
                currentPdfJpeg = finalJpeg;
                if (headerView != null) headerView.setText(docTitle + " (" + (pageIndex + 1) + " / " + pageCount + ")");
                if (previewImg != null && finalBmp != null) previewImg.setImageBitmap(finalBmp);
                String cached = pageTextCache.get(pageIndex);
                renderParagraphViews(cached != null ? cached : "", true);
                if (readerScroll != null) {
                    ignoreScrollUntilMs = System.currentTimeMillis() + 300L;
                    readerScroll.scrollTo(0, 0);
                }
                if (onUiDone != null) onUiDone.run();
            }
        });
        // Warm pageTextCache on a SEPARATE background thread so pdfExecutor stays free for instant Next/Prev Page navigation!
        if (finalBmp != null && !pageTextCache.containsKey(finalTarget)) {
            final Bitmap warmCopy = finalBmp.copy(
                    finalBmp.getConfig() != null ? finalBmp.getConfig() : Bitmap.Config.ARGB_8888, false);
            if (warmCopy != null && !closed && tok == activeToken) {
                new Thread("TV_DocOcrWarm") {
                    public void run() {
                        try {
                            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                            if (closed || tok != activeToken) return;
                            String targetLang = readingLang();
                            String ocrLang = "ORIGINAL".equalsIgnoreCase(targetLang) ? Ui.lang(a) : targetLang;
                            String txt = LocalTessOcr.recognizeBitmap(a, warmCopy, ocrLang);
                            if (txt != null && txt.trim().length() >= 8 && !pageTextCache.containsKey(finalTarget)) {
                                final String trimmed = txt.trim();
                                // Do NOT overwrite cache or top display with untranslated English OCR if user picked Kannada/Hindi/etc.!
                                if ("ORIGINAL".equalsIgnoreCase(targetLang)
                                        || DocReaderHelper.matchesTargetScript(trimmed, targetLang)) {
                                    pageTextCache.put(finalTarget, trimmed);
                                    ui.post(new Runnable() {
                                        public void run() {
                                            if (!closed && tok == activeToken && pageIndex == finalTarget
                                                    && liveTranscript.length() == 0 && rawPrefixBuf.length() == 0) {
                                                renderParagraphViews(trimmed, true);
                                            }
                                        }
                                    });
                                }
                            }
                        } catch (Throwable ignored) {
                        } finally {
                            try { warmCopy.recycle(); } catch (Throwable ignored) { }
                        }
                    }
                }.start();
            } else if (warmCopy != null) {
                try { warmCopy.recycle(); } catch (Throwable ignored) { }
            }
        }
    }

    /** Fast ink-density check to detect blank PDF pages before streaming to Live. */
    private static boolean hasVisibleContent(Bitmap bmp) {
        if (bmp == null) return false;
        int w = bmp.getWidth(), h = bmp.getHeight();
        int stepX = Math.max(4, w / 80), stepY = Math.max(4, h / 80);
        int dark = 0, total = 0;
        for (int y = 0; y < h; y += stepY) {
            for (int x = 0; x < w; x += stepX) {
                int c = bmp.getPixel(x, y);
                int lum = (((c >> 16) & 0xFF) * 299 + ((c >> 8) & 0xFF) * 587 + (c & 0xFF) * 114) / 1000;
                if (lum < 225) dark++;
                total++;
            }
        }
        return total > 0 && ((float) dark / total) >= 0.004f;
    }

    /** Crops excessive empty white margin from the top of a page so Live starts directly on real text. */
    private static Bitmap cropTopWhitespace(Bitmap bmp) {
        if (bmp == null) return null;
        try {
            int w = bmp.getWidth(), h = bmp.getHeight();
            int firstInkRow = 0;
            int stepX = Math.max(4, w / 90);
            for (int y = 0; y < h * 3 / 4; y += 6) {
                int rowDark = 0;
                for (int x = 0; x < w; x += stepX) {
                    int c = bmp.getPixel(x, y);
                    int lum = (((c >> 16) & 0xFF) * 299 + ((c >> 8) & 0xFF) * 587 + (c & 0xFF) * 114) / 1000;
                    if (lum < 220) rowDark++;
                }
                if (rowDark >= 2) { firstInkRow = Math.max(0, y - 24); break; }
            }
            if (firstInkRow > h / 8 && h - firstInkRow > h / 3) {
                return Bitmap.createBitmap(bmp, 0, firstInkRow, w, h - firstInkRow);
            }
        } catch (Throwable ignored) { }
        return bmp;
    }

    private void showTextPage(int idx) {
        if (pages == null || idx < 0 || idx >= pages.size()) return;
        PageItem it = pages.get(idx);
        String full = it.heading.length() > 0 ? it.heading + "\n\n" + it.text : it.text;
        pageTextCache.put(idx, full);
        renderParagraphViews(full, true);
        if (readerScroll != null) {
            ignoreScrollUntilMs = System.currentTimeMillis() + 300L;
            readerScroll.scrollTo(0, 0);
        }
    }

    private void goToPage(final int idx, final boolean autoPlay) {
        if (closed || idx < 0 || idx >= pageCount) return;
        final int tok = ++activeToken;
        cancelWatchdog();
        stopFallbackPlayer();
        pageIndex = idx;
        paraIndex = 0;
        playing = autoPlay;
        state = autoPlay ? STATE_PLAYING : STATE_PAUSED;
        updatePlayPauseUi();
        if (headerView != null) headerView.setText(docTitle + " (" + (idx + 1) + " / " + pageCount + ")");
        if (liveReader != null) liveReader.cut(false);

        if (pdf != null) {
            currentPdfJpeg = null;
            if (statusView != null) statusView.setText(Ui.t(a, "Loading page " + (idx + 1) + "...", "ಪೇಜ್ " + (idx + 1) + " ಲೋಡ್ ಆಗುತ್ತಿದೆ..."));
            pdfExecutor.execute(new Runnable() {
                public void run() {
                    prepareCurrentPageVisualOnWorker(idx, tok, new Runnable() {
                        public void run() {
                            if (closed || tok != activeToken) return;
                            if (autoPlay && state == STATE_PLAYING) {
                                if (liveReady && liveReader != null && liveReader.open) {
                                    streamCurrentPageToLive();
                                } else if (fallbackMode) {
                                    startFallbackForCurrentPage();
                                } else if (liveReader == null) {
                                    initLiveReader();
                                }
                            }
                        }
                    });
                }
            });
            return;
        }
        showTextPage(idx);
        if (autoPlay) {
            if (liveReady && liveReader != null && liveReader.open) {
                streamCurrentPageToLive();
            } else if (fallbackMode) {
                startFallbackForCurrentPage();
            } else if (liveReader == null) {
                initLiveReader();
            }
        }
    }

    private void pauseReading() {
        activeToken++;
        playing = false;
        state = STATE_PAUSED;
        cancelWatchdog();
        updatePlayPauseUi();
        if (liveReader != null) liveReader.pausePlayback();
        if (fallbackPlayer != null) {
            try { if (fallbackPlayer.isPlaying()) fallbackPlayer.pause(); } catch (Throwable ignored) { }
        }
        if (offlineVoice != null) offlineVoice.stop();
        AudioRouter.abandonFocus(a);
        if (rawPrefixBuf.length() > 0 && !isRefusalPrefix(rawPrefixBuf.toString())) {
            liveTranscript.append(rawPrefixBuf);
            rawPrefixBuf.setLength(0);
            prefixChecked = true;
        }
        String cached = currentTextForDisplay();
        if (cached.length() > 0) {
            renderParagraphViews(cached, true);
        }
        if (statusView != null) {
            statusView.setText(String.format(
                    Ui.localizedString(a, R.string.doc_paused_swipe, Ui.appLanguage(a)),
                    Integer.valueOf(pageIndex + 1), Integer.valueOf(pageCount)));
        }
    }

    /** Hard stop: cancels all pending tokens, background callbacks, TTS utterances, and audio buffers immediately. */
    private void stopReading() {
        activeToken++;
        playing = false;
        state = STATE_STOPPED;
        cancelWatchdog();
        updatePlayPauseUi();
        if (liveReader != null) {
            liveReader.cut(false);
            liveReader.pausePlayback();
        }
        stopFallbackPlayer();
        stopQaAudio();
        AudioRouter.abandonFocus(a);
        if (statusView != null) {
            statusView.setText(Ui.t(a, "Stopped · Page " + (pageIndex + 1) + "/" + pageCount,
                    "ನಿಲ್ಲಿಸಲಾಗಿದೆ · ಪೇಜ್ " + (pageIndex + 1) + "/" + pageCount));
        }
    }

    private void resumeReading() {
        playing = true;
        state = STATE_PLAYING;
        updatePlayPauseUi();
        AudioRouter.prepareMediaPlayback(a);
        if (liveReader != null && liveReady && liveReader.open) {
            liveReader.resumePlayback();
            if (!liveReader.hasReceivedAudio()) {
                streamCurrentPageToLive();
                return;
            }
            armWatchdog(activeToken, pageIndex);
            statusView.setText(Ui.t(a,
                    "Live (" + readingLangShort() + " · " + activeVoice() + ") · Page " + (pageIndex + 1) + "/" + pageCount,
                    "ಲೈವ್ (" + readingLangShort() + " · " + activeVoice() + ") · ಪೇಜ್ " + (pageIndex + 1) + "/" + pageCount));
            return;
        }
        if (fallbackPlayer != null) {
            try {
                fallbackPlayer.start();
                statusView.setText(Ui.t(a,
                        "Voice (" + activeVoice() + ") · Page " + (pageIndex + 1) + "/" + pageCount,
                        "ಧ್ವನಿ (" + activeVoice() + ") · ಪೇಜ್ " + (pageIndex + 1) + "/" + pageCount));
                return;
            } catch (Throwable ignored) { }
        }
        if (fallbackMode) {
            startFallbackForCurrentPage();
            return;
        }
        initLiveReader();
    }

    private void forward() {
        cancelWatchdog();
        if (offlineVoice != null) offlineVoice.stop();
        if (liveReader != null && liveReady && liveReader.open) {
            boolean jumped = liveReader.seekSeconds(10);
            if (jumped) {
                statusView.setText(Ui.t(a, "⏩ +10s · Page " + (pageIndex + 1) + "/" + pageCount,
                        "⏩ +10s · ಪೇಜ್ " + (pageIndex + 1) + "/" + pageCount));
            } else {
                liveReader.cut(false);
                liveReader.resumePlayback();
                playing = true;
                state = STATE_PLAYING;
                updatePlayPauseUi();
                liveReader.sendText("[FAST FORWARD] Skip ahead about 10 seconds / next paragraph immediately and keep reading.");
                statusView.setText(Ui.t(a, "⏩ Skipping ahead live...", "⏩ ಮುಂದಕ್ಕೆ ಹೋಗುತ್ತಿದೆ..."));
            }
            return;
        }
        if (fallbackPlayer != null) {
            try {
                int dur = Math.max(0, fallbackPlayer.getDuration());
                int cur = Math.max(0, fallbackPlayer.getCurrentPosition());
                if (cur + 10000 < dur - 250) {
                    fallbackPlayer.seekTo(cur + 10000);
                    return;
                }
            } catch (Throwable ignored) { }
        }
        stopFallbackPlayer();
        if (fallbackChunkIdx + 1 < fallbackChunks.size()) {
            fallbackChunkIdx++;
            playing = true;
            state = STATE_PLAYING;
            updatePlayPauseUi();
            playFallbackChunk();
        } else if (pageIndex + 1 < pageCount) {
            goToPage(pageIndex + 1, true);
        }
    }

    private void rewind() {
        cancelWatchdog();
        if (offlineVoice != null) offlineVoice.stop();
        if (liveReader != null && liveReady && liveReader.open) {
            boolean rewound = liveReader.seekSeconds(-10);
            if (rewound) {
                statusView.setText(Ui.t(a, "⏪ -10s · Page " + (pageIndex + 1) + "/" + pageCount,
                        "⏪ -10s · ಪೇಜ್ " + (pageIndex + 1) + "/" + pageCount));
            } else {
                streamCurrentPageToLive();
            }
            return;
        }
        if (fallbackPlayer != null) {
            try {
                int cur = Math.max(0, fallbackPlayer.getCurrentPosition());
                if (cur > 1500) {
                    fallbackPlayer.seekTo(Math.max(0, cur - 10000));
                    return;
                }
            } catch (Throwable ignored) { }
        }
        stopFallbackPlayer();
        if (fallbackChunkIdx > 0) {
            fallbackChunkIdx--;
            playing = true;
            state = STATE_PLAYING;
            updatePlayPauseUi();
            playFallbackChunk();
        } else if (pageIndex > 0) {
            goToPage(pageIndex - 1, true);
        }
    }

    private void cycleSpeed() {
        speedIdx = (speedIdx + 1) % SPEEDS.length;
        float s = SPEEDS[speedIdx];
        Ui.shortToast(a, Ui.t(a, "Speed: ", "ವೇಗ: ") + s + "x");
        if (liveReader != null) liveReader.setPlaybackSpeed(s);
        if (offlineVoice != null) offlineVoice.setRate(s);
        if (fallbackPlayer != null && playing) {
            try { fallbackPlayer.setPlaybackParams(fallbackPlayer.getPlaybackParams().setSpeed(s)); } catch (Throwable ignored) { }
        }
    }

    // ---- Backup voice stream (used if Live disconnects or times out) ----
    private void startFallbackForCurrentPage() {
        final int tok = ++activeToken;
        final int idx = pageIndex;
        String cached = pageTextCache.get(idx);
        if (cached != null && cached.trim().length() > 0) {
            fallbackChunks = splitChunks(cached);
            fallbackChunkIdx = 0;
            playFallbackChunk();
            return;
        }
        final byte[] jpg = (pdf != null && currentPdfJpeg != null) ? currentPdfJpeg : directMediaData;
        if (jpg == null || jpg.length == 0) return;
        final String mime = (pdf != null && currentPdfJpeg != null) ? "image/jpeg"
                : (directMediaMime != null ? directMediaMime : "image/jpeg");
        final String targetLang = readingLang();
        new Thread("TV_DocFallbackOcr") {
            public void run() {
                String extracted = null;
                String cloudErr = null;
                try {
                    String langForOcr = "ORIGINAL".equalsIgnoreCase(targetLang) ? Ui.lang(a) : targetLang;
                    String prompt = Ui.dualColumnVisionPrompt(langForOcr,
                            readingLangDirective() + " Extract ALL visible content from PDF page " + (idx + 1) + " of " + pageCount + " accurately.");
                    JSONArray parts = new JSONArray()
                            .put(new JSONObject().put("inline_data", new JSONObject()
                                    .put("mime_type", mime)
                                    .put("data", Base64.encodeToString(jpg, Base64.NO_WRAP))))
                            .put(new JSONObject().put("text", prompt));
                    extracted = tools.generatePublic(parts, false);
                } catch (Throwable e) {
                    cloudErr = String.valueOf(e.getMessage());
                }
                if (extracted == null || extracted.trim().length() < 4) {
                    // Seamless local OCR backup when cloud fails or returns empty!
                    try {
                        String localOcrLang = "ORIGINAL".equalsIgnoreCase(targetLang) ? Ui.lang(a) : targetLang;
                        String local = LocalTessOcr.recognizeImage(a, jpg, localOcrLang);
                        if (local != null && local.trim().length() >= 4) {
                            extracted = local.trim();
                            cloudErr = null;
                        }
                    } catch (Throwable ignored) { }
                }
                // Mandatory translation pass if OCR returned text in a different language (e.g. English PDF when user chose Kannada/Hindi)
                if (extracted != null && extracted.trim().length() >= 8
                        && !"ORIGINAL".equalsIgnoreCase(targetLang)
                        && !DocReaderHelper.matchesTargetScript(extracted, targetLang)
                        && LicenseManager.hasProAccess(a)) {
                    final String srcToTranslate = extracted.trim();
                    ui.post(new Runnable() {
                        public void run() {
                            if (closed || tok != activeToken || statusView == null) return;
                            try {
                                statusView.setText(String.format(
                                        Ui.localizedString(a, R.string.doc_translating, Ui.appLanguage(a)), targetLang));
                            } catch (Throwable ignored) {
                                statusView.setText(Ui.t(a, "Translating to " + targetLang + "...", targetLang + " ಭಾಷೆಗೆ ಅನುವಾದವಾಗುತ್ತಿದೆ..."));
                            }
                        }
                    });
                    try {
                        String trPrompt = "Translate the following document text faithfully and completely into " + targetLang
                                + ". Preserve headings, numbers, bullet points, and paragraph breaks. Output ONLY the translated text in "
                                + targetLang + " script:\n\n" + srcToTranslate;
                        JSONArray trParts = new JSONArray().put(new JSONObject().put("text", trPrompt));
                        String translated = tools.generatePublic(trParts, false);
                        if (translated != null && translated.trim().length() >= 4) {
                            extracted = translated.trim();
                        }
                    } catch (Throwable ignored) { }
                }
                final String finalTxt = extracted == null ? "" : extracted.trim();
                final String finalErr = cloudErr;
                ui.post(new Runnable() {
                    public void run() {
                        if (closed || tok != activeToken) return;
                        if (finalTxt.length() == 0) {
                            String errMsg = finalErr != null
                                    ? Ui.t(a, "Connection error: " + finalErr + " (Tap here to retry)",
                                              "ಸಂಪರ್ಕ ದೋಷ: " + finalErr + " (ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಲು ಇಲ್ಲಿ ಟ್ಯಾಪ್ ಮಾಡಿ)")
                                    : Ui.t(a, "No readable text found on this page. (Tap here to retry)",
                                              "ಈ ಪುಟದಲ್ಲಿ ಓದಬಹುದಾದ ಟೆಕ್ಸ್ಟ್ ಕಂಡುಬಂದಿಲ್ಲ. (ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಲು ಇಲ್ಲಿ ಟ್ಯಾಪ್ ಮಾಡಿ)");
                            statusView.setText(errMsg);
                            statusView.setClickable(true);
                            statusView.setOnClickListener(new View.OnClickListener() {
                                public void onClick(View v) {
                                    statusView.setOnClickListener(null);
                                    statusView.setText(Ui.t(a, "Retrying OCR...", "ಮತ್ತೆ OCR ಪ್ರಯತ್ನಿಸುತ್ತಿದೆ..."));
                                    startFallbackForCurrentPage();
                                }
                            });
                            return;
                        }
                        if (statusView != null) statusView.setOnClickListener(null);
                        pageTextCache.put(idx, finalTxt);
                        renderParagraphViews(finalTxt, true);
                        fallbackChunks = splitChunks(finalTxt);
                        fallbackChunkIdx = 0;
                        playFallbackChunk();
                    }
                });
            }
        }.start();
    }

    private void playFallbackChunk() {
        if (closed || !playing || state != STATE_PLAYING || fallbackChunks.isEmpty() || fallbackChunkIdx >= fallbackChunks.size()) return;
        final int tok = ++activeToken;
        final String text = fallbackChunks.get(fallbackChunkIdx);
        final String key = a.prefs.getString("key", "").trim();
        final String rawSelected = Ui.selectedVoice(a);
        final boolean explicitDeviceTts = "Device TTS".equalsIgnoreCase(rawSelected);
        final String voice = activeVoice();

        if (explicitDeviceTts) {
            speakOfflineChunk(tok, text, Ui.t(a,
                    "Device TTS · Page " + (pageIndex + 1) + "/" + pageCount,
                    "ಆಫ್‌ಲೈನ್ ಧ್ವನಿ · ಪೇಜ್ " + (pageIndex + 1) + "/" + pageCount));
            return;
        }

        if (statusView != null) {
            statusView.setText(Ui.t(a,
                    "Loading online voice (" + voice + ") · Page " + (pageIndex + 1) + "/" + pageCount,
                    "ಆನ್‌ಲೈನ್ ಧ್ವನಿ (" + voice + ") ಲೋಡ್ ಆಗುತ್ತಿದೆ · ಪೇಜ್ " + (pageIndex + 1) + "/" + pageCount));
        }
        new Thread("TV_DocBackupVoice") {
            public void run() {
                try {
                    byte[] pcm;
                    try {
                        pcm = Ui.fetchGeminiTtsPcm(key, text, voice);
                    } catch (Throwable firstErr) {
                        if (closed || tok != activeToken || !playing) return;
                        // One quick retry before reporting online failure
                        pcm = Ui.fetchGeminiTtsPcm(key, text, voice);
                    }
                    if (closed || tok != activeToken || !playing) return;
                    File wav = new File(a.getCacheDir(), "doc_fb_" + System.currentTimeMillis() + ".wav");
                    Ui.writeWavFile(wav, pcm);
                    final MediaPlayer mp = new MediaPlayer();
                    if (Build.VERSION.SDK_INT >= 21) {
                        mp.setAudioAttributes(AudioRouter.makeMediaPlayerAttrs());
                    } else {
                        mp.setAudioStreamType(android.media.AudioManager.STREAM_MUSIC);
                    }
                    mp.setDataSource(wav.getPath());
                    mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                        public void onCompletion(MediaPlayer m) {
                            if (closed || tok != activeToken || !playing || state != STATE_PLAYING) return;
                            if (fallbackChunkIdx + 1 < fallbackChunks.size()) {
                                fallbackChunkIdx++;
                                playFallbackChunk();
                            } else if (pageIndex + 1 < pageCount) {
                                goToPage(pageIndex + 1, true);
                            } else {
                                stopReading();
                            }
                        }
                    });
                    mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                        public boolean onError(MediaPlayer m, int what, int extra) {
                            if (!closed && tok == activeToken && statusView != null) {
                                statusView.setText(Ui.t(a,
                                        "Online audio playback error (" + what + "). Tap Play to retry.",
                                        "ಆನ್‌ಲೈನ್ ಆಡಿಯೋ ದೋಷ (" + what + "). ಮತ್ತೆ Play ಒತ್ತಿ."));
                            }
                            return true;
                        }
                    });
                    mp.prepare();
                    if (speedIdx != 0) {
                        try { mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(SPEEDS[speedIdx])); } catch (Throwable ignored) { }
                    }
                    ui.post(new Runnable() {
                        public void run() {
                            if (closed || tok != activeToken || !playing || state != STATE_PLAYING) {
                                try { mp.release(); } catch (Throwable ignored) { }
                                return;
                            }
                            stopFallbackPlayer();
                            AudioRouter.prepareMediaPlayback(a);
                            fallbackPlayer = mp;
                            mp.start();
                            statusView.setText(Ui.t(a,
                                    "Voice (" + voice + ") · Page " + (pageIndex + 1) + "/" + pageCount,
                                    "ಧ್ವನಿ (" + voice + ") · ಪೇಜ್ " + (pageIndex + 1) + "/" + pageCount));
                        }
                    });
                } catch (final Throwable e) {
                    final String errShort = String.valueOf(e.getMessage());
                    ui.post(new Runnable() {
                        public void run() {
                            if (closed || tok != activeToken || !playing || state != STATE_PLAYING) return;
                            // Notify clearly instead of silently switching to offline TTS!
                            String errBanner = Ui.t(a,
                                    "Online voice unavailable (" + errShort + "). Using offline voice.",
                                    "ಆನ್‌ಲೈನ್ ಧ್ವನಿ ಲಭ್ಯವಿಲ್ಲ (" + errShort + "). ಆಫ್‌ಲೈನ್ ಧ್ವನಿಯಲ್ಲಿ ಓದುತ್ತಿದೆ.");
                            Ui.shortToast(a, errBanner);
                            speakOfflineChunk(tok, text, errBanner);
                        }
                    });
                }
            }
        }.start();
    }

    private void speakOfflineChunk(final int tok, final String text, final String statusMsg) {
        if (closed || tok != activeToken || !playing || state != STATE_PLAYING) return;
        if (offlineVoice == null) offlineVoice = new OfflineVoiceEngine(a);
        offlineVoice.setRate(SPEEDS[speedIdx]);
        if (statusView != null) statusView.setText(statusMsg);
        String offLang = "ORIGINAL".equals(readingLang()) ? Ui.lang(a) : readingLang();
        offlineVoice.speak(text, offLang, new OfflineVoiceEngine.Callback() {
            public void onStart() { }
            public void onDone() {
                if (closed || tok != activeToken || !playing || state != STATE_PLAYING) return;
                if (fallbackChunkIdx + 1 < fallbackChunks.size()) {
                    fallbackChunkIdx++;
                    playFallbackChunk();
                } else if (pageIndex + 1 < pageCount) {
                    goToPage(pageIndex + 1, true);
                } else {
                    stopReading();
                }
            }
            public void onError(String msg) {
                if (!closed && tok == activeToken && statusView != null) {
                    statusView.setText(msg);
                }
            }
        });
    }

    private void stopFallbackPlayer() {
        cancelWatchdog();
        if (offlineVoice != null) offlineVoice.stop();
        if (fallbackPlayer != null) {
            try { fallbackPlayer.stop(); fallbackPlayer.release(); } catch (Throwable ignored) { }
            fallbackPlayer = null;
        }
    }

    private synchronized Bitmap renderPdfPage(int idx, int maxSide) {
        if (pdf == null || idx < 0 || idx >= pageCount) return null;
        PdfRenderer.Page page = null;
        try {
            page = pdf.openPage(idx);
            float scale = Math.min(3.0f, (float) maxSide / Math.max(page.getWidth(), page.getHeight()));
            int w = Math.max(400, Math.round(page.getWidth() * scale));
            int h = Math.max(400, Math.round(page.getHeight() * scale));
            Bitmap bmp;
            try {
                bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            } catch (OutOfMemoryError oom) {
                // Retry at half resolution on memory-constrained devices / very large PDF pages
                w = Math.max(300, w / 2);
                h = Math.max(300, h / 2);
                bmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
            }
            bmp.eraseColor(Color.WHITE);
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            return bmp;
        } catch (Throwable e) {
            return null;
        } finally {
            if (page != null) try { page.close(); } catch (Throwable ignored) { }
        }
    }

    private void saveDocumentTxtWithMusic() {
        final String loaded = getLoadedTextAll();
        if (pdf != null && pageTextCache.size() < pageCount) {
            final java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean(false);
            UploadMusic.show(a, Ui.t(a, "Saving TXT, please wait...", "TXT ಸೇವ್ ಆಗುತ್ತಿದೆ, ದಯವಿಟ್ಟು ವೇಟ್ ಮಾಡಿ..."),
                    new Runnable() {
                        public void run() { cancelled.set(true); }
                    });
            UploadMusic.setProgress(0, pageCount);
            new Thread("TV_SaveAllPdfTxt") {
                public void run() {
                    StringBuilder all = new StringBuilder();
                    try {
                        for (int i = 0; i < pageCount && !closed && !cancelled.get() && !UploadMusic.isCancelled(); i++) {
                            String txt = pageTextCache.get(i);
                            if (txt == null || txt.trim().length() == 0) {
                                Bitmap bmp = renderPdfPage(i, 1800);
                                if (bmp != null) {
                                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                                    bmp.compress(Bitmap.CompressFormat.JPEG, 88, baos);
                                    String trLang = readingLang();
                                    String promptLang = "ORIGINAL".equalsIgnoreCase(trLang) ? Ui.lang(a) : trLang;
                                    String prompt = Ui.dualColumnVisionPrompt(promptLang,
                                            readingLangDirective() + " Extract ALL visible text from PDF page " + (i + 1) + " of " + pageCount + " accurately without skipping anything.");
                                    JSONArray parts = new JSONArray()
                                            .put(new JSONObject().put("inline_data", new JSONObject()
                                                    .put("mime_type", "image/jpeg")
                                                    .put("data", Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP))))
                                            .put(new JSONObject().put("text", prompt));
                                    txt = tools.generatePublic(parts, false);
                                    if (txt != null && txt.trim().length() > 0) pageTextCache.put(i, txt.trim());
                                    bmp.recycle();
                                }
                            }
                            if (txt != null && txt.trim().length() > 0) {
                                if (all.length() > 0) all.append("\n\n");
                                all.append("--- Page ").append(i + 1).append(" ---\n").append(txt.trim());
                            }
                            UploadMusic.setProgress(i + 1, pageCount);
                        }
                    } catch (Throwable ignored) { }
                    if (cancelled.get() || UploadMusic.isCancelled()) return;
                    final String outTxt = all.length() > 0 ? all.toString() : loaded;
                    ui.post(new Runnable() {
                        public void run() {
                            if (cancelled.get()) return;
                            UploadMusic.stop();
                            Ui.saveTxtToDownloads(a, docTitle + ".txt", outTxt);
                        }
                    });
                }
            }.start();
            return;
        }
        UploadMusic.show(a, Ui.t(a, "Saving TXT...", "TXT ಸೇವ್ ಆಗುತ್ತಿದೆ..."));
        Ui.saveTxtToDownloads(a, docTitle + ".txt", loaded);
        ui.postDelayed(new Runnable() { public void run() { UploadMusic.stop(); } }, 900);
    }

    // ---- Q&A Dialog ----
    private void openQaDialog() {
        pauseReading();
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
            public void onResult(String text) {
                if (dlg[0] != null) dlg[0].dismiss();
                answerQuestion(text);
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
        final String targetLang = readingLang();
        final String lang = "ORIGINAL".equals(targetLang) ? Ui.lang(a) : targetLang;
        if (liveReady && liveReader != null && liveReader.open) {
            playing = true;
            liveReader.resumePlayback();
            statusView.setText(Ui.t(a, "Answering live...", "ಲೈವ್ ಉತ್ತರ ನೀಡುತ್ತಿದೆ..."));
            liveReader.sendText("QUESTION: " + question + " — Answer concisely and accurately based strictly on this document in " + lang + ".");
            return;
        }
        final String fullText = getLoadedTextAll();
        statusView.setText(Ui.t(a, "Analyzing document for your answer...", "ಡಾಕ್ಯುಮೆಂಟ್ ವಿಶ್ಲೇಷಿಸಿ ಉತ್ತರ ಹುಡುಕುತ್ತಿದೆ..."));
        new Thread("TV_DocQA") {
            public void run() {
                String ans = null;
                Throwable errObj = null;
                try {
                    JSONArray parts = new JSONArray();
                    if (sourcePdfUri != null) {
                        try {
                            InputStream is = a.getContentResolver().openInputStream(sourcePdfUri);
                            if (is != null) {
                                byte[] pdfBytes = Tools.bytes(is);
                                if (pdfBytes.length > 0 && pdfBytes.length <= 12 * 1024 * 1024) {
                                    parts.put(new JSONObject().put("inline_data", new JSONObject()
                                            .put("mime_type", "application/pdf")
                                            .put("data", Base64.encodeToString(pdfBytes, Base64.NO_WRAP))));
                                }
                            }
                        } catch (Throwable ignored) { }
                    }
                    String prompt = "Analyze this document accurately and answer in " + lang + ".\n\nTEXT:\n" + fullText + "\n\nQUESTION: " + question;
                    parts.put(new JSONObject().put("text", prompt));
                    ans = tools.generatePublic(parts, false);
                } catch (Throwable e) {
                    errObj = e;
                }
                final String finalAns = ans;
                final Throwable finalErr = errObj;
                ui.post(new Runnable() {
                    public void run() {
                        if (closed) return;
                        if (finalErr != null || finalAns == null || finalAns.trim().length() == 0) {
                            String msg = finalErr != null ? String.valueOf(finalErr.getMessage()) : "Empty answer";
                            statusView.setText(Ui.t(a, "Q&A error: ", "ದೋಷ: ") + msg);
                            if (finalErr != null) {
                                ErrorReporter.showErrorDialog(a, "DocReader.Q&A", msg, finalErr);
                            }
                            return;
                        }
                        showQaAnswerDialog(question, finalAns);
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
        qv.setText("Q: " + q); qv.setTextColor(0xFF4FC3F7); qv.setTextSize(15); qv.setTypeface(null, Typeface.BOLD);
        box.addView(qv);
        TextView av = new TextView(a);
        av.setText(ans); av.setTextSize(17); av.setTextIsSelectable(true); av.setPadding(0, Ui.dp(a, 8), 0, Ui.dp(a, 8));
        box.addView(av);
        sv.addView(box);
        new AlertDialog.Builder(a)
                .setTitle(Ui.t(a, "Answer", "ಉತ್ತರ"))
                .setView(sv)
                .setPositiveButton(Ui.t(a, "Save TXT", "TXT ಸೇವ್"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) { Ui.saveTxtToDownloads(a, docTitle + "_QA.txt", "Q: " + q + "\n\nA: " + ans); }
                })
                .setNegativeButton(Ui.t(a, "Close", "ಕ್ಲೋಸ್"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) { stopQaAudio(); }
                })
                .show();
    }

    private void stopQaAudio() {
        if (qaPlayer != null) {
            try { qaPlayer.stop(); qaPlayer.release(); } catch (Throwable ignored) { }
            qaPlayer = null;
        }
    }

    private String getLoadedTextAll() {
        StringBuilder sb = new StringBuilder();
        if (pdf != null) {
            for (int i = 0; i < pageCount; i++) {
                String p = pageTextCache.get(i);
                if (p != null && p.trim().length() > 0) {
                    sb.append("=== Page ").append(i + 1).append(" ===\n").append(p).append("\n\n");
                }
            }
            if (sb.length() == 0 && liveTranscript.length() > 0) sb.append(liveTranscript);
        } else if (pages != null) {
            for (PageItem it : pages) {
                if (it.heading.length() > 0) sb.append(it.heading).append("\n");
                sb.append(it.text).append("\n\n");
            }
        }
        return sb.toString().trim();
    }

    private void closeLiveReader() {
        liveReady = false;
        if (liveReader != null) { liveReader.close(); liveReader = null; }
    }

    private void closePdf() {
        try { if (pdf != null) pdf.close(); } catch (Exception ignored) { }
        try { if (pfd != null) pfd.close(); } catch (Exception ignored) { }
        pdf = null;
        pfd = null;
    }

    private void close() {
        closed = true;
        activeToken++;
        playing = false;
        state = STATE_STOPPED;
        if (activeInstance == this) activeInstance = null;
        cancelWatchdog();
        if (pendingRenderRunnable != null) {
            ui.removeCallbacks(pendingRenderRunnable);
            pendingRenderRunnable = null;
        }
        try { pdfExecutor.shutdownNow(); } catch (Throwable ignored) { }
        stopFallbackPlayer();
        if (offlineVoice != null) {
            offlineVoice.shutdown();
            offlineVoice = null;
        }
        stopQaAudio();
        closeLiveReader();
        if (transcriber != null) transcriber.cancel(null);
        AudioRouter.abandonFocus(a);
        if (currentPdfBmp != null) {
            try { currentPdfBmp.recycle(); } catch (Throwable ignored) { }
            currentPdfBmp = null;
        }
        currentPdfJpeg = null;
        closePdf();
    }
}
