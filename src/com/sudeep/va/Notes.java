package com.sudeep.va;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.database.Cursor;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

/**
 * Notepad with:
 * - Built-in Voice Input button (VoiceTranscriber: beep -> Kannada/English/any language with punctuation -> pasted directly at cursor)
 * - Custom note name saved as real .txt file inside internal storage (getFilesDir()/notes/<folder>/<name>.txt)
 * - Folder management (+ New Folder) and Move Note (to another internal folder OR export via SAF)
 * - Voice recording attachment playback & transcription
 */
class Notes {
    private final Main a;
    private final Tools tools;
    private VoiceTranscriber transcriber;
    private MediaRecorder recorder;
    private File recordingTo;
    private MediaPlayer player;
    private String currentFolder = "General";

    Notes(Main main, Tools t) {
        this.a = main;
        this.tools = t;
    }

    private VoiceTranscriber vt() {
        if (transcriber == null) transcriber = new VoiceTranscriber(a);
        return transcriber;
    }

    private File notesRoot() {
        File d = new File(a.getFilesDir(), "notes");
        if (!d.exists()) d.mkdirs();
        return d;
    }
    private File folderDir(String folder) {
        String safe = Ui.sanitizeFileName(folder == null || folder.trim().length() == 0 ? "General" : folder);
        File d = new File(notesRoot(), safe);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private List<String> allFolders() {
        Set<String> set = new TreeSet<String>();
        set.add("General");
        File[] dirs = notesRoot().listFiles();
        if (dirs != null) {
            for (File f : dirs) if (f.isDirectory()) set.add(f.getName());
        }
        for (Db.NoteRow r : a.db.listNotes()) {
            if (r.folder != null && r.folder.trim().length() > 0) set.add(r.folder);
        }
        return new ArrayList<String>(set);
    }

    private File saveInternalTxt(String folder, String title, String content) {
        try {
            File dir = folderDir(folder);
            String base = Ui.sanitizeFileName(title);
            if (!base.toLowerCase().endsWith(".txt")) base += ".txt";
            File f = new File(dir, base);
            FileOutputStream fos = new FileOutputStream(f);
            fos.write(content.getBytes("UTF-8"));
            fos.flush();
            fos.close();
            return f;
        } catch (Exception e) {
            return null;
        }
    }

    private void deleteInternalTxt(String folder, String title) {
        if (title == null || title.trim().length() == 0) return;
        String base = Ui.sanitizeFileName(title);
        if (!base.toLowerCase().endsWith(".txt")) base += ".txt";
        File f = new File(folderDir(folder), base);
        if (f.exists()) f.delete();
    }

    void open() {
        final List<String> folders = allFolders();
        if (!folders.contains(currentFolder)) currentFolder = "General";
        final List<Db.NoteRow> all = a.db.listNotes();
        final List<Db.NoteRow> inFolder = new ArrayList<Db.NoteRow>();
        for (Db.NoteRow r : all) {
            String f = (r.folder == null || r.folder.length() == 0) ? "General" : r.folder;
            if (f.equals(currentFolder)) inFolder.add(r);
        }

        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 8));

        TextView head = new TextView(a);
        head.setText("📝 " + Ui.t(a, "Notepad", "ನೋಟ್‌ಪ್ಯಾಡ್") + " — " + currentFolder);
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(20);
        head.setTypeface(null, android.graphics.Typeface.BOLD);
        content.addView(head);

