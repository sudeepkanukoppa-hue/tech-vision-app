package com.sudeep.va;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.speech.tts.TextToSpeech;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import org.json.*;

/**
 * Quiz Master (Tech Vision v18) — 100% Offline, ZERO API Key!
 * - Loads bundled FDA / SDA / Banking MCQ bank from res/raw/quiz_bank.json.
 * - Language selection FIRST: Kannada, English, Hindi.
 * - 6 Subject Categories: History, Economics, Banking, Science, GK, Grammar.
 * - Swipe left/right + 4 MCQ options + loud STREAM_MUSIC TTS narration.
 * - Instant Right/Wrong chime, voice alert, +1 / 0 scoring, brief explanation.
 * - Persistent Total Marks permanently saved in SharedPreferences.
 * - Previous Question & Next Question buttons + Bottom-Right Close.
 */
class QuizMaster {
    private static class QItem {
        final String question;
        final String[] options;
        final int answerIndex;
        final String explanation;
        QItem(String q, String[] o, int a, String e) {
            question = q; options = o; answerIndex = a; explanation = e;
        }
    }

    private static final String[] SUBJECTS = {
            "History",
            "Economics",
            "Geography",
            "Indian Constitution",
            "General Science",
            "Current Affairs"
    };
    private final Main a;
    private JSONObject bank;
    private String selectedLang = "Kannada";
    private String selectedSubject = "Current Affairs";
    private List<QItem> items = new ArrayList<QItem>();
    private final Map<Integer, Integer> chosen = new HashMap<Integer, Integer>();
    private int idx;
    private TextToSpeech tts;
    private boolean ttsReady, closed;

    QuizMaster(Main main) {
        this.a = main;
    }

    private void loadBank() {
        if (bank != null) return;
        try {
            InputStream is = a.getResources().openRawResource(R.raw.quiz_bank);
            byte[] data = Tools.bytes(is);
            bank = new JSONObject(new String(data, "UTF-8"));
        } catch (Throwable e) {
            bank = new JSONObject();
        }
    }

    private int totalMarks() {
        return a.prefs.getInt("quiz_total_marks", 0);
    }

    private void addMark() {
        int m = totalMarks() + 1;
        a.prefs.edit().putInt("quiz_total_marks", m).apply();
    }

    private void initTts() {
        if (tts != null) return;
        tts = new TextToSpeech(a.getApplicationContext(), new TextToSpeech.OnInitListener() {
            public void onInit(int status) {
                if (closed) return;
                if (status == TextToSpeech.SUCCESS) {
                    Ui.applyLoudSpeechAttributes(tts);
                    ttsReady = true;
                    tts.setLanguage(Ui.localeFor(selectedLang));
                }
            }
        });
    }

