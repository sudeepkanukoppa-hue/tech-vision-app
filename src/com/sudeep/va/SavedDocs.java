package com.sudeep.va;

import android.app.AlertDialog;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

/**
 * Saved Documents Hub (Document Saver) — Tech Vision v22.0:
 * Houses:
 *   1. Saved Articles (Links / Article Queue)
 *   2. Saved TXT Files (internal saved_txt + notes/*.txt)
 *   3. Live History (moved here from Home Screen!)
 *   4. Clipboard (auto-saved Voice Typing & Translate items with Read, Copy, Delete!)
 * Close button strictly at Bottom Right (Gravity.BOTTOM | Gravity.END).
 */
class SavedDocs {
    private final Main a;
    private final Tools tools;
    private final ArticleQueue queue;
    private final History history;

    SavedDocs(Main a, Tools tools, ArticleQueue queue, History history) {
        this.a = a;
        this.tools = tools;
        this.queue = queue;
        this.history = history;
    }

    void open() {
        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 14), Ui.dp(a, 14), Ui.dp(a, 14), Ui.dp(a, 8));

        TextView head = new TextView(a);
        head.setText("📂 " + Ui.t(a, "Document Saver", "ಡಾಕ್ಯುಮೆಂಟ್ ಸೇವರ್"));
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(Ui.textScale(a, 22));
        head.setTypeface(null, Typeface.BOLD);
        head.setPadding(0, 0, 0, Ui.dp(a, 6));
        content.addView(head);

        TextView sub = new TextView(a);
        sub.setText(Ui.t(a,
                "All your Articles, Saved TXT files, Live History & Clipboard (Voice Typing + Translations).",
                "ನಿಮ್ಮ ಎಲ್ಲಾ ಆರ್ಟಿಕಲ್‌ಗಳು, ಸೇವ್ ಮಾಡಿದ TXT ಫೈಲ್‌ಗಳು, ಲೈವ್ ಹಿಸ್ಟರಿ ಮತ್ತು ಕ್ಲಿಪ್‌ಬೋರ್ಡ್ ಇಲ್ಲಿವೆ."));
        sub.setTextColor(Ui.subTextColor(a));
        sub.setTextSize(13);
        sub.setPadding(0, 0, 0, Ui.dp(a, 14));
        content.addView(sub);

        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 60));
        bp.bottomMargin = Ui.dp(a, 10);

        Button artBtn = Ui.styledButton(a,
                "📰 " + Ui.t(a, "Saved Articles & Links (Clear All)", "ಆರ್ಟಿಕಲ್‌ಗಳು & ಲಿಂಕ್‌ಗಳು (Clear All)"),
                0xFF00695C, Color.WHITE, new Runnable() { public void run() { queue.open(); } });
        artBtn.setTextSize(15);
        content.addView(artBtn, bp);

        final List<File> txtFiles = collectSavedTxtFiles();
        Button txtBtn = Ui.styledButton(a,
                "📄 " + Ui.t(a, "Saved TXT Files (" + txtFiles.size() + ")", "ಸೇವ್ ಮಾಡಿದ TXT ಫೈಲ್‌ಗಳು (" + txtFiles.size() + ")"),
                0xFF1565C0, Color.WHITE, new Runnable() { public void run() { openTxtFiles(txtFiles); } });
        txtBtn.setTextSize(15);
        content.addView(txtBtn, bp);

        Button histBtn = Ui.styledButton(a,
                "🕘 " + Ui.t(a, "Live History", "ಲೈವ್ ಹಿಸ್ಟರಿ (Live History)"),
                0xFF4A148C, Color.WHITE, new Runnable() { public void run() { history.show(tools); } });
        histBtn.setTextSize(15);
        content.addView(histBtn, bp);

        int clipCount = ClipboardVault.list(a).size();
        Button clipBtn = Ui.styledButton(a,
                "📋 " + Ui.t(a, "Clipboard (" + clipCount + " — Voice & Translate)", "ಕ್ಲಿಪ್‌ಬೋರ್ಡ್ (" + clipCount + " — ವಾಯ್ಸ್ & ಟ್ರಾನ್ಸ್‌ಲೇಟ್)"),
                0xFFE65100, Color.WHITE, new Runnable() { public void run() { openClipboard(); } });
        clipBtn.setTextSize(15);
        content.addView(clipBtn, bp);

        ScrollView sv = new ScrollView(a);
        sv.addView(content);
        FrameLayout root = Ui.wrapWithBottomRightClose(a, sv,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Document Saver", "ಡಾಕ್ಯುಮೆಂಟ್ ಸೇವರ್ ಕ್ಲೋಸ್"),
                new Runnable() { public void run() { a.showHome(); } });
        a.setContentView(root);
    }

    private List<File> collectSavedTxtFiles() {
        List<File> out = new ArrayList<File>();
        collectTxtRec(new File(a.getFilesDir(), "saved_txt"), out);
        collectTxtRec(new File(a.getFilesDir(), "notes"), out);
        Collections.sort(out, new Comparator<File>() {
            public int compare(File f1, File f2) { return Long.compare(f2.lastModified(), f1.lastModified()); }
        });
        return out;
    }

    private void collectTxtRec(File dir, List<File> out) {
        if (dir == null || !dir.exists()) return;
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) collectTxtRec(f, out);
            else if (f.getName().toLowerCase(Locale.US).endsWith(".txt")) out.add(f);
        }
    }

    private void openTxtFiles(final List<File> files) {
        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 14), Ui.dp(a, 14), Ui.dp(a, 14), Ui.dp(a, 10));

        TextView head = new TextView(a);
        head.setText("📄 " + Ui.t(a, "Saved TXT Files", "ಸೇವ್ ಮಾಡಿದ TXT ಫೈಲ್‌ಗಳು"));
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(20);
        head.setTypeface(null, Typeface.BOLD);
        head.setPadding(0, 0, 0, Ui.dp(a, 10));
        content.addView(head);

        if (files.isEmpty()) {
            TextView empty = new TextView(a);
            empty.setText(Ui.t(a, "No saved TXT files yet.", "ಇನ್ನೂ ಯಾವುದೇ TXT ಫೈಲ್ ಸೇವ್ ಆಗಿಲ್ಲ."));
            empty.setTextColor(Ui.subTextColor(a));
            empty.setTextSize(15);
            content.addView(empty);
        } else {
            for (final File f : files) {
                LinearLayout row = new LinearLayout(a);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 4));

                Button openBtn = Ui.styledButton(a, f.getName(), 0xFF1E3A5F, Color.WHITE, new Runnable() {
                    public void run() {
                        try {
                            String txt = new String(Tools.bytes(new FileInputStream(f)), "UTF-8");
                            new OcrView(a, tools, f.getName(), txt);
                        } catch (Exception e) {
                            Ui.toast(a, "Error: " + e.getMessage());
                        }
                    }
                });
                openBtn.setTextSize(14);
                row.addView(openBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                Button delBtn = Ui.styledButton(a, "🗑", 0xFF8E2424, Color.WHITE, new Runnable() {
                    public void run() {
                        if (f.delete()) Ui.shortToast(a, Ui.t(a, "Deleted", "ಅಳಿಸಲಾಗಿದೆ"));
                        openTxtFiles(collectSavedTxtFiles());
                    }
                });
                LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(Ui.dp(a, 48), ViewGroup.LayoutParams.WRAP_CONTENT);
                dp.leftMargin = Ui.dp(a, 6);
                row.addView(delBtn, dp);
                content.addView(row);
            }
        }

        ScrollView sv = new ScrollView(a);
        sv.addView(content);
        FrameLayout root = Ui.wrapWithBottomRightClose(a, sv,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close TXT Files", "TXT ಫೈಲ್‌ಗಳು ಕ್ಲೋಸ್"),
                new Runnable() { public void run() { open(); } });
        a.setContentView(root);
    }

    void openClipboard() {
        final List<ClipboardVault.Entry> items = ClipboardVault.list(a);
        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 14), Ui.dp(a, 14), Ui.dp(a, 14), Ui.dp(a, 10));

        LinearLayout top = new LinearLayout(a);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView head = new TextView(a);
        head.setText("📋 " + Ui.t(a, "Clipboard Vault", "ಕ್ಲಿಪ್‌ಬೋರ್ಡ್"));
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(20);
        head.setTypeface(null, Typeface.BOLD);
        top.addView(head, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!items.isEmpty()) {
            Button clearBtn = Ui.styledButton(a, "🗑 " + Ui.t(a, "Clear All", "ಎಲ್ಲಾ ಅಳಿಸಿ"), 0xFFB71C1C, Color.WHITE, new Runnable() {
                public void run() {
                    ClipboardVault.clearAll(a);
                    Ui.shortToast(a, Ui.t(a, "Clipboard cleared", "ಕ್ಲಿಪ್‌ಬೋರ್ಡ್ ಕ್ಲಿಯರ್ ಆಗಿದೆ"));
                    openClipboard();
                }
            });
            clearBtn.setTextSize(12);
            top.addView(clearBtn);
        }
        content.addView(top);

        TextView sub = new TextView(a);
        sub.setText(Ui.t(a,
                "Voice Typing and Translated texts are saved here automatically.",
                "ವಾಯ್ಸ್ ಟೈಪಿಂಗ್ ಮತ್ತು ಅನುವಾದ ಮಾಡಿದ ಎಲ್ಲಾ ಟೆಕ್ಸ್ಟ್ ಇಲ್ಲಿ ತಾನಾಗಿಯೇ ಸೇವ್ ಆಗುತ್ತವೆ."));
        sub.setTextColor(Ui.subTextColor(a));
        sub.setTextSize(12);
        sub.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 10));
        content.addView(sub);

        if (items.isEmpty()) {
            TextView empty = new TextView(a);
            empty.setText(Ui.t(a, "Clipboard vault is empty.", "ಕ್ಲಿಪ್‌ಬೋರ್ಡ್ ಖಾಲಿಯಾಗಿದೆ."));
            empty.setTextColor(Ui.subTextColor(a));
            empty.setTextSize(15);
            content.addView(empty);
        } else {
            for (final ClipboardVault.Entry e : items) {
                LinearLayout card = new LinearLayout(a);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackground(Ui.roundStroke(0xFF142235, 0x444FC3F7, 1, 10, a));
                card.setPadding(Ui.dp(a, 10), Ui.dp(a, 8), Ui.dp(a, 10), Ui.dp(a, 8));

                TextView meta = new TextView(a);
                meta.setText("[" + e.source + "]  " + e.formattedTime());
                meta.setTextColor(0xFF81D4FA);
                meta.setTextSize(11);
                card.addView(meta);

                TextView body = new TextView(a);
                body.setText(e.text);
                body.setTextColor(Color.WHITE);
                body.setTextSize(15);
                body.setMaxLines(4);
                body.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 6));
                card.addView(body);

                LinearLayout btns = new LinearLayout(a);
                btns.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.setMargins(Ui.dp(a, 2), 0, Ui.dp(a, 2), 0);

                Button readBtn = Ui.styledButton(a, "🔊 " + Ui.t(a, "Read", "ಓದು"), 0xFF0277BD, Color.WHITE, new Runnable() {
                    public void run() { new OcrView(a, tools, e.source, e.text); }
                });
                readBtn.setTextSize(12);
                btns.addView(readBtn, lp);

                Button copyBtn = Ui.styledButton(a, "📋 " + Ui.t(a, "Copy", "ಕಾಪಿ"), 0xFF2E7D32, Color.WHITE, new Runnable() {
                    public void run() {
                        ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(ClipData.newPlainText("va", e.text));
                        Ui.shortToast(a, Ui.t(a, "Copied", "ಕಾಪಿ ಆಗಿದೆ"));
                    }
                });
                copyBtn.setTextSize(12);
                btns.addView(copyBtn, lp);

                Button delBtn = Ui.styledButton(a, "🗑 " + Ui.t(a, "Delete", "ಅಳಿಸಿ"), 0xFFB71C1C, Color.WHITE, new Runnable() {
                    public void run() {
                        ClipboardVault.delete(a, e.id);
                        openClipboard();
                    }
                });
                delBtn.setTextSize(12);
                btns.addView(delBtn, lp);

                card.addView(btns);
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                cp.bottomMargin = Ui.dp(a, 8);
                content.addView(card, cp);
            }
        }

        ScrollView sv = new ScrollView(a);
        sv.addView(content);
        FrameLayout root = Ui.wrapWithBottomRightClose(a, sv,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Clipboard", "ಕ್ಲಿಪ್‌ಬೋರ್ಡ್ ಕ್ಲೋಸ್"),
                new Runnable() { public void run() { open(); } });
        a.setContentView(root);
    }
}
