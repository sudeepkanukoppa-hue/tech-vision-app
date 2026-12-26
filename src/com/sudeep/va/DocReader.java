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
 * Unified Gemini Live Document Reader & Media Reader (Tech Vision v22.0):
 * - STRICTLY uses Gemini Voice / Gemini Live audio stream — NO Android system TextToSpeech!
 * - NO Offline OCR — uses Gemini API Key directly (PDF pages OCR'd via Gemini Vision).
 * - Live Voice Q&A MID-READING: opens Gemini Live with microphone enabled (when permitted)
 *   so the user can ask spoken questions anytime while reading PDF/documents, and receive
 *   accurate spoken answers grounded in the document in the selected Gemini Voice!
 * - Exact control order: Next → Pause → Play → Fast-Forward → Rewind → Previous.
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
    private final Map<Integer, String> pageTextCache = new HashMap<Integer, String>();
    private final Set<Integer> pageLoading = new HashSet<Integer>();

    // Text/News pages mode
    private List<PageItem> pages;

    private int pageIndex, chunkIndex, speedIdx, generation, playToken, activeLiveToken;
    private final List<String> chunks = new ArrayList<String>();
    private Live liveReader;
    private boolean liveReady, livePendingTurn, playing, closed;
    private VoiceTranscriber transcriber;
    private MediaPlayer qaPlayer, chunkPlayer;
    private final Map<String, File> chunkWavCache = new HashMap<String, File>();

    private TextView headerView, statusView, bodyView;
    private ImageView previewImg;
    private Button speedBtn, voiceBtn;

    /** Opens a PDF URI using PdfRenderer page-by-page with Live Reader + Live Voice Q&A. */
    static void openPdf(Main a, Tools tools, Uri uri, String title) {
        if (a.prefs.getString("key", "").trim().length() == 0) {
            Ui.toast(a, Ui.t(a,
                    "Please complete setup in Settings first.",
                    "ದಯವಿಟ್ಟು ಮೊದಲು ಸೆಟ್ಟಿಂಗ್ಸ್ ಪೂರ್ಣಗೊಳಿಸಿ."));
            return;
        }
        DocReader r = new DocReader(a, tools, title);
        r.sourcePdfUri = uri;
        if (!r.initPdf(uri)) {
            Ui.toast(a, Ui.t(a, "Could not open PDF file", "PDF ಫೈಲ್ ತೆರೆಯಲು ಸಾಧ್ಯವಾಗಲಿಲ್ಲ"));
            return;
        }
        r.buildUi(true);
        r.initGeminiLiveReader();
        r.goToPage(0, true);
    }

    /** Opens paginated text content (TXT, XLSX, or Knowledge Hub Top News) with Live Reader voice. */
    static void openPages(Main a, Tools tools, String title, List<PageItem> items) {
        if (items == null || items.isEmpty()) {
            Ui.toast(a, Ui.t(a, "Nothing to read", "ಓದಲು ಮಾಹಿತಿ ಇಲ್ಲ"));
            return;
        }
        if (a.prefs.getString("key", "").trim().length() == 0) {
            Ui.toast(a, Ui.t(a,
                    "Please complete setup in Settings first.",
                    "ದಯವಿಟ್ಟು ಮೊದಲು ಸೆಟ್ಟಿಂಗ್ಸ್ ಪೂರ್ಣಗೊಳಿಸಿ."));
            return;
        }
        DocReader r = new DocReader(a, tools, title);
        r.pages = items;
        r.pageCount = items.size();
        r.buildUi(false);
        r.initGeminiLiveReader();
        r.goToPage(0, true);
    }

    /** Opens ANY media file (image/audio/video) directly in Live reading/explanation mode. */
    static void openMediaLive(final Main a, final Tools tools, final String title, final String mime, final byte[] data) {
        final String key = a.prefs.getString("key", "").trim();
        if (key.length() == 0) {
            Ui.toast(a, Ui.t(a, "Please complete setup in Settings first.", "ದಯವಿಟ್ಟು ಮೊದಲು ಸೆಟ್ಟಿಂಗ್ಸ್ ಪೂರ್ಣಗೊಳಿಸಿ."));
            return;
        }
        UploadMusic.show(a, Ui.t(a, "Uploading, please wait...", "ಅಪ್‌ಲೋಡ್ ಆಗುತ್ತಿದೆ, ದಯವಿಟ್ಟು ವೇಟ್ ಮಾಡಿ..."));
        new Thread("TV_LiveMediaPrep") {
            public void run() {
                String extracted = null;
                String err = null;
                try {
                    String prompt = mime.startsWith("image/")
                            ? Ui.dualColumnVisionPrompt(Ui.lang(a), "Read ALL visible text and describe this image thoroughly for a blind listener.")
                            : mime.startsWith("audio/")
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

    private void buildUi(boolean isPdf) {
        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 4));
        content.setBackgroundColor(0xFF0B1220);

        headerView = new TextView(a);
        headerView.setText(docTitle + " (1 / " + pageCount + ")");
        headerView.setTextColor(0xFF4FC3F7);
        headerView.setTextSize(18);
        headerView.setTypeface(null, Typeface.BOLD);
        content.addView(headerView);

        statusView = new TextView(a);
        statusView.setTextColor(0xFFB0BEC5);
        statusView.setTextSize(12);
        statusView.setPadding(0, Ui.dp(a, 2), 0, Ui.dp(a, 6));
        content.addView(statusView);

        // Scrollable body (+ PDF page preview) FIRST — bottom controls never block the PDF!
        ScrollView sv = new ScrollView(a);
        sv.setBackground(Ui.roundStroke(0xFF1A222B, 0x33FFFFFF, 1, 10, a));
        LinearLayout inner = new LinearLayout(a);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setPadding(Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10));

        if (isPdf) {
            previewImg = new ImageView(a);
            previewImg.setAdjustViewBounds(true);
            previewImg.setMaxHeight(Ui.dp(a, 260));
            previewImg.setScaleType(ImageView.ScaleType.FIT_CENTER);
            previewImg.setPadding(0, 0, 0, Ui.dp(a, 8));
            inner.addView(previewImg);
        }

        bodyView = new TextView(a);
        bodyView.setTextColor(Color.WHITE);
        bodyView.setTextSize(17);
        bodyView.setTextIsSelectable(true);
        bodyView.setLineSpacing(Ui.dp(a, 4), 1.0f);
        inner.addView(bodyView);

        sv.addView(inner);
        content.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom Controls Row 1 — EXACT ORDER: Next → Pause → Play → Fast-Forward → Rewind → Previous
        LinearLayout row1 = new LinearLayout(a);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPadding(0, Ui.dp(a, 6), 0, 0);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, Ui.dp(a, 46), 1f);
        cp.setMargins(Ui.dp(a, 1), 0, Ui.dp(a, 1), 0);

        Button nextBtn = Ui.styledButton(a, "⏭\n" + Ui.t(a, "Next", "ಮುಂದೆ"), 0xFF2E7D32, Color.WHITE, new Runnable() {
            public void run() {
                if (pageIndex + 1 < pageCount) goToPage(pageIndex + 1, true);
                else Ui.shortToast(a, Ui.t(a, "Last page", "ಕೊನೆಯ ಪೇಜ್"));
            }
        });
        nextBtn.setTextSize(10); nextBtn.setPadding(2, 2, 2, 2);
        nextBtn.setContentDescription(Ui.t(a, "Next Page", "ಮುಂದಿನ ಪುಟ"));
        row1.addView(nextBtn, cp);

        Button pauseBtn = Ui.styledButton(a, "⏸\n" + Ui.t(a, "Pause", "ವಿರಾಮ"), 0xFFE65100, Color.WHITE, new Runnable() {
            public void run() { pauseReading(); }
        });
        pauseBtn.setTextSize(10); pauseBtn.setPadding(2, 2, 2, 2);
        pauseBtn.setContentDescription(Ui.t(a, "Pause", "ವಿರಾಮ"));
        row1.addView(pauseBtn, cp);

        Button playBtn = Ui.styledButton(a, "▶\n" + Ui.t(a, "Play", "ಪ್ಲೇ"), 0xFF0288D1, Color.WHITE, new Runnable() {
            public void run() { resumeReading(); }
        });
        playBtn.setTextSize(10); playBtn.setPadding(2, 2, 2, 2);
        playBtn.setContentDescription(Ui.t(a, "Play", "ಪ್ಲೇ"));
        row1.addView(playBtn, cp);

        Button fwdBtn = Ui.styledButton(a, "⏩\n+10s", 0xFF263238, Color.WHITE, new Runnable() {
            public void run() { forward(); }
        });
        fwdBtn.setTextSize(10); fwdBtn.setPadding(2, 2, 2, 2);
        fwdBtn.setContentDescription(Ui.t(a, "Fast-Forward 10 seconds or next paragraph", "10 ಸೆಕೆಂಡ್ ಮುಂದೆ"));
        row1.addView(fwdBtn, cp);

        Button rewBtn = Ui.styledButton(a, "⏪\n-10s", 0xFF263238, Color.WHITE, new Runnable() {
            public void run() { rewind(); }
        });
        rewBtn.setTextSize(10); rewBtn.setPadding(2, 2, 2, 2);
        rewBtn.setContentDescription(Ui.t(a, "Rewind 10 seconds or previous paragraph", "10 ಸೆಕೆಂಡ್ ಹಿಂದೆ"));
        row1.addView(rewBtn, cp);

        Button prevBtn = Ui.styledButton(a, "⏮\n" + Ui.t(a, "Prev", "ಹಿಂದೆ"), 0xFF37474F, Color.WHITE, new Runnable() {
            public void run() {
                if (pageIndex > 0) goToPage(pageIndex - 1, true);
                else Ui.shortToast(a, Ui.t(a, "First page", "ಮೊದಲ ಪೇಜ್"));
            }
        });
        prevBtn.setTextSize(10); prevBtn.setPadding(2, 2, 2, 2);
        prevBtn.setContentDescription(Ui.t(a, "Previous Page", "ಹಿಂದಿನ ಪುಟ"));
        row1.addView(prevBtn, cp);
        content.addView(row1);

        // Bottom Controls Row 2: Live Q&A, Voice, Speed, Voice Download (with Music!), Save TXT (with Music!)
        LinearLayout row2 = new LinearLayout(a);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, Ui.dp(a, 5), 0, 6);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(Ui.dp(a, 2), 0, Ui.dp(a, 2), 0);

        Button qaBtn = Ui.styledButton(a, "🎤 Q&A", 0xFFE65100, Color.WHITE, new Runnable() {
            public void run() { openQaDialog(); }
        });
        qaBtn.setTextSize(11);
        qaBtn.setContentDescription(Ui.t(a, "Ask live question about this document", "ಈ ಡಾಕ್ಯುಮೆಂಟ್ ಬಗ್ಗೆ ಲೈವ್ ಪ್ರಶ್ನೆ ಕೇಳಿ"));
        row2.addView(qaBtn, lp);

        voiceBtn = Ui.styledButton(a, "🗣 " + activeVoice(), 0xFF4A148C, Color.WHITE, new Runnable() {
            public void run() {
                Ui.pickVoiceDialog(a, new Runnable() {
                    public void run() {
                        voiceBtn.setText("🗣 " + activeVoice());
                        chunkWavCache.clear();
                        closeLiveReader();
                        initGeminiLiveReader();
                    }
                });
            }
        });
        voiceBtn.setTextSize(10);
        row2.addView(voiceBtn, lp);

        speedBtn = Ui.styledButton(a, "1.0x", 0xFF455A64, Color.WHITE, new Runnable() {
            public void run() { cycleSpeed(); }
        });
        speedBtn.setTextSize(11);
        row2.addView(speedBtn, lp);

        Button saveAudBtn = Ui.styledButton(a, "🔊 " + Ui.t(a, "Audio", "ಆಡಿಯೋ"), 0xFF00695C, Color.WHITE, new Runnable() {
            public void run() {
                final String exportTxt = getLoadedTextAll();
                if (exportTxt.trim().length() == 0) {
                    Ui.shortToast(a, Ui.t(a, "Nothing to download yet", "ಡೌನ್‌ಲೋಡ್ ಮಾಡಲು ಇನ್ನೂ ಮಾಹಿತಿ ಇಲ್ಲ"));
                    return;
                }
                UploadMusic.show(a, Ui.t(a, "Downloading voice audio, please wait...", "ಆಡಿಯೋ ಡೌನ್‌ಲೋಡ್ ಆಗುತ್ತಿದೆ, ದಯವಿಟ್ಟು ವೇಟ್ ಮಾಡಿ..."));
                Ui.synthesizeAndSaveAudio(a, exportTxt, docTitle + "_p" + (pageIndex + 1), new Ui.AudioSaveCallback() {
                    public void onSaved(String fileName) { UploadMusic.stop(); }
                    public void onError(String message) { UploadMusic.stop(); }
                });
            }
        });
        saveAudBtn.setTextSize(11);
        row2.addView(saveAudBtn, lp);

        Button saveTxtBtn = Ui.styledButton(a, "💾 TXT", 0xFF6A1B9A, Color.WHITE, new Runnable() {
            public void run() { saveDocumentTxtWithMusic(); }
        });
        saveTxtBtn.setTextSize(11);
        saveTxtBtn.setContentDescription(Ui.t(a, "Save to TXT File", "TXT ಫೈಲ್ ಸೇವ್ ಮಾಡಿ"));
        row2.addView(saveTxtBtn, lp);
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

    private void saveDocumentTxtWithMusic() {
        final String loaded = getLoadedTextAll();
        if (pdf != null && pageTextCache.size() < pageCount) {
            // Run fast full-PDF text extraction with pleasant background music!
            UploadMusic.show(a, Ui.t(a, "Saving TXT, please wait...", "TXT ಸೇವ್ ಆಗುತ್ತಿದೆ, ದಯವಿಟ್ಟು ವೇಟ್ ಮಾಡಿ..."));
            new Thread("TV_SaveAllPdfTxt") {
                public void run() {
                    StringBuilder all = new StringBuilder();
                    try {
                        for (int i = 0; i < pageCount && !closed; i++) {
                            String txt = pageTextCache.get(i);
                            if (txt == null) {
                                Bitmap bmp = renderPdfPage(i, 1280);
                                if (bmp != null) {
                                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                                    bmp.compress(Bitmap.CompressFormat.JPEG, 80, baos);
                                    String prompt = Ui.dualColumnVisionPrompt(Ui.lang(a),
                                            "Extract ALL visible text from PDF page " + (i + 1) + " of " + pageCount + " accurately without skipping anything.");
                                    JSONArray parts = new JSONArray()
                                            .put(new JSONObject().put("inline_data", new JSONObject()
                                                    .put("mime_type", "image/jpeg")
                                                    .put("data", Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP))))
                                            .put(new JSONObject().put("text", prompt));
                                    txt = tools.generatePublic(parts, false);
                                    if (txt != null && txt.trim().length() > 0) pageTextCache.put(i, txt);
                                    bmp.recycle();
                                }
                            }
                            if (txt != null && txt.trim().length() > 0) {
                                if (all.length() > 0) all.append("\n\n");
                                all.append("--- Page ").append(i + 1).append(" ---\n").append(txt.trim());
                            }
                        }
                    } catch (Throwable ignored) { }
                    final String outTxt = all.length() > 0 ? all.toString() : loaded;
                    ui.post(new Runnable() {
                        public void run() {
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

    private void initGeminiLiveReader() {
        String key = a.prefs.getString("key", "").trim();
        if (key.length() == 0) {
            liveReady = false;
            return;
        }
        String voice = activeVoice();
        boolean withMic = a.checkSelfPermission("android.permission.RECORD_AUDIO") == 0;
        // Isolated document-only narrator + Live Mid-Reading Q&A!
        String rules = "You are Tech Vision Live Document Reader for a blind listener. Speak in " + Ui.lang(a) + ". "
                + "STRICT RULE: Read and explain ONLY the document content provided to you. "
                + "NEVER mention phone screens, menus, buttons, notifications, screen sharing, Gemini, API keys, or any other app. "
                + "When given document text, read it aloud clearly, naturally, and verbatim without skipping headings, numbers, tables, or footnotes. "
                + "When given a control event like [NEXT PAGE], [PREVIOUS PAGE], [PAUSE], [PLAY], [FAST FORWARD], or [REWIND], react immediately and naturally. "
                + "If the user speaks a question while you are reading, IMMEDIATELY pause reading and answer accurately based strictly on the document content received so far.";
        liveReady = false;
        livePendingTurn = false;
        liveReader = new Live(key, rules, "[]", voice, withMic, new Live.Listener() {
            public void ready() {
                if (closed) return;
                liveReady = true;
                stopChunkPlayer();
                if (playing && !chunks.isEmpty() && !livePendingTurn) {
                    speakCurrentChunk();
                }
            }
            public void heard() {
                // User asked a live spoken question mid-reading!
                if (!closed) {
                    ui.post(new Runnable() {
                        public void run() {
                            if (statusView != null) {
                                statusView.setText(Ui.t(a, "Listening to live question...", "ನಿಮ್ಮ ಲೈವ್ ಪ್ರಶ್ನೆ ಕೇಳುತ್ತಿದೆ..."));
                            }
                        }
                    });
                }
            }
            public void turnDone() {
                if (closed || !livePendingTurn) return;
                if (activeLiveToken != playToken) {
                    livePendingTurn = false;
                    return;
                }
                livePendingTurn = false;
                if (!playing) return;
                if (chunkIndex + 1 < chunks.size()) {
                    chunkIndex++;
                    speakCurrentChunk();
                } else if (pageIndex + 1 < pageCount) {
                    goToPage(pageIndex + 1, true);
                } else {
                    playing = false;
                    statusView.setText(Ui.t(a, "Finished all pages.", "ಎಲ್ಲಾ ಪೇಜ್‌ಗಳು ಮುಗಿದಿವೆ."));
                }
            }
            public void tools(JSONArray calls) { }
            public void failed(String why) {
                liveReady = false;
                livePendingTurn = false;
                liveReader = null;
                if (!closed && playing && !chunks.isEmpty()) {
                    playChunkViaGeminiMediaPlayer();
                }
            }
        });
    }

    /** Sends an immediate live prompt sync event when user taps Next/Prev/Pause/Play/FF/Rew. */
    private void syncLiveAction(String actionTag) {
        if (closed || !liveReady || liveReader == null || !liveReader.open) return;
        try {
            liveReader.sendText(actionTag);
        } catch (Throwable ignored) { }
    }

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
        input.setHint(Ui.t(a, "Ask anything about this PDF/Document...", "ಈ ಡಾಕ್ಯುಮೆಂಟ್ ಬಗ್ಗೆ ಏನಾದರೂ ಕೇಳಿ..."));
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
        final String fullText = getLoadedTextAll();
        final String key = a.prefs.getString("key", "").trim();
        if (key.length() == 0) {
            Ui.toast(a, Ui.t(a, "Please complete setup in Settings first.", "ದಯವಿಟ್ಟು ಮೊದಲು ಸೆಟ್ಟಿಂಗ್ಸ್ ಪೂರ್ಣಗೊಳಿಸಿ."));
            return;
        }
        statusView.setText(Ui.t(a, "Analyzing document for your answer...", "ಡಾಕ್ಯುಮೆಂಟ್ ವಿಶ್ಲೇಷಿಸಿ ಉತ್ತರ ಹುಡುಕುತ್ತಿದೆ..."));
        final String lang = Ui.lang(a);
        new Thread("TV_DocQA") {
            public void run() {
                String ans = null, err = null;
                try {
                    JSONArray parts = new JSONArray();
                    boolean attachedPdf = false;
                    if (sourcePdfUri != null) {
                        try {
                            InputStream is = a.getContentResolver().openInputStream(sourcePdfUri);
                            if (is != null) {
                                byte[] pdfBytes = Tools.bytes(is);
                                if (pdfBytes.length > 0 && pdfBytes.length <= 12 * 1024 * 1024) {
                                    parts.put(new JSONObject().put("inline_data", new JSONObject()
                                            .put("mime_type", "application/pdf")
                                            .put("data", Base64.encodeToString(pdfBytes, Base64.NO_WRAP))));
                                    attachedPdf = true;
                                }
                            }
                        } catch (Throwable ignored) { }
                    }
                    String prompt = attachedPdf
                            ? "Carefully analyze the ENTIRE attached PDF document and answer this question accurately in " + lang + ".\n\nQuestion: " + question
                            : "Carefully analyze the document below and answer accurately in " + lang + ".\n\nDOCUMENT:\n" + fullText + "\n\nQUESTION: " + question;
                    parts.put(new JSONObject().put("text", prompt));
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
                .setPositiveButton(Ui.t(a, "Save Audio", "ಆಡಿಯೋ ಸೇವ್"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) { Ui.synthesizeAndSaveAudio(a, ans, docTitle + "_QA", null); }
                })
                .setNeutralButton(Ui.t(a, "Save TXT", "TXT ಸೇವ್"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) { Ui.saveTxtToDownloads(a, docTitle + "_QA.txt", "Q: " + q + "\n\nA: " + ans); }
                })
                .setNegativeButton(Ui.t(a, "Close", "ಕ್ಲೋಸ್"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) { stopQaAudio(); }
                })
                .show();

        speakQaViaGemini(ans);
    }

    private void speakQaViaGemini(final String text) {
        stopQaAudio();
        final String key = a.prefs.getString("key", "").trim();
        final String voice = activeVoice();
        if (key.length() == 0) return;
        new Thread("TV_QaTts") {
            public void run() {
                try {
                    byte[] pcm = Ui.fetchGeminiTtsPcm(key, text.length() > 1600 ? text.substring(0, 1600) : text, voice);
                    File tmp = new File(a.getCacheDir(), "qa_gv_" + System.currentTimeMillis() + ".wav");
                    Ui.writeWavFile(tmp, pcm);
                    final MediaPlayer mp = new MediaPlayer();
                    mp.setDataSource(tmp.getPath());
                    mp.prepare();
                    ui.post(new Runnable() {
                        public void run() {
                            if (closed) { mp.release(); return; }
                            stopQaAudio();
                            qaPlayer = mp;
                            mp.start();
                        }
                    });
                } catch (Throwable ignored) { }
            }
        }.start();
    }

    private void stopQaAudio() {
        if (qaPlayer != null) {
            try { qaPlayer.stop(); qaPlayer.release(); } catch (Throwable ignored) { }
            qaPlayer = null;
        }
    }

    private void stopChunkPlayer() {
        if (chunkPlayer != null) {
            try { chunkPlayer.stop(); chunkPlayer.release(); } catch (Throwable ignored) { }
            chunkPlayer = null;
        }
    }

    private void goToPage(final int idx, final boolean autoPlay) {
        if (closed || idx < 0 || idx >= pageCount) return;
        generation++;
        stopSpeech();
        pageIndex = idx;
        chunkIndex = 0;
        chunks.clear();
        playing = autoPlay;
        headerView.setText(docTitle + " (" + (idx + 1) + " / " + pageCount + ")");
        syncLiveAction("[PAGE " + (idx + 1) + " OF " + pageCount + "]");

        if (pdf != null) {
            Bitmap bmp = renderPdfPage(idx, 1280);
            if (bmp != null && previewImg != null) previewImg.setImageBitmap(bmp);

            String cached = pageTextCache.get(idx);
            if (cached != null) {
                displayAndSpeakPage(cached, autoPlay);
                if (idx + 1 < pageCount) prefetchPdfPage(idx + 1);
            } else {
                statusView.setText(Ui.t(a, "Analyzing page " + (idx + 1) + "...",
                        "ಪೇಜ್ " + (idx + 1) + " ವಿಶ್ಲೇಷಿಸುತ್ತಿದೆ..."));
                bodyView.setText("");
                extractPdfPageAsync(idx, bmp, true);
            }
        } else {
            PageItem item = pages.get(idx);
            String full = item.heading.length() > 0 ? item.heading + "\n\n" + item.text : item.text;
            displayAndSpeakPage(full, autoPlay);
        }
    }

    private void displayAndSpeakPage(String text, boolean autoPlay) {
        bodyView.setText(text);
        chunks.clear();
        chunks.addAll(splitChunks(text));
        chunkIndex = 0;
        if (autoPlay && !chunks.isEmpty()) speakCurrentChunk();
        else statusView.setText(Ui.t(a, "Page " + (pageIndex + 1) + " / " + pageCount + " ready",
                "ಪೇಜ್ " + (pageIndex + 1) + " / " + pageCount + " ಸಿದ್ಧವಾಗಿದೆ"));
    }

    private synchronized Bitmap renderPdfPage(int idx, int maxSide) {
        if (pdf == null || idx < 0 || idx >= pageCount) return null;
        PdfRenderer.Page page = null;
        try {
            page = pdf.openPage(idx);
            float scale = Math.min(2.0f, (float) maxSide / Math.max(page.getWidth(), page.getHeight()));
            int w = Math.max(300, Math.round(page.getWidth() * scale));
            int h = Math.max(300, Math.round(page.getHeight() * scale));
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bmp.eraseColor(Color.WHITE);
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            return bmp;
        } catch (Exception e) {
            return null;
        } finally {
            if (page != null) try { page.close(); } catch (Exception ignored) { }
        }
    }

    private void prefetchPdfPage(int idx) {
        if (closed || pageTextCache.containsKey(idx) || pageLoading.contains(idx)) return;
        Bitmap bmp = renderPdfPage(idx, 1280);
        if (bmp != null) extractPdfPageAsync(idx, bmp, false);
    }

    private void extractPdfPageAsync(final int idx, final Bitmap bmp, final boolean isCurrent) {
        if (closed || !pageLoading.add(idx)) return;
        if (bmp == null) {
            pageLoading.remove(idx);
            if (isCurrent) statusView.setText(Ui.t(a, "Could not render page", "ಪೇಜ್ ತೆರೆಯಲಾಗಲಿಲ್ಲ"));
            return;
        }
        final int myGen = generation;
        final String apiKey = a.prefs.getString("key", "").trim();
        new Thread("TV_PdfPageOcr") {
            public void run() {
                String out = null, err = null;
                try {
                    if (apiKey.length() == 0) {
                        throw new Exception(Ui.t(a, "Please complete setup in Settings.", "ದಯವಿಟ್ಟು ಸೆಟ್ಟಿಂಗ್ಸ್ ಪೂರ್ಣಗೊಳಿಸಿ."));
                    }
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    bmp.compress(Bitmap.CompressFormat.JPEG, 82, baos);
                    byte[] jpeg = baos.toByteArray();
                    String prompt = Ui.dualColumnVisionPrompt(
                            Ui.lang(a),
                            "Extract ALL visible text from this PDF page (Page " + (idx + 1) + " of " + pageCount + ") accurately in its original language without skipping any line, heading, number, footnote, or table. Start directly with the content.");
                    JSONArray parts = new JSONArray()
                            .put(new JSONObject().put("inline_data", new JSONObject()
                                    .put("mime_type", "image/jpeg")
                                    .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))))
                            .put(new JSONObject().put("text", prompt));
                    out = tools.generatePublic(parts, false);
                } catch (Throwable e) {
                    err = String.valueOf(e.getMessage());
                }
                final String result = out, error = err;
                ui.post(new Runnable() {
                    public void run() {
                        pageLoading.remove(idx);
                        if (closed) return;
                        if (error != null || result == null || result.trim().length() == 0) {
                            if (isCurrent && myGen == generation) {
                                statusView.setText(Ui.t(a, "Reading error: ", "ಓದುವ ದೋಷ: ") + error);
                                playing = false;
                            }
                            return;
                        }
                        pageTextCache.put(idx, result);
                        if (isCurrent && idx == pageIndex && myGen == generation) {
                            displayAndSpeakPage(result, playing);
                            if (idx + 1 < pageCount) prefetchPdfPage(idx + 1);
                        }
                    }
                });
            }
        }.start();
    }

    private void speakCurrentChunk() {
        if (closed || chunks.isEmpty() || chunkIndex < 0 || chunkIndex >= chunks.size()) return;
        stopSpeech();
        final int myToken = playToken;
        String voice = activeVoice();
        if (liveReady && liveReader != null && liveReader.open) {
            statusView.setText(Ui.t(a,
                    "Live (" + voice + ") · Page " + (pageIndex + 1) + "/" + pageCount + " · Part " + (chunkIndex + 1) + "/" + chunks.size(),
                    "ಲೈವ್ (" + voice + ") · ಪೇಜ್ " + (pageIndex + 1) + "/" + pageCount + " · ಭಾಗ " + (chunkIndex + 1) + "/" + chunks.size()));
            activeLiveToken = myToken;
            livePendingTurn = true;
            liveReader.sendText(chunks.get(chunkIndex));
            return;
        }
        playChunkViaGeminiMediaPlayer();
    }

    private void playChunkViaGeminiMediaPlayer() {
        if (closed || chunks.isEmpty() || chunkIndex < 0 || chunkIndex >= chunks.size()) return;
        final String key = a.prefs.getString("key", "").trim();
        if (key.length() == 0) return;
        final int myToken = playToken;
        final int pIdx = pageIndex;
        final int cIdx = chunkIndex;
        final String voice = activeVoice();
        final String cacheKey = voice + "_" + pIdx + "_" + cIdx;
        File cached = chunkWavCache.get(cacheKey);
        if (cached != null && cached.exists() && cached.length() > 44) {
            playWavChunk(cached, myToken, pIdx, cIdx);
            return;
        }
        statusView.setText(Ui.t(a,
                "Voice (" + voice + ") · Page " + (pIdx + 1) + "/" + pageCount + " · Loading...",
                "ಧ್ವನಿ (" + voice + ") · ಪೇಜ್ " + (pIdx + 1) + "/" + pageCount + " · ಲೋಡ್ ಆಗುತ್ತಿದೆ..."));
        final String txt = chunks.get(cIdx);
        new Thread("TV_DocChunkTts") {
            public void run() {
                try {
                    byte[] pcm = Ui.fetchGeminiTtsPcm(key, txt, voice);
                    final File wav = new File(a.getCacheDir(), "doc_gv_" + System.currentTimeMillis() + ".wav");
                    Ui.writeWavFile(wav, pcm);
                    chunkWavCache.put(cacheKey, wav);
                    ui.post(new Runnable() {
                        public void run() {
                            if (closed || !playing || myToken != playToken || pIdx != pageIndex || cIdx != chunkIndex) return;
                            playWavChunk(wav, myToken, pIdx, cIdx);
                        }
                    });
                } catch (final Throwable e) {
                    ui.post(new Runnable() {
                        public void run() {
                            if (closed || myToken != playToken) return;
                            statusView.setText(Ui.t(a, "Voice error: ", "ಧ್ವನಿ ದೋಷ: ") + e.getMessage());
                        }
                    });
                }
            }
        }.start();
    }

    private void playWavChunk(File wav, final int myToken, final int pIdx, final int cIdx) {
        stopChunkPlayer();
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setDataSource(wav.getPath());
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                public void onCompletion(MediaPlayer m) {
                    if (closed || !playing || myToken != playToken || pIdx != pageIndex || cIdx != chunkIndex) return;
                    if (chunkIndex + 1 < chunks.size()) {
                        chunkIndex++;
                        speakCurrentChunk();
                    } else if (pageIndex + 1 < pageCount) {
                        goToPage(pageIndex + 1, true);
                    } else {
                        playing = false;
                        statusView.setText(Ui.t(a, "Finished all pages.", "ಎಲ್ಲಾ ಪೇಜ್‌ಗಳು ಮುಗಿದಿವೆ."));
                    }
                }
            });
            mp.prepare();
            if (speedIdx != 0) {
                try { mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(SPEEDS[speedIdx])); } catch (Throwable ignored) { }
            }
            chunkPlayer = mp;
            mp.start();
            statusView.setText(Ui.t(a,
                    "Voice (" + activeVoice() + ") · Page " + (pIdx + 1) + "/" + pageCount + " · Part " + (cIdx + 1) + "/" + chunks.size(),
                    "ಧ್ವನಿ (" + activeVoice() + ") · ಪೇಜ್ " + (pIdx + 1) + "/" + pageCount + " · ಭಾಗ " + (cIdx + 1) + "/" + chunks.size()));
        } catch (Throwable e) {
            statusView.setText(Ui.t(a, "Playback error: ", "ಪ್ಲೇ ದೋಷ: ") + e.getMessage());
        }
    }

    private void pauseReading() {
        playing = false;
        playToken++;
        livePendingTurn = false;
        if (liveReader != null) liveReader.cut(false);
        syncLiveAction("[PAUSE]");
        if (chunkPlayer != null) {
            try { if (chunkPlayer.isPlaying()) chunkPlayer.pause(); } catch (Throwable ignored) { }
        }
        statusView.setText(Ui.t(a, "Paused · Page " + (pageIndex + 1) + "/" + pageCount,
                "ವಿರಾಮ · ಪೇಜ್ " + (pageIndex + 1) + "/" + pageCount));
    }

    private void resumeReading() {
        if (pdf != null && !pageTextCache.containsKey(pageIndex) && !pageLoading.contains(pageIndex)) {
            goToPage(pageIndex, true);
            return;
        }
        if (chunks.isEmpty()) return;
        playing = true;
        syncLiveAction("[PLAY]");
        if (chunkPlayer != null) {
            try {
                chunkPlayer.start();
                statusView.setText(Ui.t(a,
                        "Voice (" + activeVoice() + ") · Page " + (pageIndex + 1) + "/" + pageCount + " · Part " + (chunkIndex + 1) + "/" + chunks.size(),
                        "ಧ್ವನಿ (" + activeVoice() + ") · ಪೇಜ್ " + (pageIndex + 1) + "/" + pageCount + " · ಭಾಗ " + (chunkIndex + 1) + "/" + chunks.size()));
                return;
            } catch (Throwable ignored) { }
        }
        speakCurrentChunk();
    }

    private void forward() {
        if (chunks.isEmpty()) return;
        syncLiveAction("[FAST FORWARD]");
        if (chunkPlayer != null) {
            try {
                int dur = Math.max(0, chunkPlayer.getDuration());
                int cur = Math.max(0, chunkPlayer.getCurrentPosition());
                if (cur + 10000 < dur - 250) {
                    chunkPlayer.seekTo(cur + 10000);
                    statusView.setText(Ui.t(a, "⏩ +10s · Page " + (pageIndex + 1) + "/" + pageCount,
                            "⏩ +10s · ಪೇಜ್ " + (pageIndex + 1) + "/" + pageCount));
                    return;
                }
            } catch (Throwable ignored) { }
        }
        if (chunkIndex + 1 < chunks.size()) {
            chunkIndex++;
            playing = true;
            speakCurrentChunk();
        } else if (pageIndex + 1 < pageCount) {
            goToPage(pageIndex + 1, true);
        }
    }

    private void rewind() {
        if (chunks.isEmpty()) return;
        syncLiveAction("[REWIND]");
        if (chunkPlayer != null) {
            try {
                int cur = Math.max(0, chunkPlayer.getCurrentPosition());
                if (cur > 1500) {
                    chunkPlayer.seekTo(Math.max(0, cur - 10000));
                    statusView.setText(Ui.t(a, "⏪ -10s · Page " + (pageIndex + 1) + "/" + pageCount,
                            "⏪ -10s · ಪೇಜ್ " + (pageIndex + 1) + "/" + pageCount));
                    return;
                }
            } catch (Throwable ignored) { }
        }
        if (chunkIndex - 1 >= 0) {
            chunkIndex--;
            playing = true;
            speakCurrentChunk();
        } else if (pageIndex > 0) {
            goToPage(pageIndex - 1, true);
        }
    }

    private void cycleSpeed() {
        speedIdx = (speedIdx + 1) % SPEEDS.length;
        speedBtn.setText(SPEEDS[speedIdx] + "x");
        if (chunkPlayer != null && playing) {
            try { chunkPlayer.setPlaybackParams(chunkPlayer.getPlaybackParams().setSpeed(SPEEDS[speedIdx])); } catch (Throwable ignored) { }
        }
    }

    private String getLoadedTextAll() {
        StringBuilder sb = new StringBuilder();
        if (pdf != null) {
            for (int i = 0; i < pageCount; i++) {
                String p = pageTextCache.get(i);
                if (p != null) {
                    sb.append("=== Page ").append(i + 1).append(" ===\n").append(p).append("\n\n");
                }
            }
        } else if (pages != null) {
            for (PageItem it : pages) {
                if (it.heading.length() > 0) sb.append(it.heading).append("\n");
                sb.append(it.text).append("\n\n");
            }
        }
        return sb.toString().trim();
    }

    private void stopSpeech() {
        playToken++;
        livePendingTurn = false;
        if (liveReader != null) liveReader.cut(false);
        stopQaAudio();
        stopChunkPlayer();
    }

    private void closeLiveReader() {
        liveReady = false;
        livePendingTurn = false;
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
        generation++;
        playing = false;
        stopSpeech();
        closeLiveReader();
        if (transcriber != null) transcriber.cancel(null);
        for (File f : chunkWavCache.values()) {
            try { f.delete(); } catch (Throwable ignored) { }
        }
        chunkWavCache.clear();
        closePdf();
    }
}
