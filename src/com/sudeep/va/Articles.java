package com.sudeep.va;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Color;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.List;

/**
 * Link / Article Queue (Tech Vision v18):
 * - De-duplicated SQLite storage.
 * - Prominent "Clear All" (ಕ್ಲಿಯರ್ ಆಲ್) button that permanently wipes SQLite rows,
 *   related SharedPreferences, and cached article temp files, then speaks:
 *   "ಎಲ್ಲಾ ಲಿಂಕ್ ಮತ್ತು ಲೇಖನಗಳನ್ನು ಅಳಿಸಲಾಗಿದೆ" / "All links and articles have been cleared".
 */
class ArticleQueue {
    private final Main a;
    private final Tools tools;
    private int playingIndex = -1;
    private boolean playing;
    ArticleQueue(Main main, Tools t) { a = main; tools = t; }

    boolean addIfNew(String text, String label) {
        String t = text == null ? "" : text.trim();
        if (t.length() < 6) return false;
        return a.db.addArticle(t);
    }

    private void clearAllData() {
        playing = false;
        playingIndex = -1;
        // 1) Clear SQLite articles table
        try { a.db.clear("articles"); } catch (Throwable ignored) { }
        // 2) Clear related SharedPreferences keys
        try {
            a.prefs.edit()
                    .remove("own_text")
                    .remove("last_article")
                    .remove("article_queue")
                    .apply();
        } catch (Throwable ignored) { }
        // 3) Clear cached article temp audio/html files
        try {
            File cache = a.getCacheDir();
            if (cache != null && cache.exists()) {
                File[] files = cache.listFiles();
                if (files != null) {
                    for (File f : files) {
                        String n = f.getName();
                        if (n.startsWith("art_") || n.startsWith("article") || n.startsWith("part")) {
                            try { f.delete(); } catch (Throwable ignored) { }
                        }
                    }
                }
            }
        } catch (Throwable ignored) { }
        String msg = Ui.t(a,
                "All links and articles have been cleared.",
                "ಎಲ್ಲಾ ಲಿಂಕ್ ಮತ್ತು ಲೇಖನಗಳನ್ನು ಅಳಿಸಲಾಗಿದೆ.");
        Ui.toast(a, msg);
        Ui.speakAnnouncement(a, msg);
    }

