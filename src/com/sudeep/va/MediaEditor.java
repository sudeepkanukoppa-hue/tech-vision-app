package com.sudeep.va;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.*;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * Standalone Audio Video Editor (exact port of requested Lua operations).
 * - All 6 operations via pure Android MediaExtractor + MediaMuxer:
 *     0: Extract Audio (.m4a)
 *     1: Cut (.mp4 / .m4a with Start/End ms picker)
 *     2: Trim (.mp4 / .m4a with Start/End ms picker)
 *     3: Silent Video (.mp4, video track only)
 *     4: Mix / Merge (.mp4 / .m4a, sequential concat of primary + secondary)
 *     5: Change Audio (.mp4, replaces video audio track with secondary audio)
 * - Smart previews: PLAY FROM START (10s), PLAY FROM END (10s before end), PLAY PREVIEW
 * - Saves safely via Scoped Storage (Downloads/TechVision/) on Android 12–17+
 * - Clean neutral UI: NO third-party developer name, NO remote auto-update URLs, NO plugin paths, NO join link
 * - Close button strictly at Bottom Right (Gravity.BOTTOM | Gravity.END)
 */
class MediaEditor {
    static final int REQ_PICK_MEDIA = 10101;
    private static final String PREF_NAME = "va_media_editor";

    private final Main a;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;

    private Uri primaryUri, secondaryUri;
    private String primaryName, secondaryName;
    private int primaryDurationMs;
    private boolean isPrimaryPicking;

    private MediaPlayer previewPlayer;
    private MediaPlayer secondaryPlayer;
    private boolean isPreviewing, isPlaying;
    private int activePreviewMode; // 0: none, 1: start segment, 2: end segment
    private int currentOp;

    private TextView primaryFileTV, secondaryFileTV;
    private LinearLayout dynamicLayout, previewContainer;
    private Button previewBtn, playStartBtn, playEndBtn, startTimeBtn, endTimeBtn;
    private Runnable checkTimeRunnable, limitCheckRunnable;

    // Lazy constructor — never call Context methods before open()
    MediaEditor(Main main) {
        this.a = main;
    }

    void open() {
        stopPreview();
        prefs = a.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);