        // Top actions: + New note, Folder switcher, + New Folder
        LinearLayout topRow = new LinearLayout(a);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setPadding(0, Ui.dp(a, 8), 0, Ui.dp(a, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(Ui.dp(a, 2), 0, Ui.dp(a, 2), 0);

        topRow.addView(Ui.styledButton(a, "+ " + Ui.t(a, "New Note", "ಹೊಸ ನೋಟ್"), 0xFF2E7D32, Color.WHITE, new Runnable() {
            public void run() { editNote(null); }
        }), lp);

        topRow.addView(Ui.styledButton(a, "📁 " + Ui.t(a, "Folders", "ಫೋಲ್ಡರ್"), 0xFF1565C0, Color.WHITE, new Runnable() {
            public void run() { pickFolder(); }
        }), lp);

        topRow.addView(Ui.styledButton(a, "+ " + Ui.t(a, "Folder", "ಹೊಸ ಫೋಲ್ಡರ್"), 0xFF6A1B9A, Color.WHITE, new Runnable() {
            public void run() { createFolder(null); }
        }), lp);
        content.addView(topRow);

        ScrollView sv = new ScrollView(a);
        LinearLayout listBox = new LinearLayout(a);
        listBox.setOrientation(LinearLayout.VERTICAL);

        if (inFolder.isEmpty()) {
            TextView empty = new TextView(a);
            empty.setText(Ui.t(a, "No notes in this folder yet.", "ಈ ಫೋಲ್ಡರ್‌ನಲ್ಲಿ ಇನ್ನೂ ನೋಟ್‌ಗಳಿಲ್ಲ."));
            empty.setTextColor(0xFFB0BEC5);
            empty.setTextSize(15);
            empty.setPadding(Ui.dp(a, 6), Ui.dp(a, 16), Ui.dp(a, 6), Ui.dp(a, 16));
            listBox.addView(empty);
        } else {
            for (final Db.NoteRow row : inFolder) {
                String label = (row.title != null && row.title.trim().length() > 0)
                        ? row.title
                        : (row.text != null && row.text.length() > 0
                                ? (row.text.length() > 45 ? row.text.substring(0, 45) + "..." : row.text)
                                : Ui.t(a, "(Voice note)", "(ವಾಯ್ಸ್ ನೋಟ್)"));
                Button item = Ui.styledButton(a, "📄 " + label, 0xFF222C36, Color.WHITE, new Runnable() {
                    public void run() { openNote(row); }
                });
                item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                ip.bottomMargin = Ui.dp(a, 6);
                listBox.addView(item, ip);
            }
        }
        sv.addView(listBox);
        content.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout root = Ui.wrapWithBottomRightClose(a, content,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Notepad", "ನೋಟ್‌ಪ್ಯಾಡ್ ಕ್ಲೋಸ್"),
                new Runnable() {
                    public void run() {
                        if (transcriber != null) transcriber.cancel(null);
                        a.showHome();
                    }
                });
        a.setContentView(root);
    }

    private void pickFolder() {
        final List<String> folders = allFolders();
        final String[] arr = folders.toArray(new String[0]);
        new AlertDialog.Builder(a)
                .setTitle(Ui.t(a, "Select folder", "ಫೋಲ್ಡರ್ ಆಯ್ಕೆಮಾಡಿ"))
                .setItems(arr, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        currentFolder = arr[i];
                        open();
                    }
                })
                .setNegativeButton(Ui.t(a, "Close", "ಕ್ಲೋಸ್"), null)
                .show();
    }

    private void createFolder(final Runnable after) {
        final EditText input = new EditText(a);
        input.setHint(Ui.t(a, "Folder name", "ಫೋಲ್ಡರ್ ಹೆಸರು"));
        new AlertDialog.Builder(a)
                .setTitle(Ui.t(a, "New folder", "ಹೊಸ ಫೋಲ್ಡರ್"))
                .setView(input)
                .setPositiveButton(Ui.t(a, "Create", "ರಚಿಸಿ"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        String name = Ui.sanitizeFileName(input.getText().toString());
                        folderDir(name).mkdirs();
                        currentFolder = name;
                        Ui.shortToast(a, Ui.t(a, "Folder created: ", "ಫೋಲ್ಡರ್ ರಚನೆಯಾಗಿದೆ: ") + name);
                        if (after != null) after.run(); else open();
                    }
                })
                .setNegativeButton(Ui.t(a, "Cancel", "ರದ್ದು"), null)
                .show();
    }

    private void editNote(final Db.NoteRow existing) {
        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 6));

        final EditText titleInput = new EditText(a);
        titleInput.setHint(Ui.t(a, "Note name (e.g. ShoppingList)", "ನೋಟ್ ಹೆಸರು ಕೊಡಿ"));
        titleInput.setSingleLine(true);
        titleInput.setTextColor(Color.WHITE);
        titleInput.setHintTextColor(0xFF90A4AE);
        titleInput.setBackground(Ui.roundStroke(0xFF1A222B, 0x44FFFFFF, 1, 8, a));
        titleInput.setPadding(Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10));
        if (existing != null && existing.title != null) titleInput.setText(existing.title);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.bottomMargin = Ui.dp(a, 8);
        content.addView(titleInput, tp);

        final EditText bodyInput = new EditText(a);
        bodyInput.setHint(Ui.t(a, "Type here, or tap Voice Input below...", "ಇಲ್ಲಿ ಟೈಪ್ ಮಾಡಿ, ಅಥವಾ ಕೆಳಗಿನ ವಾಯ್ಸ್ ಇನ್ಪುಟ್ ಬಟನ್ ಒತ್ತಿ..."));
        bodyInput.setGravity(Gravity.TOP | Gravity.START);
        bodyInput.setTextColor(Color.WHITE);
        bodyInput.setHintTextColor(0xFF90A4AE);
        bodyInput.setTextSize(17);
        bodyInput.setBackground(Ui.roundStroke(0xFF1A222B, 0x44FFFFFF, 1, 8, a));
        bodyInput.setPadding(Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12));
        if (existing != null && existing.text != null) bodyInput.setText(existing.text);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        bp.bottomMargin = Ui.dp(a, 8);
        content.addView(bodyInput, bp);

        // Action row: Voice Input button (with punctuation!), Record Audio, Save
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rp.setMargins(Ui.dp(a, 2), 0, Ui.dp(a, 2), 0);

        final Button voiceBtn = Ui.styledButton(a, "🎤 " + Ui.t(a, "Voice Input", "ವಾಯ್ಸ್ ಇನ್ಪುಟ್"), 0xFF4A148C, Color.WHITE, null);
        final VoiceTranscriber.Listener vListener = new VoiceTranscriber.Listener() {
            public void onRecordingStarted() {
                voiceBtn.setBackground(Ui.round(0xFFC62828, 10, a));
                voiceBtn.setText("■ " + Ui.t(a, "Stop", "ನಿಲ್ಲಿಸಿ"));
                Ui.shortToast(a, Ui.t(a, "Speak now (Kannada / English)", "ಈಗ ಮಾತನಾಡಿ (ಕನ್ನಡ / ಇಂಗ್ಲಿಷ್)"));
            }
            public void onTranscribing() {
                voiceBtn.setBackground(Ui.round(0xFFEF6C00, 10, a));
                voiceBtn.setText("... " + Ui.t(a, "Wait", "ಕಾಯಿರಿ"));
            }
            public void onResult(String text) {
                ClipboardVault.save(a, "Voice", text);
                voiceBtn.setBackground(Ui.round(0xFF4A148C, 10, a));
                voiceBtn.setText("🎤 " + Ui.t(a, "Voice Input", "ವಾಯ್ಸ್ ಇನ್ಪುಟ್"));
                int start = Math.max(0, bodyInput.getSelectionStart());
                int end = Math.max(0, bodyInput.getSelectionEnd());
                String cur = bodyInput.getText().toString();
                String prefix = (start > 0 && cur.charAt(start - 1) != ' ' && cur.charAt(start - 1) != '\n') ? " " : "";
                bodyInput.getText().replace(Math.min(start, end), Math.max(start, end), prefix + text);
                Ui.shortToast(a, Ui.t(a, "Inserted with punctuation", "ಪಂಕ್ಚುವೇಷನ್ ಜೊತೆ ಪೇಸ್ಟ್ ಆಗಿದೆ"));
            }
            public void onError(String message) {
                voiceBtn.setBackground(Ui.round(0xFF4A148C, 10, a));
                voiceBtn.setText("🎤 " + Ui.t(a, "Voice Input", "ವಾಯ್ಸ್ ಇನ್ಪುಟ್"));
                Ui.toast(a, message);
            }
            public void onCancelled() {
                voiceBtn.setBackground(Ui.round(0xFF4A148C, 10, a));
                voiceBtn.setText("🎤 " + Ui.t(a, "Voice Input", "ವಾಯ್ಸ್ ಇನ್ಪುಟ್"));
            }
        };
        voiceBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (vt().isRecording()) vt().stopAndTranscribe(vListener);
                else if (vt().isBusy()) vt().cancel(vListener);
                else vt().start(vListener);
            }
        });
        row.addView(voiceBtn, rp);

        row.addView(Ui.styledButton(a, "🎙 " + Ui.t(a, "Audio", "ರೆಕಾರ್ಡ್"), 0xFF00695C, Color.WHITE, new Runnable() {
            public void run() { recordVoiceNote(titleInput.getText().toString().trim(), bodyInput.getText().toString()); }
        }), rp);

        row.addView(Ui.styledButton(a, "💾 " + Ui.t(a, "Save", "ಸೇವ್"), 0xFF2E7D32, Color.WHITE, new Runnable() {
            public void run() {
                String title = titleInput.getText().toString().trim();
                String text = bodyInput.getText().toString().trim();
                if (title.length() == 0 && text.length() == 0) {
                    Ui.shortToast(a, Ui.t(a, "Enter a note first", "ಮೊದಲು ನೋಟ್ ಬರೆಯಿರಿ"));
                    return;
                }
                if (title.length() == 0) {
                    title = "Note_" + System.currentTimeMillis();
                }
                String folder = existing != null && existing.folder != null ? existing.folder : currentFolder;
                if (existing != null) {
                    if (!title.equals(existing.title)) deleteInternalTxt(folder, existing.title);
                    a.db.updateNote(existing.id, title, folder, text);
                } else {
                    a.db.addNote(title, folder, text, "");
                }
                File f = saveInternalTxt(folder, title, text);
                Ui.toast(a, Ui.t(a,
                        "Saved in " + folder + "/" + (f != null ? f.getName() : title),
                        folder + " ಫೋಲ್ಡರ್‌ನಲ್ಲಿ ಸೇವ್ ಆಗಿದೆ: " + title));
                open();
            }
        }), rp);
        content.addView(row);

        FrameLayout root = Ui.wrapWithBottomRightClose(a, content,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close editor", "ಎಡಿಟರ್ ಕ್ಲೋಸ್"),
                new Runnable() {
                    public void run() { if (transcriber != null) transcriber.cancel(vListener); open(); }
                });
        a.setContentView(root);
    }

    private void openNote(final Db.NoteRow row) {
        final String folder = (row.folder == null || row.folder.length() == 0) ? "General" : row.folder;
        final String title = (row.title == null || row.title.length() == 0) ? "Note_" + row.id : row.title;
        final String audioName = row.audio == null ? "" : row.audio;

        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 6));

        TextView head = new TextView(a);
        head.setText(title + "  [" + folder + "]");
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(19);
        head.setTypeface(null, android.graphics.Typeface.BOLD);
        content.addView(head);

        ScrollView sv = new ScrollView(a);
        sv.setBackground(Ui.roundStroke(0xFF1A222B, 0x33FFFFFF, 1, 10, a));
        TextView body = new TextView(a);
        body.setText(row.text != null && row.text.length() > 0 ? row.text : Ui.t(a, "(voice note)", "(ವಾಯ್ಸ್ ನೋಟ್)"));
        body.setTextColor(Color.WHITE);
        body.setTextSize(17);
        body.setTextIsSelectable(true);
        body.setPadding(Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12));
        sv.addView(body);
        LinearLayout.LayoutParams svp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        svp.setMargins(0, Ui.dp(a, 8), 0, Ui.dp(a, 8));
        content.addView(sv, svp);

        LinearLayout row1 = new LinearLayout(a);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(Ui.dp(a, 2), 0, Ui.dp(a, 2), 0);

        row1.addView(Ui.styledButton(a, "✏ " + Ui.t(a, "Edit", "ಎಡಿಟ್"), 0xFF0277BD, Color.WHITE, new Runnable() {
            public void run() { editNote(row); }
        }), lp);

        row1.addView(Ui.styledButton(a, "📂 " + Ui.t(a, "Move", "ಮೂವ್"), 0xFFEF6C00, Color.WHITE, new Runnable() {
            public void run() { moveNoteDialog(row, title, folder); }
        }), lp);

        row1.addView(Ui.styledButton(a, "🗑 " + Ui.t(a, "Delete", "ಅಳಿಸಿ"), 0xFFC62828, Color.WHITE, new Runnable() {
            public void run() {
                if (audioName.length() > 0) new File(a.getFilesDir(), audioName).delete();
                deleteInternalTxt(folder, title);
                a.db.delete("notes", row.id);
                Ui.shortToast(a, Ui.t(a, "Deleted", "ಅಳಿಸಲಾಗಿದೆ"));
                open();
            }
        }), lp);
        content.addView(row1);

        LinearLayout row2 = new LinearLayout(a);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, Ui.dp(a, 6), 0, 0);

        row2.addView(Ui.styledButton(a, "💾 " + Ui.t(a, "Save TXT", "TXT ಸೇವ್"), 0xFF6A1B9A, Color.WHITE, new Runnable() {
            public void run() { Ui.saveTxtWithSaf(a, title + ".txt", row.text == null ? "" : row.text); }
        }), lp);

        row2.addView(Ui.styledButton(a, "🔊 " + Ui.t(a, "Save Audio", "ಆಡಿಯೋ ಸೇವ್"), 0xFF00695C, Color.WHITE, new Runnable() {
            public void run() {
                String txt = row.text == null ? "" : row.text.trim();
                if (txt.length() == 0) {
                    Ui.shortToast(a, Ui.t(a, "No text to convert to audio", "ಆಡಿಯೋ ಮಾಡಲು ಟೆಕ್ಸ್ಟ್ ಇಲ್ಲ"));
                    return;
                }
                Ui.synthesizeAndSaveAudio(a, txt, title, null);
            }
        }), lp);

        if (audioName.length() > 0) {
            final File f = new File(a.getFilesDir(), audioName);
            row2.addView(Ui.styledButton(a, "▶ " + Ui.t(a, "Play", "ಕೇಳಿ"), 0xFF2E7D32, Color.WHITE, new Runnable() {
                public void run() {
                    try {
                        if (player != null) player.release();
                        player = new MediaPlayer();
                        player.setDataSource(f.getPath());
                        player.prepare();
                        player.start();
                    } catch (Exception e) { Ui.toast(a, "Cannot play: " + e.getMessage()); }
                }
            }), lp);
        }
        content.addView(row2);

        FrameLayout root = Ui.wrapWithBottomRightClose(a, content,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Back to notes", "ನೋಟ್ಸ್‌ಗೆ ಹಿಂತಿರುಗಿ"),
                new Runnable() { public void run() { open(); } });
        a.setContentView(root);
    }

    private void moveNoteDialog(final Db.NoteRow row, final String title, final String oldFolder) {
        final List<String> folders = allFolders();
        final List<String> options = new ArrayList<String>(folders);
        options.add("+ " + Ui.t(a, "New internal folder...", "ಹೊಸ ಫೋಲ್ಡರ್..."));
        options.add("↗ " + Ui.t(a, "Move / Export to phone storage (SAF)", "ಫೋನ್ ಸ್ಟೋರೇಜ್‌ಗೆ ಮೂವ್ ಮಾಡಿ"));
        final String[] arr = options.toArray(new String[0]);

        new AlertDialog.Builder(a)
                .setTitle(Ui.t(a, "Move note", "ನೋಟ್ ಮೂವ್ ಮಾಡಿ"))
                .setItems(arr, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        if (i < folders.size()) {
                            String dest = folders.get(i);
                            if (dest.equals(oldFolder)) { open(); return; }
                            deleteInternalTxt(oldFolder, title);
                            saveInternalTxt(dest, title, row.text == null ? "" : row.text);
                            a.db.updateNote(row.id, title, dest, row.text == null ? "" : row.text);
                            currentFolder = dest;
                            Ui.toast(a, Ui.t(a, "Moved to " + dest, dest + " ಫೋಲ್ಡರ್‌ಗೆ ಮೂವ್ ಆಗಿದೆ"));
                            open();
                        } else if (i == folders.size()) {
                            createFolder(new Runnable() {
                                public void run() {
                                    deleteInternalTxt(oldFolder, title);
                                    saveInternalTxt(currentFolder, title, row.text == null ? "" : row.text);
                                    a.db.updateNote(row.id, title, currentFolder, row.text == null ? "" : row.text);
                                    open();
                                }
                            });
                        } else {
                            Ui.saveTxtWithSaf(a, title + ".txt", row.text == null ? "" : row.text);
                        }
                    }
                })
                .setNegativeButton(Ui.t(a, "Cancel", "ರದ್ದು"), null)
                .show();
    }

    private void recordVoiceNote(final String title, final String existingText) {
        if (a.checkSelfPermission("android.permission.RECORD_AUDIO") != 0) {
            a.requestPermissions(new String[]{"android.permission.RECORD_AUDIO"}, 1);
            return;
        }
        recordingTo = new File(a.getFilesDir(), "note_" + System.currentTimeMillis() + ".aac");
        recorder = Ui.makeMediaRecorder(a);
        try {
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setOutputFile(recordingTo.getPath());
            recorder.prepare();
            Ui.playVoiceStartChime(null);
            recorder.start();
        } catch (Exception e) {
            recorder.release();
            recorder = null;
            Ui.toast(a, "Cannot record: " + e.getMessage());
            return;
        }
        new AlertDialog.Builder(a)
                .setTitle(Ui.t(a, "Recording voice note...", "ವಾಯ್ಸ್ ನೋಟ್ ರೆಕಾರ್ಡ್ ಆಗುತ್ತಿದೆ..."))
                .setCancelable(false)
                .setPositiveButton(Ui.t(a, "Stop and save", "ನಿಲ್ಲಿಸಿ ಮತ್ತು ಸೇವ್"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        Ui.playVoiceEndChime(null);
                        try { recorder.stop(); } catch (Exception ignored) { }
                        recorder.release();
                        recorder = null;
                        String finalTitle = title.length() > 0 ? title : "Voice_" + System.currentTimeMillis();
                        a.db.addNote(finalTitle, currentFolder, existingText, recordingTo.getName());
                        if (existingText != null && existingText.trim().length() > 0) {
                            saveInternalTxt(currentFolder, finalTitle, existingText);
                        }
                        open();
                    }
                })
                .setNegativeButton(Ui.t(a, "Cancel", "ರದ್ದು"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        Ui.playVoiceEndChime(null);
                        try { recorder.stop(); } catch (Exception ignored) { }
                        recorder.release();
                        recorder = null;
                        recordingTo.delete();
                    }
                }).show();
    }
}
