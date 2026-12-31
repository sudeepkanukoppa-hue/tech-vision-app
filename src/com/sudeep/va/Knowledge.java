package com.sudeep.va;

import android.graphics.Color;
import android.graphics.Typeface;
import android.os.*;
import android.text.Html;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.*;
import org.json.*;
import org.xmlpull.v1.*;

/**
 * Knowledge Hub (v14):
 * - Prompts Language Selection FIRST (Kannada, Hindi, English) before showing results.
 * - Loads real-time headlines, current affairs, and competitive exam info progressively
 *   ONE BY ONE like Google search results.
 * - Language-specific news sources:
 *     Kannada: Vijay Karnataka (vijaykarnataka.com) + Google News Kannada
 *     Hindi:   Dainik Jagran + Google News Hindi
 *     English: The Hindu + Indian Express + Google News India
 * - Supplements with Gemini Google-Search grounding when searching or when RSS is short.
 * - Tap any story to open in OcrView (Play/Pause, Voice, Save TXT, Save Audio) or Read All in DocReader.
 */
class Knowledge {
    static class NewsItem {
        final String title;
        final String body;
        final String source;
        final String link;
        NewsItem(String title, String body, String source, String link) {
            this.title = title == null ? "" : title.trim();
            this.body = body == null ? "" : body.trim();
            this.source = source == null ? "" : source.trim();
            this.link = link == null ? "" : link.trim();
        }
    }

    private final Main a;
    private final Tools tools;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private VoiceTranscriber transcriber;
    private String selectedLang;
    private volatile int loadGen;
    private final List<NewsItem> currentItems = new ArrayList<NewsItem>();

    Knowledge(Main main, Tools t) {
        this.a = main;
        this.tools = t;
    }

    private VoiceTranscriber vt() {
        if (transcriber == null) transcriber = new VoiceTranscriber(a);
        return transcriber;
    }