        ScrollView scroll = new ScrollView(a);
        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 10));

        TextView heading = new TextView(a);
        heading.setText("Audio Video Editor");
        heading.setTextSize(22);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(0xFF4FC3F7);
        heading.setGravity(Gravity.CENTER);
        heading.setPadding(0, 0, 0, Ui.dp(a, 12));
        content.addView(heading);

        Button btnPickPrimary = Ui.styledButton(a, "SELECT MEDIA (AUDIO/VIDEO)", 0xFFEF6C00, Color.WHITE, new Runnable() {
            public void run() { openFilePicker(false); }
        });
        content.addView(btnPickPrimary, matchWrap(0, 6));

        primaryFileTV = new TextView(a);
        primaryFileTV.setText(primaryName != null ? "Primary: " + primaryName : "No primary media selected");
        primaryFileTV.setGravity(Gravity.CENTER);
        primaryFileTV.setTextColor(Color.WHITE);
        primaryFileTV.setTextSize(14);
        primaryFileTV.setBackground(Ui.roundStroke(0xFF1A222B, 0x33FFFFFF, 1, 8, a));
        primaryFileTV.setPadding(Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10));
        content.addView(primaryFileTV, matchWrap(0, 10));

        TextView opLabel = new TextView(a);
        opLabel.setText("Select Operation:");
        opLabel.setTextColor(0xFFCFD8DC);
        opLabel.setTextSize(15);
        content.addView(opLabel);

        Spinner spinner = new Spinner(a);
        spinner.setBackground(Ui.roundStroke(0xFF1A222B, 0x44FFFFFF, 1, 8, a));
        String[] ops = {"Extract Audio", "Cut", "Trim", "Silent Video", "Mix / Merge", "Change Audio"};
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(a, android.R.layout.simple_spinner_item, ops) {
            @Override public View getView(int pos, View v, ViewGroup p) {
                View r = super.getView(pos, v, p);
                if (r instanceof TextView) { ((TextView) r).setTextColor(Color.WHITE); ((TextView) r).setTextSize(16); }
                return r;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                updateDynamicControls(position);
            }
            public void onNothingSelected(AdapterView<?> parent) { }
        });
        content.addView(spinner, matchWrap(4, 10));

        dynamicLayout = new LinearLayout(a);
        dynamicLayout.setOrientation(LinearLayout.VERTICAL);
        content.addView(dynamicLayout);

        previewContainer = new LinearLayout(a);
        previewContainer.setOrientation(LinearLayout.VERTICAL);
        previewContainer.setPadding(0, Ui.dp(a, 6), 0, Ui.dp(a, 8));
        content.addView(previewContainer);

        content.addView(Ui.styledButton(a, "START PROCESS", 0xFF2E7D32, Color.WHITE, new Runnable() {
            public void run() { executeOperation(); }
        }), matchWrap(6, 8));

        content.addView(Ui.styledButton(a, "HOW TO USE", 0xFF455A64, Color.WHITE, new Runnable() {
            public void run() {
                new AlertDialog.Builder(a)
                        .setTitle("How To Use")
                        .setMessage("1. Select primary media using the select button.\n"
                                + "2. Choose desired operation from the dropdown.\n"
                                + "3. For Cut/Trim, set Start & End times (optional preview available).\n"
                                + "4. For Mix/Merge or Change Audio, select second media.\n"
                                + "5. Tap 'START PROCESS' to save into Downloads/TechVision.")
                        .setPositiveButton("OK", null)
                        .show();
            }
        }), matchWrap(2, 8));

        scroll.addView(content);

        FrameLayout root = Ui.wrapWithBottomRightClose(a, scroll,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Audio Video Editor", "ಆಡಿಯೋ ವಿಡಿಯೋ ಎಡಿಟರ್ ಕ್ಲೋಸ್"),
                new Runnable() {
                    public void run() {
                        stopPreview();
                        a.showHome();
                    }
                });
        a.setContentView(root);

        updateDynamicControls(currentOp);
        checkPendingCompletionDialog();
    }

    private LinearLayout.LayoutParams matchWrap(int topDp, int bottomDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(a, topDp);
        lp.bottomMargin = Ui.dp(a, bottomDp);
        return lp;
    }

    private void openFilePicker(boolean isSecondary) {
        isPrimaryPicking = !isSecondary;
        try {
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "video/*"});
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            a.startActivityForResult(intent, REQ_PICK_MEDIA);
        } catch (Throwable e) {
            Toast.makeText(a, "Failed to open file picker.", Toast.LENGTH_LONG).show();
        }
    }

    void onActivityResult(int resultCode, Intent data) {
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        String name = getDisplayName(uri);
        if (isPrimaryPicking) {
            primaryUri = uri;
            primaryName = name;
            primaryDurationMs = getMediaDuration(uri);
            if (primaryFileTV != null) primaryFileTV.setText("Primary: " + name);
            if (currentOp == 1 || currentOp == 2) updateDynamicControls(currentOp);
        } else {
            secondaryUri = uri;
            secondaryName = name;
            if (secondaryFileTV != null) secondaryFileTV.setText("Secondary: " + name);
        }
    }

    private String getDisplayName(Uri uri) {
        try {
            if ("content".equals(uri.getScheme())) {
                Cursor c = a.getContentResolver().query(uri, null, null, null, null);
                if (c != null) {
                    try {
                        if (c.moveToFirst()) {
                            int idx = c.getColumnIndex("_display_name");
                            if (idx != -1) return c.getString(idx);
                        }
                    } finally {
                        c.close();
                    }
                }
            }
        } catch (Throwable ignored) { }
        String p = uri.getPath();
        if (p != null) {
            int slash = p.lastIndexOf('/');
            return slash >= 0 ? p.substring(slash + 1) : p;
        }
        return "Unknown Media";
    }

    private int getMediaDuration(Uri uri) {
        MediaPlayer mp = null;
        try {
            mp = new MediaPlayer();
            mp.setDataSource(a, uri);
            mp.prepare();
            return mp.getDuration();
        } catch (Throwable e) {
            return 0;
        } finally {
            if (mp != null) try { mp.release(); } catch (Throwable ignored) { }
        }
    }

    private static String formatDurationMs(int ms) {
        if (ms <= 0) return "00:00.000";
        int totalSec = ms / 1000;
        return String.format(Locale.US, "%02d:%02d.%03d", totalSec / 60, totalSec % 60, ms % 1000);
    }

    private static long parseTimeMs(String str) {
        if (str == null) return 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+):(\\d+)\\.(\\d+)").matcher(str);
        if (m.find()) {
            long min = Long.parseLong(m.group(1));
            long sec = Long.parseLong(m.group(2));
            long ms = Long.parseLong(m.group(3));
            return (min * 60L + sec) * 1000L + ms;
        }
        return 0;
    }

    private void updateDynamicControls(int position) {
        currentOp = position;
        if (dynamicLayout == null || previewContainer == null) return;
        dynamicLayout.removeAllViews();
        previewContainer.removeAllViews();
        startTimeBtn = null;
        endTimeBtn = null;
        playStartBtn = null;
        playEndBtn = null;
        previewBtn = null;
        secondaryFileTV = null;

        if (position == 1 || position == 2) {
            TextView desc = new TextView(a);
            desc.setText("Select exact Start and End time:");
            desc.setTextColor(0xFFCFD8DC);
            dynamicLayout.addView(desc);

            TextView durTV = new TextView(a);
            durTV.setText("Total Duration: " + formatDurationMs(primaryDurationMs));
            durTV.setTextColor(0xFF4DB6AC);
            durTV.setTextSize(14);
            durTV.setTypeface(null, Typeface.BOLD);
            durTV.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 8));
            dynamicLayout.addView(durTV);

            startTimeBtn = Ui.styledButton(a, "Start Time: Not Set", 0xFF0288D1, Color.WHITE, new Runnable() {
                public void run() { showTimePicker(true); }
            });
            dynamicLayout.addView(startTimeBtn, matchWrap(2, 6));

            endTimeBtn = Ui.styledButton(a, "End Time: Not Set", 0xFF0288D1, Color.WHITE, new Runnable() {
                public void run() { showTimePicker(false); }
            });
            dynamicLayout.addView(endTimeBtn, matchWrap(2, 6));

            playStartBtn = Ui.styledButton(a, "PLAY FROM START", 0xFF388E3C, Color.WHITE, new Runnable() {
                public void run() { playSegment(true); }
            });
            previewContainer.addView(playStartBtn, matchWrap(2, 6));

            playEndBtn = Ui.styledButton(a, "PLAY FROM END", 0xFF388E3C, Color.WHITE, new Runnable() {
                public void run() { playSegment(false); }
            });
            previewContainer.addView(playEndBtn, matchWrap(2, 6));
        } else if (position == 4 || position == 5) {
            dynamicLayout.addView(Ui.styledButton(a, "SELECT SECOND MEDIA (AUDIO/VIDEO)", 0xFF7B1FA2, Color.WHITE, new Runnable() {
                public void run() { openFilePicker(true); }
            }), matchWrap(2, 6));

            secondaryFileTV = new TextView(a);
            secondaryFileTV.setText(secondaryName != null ? "Secondary: " + secondaryName : "No second media selected");
            secondaryFileTV.setTextColor(Color.WHITE);
            secondaryFileTV.setBackground(Ui.roundStroke(0xFF1A222B, 0x33FFFFFF, 1, 8, a));
            secondaryFileTV.setPadding(Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10));
            dynamicLayout.addView(secondaryFileTV, matchWrap(0, 6));

            previewBtn = Ui.styledButton(a, "PLAY PREVIEW", 0xFF388E3C, Color.WHITE, new Runnable() {
                public void run() { playPreview(); }
            });
            previewContainer.addView(previewBtn, matchWrap(2, 6));
        } else {
            previewBtn = Ui.styledButton(a, "PLAY PREVIEW", 0xFF388E3C, Color.WHITE, new Runnable() {
                public void run() { playPreview(); }
            });
            previewContainer.addView(previewBtn, matchWrap(2, 6));
        }
    }

    private void showTimePicker(final boolean isStart) {
        LinearLayout layout = new LinearLayout(a);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(Ui.dp(a, 20), Ui.dp(a, 12), Ui.dp(a, 20), Ui.dp(a, 8));

        final EditText minET = pickerField(layout, "Minutes:");
        final EditText secET = pickerField(layout, "Seconds:");
        final EditText msET = pickerField(layout, "Milliseconds:");

        new AlertDialog.Builder(a)
                .setTitle(isStart ? "Set Start Time" : "Set End Time")
                .setView(layout)
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        int m = safeInt(minET);
                        int s = safeInt(secET);
                        int ms = safeInt(msET);
                        String fmt = String.format(Locale.US, "%02d:%02d.%03d", m, s, ms);
                        if (isStart && startTimeBtn != null) startTimeBtn.setText("Start Time: " + fmt);
                        if (!isStart && endTimeBtn != null) endTimeBtn.setText("End Time: " + fmt);
                    }
                })
                .setNegativeButton("CANCEL", null)
                .show();
    }

    private EditText pickerField(LinearLayout parent, String label) {
        TextView tv = new TextView(a);
        tv.setText(label);
        parent.addView(tv);
        EditText et = new EditText(a);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setHint("0");
        parent.addView(et);
        return et;
    }

    private static int safeInt(EditText et) {
        try {
            String s = et.getText().toString().trim();
            return s.length() == 0 ? 0 : Integer.parseInt(s);
        } catch (Throwable e) {
            return 0;
        }
    }

    void stopPreview() {
        isPreviewing = false;
        isPlaying = false;
        activePreviewMode = 0;
        if (checkTimeRunnable != null) uiHandler.removeCallbacks(checkTimeRunnable);
        if (limitCheckRunnable != null) uiHandler.removeCallbacks(limitCheckRunnable);
        if (previewPlayer != null) {
            try { if (previewPlayer.isPlaying()) previewPlayer.stop(); previewPlayer.release(); } catch (Throwable ignored) { }
            previewPlayer = null;
        }
        if (secondaryPlayer != null) {
            try { if (secondaryPlayer.isPlaying()) secondaryPlayer.stop(); secondaryPlayer.release(); } catch (Throwable ignored) { }
            secondaryPlayer = null;
        }
        if (previewBtn != null) previewBtn.setText("PLAY PREVIEW");
        if (playStartBtn != null) playStartBtn.setText("PLAY FROM START");
        if (playEndBtn != null) playEndBtn.setText("PLAY FROM END");
    }

    private void playSegment(final boolean fromStart) {
        if (primaryUri == null) { Toast.makeText(a, "Select media first", Toast.LENGTH_SHORT).show(); return; }
        final int mode = fromStart ? 1 : 2;
        if (activePreviewMode == mode && previewPlayer != null) {
            if (isPlaying && previewPlayer.isPlaying()) {
                previewPlayer.pause();
                isPlaying = false;
                if (limitCheckRunnable != null) uiHandler.removeCallbacks(limitCheckRunnable);
                if (fromStart && playStartBtn != null) playStartBtn.setText("RESUME");
                if (!fromStart && playEndBtn != null) playEndBtn.setText("RESUME");
            } else {
                previewPlayer.start();
                isPlaying = true;
                if (limitCheckRunnable != null) uiHandler.postDelayed(limitCheckRunnable, 50);
                if (fromStart && playStartBtn != null) playStartBtn.setText("PAUSE");
                if (!fromStart && playEndBtn != null) playEndBtn.setText("PAUSE");
            }
            return;
        }

        stopPreview();
        activePreviewMode = mode;
        isPreviewing = true;
        final MediaPlayer mp = new MediaPlayer();
        previewPlayer = mp;
        try {
            mp.setDataSource(a, primaryUri);
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                public void onPrepared(MediaPlayer m) {
                    int dur = m.getDuration();
                    int seekTo, stopAt;
                    if (fromStart) {
                        long sTime = startTimeBtn != null && !startTimeBtn.getText().toString().contains("Not Set")
                                ? parseTimeMs(startTimeBtn.getText().toString()) : 0;
                        if (sTime >= dur) sTime = 0;
                        seekTo = (int) sTime;
                        stopAt = Math.min(dur, seekTo + 10000);
                        if (playStartBtn != null) playStartBtn.setText("PAUSE");
                        if (playEndBtn != null) playEndBtn.setText("PLAY FROM END");
                    } else {
                        long eTime = dur;
                        if (endTimeBtn != null && !endTimeBtn.getText().toString().contains("Not Set")) {
                            long parsed = parseTimeMs(endTimeBtn.getText().toString());
                            if (parsed > 0) eTime = Math.min(dur, parsed);
                        }
                        seekTo = (int) Math.max(0, eTime - 10000);
                        stopAt = (int) eTime;
                        if (playEndBtn != null) playEndBtn.setText("PAUSE");
                        if (playStartBtn != null) playStartBtn.setText("PLAY FROM START");
                    }
                    final int finalStop = stopAt;
                    m.seekTo(seekTo);
                    m.start();
                    isPlaying = true;
                    limitCheckRunnable = new Runnable() {
                        public void run() {
                            if (activePreviewMode == mode && isPlaying && previewPlayer == mp) {
                                try {
                                    if (mp.getCurrentPosition() >= finalStop) {
                                        stopPreview();
                                        return;
                                    }
                                } catch (Throwable ignored) { stopPreview(); return; }
                                uiHandler.postDelayed(this, 50);
                            }
                        }
                    };
                    uiHandler.postDelayed(limitCheckRunnable, 50);
                }
            });
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                public void onCompletion(MediaPlayer m) { stopPreview(); }
            });
            mp.prepareAsync();
        } catch (Throwable e) {
            stopPreview();
        }
    }

    private void playPreview() {
        if (primaryUri == null) { Toast.makeText(a, "Select media first", Toast.LENGTH_SHORT).show(); return; }
        if (isPreviewing && previewPlayer != null) {
            if (isPlaying && previewPlayer.isPlaying()) {
                previewPlayer.pause();
                isPlaying = false;
                if (previewBtn != null) previewBtn.setText("PLAY PREVIEW");
            } else {
                previewPlayer.start();
                isPlaying = true;
                if (previewBtn != null) previewBtn.setText("PAUSE PREVIEW");
            }
            return;
        }
        stopPreview();
        isPreviewing = true;
        final MediaPlayer mp = new MediaPlayer();
        previewPlayer = mp;
        try {
            mp.setDataSource(a, primaryUri);
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                public void onPrepared(MediaPlayer m) {
                    m.start();
                    isPlaying = true;
                    if (previewBtn != null) previewBtn.setText("PAUSE PREVIEW");
                }
            });
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                public void onCompletion(MediaPlayer m) {
                    if ((currentOp == 4 || currentOp == 5) && secondaryUri != null) {
                        final MediaPlayer sMp = new MediaPlayer();
                        secondaryPlayer = sMp;
                        try {
                            sMp.setDataSource(a, secondaryUri);
                            sMp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                                public void onPrepared(MediaPlayer sm) { sm.start(); }
                            });
                            sMp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                                public void onCompletion(MediaPlayer sm) { stopPreview(); }
                            });
                            sMp.prepareAsync();
                        } catch (Throwable ignored) { stopPreview(); }
                    } else {
                        stopPreview();
                    }
                }
            });
            mp.prepareAsync();
        } catch (Throwable e) {
            stopPreview();
        }
    }

    private void checkPendingCompletionDialog() {
        String details = prefs.getString("pending_completion_details", null);
        if (details != null) {
            prefs.edit().remove("pending_completion_details").apply();
            new AlertDialog.Builder(a)
                    .setTitle("Process Completed")
                    .setMessage("Process has been successfully completed.\n\nDetails: " + details)
                    .setPositiveButton("OK", null)
                    .show();
        }
    }

    private void executeOperation() {
        if (primaryUri == null) {
            Toast.makeText(a, "Please select primary media first", Toast.LENGTH_SHORT).show();
            return;
        }
        if ((currentOp == 4 || currentOp == 5) && secondaryUri == null) {
            Toast.makeText(a, "Please select second media file first", Toast.LENGTH_SHORT).show();
            return;
        }
        stopPreview();

        final long startMs = startTimeBtn != null ? parseTimeMs(startTimeBtn.getText().toString()) : 0;
        final long endMs = endTimeBtn != null ? parseTimeMs(endTimeBtn.getText().toString()) : 0;
        final int op = currentOp;
        final Uri pUri = primaryUri;
        final Uri sUri = secondaryUri;

        final ProgressDialog pd = new ProgressDialog(a);
        pd.setTitle("Audio Video Editor");
        pd.setMessage("Processing media... Please wait.");
        pd.setCancelable(false);
        pd.show();

        new Thread() {
            public void run() {
                String outName = "";
                String mime = "video/mp4";
                String err = null;
                File tmp = null;
                try {
                    String ts = new SimpleDateFormat("HHmmss", Locale.US).format(new Date());
                    if (op == 0) {
                        outName = "Extracted_" + ts + ".m4a";
                        mime = "audio/mp4";
                        tmp = new File(a.getCacheDir(), outName);
                        copySingleTrack(pUri, tmp, "audio/");
                    } else if (op == 3) {
                        outName = "Silent_" + ts + ".mp4";
                        tmp = new File(a.getCacheDir(), outName);
                        copySingleTrack(pUri, tmp, "video/");
                    } else if (op == 1 || op == 2) {
                        boolean hasVid = hasTrackMime(pUri, "video/");
                        String ext = hasVid ? ".mp4" : ".m4a";
                        mime = hasVid ? "video/mp4" : "audio/mp4";
                        outName = (op == 1 ? "Cut_" : "Trimmed_") + ts + ext;
                        tmp = new File(a.getCacheDir(), outName);
                        cutOrTrim(pUri, tmp, startMs, endMs);
                    } else if (op == 4) {
                        boolean hasVid = hasTrackMime(pUri, "video/");
                        String ext = hasVid ? ".mp4" : ".m4a";
                        mime = hasVid ? "video/mp4" : "audio/mp4";
                        outName = "Merged_" + ts + ext;
                        tmp = new File(a.getCacheDir(), outName);
                        mergeConcat(pUri, sUri, tmp);
                    } else if (op == 5) {
                        outName = "AudioChanged_" + ts + ".mp4";
                        tmp = new File(a.getCacheDir(), outName);
                        changeAudioTrack(pUri, sUri, tmp);
                    }
                    // Save safely via Scoped Storage (Android 12-17+)
                    Ui.saveFileToDownloads(a, tmp, outName, mime);
                    if (tmp != null) tmp.delete();
                } catch (Throwable e) {
                    err = String.valueOf(e.getMessage());
                    if (tmp != null) tmp.delete();
                }

                final String finalOut = outName;
                final String finalErr = err;
                uiHandler.post(new Runnable() {
                    public void run() {
                        try { pd.dismiss(); } catch (Throwable ignored) { }
                        if (finalErr == null) {
                            Ui.playOpenChime();
                            Toast.makeText(a, "Process completed: " + finalOut, Toast.LENGTH_LONG).show();
                            new AlertDialog.Builder(a)
                                    .setTitle("Process Completed")
                                    .setMessage("Saved to Downloads/TechVision/" + finalOut)
                                    .setPositiveButton("OK", null)
                                    .show();
                        } else {
                            new AlertDialog.Builder(a)
                                    .setTitle("Processing Error")
                                    .setMessage("File formats mismatch or Error: " + finalErr)
                                    .setPositiveButton("OK", null)
                                    .show();
                        }
                    }
                });
            }
        }.start();
    }

    private boolean hasTrackMime(Uri uri, String prefix) throws IOException {
        ParcelFileDescriptor pfd = a.getContentResolver().openFileDescriptor(uri, "r");
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(pfd.getFileDescriptor());
            for (int i = 0; i < ex.getTrackCount(); i++) {
                String mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith(prefix)) return true;
            }
            return false;
        } finally {
            ex.release();
            if (pfd != null) pfd.close();
        }
    }

    private void copySingleTrack(Uri uri, File out, String mimePrefix) throws IOException {
        ParcelFileDescriptor pfd = a.getContentResolver().openFileDescriptor(uri, "r");
        MediaExtractor ex = new MediaExtractor();
        MediaMuxer mux = null;
        try {
            ex.setDataSource(pfd.getFileDescriptor());
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith(mimePrefix)) { track = i; fmt = f; break; }
            }
            if (track < 0) throw new IOException("No " + mimePrefix + " track found");
            ex.selectTrack(track);
            mux = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int writeIdx = mux.addTrack(fmt);
            mux.start();
            ByteBuffer buf = ByteBuffer.allocateDirect(2 * 1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (true) {
                info.size = ex.readSampleData(buf, 0);
                if (info.size < 0) break;
                info.offset = 0;
                info.presentationTimeUs = ex.getSampleTime();
                info.flags = ex.getSampleFlags();
                mux.writeSampleData(writeIdx, buf, info);
                ex.advance();
            }
            mux.stop();
        } finally {
            if (mux != null) try { mux.release(); } catch (Throwable ignored) { }
            ex.release();
            if (pfd != null) pfd.close();
        }
    }

    private void cutOrTrim(Uri uri, File out, long startMs, long endMs) throws IOException {
        if (endMs != 0 && endMs <= startMs) throw new IOException("End time must be greater than start time");
        long startUs = startMs * 1000L;
        long endUs = endMs == 0 ? Long.MAX_VALUE : endMs * 1000L;

        ParcelFileDescriptor pfd = a.getContentResolver().openFileDescriptor(uri, "r");
        MediaExtractor ex = new MediaExtractor();
        MediaMuxer mux = null;
        try {
            ex.setDataSource(pfd.getFileDescriptor());
            mux = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            Map<Integer, Integer> trackMap = new HashMap<Integer, Integer>();
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && (m.startsWith("video/") || m.startsWith("audio/"))) {
                    trackMap.put(i, mux.addTrack(f));
                    ex.selectTrack(i);
                }
            }
            mux.start();
            ex.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
            ByteBuffer buf = ByteBuffer.allocateDirect(2 * 1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            Map<Integer, Long> firstPts = new HashMap<Integer, Long>();
            while (true) {
                info.size = ex.readSampleData(buf, 0);
                if (info.size < 0) break;
                long pts = ex.getSampleTime();
                if (pts > endUs) break;
                int t = ex.getSampleTrackIndex();
                if (!firstPts.containsKey(t)) firstPts.put(t, pts);
                info.offset = 0;
                info.presentationTimeUs = Math.max(0L, pts - firstPts.get(t));
                info.flags = ex.getSampleFlags();
                Integer outIdx = trackMap.get(t);
                if (outIdx != null) mux.writeSampleData(outIdx, buf, info);
                ex.advance();
            }
            mux.stop();
        } finally {
            if (mux != null) try { mux.release(); } catch (Throwable ignored) { }
            ex.release();
            if (pfd != null) pfd.close();
        }
    }

    private void mergeConcat(Uri u1, Uri u2, File out) throws IOException {
        ParcelFileDescriptor pfd1 = a.getContentResolver().openFileDescriptor(u1, "r");
        ParcelFileDescriptor pfd2 = a.getContentResolver().openFileDescriptor(u2, "r");
        MediaExtractor ex1 = new MediaExtractor();
        MediaExtractor ex2 = new MediaExtractor();
        MediaMuxer mux = null;
        try {
            ex1.setDataSource(pfd1.getFileDescriptor());
            ex2.setDataSource(pfd2.getFileDescriptor());
            mux = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            Map<Integer, Integer> map1 = new HashMap<Integer, Integer>();
            Map<Integer, Integer> map2 = new HashMap<Integer, Integer>();
            Map<Integer, Long> maxPts = new HashMap<Integer, Long>();
            for (int i = 0; i < ex1.getTrackCount(); i++) {
                MediaFormat f1 = ex1.getTrackFormat(i);
                String m1 = f1.getString(MediaFormat.KEY_MIME);
                if (m1 != null && (m1.startsWith("video/") || m1.startsWith("audio/"))) {
                    int outIdx = mux.addTrack(f1);
                    map1.put(i, outIdx);
                    maxPts.put(outIdx, 0L);
                    ex1.selectTrack(i);
                    for (int j = 0; j < ex2.getTrackCount(); j++) {
                        String m2 = ex2.getTrackFormat(j).getString(MediaFormat.KEY_MIME);
                        if (m2 != null && m1.substring(0, 5).equals(m2.substring(0, 5))) {
                            map2.put(j, outIdx);
                            ex2.selectTrack(j);
                            break;
                        }
                    }
                }
            }
            mux.start();
            ByteBuffer buf = ByteBuffer.allocateDirect(2 * 1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (true) {
                info.size = ex1.readSampleData(buf, 0);
                if (info.size < 0) break;
                Integer outIdx = map1.get(ex1.getSampleTrackIndex());
                if (outIdx != null) {
                    info.offset = 0;
                    info.presentationTimeUs = ex1.getSampleTime();
                    info.flags = ex1.getSampleFlags();
                    mux.writeSampleData(outIdx, buf, info);
                    if (info.presentationTimeUs > maxPts.get(outIdx)) maxPts.put(outIdx, info.presentationTimeUs);
                }
                ex1.advance();
            }
            while (true) {
                info.size = ex2.readSampleData(buf, 0);
                if (info.size < 0) break;
                Integer outIdx = map2.get(ex2.getSampleTrackIndex());
                if (outIdx != null) {
                    info.offset = 0;
                    info.presentationTimeUs = ex2.getSampleTime() + maxPts.get(outIdx) + 33000L;
                    info.flags = ex2.getSampleFlags();
                    mux.writeSampleData(outIdx, buf, info);
                }
                ex2.advance();
            }
            mux.stop();
        } finally {
            if (mux != null) try { mux.release(); } catch (Throwable ignored) { }
            ex1.release();
            ex2.release();
            if (pfd1 != null) pfd1.close();
            if (pfd2 != null) pfd2.close();
        }
    }

    private void changeAudioTrack(Uri vidUri, Uri audUri, File out) throws IOException {
        ParcelFileDescriptor vpfd = a.getContentResolver().openFileDescriptor(vidUri, "r");
        ParcelFileDescriptor apfd = a.getContentResolver().openFileDescriptor(audUri, "r");
        MediaExtractor vex = new MediaExtractor();
        MediaExtractor aex = new MediaExtractor();
        MediaMuxer mux = null;
        try {
            vex.setDataSource(vpfd.getFileDescriptor());
            aex.setDataSource(apfd.getFileDescriptor());
            mux = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int vidOut = -1, audOut = -1;
            for (int i = 0; i < vex.getTrackCount(); i++) {
                MediaFormat f = vex.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("video/")) { vex.selectTrack(i); vidOut = mux.addTrack(f); break; }
            }
            for (int i = 0; i < aex.getTrackCount(); i++) {
                MediaFormat f = aex.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) { aex.selectTrack(i); audOut = mux.addTrack(f); break; }
            }
            if (vidOut < 0 || audOut < 0) throw new IOException("Required video/audio tracks not found");
            mux.start();
            ByteBuffer buf = ByteBuffer.allocateDirect(2 * 1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean vDone = false, aDone = false;
            while (!vDone || !aDone) {
                long vPts = vDone ? -1 : vex.getSampleTime();
                long aPts = aDone ? -1 : aex.getSampleTime();
                if (vPts < 0) vDone = true;
                if (aPts < 0) aDone = true;
                if (vDone && aDone) break;
                if (!vDone && (aDone || vPts <= aPts)) {
                    info.size = vex.readSampleData(buf, 0);
                    if (info.size >= 0) {
                        info.offset = 0; info.presentationTimeUs = vPts; info.flags = vex.getSampleFlags();
                        mux.writeSampleData(vidOut, buf, info); vex.advance();
                    } else vDone = true;
                } else {
                    info.size = aex.readSampleData(buf, 0);
                    if (info.size >= 0) {
                        info.offset = 0; info.presentationTimeUs = aPts; info.flags = aex.getSampleFlags();
                        mux.writeSampleData(audOut, buf, info); aex.advance();
                    } else aDone = true;
                }
            }
            mux.stop();
        } finally {
            if (mux != null) try { mux.release(); } catch (Throwable ignored) { }
            vex.release();
            aex.release();
            if (vpfd != null) vpfd.close();
            if (apfd != null) apfd.close();
        }
    }
}
