package com.sudeep.va;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Shared accessible helpers for Document Reader & OCR Viewer:
 *  - Script detection for mandatory target-language translation (all Indian languages)
 *  - Persistent Reading Layout settings: Paragraph / Line / Word (word-by-word TalkBack swipe)
 *  - Persistent PDF/document Bookmark storage
 *  - Accessible silent User Guide dialog (no auto-TTS)
 */
final class DocReaderHelper {
    static final String PREF_READING_LAYOUT = "doc_reading_layout";
    static final String PREF_BOOKMARKS = "doc_bookmarks";
    static final String LAYOUT_PARAGRAPH = "paragraph";
    static final String LAYOUT_LINE = "line";
    static final String LAYOUT_WORD = "word";

    private DocReaderHelper() {}

    static String getReadingLayout(Context c) {
        if (c == null) return LAYOUT_PARAGRAPH;
        String v = c.getSharedPreferences("va", Context.MODE_PRIVATE)
                .getString(PREF_READING_LAYOUT, LAYOUT_PARAGRAPH);
        if (LAYOUT_LINE.equals(v) || LAYOUT_WORD.equals(v)) return v;
        return LAYOUT_PARAGRAPH;
    }

    static void setReadingLayout(Context c, String layout) {
        if (c == null) return;
        String safe = (LAYOUT_LINE.equals(layout) || LAYOUT_WORD.equals(layout)) ? layout : LAYOUT_PARAGRAPH;
        c.getSharedPreferences("va", Context.MODE_PRIVATE).edit()
                .putString(PREF_READING_LAYOUT, safe)
                .apply();
    }

    static String layoutLabel(Context c, String mode) {
        String lang = Ui.appLanguage(c);
        if (LAYOUT_LINE.equals(mode)) return Ui.localizedString(c, R.string.doc_layout_line, lang);
        if (LAYOUT_WORD.equals(mode)) return Ui.localizedString(c, R.string.doc_layout_word, lang);
        return Ui.localizedString(c, R.string.doc_layout_paragraph, lang);
    }