    /** Knowledge Hub: Newspaper Reading, Quiz Master, GK Questions, Bookmarks & Quiz Marks/Score. */
    void open() {
        loadGen++;
        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 12));

        TextView head = new TextView(a);
        head.setText("🌐 " + Ui.t(a, "Knowledge Hub", "ನಾಲೆಡ್ಜ್ ಹಬ್"));
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(22);
        head.setTypeface(null, Typeface.BOLD);
        content.addView(head);

        int marks = a.prefs.getInt("quiz_total_marks", 0);
        TextView scoreBadge = new TextView(a);
        scoreBadge.setText("🏆 " + Ui.t(a, "Quiz Marks / Score: ", "ಕ್ವಿಜ್ ಮಾರ್ಕ್ಸ್ / ಸ್ಕೋರ್: ") + marks);
        scoreBadge.setTextColor(0xFFFFD54F);
        scoreBadge.setTextSize(15);
        scoreBadge.setTypeface(null, Typeface.BOLD);
        scoreBadge.setBackground(Ui.roundStroke(0xFF1A283A, 0xFFFFB300, 1, 10, a));
        scoreBadge.setPadding(Ui.dp(a, 12), Ui.dp(a, 8), Ui.dp(a, 12), Ui.dp(a, 8));
        LinearLayout.LayoutParams sbp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sbp.topMargin = Ui.dp(a, 8);
        sbp.bottomMargin = Ui.dp(a, 14);
        content.addView(scoreBadge, sbp);

        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 56));
        bp.bottomMargin = Ui.dp(a, 10);

        Button newsLabel = Ui.styledButton(a,
                "📰 " + Ui.t(a, "News Articles", "News Articles (ನ್ಯೂಸ್ ಆರ್ಟಿಕಲ್ಸ್)"),
                0xFF2E7D32, Color.WHITE, new Runnable() {
                    public void run() { openNewsArticlesPicker(); }
                });
        newsLabel.setTextSize(16);
        newsLabel.setContentDescription("News Articles — Vijay Karnataka, Kannada, English and Hindi newspapers");
        content.addView(newsLabel, bp);

        Button quizBtn = Ui.styledButton(a,
                "🧠 " + Ui.t(a, "Quiz Master (6 Subjects)", "ಕ್ವಿಜ್ ಮಾಸ್ಟರ್ (6 ವಿಷಯಗಳು)"),
                0xFF00695C, Color.WHITE, new Runnable() {
                    public void run() { a.openQuizMaster(); }
                });
        quizBtn.setTextSize(15);
        Ui.applyIcon(a, quizBtn, R.drawable.ic_quiz);
        content.addView(quizBtn, bp);

        Button gkBtn = Ui.styledButton(a,
                "🌍 " + Ui.t(a, "GK Questions (General Knowledge)", "GK ಪ್ರಶ್ನೆಗಳು (ಜನರಲ್ ನಾಲೆಡ್ಜ್)"),
                0xFF3949AB, Color.WHITE, new Runnable() {
                    public void run() { a.openQuizMaster(); }
                });
        gkBtn.setTextSize(15);
        content.addView(gkBtn, bp);

        int bmCount = a.db.listBookmarks().size();
        Button bmBtn = Ui.styledButton(a, "★ " + Ui.t(a,
                "Bookmarks (" + bmCount + ")",
                "ಬುಕ್‌ಮಾರ್ಕ್ಸ್ — ಉಳಿಸಿದವು (" + bmCount + ")"), 0xFF6A1B9A, 0xFFFFD54F, new Runnable() {
            public void run() { openBookmarks(); }
        });
        bmBtn.setTextSize(15);
        Ui.applyIcon(a, bmBtn, R.drawable.ic_bookmark);
        content.addView(bmBtn, bp);

        ScrollView sv = new ScrollView(a);
        sv.addView(content);
        FrameLayout root = Ui.wrapWithBottomRightClose(a, sv,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Knowledge Hub", "ನಾಲೆಡ್ಜ್ ಹಬ್ ಕ್ಲೋಸ್"),
                new Runnable() {
                    public void run() { loadGen++; a.showHome(); }
                });
        a.setContentView(root);
    }

    /** Exact 'News Articles' picker with Vijay Karnataka + major Kannada, English & Hindi ad-free newspapers. */
    private void openNewsArticlesPicker() {
        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 12));

        TextView head = new TextView(a);
        head.setText("📰 " + Ui.t(a, "News Articles", "News Articles (ನ್ಯೂಸ್ ಆರ್ಟಿಕಲ್ಸ್)"));
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(22);
        head.setTypeface(null, Typeface.BOLD);
        content.addView(head);

        TextView sub = new TextView(a);
        sub.setText(Ui.t(a,
                "Ad-free newspapers with Play, Pause, Fast-Forward & Rewind:",
                "ಜಾಹೀರಾತು ರಹಿತ ಪತ್ರಿಕೆಗಳು (Play, Pause, FF, Rewind ಸಹಿತ):"));
        sub.setTextColor(Ui.subTextColor(a));
        sub.setTextSize(14);
        sub.setPadding(0, Ui.dp(a, 6), 0, Ui.dp(a, 14));
        content.addView(sub);

        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 58));
        bp.bottomMargin = Ui.dp(a, 10);

        Button kn = Ui.styledButton(a,
                "📰 ಕನ್ನಡ — ವಿಜಯ ಕರ್ನಾಟಕ & ಪ್ರಮುಖ ಪತ್ರಿಕೆಗಳು",
                0xFF2E7D32, Color.WHITE, new Runnable() {
                    public void run() { selectedLang = "Kannada"; openHubFeed("top"); }
                });
        kn.setTextSize(15);
        content.addView(kn, bp);

        Button en = Ui.styledButton(a,
                "📰 English — The Hindu & Indian Express",
                0xFF1565C0, Color.WHITE, new Runnable() {
                    public void run() { selectedLang = "English"; openHubFeed("top"); }
                });
        en.setTextSize(15);
        content.addView(en, bp);

        Button hi = Ui.styledButton(a,
                "📰 हिन्दी — दैनिक जागरण & प्रमुख समाचार पत्र",
                0xFFE65100, Color.WHITE, new Runnable() {
                    public void run() { selectedLang = "Hindi"; openHubFeed("top"); }
                });
        hi.setTextSize(15);
        content.addView(hi, bp);

        Button back = Ui.styledButton(a, "◀ " + Ui.t(a, "Back to Knowledge Hub", "ನಾಲೆಡ್ಜ್ ಹಬ್‌ಗೆ ಹಿಂತಿರುಗಿ"),
                0xFF37474F, Color.WHITE, new Runnable() {
                    public void run() { open(); }
                });
        content.addView(back);

        ScrollView sv = new ScrollView(a);
        sv.addView(content);
        FrameLayout root = Ui.wrapWithBottomRightClose(a, sv,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close News Articles", "ನ್ಯೂಸ್ ಆರ್ಟಿಕಲ್ಸ್ ಕ್ಲೋಸ್"),
                new Runnable() { public void run() { loadGen++; a.showHome(); } });
        a.setContentView(root);
    }

    private void openHubFeed(final String category) {
        if (selectedLang == null) selectedLang = Ui.lang(a);
        final int myGen = ++loadGen;
        currentItems.clear();

        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 12), Ui.dp(a, 10), Ui.dp(a, 12), Ui.dp(a, 4));

        // Header + Change Language button
        LinearLayout topBar = new LinearLayout(a);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        TextView head = new TextView(a);
        head.setText("📰 Knowledge Hub · " + selectedLang);
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(18);
        head.setTypeface(null, Typeface.BOLD);
        topBar.addView(head, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button langBtn = Ui.styledButton(a, "🌐 " + Ui.t(a, "Language", "ಭಾಷೆ"), 0xFF37474F, Color.WHITE, new Runnable() {
            public void run() { open(); }
        });
        langBtn.setTextSize(12);
        topBar.addView(langBtn);
        content.addView(topBar);

        // Search row
        LinearLayout searchRow = new LinearLayout(a);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setPadding(0, Ui.dp(a, 8), 0, Ui.dp(a, 6));

        final EditText e = new EditText(a);
        e.setHint(Ui.t(a, "Search news / topic / exam...", "ಸುದ್ದಿ / ವಿಷಯ / ಪರೀಕ್ಷೆ ಹುಡುಕಿ..."));
        e.setTextColor(Color.WHITE);
        e.setHintTextColor(0xFF90A4AE);
        e.setSingleLine(true);
        e.setBackground(Ui.roundStroke(0xFF1A222B, 0x44FFFFFF, 1, 8, a));
        e.setPadding(Ui.dp(a, 10), Ui.dp(a, 8), Ui.dp(a, 10), Ui.dp(a, 8));
        searchRow.addView(e, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Button mic = Ui.styledButton(a, "🎤", 0xFF4A148C, Color.WHITE, null);
        mic.setContentDescription(Ui.t(a, "Voice search", "ಧ್ವನಿ ಹುಡುಕಾಟ"));
        final VoiceTranscriber.Listener vl = new VoiceTranscriber.Listener() {
            public void onRecordingStarted() { mic.setBackground(Ui.round(0xFFC62828, 10, a)); mic.setText("■"); }
            public void onTranscribing() { mic.setText("..."); }
            public void onResult(String text) { mic.setBackground(Ui.round(0xFF4A148C, 10, a)); mic.setText("🎤"); e.setText(text); }
            public void onError(String message) { mic.setBackground(Ui.round(0xFF4A148C, 10, a)); mic.setText("🎤"); Ui.toast(a, message); }
            public void onCancelled() { mic.setBackground(Ui.round(0xFF4A148C, 10, a)); mic.setText("🎤"); }
        };
        mic.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (vt().isRecording()) vt().stopAndTranscribe(vl);
                else vt().start(vl);
            }
        });
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mp.leftMargin = Ui.dp(a, 4);
        searchRow.addView(mic, mp);

        Button searchBtn = Ui.styledButton(a, "🔍", 0xFF0277BD, Color.WHITE, null);
        searchRow.addView(searchBtn, mp);
        content.addView(searchRow);

        // Category & Read All row
        LinearLayout catRow = new LinearLayout(a);
        catRow.setOrientation(LinearLayout.HORIZONTAL);
        catRow.setPadding(0, 0, 0, Ui.dp(a, 6));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cp.setMargins(Ui.dp(a, 2), 0, Ui.dp(a, 2), 0);

        catRow.addView(Ui.styledButton(a, "top".equals(category) ? "● Top" : "Top",
                "top".equals(category) ? 0xFF2E7D32 : 0xFF263238, Color.WHITE, new Runnable() {
                    public void run() { openHubFeed("top"); }
                }), cp);
        catRow.addView(Ui.styledButton(a, "affairs".equals(category) ? "● Affairs" : "Affairs",
                "affairs".equals(category) ? 0xFF2E7D32 : 0xFF263238, Color.WHITE, new Runnable() {
                    public void run() { openHubFeed("affairs"); }
                }), cp);
        catRow.addView(Ui.styledButton(a, "exams".equals(category) ? "● Exams" : "Exams",
                "exams".equals(category) ? 0xFF2E7D32 : 0xFF263238, Color.WHITE, new Runnable() {
                    public void run() { openHubFeed("exams"); }
                }), cp);
        catRow.addView(Ui.styledButton(a, "★ " + Ui.t(a, "Saved", "ಬುಕ್‌ಮಾರ್ಕ್ಸ್"), 0xFF6A1B9A, 0xFFFFD54F, new Runnable() {
            public void run() { openBookmarks(); }
        }), cp);
        catRow.addView(Ui.styledButton(a, "▶ All", 0xFF00695C, Color.WHITE, new Runnable() {
            public void run() { readAllLoaded(); }
        }), cp);
        content.addView(catRow);

        // Inline language switcher row (immediately clears stale items & channels on switch)
        LinearLayout langRow = new LinearLayout(a);
        langRow.setOrientation(LinearLayout.HORIZONTAL);
        langRow.setPadding(0, 0, 0, Ui.dp(a, 6));
        LinearLayout.LayoutParams lpLang = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpLang.setMargins(Ui.dp(a, 2), 0, Ui.dp(a, 2), 0);
        langRow.addView(Ui.styledButton(a,
                "Kannada".equals(selectedLang) ? "● ಕನ್ನಡ" : "ಕನ್ನಡ",
                "Kannada".equals(selectedLang) ? 0xFF2E7D32 : 0xFF263238, Color.WHITE,
                new Runnable() { public void run() { if (!"Kannada".equals(selectedLang)) { selectedLang = "Kannada"; openHubFeed(category); } } }), lpLang);
        langRow.addView(Ui.styledButton(a,
                "English".equals(selectedLang) ? "● English" : "English",
                "English".equals(selectedLang) ? 0xFF1565C0 : 0xFF263238, Color.WHITE,
                new Runnable() { public void run() { if (!"English".equals(selectedLang)) { selectedLang = "English"; openHubFeed(category); } } }), lpLang);
        langRow.addView(Ui.styledButton(a,
                "Hindi".equals(selectedLang) ? "● हिन्दी" : "हिन्दी",
                "Hindi".equals(selectedLang) ? 0xFFE65100 : 0xFF263238, Color.WHITE,
                new Runnable() { public void run() { if (!"Hindi".equals(selectedLang)) { selectedLang = "Hindi"; openHubFeed(category); } } }), lpLang);
        content.addView(langRow);

        // Language-filtered direct News Channels & Newspapers strip (opens AD-FREE!)
        HorizontalScrollView hsv = new HorizontalScrollView(a);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout chRow = new LinearLayout(a);
        chRow.setOrientation(LinearLayout.HORIZONTAL);
        chRow.setPadding(0, 0, 0, Ui.dp(a, 6));
        chRow.removeAllViews();
        final String feedLang = selectedLang;
        String[][] channels = channelsFor(feedLang);
        for (final String[] ch : channels) {
            Button cb = Ui.styledButton(a, "🛡 " + ch[0], 0xFF1B2B44, 0xFFFFD54F, new Runnable() {
                public void run() {
                    AdFreeBrowser.open(a, tools, ch[0] + " (" + feedLang + ")", ch[1], new Runnable() {
                        public void run() { openHubFeed(category); }
                    });
                }
            });
            cb.setTextSize(12);
            cb.setMinHeight(Ui.dp(a, 38));
            LinearLayout.LayoutParams cbp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cbp.rightMargin = Ui.dp(a, 6);
            chRow.addView(cb, cbp);
        }
        hsv.addView(chRow);
        content.addView(hsv);

        final TextView status = new TextView(a);
        status.setText(Ui.t(a, "Loading live results one by one...", "ಲೈವ್ ಸುದ್ದಿಗಳು ಒಂದೊಂದಾಗಿ ಲೋಡ್ ಆಗುತ್ತಿವೆ..."));
        status.setTextColor(0xFF90CAF9);
        status.setTextSize(13);
        status.setPadding(0, 0, 0, Ui.dp(a, 6));
        content.addView(status);

        ScrollView sv = new ScrollView(a);
        final LinearLayout listBox = new LinearLayout(a);
        listBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listBox);
        content.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        searchBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String q = e.getText().toString().trim();
                if (q.length() == 0) openHubFeed("top");
                else {
                    currentItems.clear();
                    listBox.removeAllViews();
                    int g = ++loadGen;
                    status.setText(Ui.t(a, "Searching: ", "ಹುಡುಕುತ್ತಿದೆ: ") + q);
                    streamSearchResults(q, selectedLang, g, listBox, status);
                }
            }
        });

        FrameLayout root = Ui.wrapWithBottomRightClose(a, content,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Knowledge Hub", "ನಾಲೆಡ್ಜ್ ಹಬ್ ಕ್ಲೋಸ್"),
                new Runnable() {
                    public void run() {
                        loadGen++;
                        if (transcriber != null) transcriber.cancel(vl);
                        a.showHome();
                    }
                });
        a.setContentView(root);

        // Start progressive one-by-one RSS + live search streaming!
        streamRssAndSearch(selectedLang, category, myGen, listBox, status);
    }

    private void openBookmarks() {
        loadGen++;
        final List<Db.BookmarkRow> saved = a.db.listBookmarks();
        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 14), Ui.dp(a, 14), Ui.dp(a, 14), Ui.dp(a, 8));

        LinearLayout top = new LinearLayout(a);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView head = new TextView(a);
        head.setText("★ " + Ui.t(a, "Bookmarks (" + saved.size() + ")", "ಬುಕ್‌ಮಾರ್ಕ್ಸ್ (" + saved.size() + ")"));
        head.setTextColor(0xFFFFD54F);
        head.setTextSize(20);
        head.setTypeface(null, Typeface.BOLD);
        top.addView(head, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button backBtn = Ui.styledButton(a, "◀ " + Ui.t(a, "News", "ನ್ಯೂಸ್"), 0xFF37474F, Color.WHITE, new Runnable() {
            public void run() { open(); }
        });
        backBtn.setTextSize(12);
        top.addView(backBtn);
        content.addView(top);

        ScrollView sv = new ScrollView(a);
        LinearLayout listBox = new LinearLayout(a);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, Ui.dp(a, 10), 0, 0);

        if (saved.isEmpty()) {
            TextView empty = new TextView(a);
            empty.setText(Ui.t(a,
                    "No bookmarks saved yet. Tap ★ Bookmark on any news article to save it for offline reading!",
                    "ಯಾವುದೇ ಬುಕ್‌ಮಾರ್ಕ್ ಇಲ್ಲ. ಆಫ್‌ಲೈನ್ ಓದಲು ಯಾವುದೇ ಸುದ್ದಿಯ ಮೇಲೆ ★ ಬುಕ್‌ಮಾರ್ಕ್ ಒತ್ತಿ."));
            empty.setTextColor(0xFFCFD8DC);
            empty.setTextSize(15);
            listBox.addView(empty);
        } else {
            for (final Db.BookmarkRow row : saved) {
                LinearLayout card = new LinearLayout(a);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackground(Ui.roundStroke(0xFF1A222B, 0x66FFD54F, 1, 10, a));
                card.setPadding(Ui.dp(a, 12), Ui.dp(a, 10), Ui.dp(a, 12), Ui.dp(a, 10));

                TextView t = new TextView(a);
                t.setText(row.title);
                t.setTextColor(Color.WHITE);
                t.setTextSize(16);
                t.setTypeface(null, Typeface.BOLD);
                card.addView(t);

                if (row.body.length() > 0) {
                    TextView b = new TextView(a);
                    b.setText(row.body.length() > 160 ? row.body.substring(0, 160) + "..." : row.body);
                    b.setTextColor(0xFFCFD8DC);
                    b.setTextSize(13);
                    b.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 6));
                    card.addView(b);
                }

                LinearLayout rowBtns = new LinearLayout(a);
                rowBtns.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                bp.setMargins(Ui.dp(a, 2), 0, Ui.dp(a, 2), 0);

                rowBtns.addView(Ui.styledButton(a, "📖 " + Ui.t(a, "Read Offline", "ಆಫ್‌ಲೈನ್ ಓದು"), 0xFF0288D1, Color.WHITE, new Runnable() {
                    public void run() {
                        String full = row.title + (row.source.length() > 0 ? "\n[" + row.source + "]" : "")
                                + "\n\n" + row.body
                                + (row.link.length() > 0 ? "\n\n" + row.link : "");
                        new OcrView(a, tools, row.title, full);
                    }
                }), bp);
                rowBtns.addView(Ui.styledButton(a, "✕ " + Ui.t(a, "Remove", "ತೆಗೆಯಿರಿ"), 0xFFC62828, Color.WHITE, new Runnable() {
                    public void run() {
                        a.db.deleteBookmark(row.id);
                        Ui.shortToast(a, Ui.t(a, "Bookmark removed", "ಬುಕ್‌ಮಾರ್ಕ್ ತೆಗೆಯಲಾಗಿದೆ"));
                        openBookmarks();
                    }
                }), bp);
                card.addView(rowBtns);

                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin = Ui.dp(a, 8);
                listBox.addView(card, lp);
            }
        }
        sv.addView(listBox);
        content.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout root = Ui.wrapWithBottomRightClose(a, content,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Bookmarks", "ಬುಕ್‌ಮಾರ್ಕ್ಸ್ ಕ್ಲೋಸ್"),
                new Runnable() { public void run() { a.showHome(); } });
        a.setContentView(root);
    }

    private void addResultCard(final int myGen, final LinearLayout listBox, final TextView status, final NewsItem item) {
        ui.post(new Runnable() {
            public void run() {
                if (myGen != loadGen) return;
                // Deduplicate by headline
                if (myGen != loadGen) return;
                if (!matchesLanguageFilter(item, selectedLang)) return;
                for (NewsItem ex : currentItems) {
                    if (ex.title.equalsIgnoreCase(item.title)) return;
                }
                currentItems.add(item);

                LinearLayout card = new LinearLayout(a);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackground(Ui.roundStroke(0xFF1A222B, 0x33FFFFFF, 1, 10, a));
                card.setPadding(Ui.dp(a, 12), Ui.dp(a, 10), Ui.dp(a, 12), Ui.dp(a, 10));

                LinearLayout headRow = new LinearLayout(a);
                headRow.setOrientation(LinearLayout.HORIZONTAL);
                headRow.setGravity(Gravity.CENTER_VERTICAL);
                TextView src = new TextView(a);
                src.setText(item.source.length() > 0 ? item.source : selectedLang);
                src.setTextColor(0xFF81C784);
                src.setTextSize(12);
                headRow.addView(src, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                final boolean[] saved = {a.db.isBookmarked(item.title, item.link)};
                final Button bmBtn = Ui.styledButton(a,
                        saved[0] ? "★ " + Ui.t(a, "Saved", "ಸೇವ್") : "☆ " + Ui.t(a, "Bookmark", "ಬುಕ್‌ಮಾರ್ಕ್"),
                        saved[0] ? 0xFFF57F17 : 0xFF263238, Color.WHITE, null);
                bmBtn.setTextSize(11);
                bmBtn.setMinHeight(Ui.dp(a, 34));
                bmBtn.setPadding(Ui.dp(a, 8), Ui.dp(a, 4), Ui.dp(a, 8), Ui.dp(a, 4));
                bmBtn.setContentDescription(Ui.t(a, "Bookmark article", "ಆರ್ಟಿಕಲ್ ಬುಕ್‌ಮಾರ್ಕ್ ಮಾಡಿ"));
                bmBtn.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        if (saved[0]) {
                            a.db.removeBookmarkByKey(item.title, item.link);
                            saved[0] = false;
                            bmBtn.setText("☆ " + Ui.t(a, "Bookmark", "ಬುಕ್‌ಮಾರ್ಕ್"));
                            bmBtn.setBackground(Ui.round(0xFF263238, 10, a));
                            Ui.shortToast(a, Ui.t(a, "Removed bookmark", "ಬುಕ್‌ಮಾರ್ಕ್ ತೆಗೆಯಲಾಗಿದೆ"));
                        } else {
                            a.db.addBookmark(item.title, item.body, item.source, item.link, selectedLang);
                            saved[0] = true;
                            bmBtn.setText("★ " + Ui.t(a, "Saved", "ಸೇವ್"));
                            bmBtn.setBackground(Ui.round(0xFFF57F17, 10, a));
                            Ui.shortToast(a, Ui.t(a, "Saved to Bookmarks!", "ಬುಕ್‌ಮಾರ್ಕ್ಸ್‌ನಲ್ಲಿ ಸೇವ್ ಆಗಿದೆ!"));
                        }
                    }
                });
                headRow.addView(bmBtn);
                card.addView(headRow);

                TextView title = new TextView(a);
                title.setText(item.title);
                title.setTextColor(Color.WHITE);
                title.setTextSize(16);
                title.setTypeface(null, Typeface.BOLD);
                title.setPadding(0, Ui.dp(a, 2), 0, Ui.dp(a, 4));
                card.addView(title);

                if (item.body.length() > 0) {
                    TextView snip = new TextView(a);
                    String s = item.body.length() > 220 ? item.body.substring(0, 220) + "..." : item.body;
                    snip.setText(s);
                    snip.setTextColor(0xFFCFD8DC);
                    snip.setTextSize(14);
                    card.addView(snip);
                }

                card.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        openStory(item);
                    }
                });

                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin = Ui.dp(a, 8);
                listBox.addView(card, lp);

                status.setText(currentItems.size() + " " + Ui.t(a, "results loaded (tap any to read/save)", "ಸುದ್ದಿಗಳು ಲೋಡ್ ಆಗಿವೆ (ಓದಲು ಟ್ಯಾಪ್ ಮಾಡಿ)"));
            }
        });
    }

    private static String[][] channelsFor(String lang) {
        if ("Kannada".equals(lang)) {
            return new String[][]{
                    {"ವಿಜಯ ಕರ್ನಾಟಕ", "https://vijaykarnataka.com"},
                    {"ಪ್ರಜಾವಾಣಿ", "https://www.prajavani.net"},
                    {"ಉದಯವಾಣಿ", "https://www.udayavani.com"},
                    {"TV9 ಕನ್ನಡ", "https://tv9kannada.com"},
                    {"ಪಬ್ಲಿಕ್ TV", "https://publictv.in"},
                    {"ಕನ್ನಡಪ್ರಭ", "https://www.kannadaprabha.com"}
            };
        } else if ("Hindi".equals(lang)) {
            return new String[][]{
                    {"दैनिक जागरण", "https://www.jagran.com"},
                    {"दैनिक भास्कर", "https://www.bhaskar.com"},
                    {"अमर उजाला", "https://www.amarujala.com"},
                    {"आज तक", "https://www.aajtak.in"},
                    {"NDTV इंडिया", "https://ndtv.in"}
            };
        }
        return new String[][]{
                {"The Hindu", "https://www.thehindu.com"},
                {"Indian Express", "https://indianexpress.com"},
                {"Times of India", "https://timesofindia.indiatimes.com"},
                {"Deccan Herald", "https://www.deccanherald.com"},
                {"BBC News", "https://www.bbc.com/news/world/asia/india"}
        };
    }

    private static boolean matchesLanguageFilter(NewsItem item, String lang) {
        if (item == null || lang == null) return true;
        String combined = (item.title + " " + item.source + " " + item.body);
        String low = combined.toLowerCase(Locale.US);
        int knCount = 0;
        int hiCount = 0;
        for (int i = 0; i < combined.length(); i++) {
            char ch = combined.charAt(i);
            if (ch >= '\u0C80' && ch <= '\u0CFF') knCount++;
            else if (ch >= '\u0900' && ch <= '\u097F') hiCount++;
        }
        if ("Kannada".equals(lang)) {
            String[] hindiChannels = {
                    "dainik jagran", "dainik bhaskar", "amar ujala", "aaj tak",
                    "ndtv india", "ndtv इंडिया", "दैनिक जागरण", "दैनिक भास्कर",
                    "अमर उजाला", "आज तक", "news18 hindi", "zee news hindi",
                    "abp news hindi", "navbharat times", "hindi news"
            };
            for (String h : hindiChannels) {
                if (low.contains(h)) return false;
            }
            if (hiCount >= 3 && knCount == 0) return false;
        } else if ("Hindi".equals(lang)) {
            String[] kannadaChannels = {
                    "vijay karnataka", "prajavani", "udayavani", "tv9 kannada",
                    "kannada prabha", "public tv", "ವಿಜಯ ಕರ್ನಾಟಕ", "ಪ್ರಜಾವಾಣಿ",
                    "ಉದಯವಾಣಿ", "ಕನ್ನಡಪ್ರಭ"
            };
            for (String k : kannadaChannels) {
                if (low.contains(k)) return false;
            }
            if (knCount >= 3 && hiCount == 0) return false;
        }
        return true;
    }

    private void openStory(final NewsItem item) {
        if (item.link.length() > 0 && item.link.startsWith("http")) {
            AdFreeBrowser.open(a, tools, item.title, item.link, new Runnable() {
                public void run() { openHubFeed("top"); }
            });
            return;
        }
        String text = item.title + (item.source.length() > 0 ? "\n[" + item.source + "]" : "")
                + "\n\n" + item.body;
        new OcrView(a, tools, item.title, text);
    }

    private void readAllLoaded() {
        if (currentItems.isEmpty()) {
            Ui.shortToast(a, Ui.t(a, "Still loading news...", "ಸುದ್ದಿ ಇನ್ನೂ ಲೋಡ್ ಆಗುತ್ತಿದೆ..."));
            return;
        }
        List<DocReader.PageItem> pages = new ArrayList<DocReader.PageItem>();
        for (NewsItem it : currentItems) {
            pages.add(new DocReader.PageItem(it.title,
                    (it.source.length() > 0 ? it.source + "\n\n" : "") + it.body));
        }
        DocReader.openPages(a, tools, "Knowledge Hub · " + selectedLang, pages);
    }

    private void streamRssAndSearch(final String lang, final String category, final int myGen,
                                    final LinearLayout listBox, final TextView status) {
        new Thread() {
            public void run() {
                String[] feeds;
                String[] names;
                if ("Kannada".equals(lang)) {
                    if ("exams".equals(category)) {
                        feeds = new String[]{
                                "https://news.google.com/rss/search?q=KAS+KPSC+UPSC+competitive+exams+Karnataka&hl=kn&gl=IN&ceid=IN:kn",
                                "https://vijaykarnataka.com/rssfeedstopstories.cms"
                        };
                        names = new String[]{"Google News Kannada (Exams)", "Vijay Karnataka"};
                    } else if ("affairs".equals(category)) {
                        feeds = new String[]{
                                "https://news.google.com/rss/search?q=current+affairs+Karnataka+India+today&hl=kn&gl=IN&ceid=IN:kn",
                                "https://vijaykarnataka.com/news/karnataka/rssfeedsection.cms"
                        };
                        names = new String[]{"Current Affairs (Kannada)", "Vijay Karnataka"};
                    } else {
                        feeds = new String[]{
                                "https://vijaykarnataka.com/rssfeedstopstories.cms",
                                "https://vijaykarnataka.com/news/karnataka/rssfeedsection.cms",
                                "https://news.google.com/rss?hl=kn&gl=IN&ceid=IN:kn"
                        };
                        names = new String[]{"Vijay Karnataka", "Vijay Karnataka (Karnataka)", "Google News Kannada"};
                    }
                } else if ("Hindi".equals(lang)) {
                    if ("exams".equals(category)) {
                        feeds = new String[]{
                                "https://news.google.com/rss/search?q=UPSC+SSC+competitive+exam+current+affairs&hl=hi&gl=IN&ceid=IN:hi",
                                "https://www.jagran.com/rss/news/national.xml"
                        };
                        names = new String[]{"Exam News (Hindi)", "Dainik Jagran"};
                    } else if ("affairs".equals(category)) {
                        feeds = new String[]{
                                "https://news.google.com/rss/search?q=current+affairs+India+today&hl=hi&gl=IN&ceid=IN:hi",
                                "https://news.google.com/rss?hl=hi&gl=IN&ceid=IN:hi"
                        };
                        names = new String[]{"Current Affairs (Hindi)", "Google News Hindi"};
                    } else {
                        feeds = new String[]{
                                "https://www.jagran.com/rss/news/national.xml",
                                "https://news.google.com/rss?hl=hi&gl=IN&ceid=IN:hi"
                        };
                        names = new String[]{"Dainik Jagran", "Google News Hindi"};
                    }
                } else {
                    if ("exams".equals(category)) {
                        feeds = new String[]{
                                "https://news.google.com/rss/search?q=UPSC+IAS+KPSC+current+affairs+competitive+exams&hl=en-IN&gl=IN&ceid=IN:en",
                                "https://www.thehindu.com/news/national/feeder/default.rss"
                        };
                        names = new String[]{"Exam Updates", "The Hindu"};
                    } else if ("affairs".equals(category)) {
                        feeds = new String[]{
                                "https://news.google.com/rss/search?q=India+current+affairs+today&hl=en-IN&gl=IN&ceid=IN:en",
                                "https://indianexpress.com/feed/"
                        };
                        names = new String[]{"Current Affairs", "Indian Express"};
                    } else {
                        feeds = new String[]{
                                "https://www.thehindu.com/news/national/feeder/default.rss",
                                "https://indianexpress.com/feed/",
                                "https://news.google.com/rss?hl=en-IN&gl=IN&ceid=IN:en"
                        };
                        names = new String[]{"The Hindu", "Indian Express", "Google News India"};
                    }
                }

                int total = 0;
                for (int i = 0; i < feeds.length && myGen == loadGen; i++) {
                    total += parseRssStream(feeds[i], names[i], myGen, listBox, status, 8);
                }

                // Supplement with Gemini Google-Search grounding if RSS returned few results or for Exams/Affairs
                if (myGen == loadGen && (total < 4 || "exams".equals(category) || "affairs".equals(category))
                        && LicenseManager.hasProAccess(a)) {
                    String prompt;
                    if ("exams".equals(category)) {
                        prompt = "Search today's latest Current Affairs, GK facts, and competitive exam updates (UPSC/IAS/KPSC/KAS/SSC) in " + lang + ". "
                                + "Return 6 distinct items separated by a line containing ONLY ===NEWS===. First line = headline, next lines = detailed summary.";
                    } else if ("affairs".equals(category)) {
                        prompt = "Search today's most important India and Karnataka Current Affairs in " + lang + ". "
                                + "Return 6 distinct items separated by a line containing ONLY ===NEWS===. First line = headline, next lines = concise clear summary.";
                    } else {
                        String strictRule = "Kannada".equals(lang)
                                ? "Use ONLY Kannada newspapers and Kannada news sources (such as Vijay Karnataka, Prajavani, Udayavani, TV9 Kannada, Public TV, Kannada Prabha). NEVER include any Hindi newspapers, Hindi channels, or Devanagari text."
                                : ("Hindi".equals(lang)
                                        ? "Use ONLY Hindi newspapers and Hindi news sources (such as Dainik Jagran, Dainik Bhaskar, Amar Ujala, Aaj Tak, NDTV India). NEVER include any Kannada newspapers or Kannada text."
                                        : "Use ONLY major English newspapers (such as The Hindu, Indian Express, Times of India, Deccan Herald).");
                        prompt = "Search today's top breaking headlines. " + strictRule + " "
                                + "Reply strictly in " + lang + ". Return 6 distinct items separated by a line containing ONLY ===NEWS===. First line = headline, next lines = summary.";
                    }
                    streamGeminiSearch(prompt, "Google Search · " + lang, myGen, listBox, status);
                }

                if (myGen == loadGen) {
                    ui.post(new Runnable() {
                        public void run() {
                            if (myGen != loadGen) return;
                            if (currentItems.isEmpty()) {
                                status.setText(Ui.t(a, "No live news loaded — check internet connection.", "ಸುದ್ದಿ ಲೋಡ್ ಆಗಲಿಲ್ಲ — ಇಂಟರ್ನೆಟ್ ಸಂಪರ್ಕ ಪರಿಶೀಲಿಸಿ."));
                            } else {
                                status.setText(currentItems.size() + " " + Ui.t(a, "live items ready (tap any item or press All)", "ಸುದ್ದಿಗಳು ಸಿದ್ಧವಾಗಿವೆ (ಓದಲು ಟ್ಯಾಪ್ ಮಾಡಿ)"));
                            }
                        }
                    });
                }
            }
        }.start();
    }

    private void streamSearchResults(final String query, final String lang, final int myGen,
                                     final LinearLayout listBox, final TextView status) {
        new Thread() {
            public void run() {
                try {
                    String encoded = URLEncoder.encode(query, "UTF-8");
                    String hl = "Kannada".equals(lang) ? "kn" : "Hindi".equals(lang) ? "hi" : "en-IN";
                    parseRssStream("https://news.google.com/rss/search?q=" + encoded + "&hl=" + hl + "&gl=IN&ceid=IN:" + ("en-IN".equals(hl) ? "en" : hl),
                            "Google News", myGen, listBox, status, 6);
                } catch (Throwable ignored) { }

                if (myGen == loadGen && LicenseManager.hasProAccess(a)) {
                    String prompt = "Search thoroughly for: " + query + "\nReply in " + lang + ". "
                            + "Format 5-6 distinct search result sections separated strictly by a line containing ONLY ===NEWS===. "
                            + "First line of each = clear title, following lines = informative explanation.";
                    streamGeminiSearch(prompt, "Web Search", myGen, listBox, status);
                }
            }
        }.start();
    }

    private void streamGeminiSearch(String prompt, String sourceLabel, int myGen, LinearLayout listBox, TextView status) {
        try {
            String raw = tools.generatePublic(new JSONArray().put(new JSONObject().put("text", prompt)), true);
            List<DocReader.PageItem> items = parseNewsPages(raw);
            for (DocReader.PageItem p : items) {
                if (myGen != loadGen) break;
                addResultCard(myGen, listBox, status, new NewsItem(p.heading, p.text, sourceLabel, ""));
                try { Thread.sleep(110); } catch (InterruptedException ignored) { }
            }
        } catch (Throwable ignored) { }
    }

    private int parseRssStream(String urlStr, String fallbackSource, int myGen,
                               LinearLayout listBox, TextView status, int maxItems) {
        int added = 0;
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(urlStr).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) TechVision/17");
            if (c.getResponseCode() != 200) return 0;

            XmlPullParserFactory f = XmlPullParserFactory.newInstance();
            XmlPullParser p = f.newPullParser();
            p.setInput(c.getInputStream(), "UTF-8");

            boolean inItem = false;
            String title = "", desc = "", link = "", source = fallbackSource;
            int ev = p.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT && added < maxItems && myGen == loadGen) {
                if (ev == XmlPullParser.START_TAG) {
                    String tag = p.getName();
                    if ("item".equalsIgnoreCase(tag) || "entry".equalsIgnoreCase(tag)) {
                        inItem = true;
                        title = ""; desc = ""; link = ""; source = fallbackSource;
                    } else if (inItem) {
                        if ("title".equalsIgnoreCase(tag)) title = cleanHtml(p.nextText());
                        else if ("description".equalsIgnoreCase(tag) || "summary".equalsIgnoreCase(tag)) desc = cleanHtml(p.nextText());
                        else if ("link".equalsIgnoreCase(tag)) {
                            String href = p.getAttributeValue(null, "href");
                            link = href != null ? href : p.nextText().trim();
                        } else if ("source".equalsIgnoreCase(tag)) {
                            String s = cleanHtml(p.nextText());
                            if (s.length() > 0) source = s;
                        }
                    }
                } else if (ev == XmlPullParser.END_TAG) {
                    String tag = p.getName();
                    if ("item".equalsIgnoreCase(tag) || "entry".equalsIgnoreCase(tag)) {
                        inItem = false;
                        if (title.length() > 4) {
                            addResultCard(myGen, listBox, status, new NewsItem(title, desc, source, link));
                            added++;
                            try { Thread.sleep(100); } catch (InterruptedException ignored) { }
                        }
                    }
                }
                ev = p.next();
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.disconnect(); } catch (Throwable ignored) { }
        }
        return added;
    }

    private static String cleanHtml(String s) {
        if (s == null) return "";
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                return Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString().replaceAll("\\s+", " ").trim();
            }
            return Html.fromHtml(s).toString().replaceAll("\\s+", " ").trim();
        } catch (Throwable e) {
            return s.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
        }
    }

    private static List<DocReader.PageItem> parseNewsPages(String raw) {
        List<DocReader.PageItem> out = new ArrayList<DocReader.PageItem>();
        if (raw == null) return out;
        String[] blocks = raw.split("(?m)^\\s*===NEWS===\\s*$");
        int n = 1;
        for (String b : blocks) {
            String trimmed = b.trim();
            if (trimmed.length() < 15) continue;
            int nl = trimmed.indexOf('\n');
            String head, body;
            if (nl > 0) {
                head = trimmed.substring(0, nl).replaceAll("^[#*\\-\\d.]+\\s*", "").trim();
                body = trimmed.substring(nl + 1).trim();
            } else {
                head = "News " + n;
                body = trimmed;
            }
            out.add(new DocReader.PageItem(head, body));
            n++;
        }
        return out;
    }
}