    void open() {
        final List<Db.Row> list = a.db.list("articles", "text", "hash");
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 10));

        TextView info = new TextView(a);
        info.setText(list.size() + " " + Ui.t(a, "item(s) queued", "ಆರ್ಟಿಕಲ್/ಲಿಂಕ್‌ಗಳು ಇವೆ"));
        info.setTextSize(15);
        info.setPadding(0, 0, 0, Ui.dp(a, 8));
        box.addView(info);

        LinearLayout topRow = new LinearLayout(a);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp.setMargins(Ui.dp(a, 3), 0, Ui.dp(a, 3), Ui.dp(a, 8));

        Button playAll = Ui.styledButton(a, "▶ " + Ui.t(a, "Play All", "ಎಲ್ಲಾ ಓದು"), 0xFF0288D1, Color.WHITE, new Runnable() {
            public void run() {
                if (list.isEmpty()) {
                    Ui.shortToast(a, Ui.t(a, "Queue is empty", "ಪಟ್ಟಿ ಖಾಲಿಯಾಗಿದೆ"));
                    return;
                }
                playingIndex = list.size() - 1;
                playing = true;
                playOne(list);
            }
        });
        playAll.setContentDescription(Ui.t(a, "Play all queued articles", "ಎಲ್ಲಾ ಲೇಖನಗಳನ್ನು ಓದು"));
        topRow.addView(playAll, tp);

        final AlertDialog[] holder = new AlertDialog[1];
        Button clearAll = Ui.styledButton(a, "🗑 " + Ui.t(a, "Clear All", "ಕ್ಲಿಯರ್ ಆಲ್"), 0xFFC62828, Color.WHITE, new Runnable() {
            public void run() {
                if (list.isEmpty()) {
                    Ui.shortToast(a, Ui.t(a, "Already empty", "ಈಗಾಗಲೇ ಖಾಲಿಯಾಗಿದೆ"));
                    return;
                }
                new AlertDialog.Builder(a)
                        .setTitle(Ui.t(a, "Clear All Links & Articles?", "ಎಲ್ಲಾ ಲಿಂಕ್ & ಲೇಖನಗಳನ್ನು ಅಳಿಸುವುದೇ?"))
                        .setMessage(Ui.t(a,
                                "This permanently deletes all saved links, articles, and cached article files.",
                                "ಸೇವ್ ಆಗಿರುವ ಎಲ್ಲಾ ಲಿಂಕ್, ಲೇಖನಗಳು ಮತ್ತು ಕ್ಯಾಶ್ ಫೈಲ್‌ಗಳು ಪೂರ್ತಿಯಾಗಿ ಅಳಿಸಿಹೋಗುತ್ತವೆ."))
                        .setPositiveButton(Ui.t(a, "Clear All", "ಕ್ಲಿಯರ್ ಆಲ್"), new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int i) {
                                if (holder[0] != null) holder[0].dismiss();
                                clearAllData();
                                open(); // refresh fresh empty queue
                            }
                        })
                        .setNegativeButton(Ui.t(a, "Cancel", "ರದ್ದು"), null)
                        .show();
            }
        });
        clearAll.setContentDescription(Ui.t(a, "Clear all saved links and articles", "ಎಲ್ಲಾ ಲಿಂಕ್ ಮತ್ತು ಲೇಖನಗಳನ್ನು ಅಳಿಸಿ"));
        topRow.addView(clearAll, tp);
        box.addView(topRow);

        if (list.isEmpty()) {
            TextView empty = new TextView(a);
            empty.setText(Ui.t(a,
                    "No links or articles queued. Copy any link/text anywhere and reopen Tech Vision!",
                    "ಯಾವುದೇ ಲಿಂಕ್ ಅಥವಾ ಲೇಖನ ಇಲ್ಲ. ಯಾವುದಾದರೂ ಲಿಂಕ್/ಪಠ್ಯ ಕಾಪಿ ಮಾಡಿ Tech Vision ತೆರೆಯಿರಿ."));
            empty.setPadding(0, Ui.dp(a, 14), 0, Ui.dp(a, 14));
            box.addView(empty);
        } else {
            for (int i = 0; i < list.size(); i++) {
                final Db.Row row = list.get(i);
                String preview = row.a.length() > 70 ? row.a.substring(0, 70) + "..." : row.a;
                LinearLayout line = new LinearLayout(a);
                line.setOrientation(LinearLayout.HORIZONTAL);
                line.setPadding(0, Ui.dp(a, 3), 0, Ui.dp(a, 3));

                Button openBtn = Ui.styledButton(a, preview, 0xFF1E3A5F, Color.WHITE, new Runnable() {
                    public void run() {
                        if (holder[0] != null) holder[0].dismiss();
                        playing = false;
                        tools.readQueueItem(row.a);
                    }
                });
                openBtn.setTextSize(13);
                line.addView(openBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                Button delBtn = Ui.styledButton(a, "🗑", 0xFF4E342E, 0xFFFFCDD2, new Runnable() {
                    public void run() {
                        a.db.delete("articles", row.id);
                        if (holder[0] != null) holder[0].dismiss();
                        open();
                    }
                });
                delBtn.setContentDescription(Ui.t(a, "Delete article", "ಲೇಖನ ಅಳಿಸಿ"));
                LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                dp.leftMargin = Ui.dp(a, 4);
                line.addView(delBtn, dp);
                box.addView(line);
            }
        }

        ScrollView s = new ScrollView(a);
        s.addView(box);
        holder[0] = new AlertDialog.Builder(a)
                .setTitle(Ui.t(a, "Link or Article Queue", "ಲಿಂಕ್ ಅಥವಾ ಲೇಖನ ಪಟ್ಟಿ"))
                .setView(s)
                .setNegativeButton(Ui.t(a, "Close", "ಕ್ಲೋಸ್"), null)
                .show();
    }

    private void playOne(final List<Db.Row> list) {
        if (!playing || playingIndex < 0 || playingIndex >= list.size()) { playing = false; return; }
        final Db.Row row = list.get(playingIndex);
        tools.readQueueItem(row.a, new Runnable() {
            public void run() {
                if (playing) { playingIndex--; playOne(list); }
            }
        });
    }
}