    static void showLayoutSettings(final Activity a, final Runnable onChanged) {
        if (a == null || a.isFinishing()) return;
        final String appLang = Ui.appLanguage(a);
        final String[] modes = { LAYOUT_PARAGRAPH, LAYOUT_LINE, LAYOUT_WORD };
        final String[] labels = {
                Ui.localizedString(a, R.string.doc_layout_paragraph, appLang),
                Ui.localizedString(a, R.string.doc_layout_line, appLang),
                Ui.localizedString(a, R.string.doc_layout_word, appLang)
        };
        String current = getReadingLayout(a);
        int checked = 0;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i].equals(current)) { checked = i; break; }
        }
        new AlertDialog.Builder(a)
                .setTitle(Ui.localizedString(a, R.string.doc_layout_title, appLang))
                .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        setReadingLayout(a, modes[which]);
                        d.dismiss();
                        String msg = String.format(
                                Ui.localizedString(a, R.string.doc_layout_saved, appLang),
                                labels[which]);
                        Toast.makeText(a, msg, Toast.LENGTH_SHORT).show();
                        if (onChanged != null) onChanged.run();
                    }
                })
                .setNegativeButton(Ui.localizedString(a, R.string.error_close_btn, appLang), null)
                .show();
    }

    static boolean isBookmarked(Context c, String docId) {
        if (c == null || docId == null || docId.length() == 0) return false;
        try {
            String raw = c.getSharedPreferences("va", Context.MODE_PRIVATE).getString(PREF_BOOKMARKS, "{}");
            JSONObject obj = new JSONObject(raw);
            return obj.has(docId);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Toggles bookmark for the document. Returns true if now bookmarked, false if removed. */
    static boolean toggleBookmark(Context c, String docId, String title, int pageOneBased) {
        if (c == null || docId == null || docId.length() == 0) return false;
        SharedPreferences prefs = c.getSharedPreferences("va", Context.MODE_PRIVATE);
        String appLang = Ui.appLanguage(c);
        try {
            String raw = prefs.getString(PREF_BOOKMARKS, "{}");
            JSONObject obj = new JSONObject(raw);
            if (obj.has(docId)) {
                obj.remove(docId);
                prefs.edit().putString(PREF_BOOKMARKS, obj.toString()).apply();
                Toast.makeText(c, Ui.localizedString(c, R.string.doc_bookmark_removed, appLang), Toast.LENGTH_SHORT).show();
                return false;
            }
            JSONObject entry = new JSONObject()
                    .put("title", title == null ? "Document" : title)
                    .put("page", Math.max(1, pageOneBased))
                    .put("ts", System.currentTimeMillis());
            obj.put(docId, entry);
            prefs.edit().putString(PREF_BOOKMARKS, obj.toString()).apply();
            String msg = String.format(
                    Ui.localizedString(c, R.string.doc_bookmark_saved, appLang),
                    Integer.valueOf(Math.max(1, pageOneBased)));
            Toast.makeText(c, msg, Toast.LENGTH_SHORT).show();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static void showUserGuide(Activity a) {
        if (a == null || a.isFinishing()) return;
        String appLang = Ui.appLanguage(a);
        ScrollView sv = new ScrollView(a);
        TextView tv = new TextView(a);
        tv.setText(Ui.localizedString(a, R.string.doc_guide_body, appLang));
        tv.setTextColor(Color.WHITE);
        tv.setBackgroundColor(0xFF0E1726);
        tv.setTextSize(15.5f);
        tv.setLineSpacing(Ui.dp(a, 5), 1.05f);
        tv.setTextIsSelectable(true);
        tv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        int pad = Ui.dp(a, 16);
        tv.setPadding(pad, pad, pad, pad);
        sv.addView(tv);
        new AlertDialog.Builder(a)
                .setTitle(Ui.localizedString(a, R.string.doc_guide_title, appLang))
                .setView(sv)
                .setPositiveButton(Ui.localizedString(a, R.string.error_close_btn, appLang), null)
                .show();
    }

    /**
     * Checks whether text is already predominantly in the requested target language script.
     * Used to automatically translate English/other-script OCR results into Kannada/Hindi/etc.
     */
    static boolean matchesTargetScript(String text, String targetLang) {
        if (targetLang == null || targetLang.trim().length() == 0) return true;
        String lang = targetLang.trim().toLowerCase(Locale.US);
        if ("original".equals(lang)) return true;
        if (text == null || text.trim().length() < 8) return true;

        int letters = 0, latin = 0;
        int kn = 0, dev = 0, te = 0, ta = 0, ml = 0, bn = 0, gu = 0, pa = 0, or = 0, ur = 0;
        int maxScan = Math.min(text.length(), 1200);
        for (int i = 0; i < maxScan; i++) {
            char c = text.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) { latin++; letters++; }
            else if (c >= 0x0C80 && c <= 0x0CFF) { kn++; letters++; }
            else if (c >= 0x0900 && c <= 0x097F) { dev++; letters++; }
            else if (c >= 0x0C00 && c <= 0x0C7F) { te++; letters++; }
            else if (c >= 0x0B80 && c <= 0x0BFF) { ta++; letters++; }
            else if (c >= 0x0D00 && c <= 0x0D7F) { ml++; letters++; }
            else if (c >= 0x0980 && c <= 0x09FF) { bn++; letters++; }
            else if (c >= 0x0A80 && c <= 0x0AFF) { gu++; letters++; }
            else if (c >= 0x0A00 && c <= 0x0A7F) { pa++; letters++; }
            else if (c >= 0x0B00 && c <= 0x0B7F) { or++; letters++; }
            else if (c >= 0x0600 && c <= 0x06FF) { ur++; letters++; }
        }
        if (letters < 6) return true;

        if (lang.contains("kannada") || lang.equals("kn")) return kn >= Math.max(3, letters * 0.25);
        if (lang.contains("hindi") || lang.contains("marathi") || lang.equals("hi") || lang.equals("mr")) {
            return dev >= Math.max(3, letters * 0.25);
        }
        if (lang.contains("telugu") || lang.equals("te")) return te >= Math.max(3, letters * 0.25);
        if (lang.contains("tamil") || lang.equals("ta")) return ta >= Math.max(3, letters * 0.25);
        if (lang.contains("malayalam") || lang.equals("ml")) return ml >= Math.max(3, letters * 0.25);
        if (lang.contains("bengali") || lang.equals("bn")) return bn >= Math.max(3, letters * 0.25);
        if (lang.contains("gujarati") || lang.equals("gu")) return gu >= Math.max(3, letters * 0.25);
        if (lang.contains("punjabi") || lang.equals("pa")) return pa >= Math.max(3, letters * 0.25);
        if (lang.contains("odia") || lang.contains("oriya") || lang.equals("or")) return or >= Math.max(3, letters * 0.25);
        if (lang.contains("urdu") || lang.equals("ur")) return ur >= Math.max(3, letters * 0.25);
        if (lang.contains("english") || lang.equals("en")) return latin >= Math.max(3, letters * 0.45);
        return true;
    }

    static List<String> splitLinesForReading(String text) {
        List<String> out = new ArrayList<String>();
        if (text == null || text.trim().length() == 0) return out;
        String[] rawLines = text.replace("\r", "").split("\n+");
        for (String rl : rawLines) {
            String t = rl.trim();
            if (t.length() == 0) continue;
            if (t.length() <= 160) {
                out.add(t);
            } else {
                // Split very long lines gently at sentence punctuation for smooth line-by-line swipe
                String[] sents = t.split("(?<=[.!?।])\\s+");
                for (String s : sents) {
                    String st = s.trim();
                    if (st.length() > 0) out.add(st);
                }
            }
        }
        return out;
    }

    /**
     * Populates a LinearLayout with TalkBack/Jieshuo-focusable Paragraph, Line, or Word views.
     */
    static void populateLayout(Context c, LinearLayout container, String text, String mode,
                               int activeParaIdx, View.OnTouchListener gestureForwarder,
                               final Runnable onPauseOnTap) {
        if (c == null || container == null) return;
        container.removeAllViews();
        String clean = text == null ? "" : text.trim();
        if (clean.length() == 0) return;

        String appLang = Ui.appLanguage(c);
        int pad = Ui.dp(c, 10);

        if (LAYOUT_WORD.equals(mode)) {
            // Word-by-word accessible wrapping rows: each word is its own focusable TextView!
            int screenW = c.getResources().getDisplayMetrics().widthPixels - Ui.dp(c, 48);
            int maxRowW = Math.max(Ui.dp(c, 220), screenW);
            Paint measure = new Paint();
            measure.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16,
                    c.getResources().getDisplayMetrics()));
            int chipPadH = Ui.dp(c, 8);
            int chipPadV = Ui.dp(c, 6);
            int chipGap = Ui.dp(c, 6);

            String[] paras = clean.replace("\r", "").split("\n+");
            int wordCount = 0;
            for (String p : paras) {
                String[] words = p.trim().split("\\s+");
                LinearLayout row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rp.bottomMargin = Ui.dp(c, 6);
                int rowW = 0;

                for (String rawWord : words) {
                    final String w = rawWord.trim();
                    if (w.length() == 0) continue;
                    // Safety cap so gigantic 10k-word pages never freeze UI
                    if (wordCount++ >= 900) break;
                    int estW = (int) Math.ceil(measure.measureText(w)) + chipPadH * 2 + chipGap;
                    if (rowW > 0 && rowW + estW > maxRowW) {
                        container.addView(row, rp);
                        row = new LinearLayout(c);
                        row.setOrientation(LinearLayout.HORIZONTAL);
                        rp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        rp.bottomMargin = Ui.dp(c, 6);
                        rowW = 0;
                    }
                    TextView wTv = new TextView(c);
                    wTv.setText(w);
                    wTv.setTextColor(Color.WHITE);
                    wTv.setTextSize(16);
                    wTv.setFocusable(true);
                    wTv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                    wTv.setContentDescription(w);
                    wTv.setBackground(Ui.roundStroke(0xFF1A2940, 0x444FC3F7, 1, 6, c));
                    wTv.setPadding(chipPadH, chipPadV, chipPadH, chipPadV);
                    if (gestureForwarder != null) wTv.setOnTouchListener(gestureForwarder);
                    wTv.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) { if (onPauseOnTap != null) onPauseOnTap.run(); }
                    });
                    LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    wp.rightMargin = chipGap;
                    row.addView(wTv, wp);
                    rowW += estW;
                }
                if (row.getChildCount() > 0) container.addView(row, rp);
                if (wordCount >= 900) break;
            }
            return;
        }

        if (LAYOUT_LINE.equals(mode)) {
            List<String> lines = splitLinesForReading(clean);
            String fmt = Ui.localizedString(c, R.string.doc_line_cd, appLang);
            int total = lines.size();
            for (int i = 0; i < total; i++) {
                String ln = lines.get(i);
                TextView lTv = new TextView(c);
                lTv.setText(ln);
                lTv.setTextColor(Color.WHITE);
                lTv.setTextSize(16);
                lTv.setLineSpacing(Ui.dp(c, 3), 1.0f);
                lTv.setTextIsSelectable(true);
                lTv.setFocusable(true);
                lTv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                lTv.setBackground(Ui.roundStroke(0xFF152236, 0x334FC3F7, 1, 6, c));
                lTv.setPadding(pad, Ui.dp(c, 8), pad, Ui.dp(c, 8));
                try {
                    lTv.setContentDescription(String.format(fmt, Integer.valueOf(i + 1), Integer.valueOf(total), ln));
                } catch (Throwable ignored) {
                    lTv.setContentDescription(ln);
                }
                if (gestureForwarder != null) lTv.setOnTouchListener(gestureForwarder);
                lTv.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) { if (onPauseOnTap != null) onPauseOnTap.run(); }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin = Ui.dp(c, 6);
                container.addView(lTv, lp);
            }
            return;
        }

        // Default: Paragraph mode
        List<String> paras = Ui.splitParagraphs(clean);
        if (paras.isEmpty()) paras.add(clean);
        String fmt = Ui.localizedString(c, R.string.doc_para_cd, appLang);
        int total = paras.size();
        for (int i = 0; i < total; i++) {
            String pText = paras.get(i);
            TextView pTv = new TextView(c);
            pTv.setText(pText);
            pTv.setTextColor(Color.WHITE);
            pTv.setTextSize(16);
            pTv.setLineSpacing(Ui.dp(c, 4), 1.0f);
            pTv.setTextIsSelectable(true);
            pTv.setFocusable(true);
            pTv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            pTv.setBackground(Ui.roundStroke(i == activeParaIdx ? 0xFF1F3654 : 0xFF152030, 0x334FC3F7, 1, 8, c));
            pTv.setPadding(pad, pad, pad, pad);
            try {
                pTv.setContentDescription(String.format(fmt, Integer.valueOf(i + 1), Integer.valueOf(total), pText));
            } catch (Throwable ignored) {
                pTv.setContentDescription(pText);
            }
            if (gestureForwarder != null) pTv.setOnTouchListener(gestureForwarder);
            pTv.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { if (onPauseOnTap != null) onPauseOnTap.run(); }
            });
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pp.bottomMargin = Ui.dp(c, 8);
            container.addView(pTv, pp);
        }
    }
}