    private void speak(String text) {
        if (closed || !ttsReady || tts == null || text == null) return;
        try {
            Ui.requestSpeechAudioFocus(a);
            tts.setLanguage(Ui.localeFor(selectedLang));
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, Ui.loudTtsParams(), "qz_" + System.currentTimeMillis());
        } catch (Throwable ignored) { }
    }

    void close() {
        closed = true;
        if (tts != null) {
            try { tts.stop(); tts.shutdown(); } catch (Throwable ignored) { }
            tts = null;
            ttsReady = false;
        }
        Ui.abandonAudioFocus(a);
    }

    /** Step 1: Show Marks / Score prominently at the TOP, then Language Selection. */
    void open() {
        closed = false;
        loadBank();
        initTts();

        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundColor(Ui.bgColor(a));
        content.setPadding(Ui.dp(a, 16), Ui.dp(a, 18), Ui.dp(a, 16), Ui.dp(a, 12));

        // Score card FIRST at the very top (TalkBack-friendly)
        LinearLayout scoreCard = new LinearLayout(a);
        scoreCard.setOrientation(LinearLayout.VERTICAL);
        scoreCard.setBackground(Ui.roundStroke(0xFF1A283A, 0xFFFFD54F, 2, 14, a));
        scoreCard.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 14));
        scoreCard.setFocusable(true);
        TextView marks = new TextView(a);
        marks.setText("🏆 " + Ui.t(a, "Total Marks / Score: ", "ಒಟ್ಟು ಅಂಕಗಳು / ಸ್ಕೋರ್: ") + totalMarks());
        marks.setTextColor(0xFFFFD54F);
        marks.setTextSize(Ui.textScale(a, 20));
        marks.setTypeface(null, Typeface.BOLD);
        marks.setContentDescription(Ui.t(a, "Your total quiz score is " + totalMarks() + " marks",
                "ನಿಮ್ಮ ಒಟ್ಟು ಕ್ವಿಜ್ ಸ್ಕೋರ್ " + totalMarks() + " ಅಂಕಗಳು"));
        scoreCard.addView(marks);
        TextView head = new TextView(a);
        head.setText(Ui.t(a, "Quiz Master · Tech Vision", "ಕ್ವಿಜ್ ಮಾಸ್ಟರ್ · ಟೆಕ್ ವಿಷನ್"));
        head.setTextColor(0xFFCE93D8);
        head.setTextSize(Ui.textScale(a, 14));
        head.setPadding(0, Ui.dp(a, 4), 0, 0);
        scoreCard.addView(head);
        LinearLayout.LayoutParams scp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scp.bottomMargin = Ui.dp(a, 16);
        content.addView(scoreCard, scp);

        TextView sub = new TextView(a);
        sub.setText(Ui.t(a, "Select Language:", "ಭಾಷೆಯನ್ನು ಆಯ್ಕೆಮಾಡಿ:"));
        sub.setTextColor(Ui.textColor(a));
        sub.setTextSize(Ui.textScale(a, 17));
        sub.setTypeface(null, Typeface.BOLD);
        sub.setPadding(0, 0, 0, Ui.dp(a, 12));
        content.addView(sub);

        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 60));
        bp.bottomMargin = Ui.dp(a, 12);

        Button kn = Ui.styledButton(a, "ಕನ್ನಡ (Kannada)", 0xFF2E7D32, Color.WHITE, new Runnable() {
            public void run() { selectedLang = "Kannada"; openSubjects(); }
        });
        kn.setTextSize(Ui.textScale(a, 17));
        kn.setContentDescription("Kannada");
        content.addView(kn, bp);

        Button en = Ui.styledButton(a, "English", 0xFF1565C0, Color.WHITE, new Runnable() {
            public void run() { selectedLang = "English"; openSubjects(); }
        });
        en.setTextSize(Ui.textScale(a, 17));
        en.setContentDescription("English");
        content.addView(en, bp);

        Button hi = Ui.styledButton(a, "हिन्दी (Hindi)", 0xFFE65100, Color.WHITE, new Runnable() {
            public void run() { selectedLang = "Hindi"; openSubjects(); }
        });
        hi.setTextSize(Ui.textScale(a, 17));
        hi.setContentDescription("Hindi");
        content.addView(hi, bp);

        Button resetBtn = Ui.styledButton(a, "↺ " + Ui.t(a, "Reset Score", "ಅಂಕಗಳನ್ನು ಮರುಹೊಂದಿಸಿ"), 0xFF37474F, Color.WHITE, new Runnable() {
            public void run() {
                new AlertDialog.Builder(a)
                        .setTitle(Ui.t(a, "Reset Total Marks?", "ಒಟ್ಟು ಅಂಕಗಳನ್ನು ಸೊನ್ನೆ ಮಾಡುವುದೇ?"))
                        .setPositiveButton(Ui.t(a, "Reset", "ಹೌದು"), new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int i) {
                                a.prefs.edit().putInt("quiz_total_marks", 0).apply();
                                open();
                            }
                        })
                        .setNegativeButton(Ui.t(a, "Cancel", "ರದ್ದು"), null)
                        .show();
            }
        });
        content.addView(resetBtn);

        ScrollView sv = new ScrollView(a);
        sv.addView(content);
        FrameLayout root = Ui.wrapWithBottomRightClose(a, sv,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Quiz Master", "ಕ್ವಿಜ್ ಮಾಸ್ಟರ್ ಕ್ಲೋಸ್"),
                new Runnable() { public void run() { close(); a.showHome(); } });
        a.setContentView(root);
    }

    private String subjectLabel(String s) {
        if ("Kannada".equals(selectedLang)) {
            if ("History".equals(s)) return "1. ಇತಿಹಾಸ (History)";
            if ("Economics".equals(s)) return "2. ಅರ್ಥಶಾಸ್ತ್ರ (Economics)";
            if ("Geography".equals(s)) return "3. ಭೂಗೋಳಶಾಸ್ತ್ರ (Geography)";
            if ("Indian Constitution".equals(s)) return "4. ಸಂವಿಧಾನ (Indian Constitution)";
            if ("General Science".equals(s)) return "5. ವಿಜ್ಞಾನ (General Science)";
            return "6. ಪ್ರಚಲಿತ ವಿದ್ಯಮಾನಗಳು (Current Affairs)";
        } else if ("Hindi".equals(selectedLang)) {
            if ("History".equals(s)) return "1. इतिहास (History)";
            if ("Economics".equals(s)) return "2. अर्थशास्त्र (Economics)";
            if ("Geography".equals(s)) return "3. भूगोल (Geography)";
            if ("Indian Constitution".equals(s)) return "4. भारतीय संविधान (Indian Constitution)";
            if ("General Science".equals(s)) return "5. सामान्य विज्ञान (General Science)";
            return "6. करंट अफेयर्स (Current Affairs)";
        }
        if ("History".equals(s)) return "1. History";
        if ("Economics".equals(s)) return "2. Economics";
        if ("Geography".equals(s)) return "3. Geography";
        if ("Indian Constitution".equals(s)) return "4. Indian Constitution";
        if ("General Science".equals(s)) return "5. General Science";
        return "6. Current Affairs";
    }

    /** Step 2: Exact heading "ಕ್ವಿಜ್ ಆಯ್ಕೆ ಮಾಡಿ" with 6 exact subjects. */
    private void openSubjects() {
        ScrollView sv = new ScrollView(a);
        sv.setBackgroundColor(Ui.bgColor(a));
        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 12));

        // Keep Total Marks visible at the top too
        TextView marks = new TextView(a);
        marks.setText("★ " + ("Kannada".equals(selectedLang) ? "ಒಟ್ಟು ಅಂಕಗಳು: "
                : "Hindi".equals(selectedLang) ? "कुल अंक: " : "Total Marks: ") + totalMarks());
        marks.setTextColor(0xFFFFD54F);
        marks.setTextSize(Ui.textScale(a, 16));
        marks.setTypeface(null, Typeface.BOLD);
        marks.setPadding(0, 0, 0, Ui.dp(a, 8));
        content.addView(marks);

        TextView head = new TextView(a);
        String chooseHeading = "Kannada".equals(selectedLang) ? "ಕ್ವಿಜ್ ಆಯ್ಕೆ ಮಾಡಿ"
                : "Hindi".equals(selectedLang) ? "क्विज़ चुनें"
                : "Choose Quiz";
        head.setText(chooseHeading);
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(Ui.textScale(a, 22));
        head.setTypeface(null, Typeface.BOLD);
        head.setPadding(0, 0, 0, Ui.dp(a, 14));
        content.addView(head);

        int[] colors = {0xFF1565C0, 0xFF00695C, 0xFF2E7D32, 0xFF6A1B9A, 0xFFE65100, 0xFF37474F};
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 58));
        bp.bottomMargin = Ui.dp(a, 10);

        for (int i = 0; i < SUBJECTS.length; i++) {
            final String subj = SUBJECTS[i];
            int count = countFor(selectedLang, subj);
            Button b = Ui.styledButton(a, subjectLabel(subj) + "  (" + count + ")", colors[i], Color.WHITE, new Runnable() {
                public void run() { startQuiz(subj); }
            });
            b.setTextSize(Ui.textScale(a, 15));
            b.setContentDescription(subjectLabel(subj) + ", " + count + " questions");
            content.addView(b, bp);
        }

        Button langBack = Ui.styledButton(a, "🌐 " + Ui.t(a, "Change Language", "ಭಾಷೆ ಬದಲಿಸಿ"), 0xFF1E3A5F, Color.WHITE, new Runnable() {
            public void run() { open(); }
        });
        content.addView(langBack);

        sv.addView(content);
        FrameLayout root = Ui.wrapWithBottomRightClose(a, sv,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Quiz Master", "ಕ್ವಿಜ್ ಮಾಸ್ಟರ್ ಕ್ಲೋಸ್"),
                new Runnable() { public void run() { close(); a.showHome(); } });
        a.setContentView(root);
    }

    private int countFor(String lang, String subj) {
        try {
            return bank.getJSONObject(lang).getJSONArray(subj).length();
        } catch (Throwable e) {
            return 0;
        }
    }

    private void startQuiz(String subject) {
        selectedSubject = subject;
        items.clear();
        chosen.clear();
        idx = 0;
        try {
            JSONArray arr = bank.getJSONObject(selectedLang).getJSONArray(subject);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                JSONArray opts = obj.getJSONArray("o");
                String[] o = new String[opts.length()];
                for (int j = 0; j < opts.length(); j++) o[j] = opts.getString(j);
                items.add(new QItem(obj.getString("q"), o, obj.getInt("a"), obj.optString("e", "")));
            }
            Collections.shuffle(items);
        } catch (Throwable ignored) { }
        if (items.isEmpty()) {
            Ui.toast(a, Ui.t(a, "No questions available", "ಪ್ರಶ್ನೆಗಳು ಲಭ್ಯವಿಲ್ಲ"));
            openSubjects();
            return;
        }
        renderQuestion(true);
    }

    private void renderQuestion(boolean autoSpeak) {
        final QItem q = items.get(idx);
        final Integer picked = chosen.get(idx);

        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.bgColor(a));
        root.setFitsSystemWindows(true);

        // Persistent Top Score Bar
        LinearLayout top = new LinearLayout(a);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(Ui.cardColor(a));
        top.setPadding(Ui.dp(a, 14), Ui.dp(a, 10), Ui.dp(a, 14), Ui.dp(a, 10));

        TextView meta = new TextView(a);
        meta.setText(selectedSubject + "  ·  Q " + (idx + 1) + "/" + items.size());
        meta.setTextColor(0xFF4FC3F7);
        meta.setTextSize(Ui.textScale(a, 14));
        meta.setTypeface(null, Typeface.BOLD);
        top.addView(meta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView scoreBadge = new TextView(a);
        scoreBadge.setText("★ " + Ui.t(a, "Total Marks: ", "ಒಟ್ಟು ಅಂಕಗಳು: ") + totalMarks());
        scoreBadge.setTextColor(0xFFFFD54F);
        scoreBadge.setTextSize(Ui.textScale(a, 14));
        scoreBadge.setTypeface(null, Typeface.BOLD);
        scoreBadge.setBackground(Ui.roundStroke(0xFF1B2B44, 0xAAFFD54F, 1, 10, a));
        scoreBadge.setPadding(Ui.dp(a, 10), Ui.dp(a, 4), Ui.dp(a, 10), Ui.dp(a, 4));
        top.addView(scoreBadge);
        root.addView(top);

        // Swipeable Question + 4 Options Card
        ScrollView sv = new ScrollView(a);
        final GestureDetector swipe = new GestureDetector(a, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null || e2 == null) return false;
                float dx = e2.getX() - e1.getX();
                float dy = e2.getY() - e1.getY();
                if (Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > Ui.dp(a, 48)) {
                    if (dx < 0) goNext();
                    else goPrev();
                    return true;
                }
                return false;
            }
        });
        sv.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent ev) { swipe.onTouchEvent(ev); return false; }
        });

        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(Ui.dp(a, 14), Ui.dp(a, 14), Ui.dp(a, 14), Ui.dp(a, 10));

        TextView qText = new TextView(a);
        qText.setText((idx + 1) + ". " + q.question);
        qText.setTextColor(Ui.textColor(a));
        qText.setTextSize(Ui.textScale(a, 19));
        qText.setTypeface(null, Typeface.BOLD);
        qText.setBackground(Ui.roundStroke(Ui.cardColor(a), Ui.strokeColor(a), 1, 14, a));
        qText.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 14));
        qText.setLineSpacing(Ui.dp(a, 4), 1.05f);
        body.addView(qText);

        Button listenBtn = Ui.styledButton(a, "🔊 " + Ui.t(a, "Read Question & Options", "ಪ್ರಶ್ನೆ ಮತ್ತು ಆಯ್ಕೆಗಳನ್ನು ಓದಿ"),
                0xFF1E3A5F, 0xFF4FC3F7, new Runnable() {
                    public void run() { speakQuestion(q); }
                });
        LinearLayout.LayoutParams lbp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lbp.topMargin = Ui.dp(a, 8);
        lbp.bottomMargin = Ui.dp(a, 12);
        body.addView(listenBtn, lbp);

        String[] letters = {"A", "B", "C", "D"};
        for (int i = 0; i < q.options.length; i++) {
            final int optIdx = i;
            int bg = 0xFF152540;
            int txt = Color.WHITE;
            String prefix = letters[i] + ")  ";
            if (picked != null) {
                if (i == q.answerIndex) { bg = 0xFF2E7D32; prefix = "✓ " + prefix; }
                else if (i == picked) { bg = 0xFFC62828; prefix = "✕ " + prefix; }
            }
            Button opt = Ui.styledButton(a, prefix + q.options[i], bg, txt, new Runnable() {
                public void run() {
                    if (chosen.containsKey(idx)) return;
                    chosen.put(idx, optIdx);
                    boolean right = optIdx == q.answerIndex;
                    if (right) {
                        addMark();
                        Ui.playCorrectChime();
                        Ui.pulseVibrate(a, 40);
                    } else {
                        Ui.playWrongChime();
                        Ui.pulseVibrate(a, 120);
                    }
                    String fb = (right
                            ? Ui.t(a, "Correct! Plus 1 mark. ", "ಸರಿ ಉತ್ತರ! +1 ಅಂಕ. ")
                            : Ui.t(a, "Wrong! 0 marks. Correct answer is " + letters[q.answerIndex] + ", " + q.options[q.answerIndex] + ". ",
                                    "ತಪ್ಪು ಉತ್ತರ! 0 ಅಂಕ. ಸರಿ ಉತ್ತರ " + letters[q.answerIndex] + ", " + q.options[q.answerIndex] + ". "))
                            + q.explanation;
                    speak(fb);
                    renderQuestion(false);
                }
            });
            opt.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            opt.setTextSize(Ui.textScale(a, 16));
            opt.setContentDescription(letters[i] + ": " + q.options[i]);
            LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            op.bottomMargin = Ui.dp(a, 8);
            body.addView(opt, op);
        }

        if (picked != null) {
            boolean right = picked == q.answerIndex;
            LinearLayout expCard = new LinearLayout(a);
            expCard.setOrientation(LinearLayout.VERTICAL);
            expCard.setBackground(Ui.roundStroke(right ? 0xFF1B5E20 : 0xFF4E2020,
                    right ? 0xFF00E676 : 0xFFEF5350, 1, 12, a));
            expCard.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 12));
            TextView expHead = new TextView(a);
            expHead.setText(right
                    ? Ui.t(a, "✓ Correct! (+1 Mark)", "✓ ಸರಿ ಉತ್ತರ! (+1 ಅಂಕ)")
                    : Ui.t(a, "✕ Wrong (0 Marks) · Answer: " + letters[q.answerIndex],
                            "✕ ತಪ್ಪು ಉತ್ತರ (0 ಅಂಕ) · ಸರಿ: " + letters[q.answerIndex]));
            expHead.setTextColor(Color.WHITE);
            expHead.setTextSize(Ui.textScale(a, 15));
            expHead.setTypeface(null, Typeface.BOLD);
            expCard.addView(expHead);

            if (q.explanation.length() > 0) {
                TextView expBody = new TextView(a);
                expBody.setText(q.explanation);
                expBody.setTextColor(0xFFEEEEEE);
                expBody.setTextSize(Ui.textScale(a, 14));
                expBody.setPadding(0, Ui.dp(a, 4), 0, 0);
                expCard.addView(expBody);
            }
            LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ep.topMargin = Ui.dp(a, 6);
            body.addView(expCard, ep);
        }

        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom Bar: Previous Question, Subjects, Next Question, Close (Bottom Right!)
        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Ui.cardColor(a));
        bar.setPadding(Ui.dp(a, 8), Ui.dp(a, 8), Ui.dp(a, 10), Ui.dp(a, 10));
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        np.setMargins(Ui.dp(a, 2), 0, Ui.dp(a, 2), 0);

        Button prevBtn = Ui.styledButton(a, "◀ " + Ui.t(a, "Previous", "ಹಿಂದಿನ"), 0xFF37474F, Color.WHITE, new Runnable() {
            public void run() { goPrev(); }
        });
        prevBtn.setTextSize(12);
        bar.addView(prevBtn, np);

        Button subjBtn = Ui.styledButton(a, "☰ " + Ui.t(a, "Subjects", "ವಿಷಯ"), 0xFF1E3A5F, Color.WHITE, new Runnable() {
            public void run() { openSubjects(); }
        });
        subjBtn.setTextSize(12);
        bar.addView(subjBtn, np);

        Button nextBtn = Ui.styledButton(a, Ui.t(a, "Next", "ಮುಂದಿನ") + " ▶", 0xFF0288D1, Color.WHITE, new Runnable() {
            public void run() { goNext(); }
        });
        nextBtn.setTextSize(12);
        bar.addView(nextBtn, np);

        Button closeBtn = Ui.closeButton(a, "✕", Ui.t(a, "Close Quiz Master", "ಕ್ವಿಜ್ ಮಾಸ್ಟರ್ ಕ್ಲೋಸ್"),
                new Runnable() { public void run() { close(); a.showHome(); } });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.leftMargin = Ui.dp(a, 4);
        bar.addView(closeBtn, cp);
        root.addView(bar);

        a.setContentView(root);
        if (autoSpeak) speakQuestion(q);
    }

    private void speakQuestion(QItem q) {
        String[] letters = {"A", "B", "C", "D"};
        StringBuilder sb = new StringBuilder();
        sb.append(q.question).append(". ");
        for (int i = 0; i < q.options.length; i++) {
            sb.append(letters[i]).append(": ").append(q.options[i]).append(". ");
        }
        speak(sb.toString());
    }

    private void goPrev() {
        if (idx > 0) { idx--; renderQuestion(true); }
        else Ui.shortToast(a, Ui.t(a, "First question", "ಮೊದಲ ಪ್ರಶ್ನೆ"));
    }

    private void goNext() {
        if (idx + 1 < items.size()) { idx++; renderQuestion(true); }
        else Ui.shortToast(a, Ui.t(a, "Last question — tap Subjects to play more!", "ಕೊನೆಯ ಪ್ರಶ್ನೆ — ಬೇರೆ ವಿಷಯ ಆಯ್ಕೆಮಾಡಿ!"));
    }
}
