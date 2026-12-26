package com.sudeep.va;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.media.MediaPlayer;
import android.os.*;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.util.*;

/** Reads long text in a Gemini voice, one part at a time. */
class Player {
    private static final String[] VOICES = {"Aoede", "Kore", "Puck", "Charon", "Fenrir", "Leda", "Orus", "Zephyr"};
    private static final float[] SPEEDS = {1f, 1.25f, 1.5f, 2f, 0.75f};
    private final Main a;
    private final Tools tools;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<String> parts = new ArrayList<String>();
    private final Map<Integer, File> ready = new HashMap<Integer, File>();
    private final Set<Integer> loading = new HashSet<Integer>();
    private MediaPlayer media;
    private AlertDialog dialog;
    private TextView status;
    private String voice;
    private int index, speed, version;
    private boolean closed, paused, saving;

private final Runnable onComplete;
    Player(Main main, Tools t, String text) { this(main, t, text, null); }
    Player(Main main, Tools t, String text, Runnable onDone) {
        a = main;
        tools = t;
        onComplete = onDone;
        voice = a.prefs.getString("voice", "Aoede");
        for (int at = 0; at < text.length(); ) {
            int end = Math.min(text.length(), at + 1500);
            if (end < text.length()) {
                int cut = Math.max(text.lastIndexOf(". ", end), text.lastIndexOf('\n', end));
                if (cut <= at) cut = text.lastIndexOf(' ', end);
                if (cut > at) end = cut + 1;
            }
            parts.add(text.substring(at, end));
            at = end;
        }
        show(text);
        go(0);
    }

    private void say(String s) { Toast.makeText(a, s, Toast.LENGTH_LONG).show(); }
    private void button(LinearLayout box, String label, final Runnable action) {
        Button b = new Button(a);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(18);
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { action.run(); } });
        box.addView(b);
    }
    private void show(String text) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        status = new TextView(a);
        box.addView(status);
        button(box, "Next part", new Runnable() { public void run() { if (index + 1 < parts.size()) go(index + 1); } });
        button(box, "Pause", new Runnable() { public void run() {
            paused = true;
            if (media != null) {
                try { if (media.isPlaying()) media.pause(); } catch (Exception ignored) { }
            }
            status.setText("Paused — Part " + (index + 1) + " of " + parts.size());
        } });
        button(box, "Play", new Runnable() { public void run() {
            paused = false;
            if (media == null) go(index);
            else {
                try { media.start(); } catch (Exception ignored) { }
                status.setText("Part " + (index + 1) + " of " + parts.size());
            }
        } });
        button(box, "Forward 10 seconds", new Runnable() { public void run() { seek(10000); } });
        button(box, "Back 10 seconds", new Runnable() { public void run() { seek(-10000); } });
        button(box, "Previous part", new Runnable() { public void run() { if (index > 0) go(index - 1); } });
        button(box, "Change speed", new Runnable() { public void run() {
            speed = (speed + 1) % SPEEDS.length;
            if (media != null && !paused) {
                try { media.setPlaybackParams(media.getPlaybackParams().setSpeed(SPEEDS[speed])); } catch (Throwable ignored) { }
            }
            say(SPEEDS[speed] + "x");
        } });
        button(box, "Change voice", new Runnable() { public void run() {
            new AlertDialog.Builder(a).setTitle("Voice").setItems(VOICES, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int i) {
                    voice = VOICES[i];
                    version++;
                    ready.clear();
                    loading.clear();
                    go(index);
                }
            }).setNegativeButton("Close", null).show();
        } });
        button(box, "Download complete audio", new Runnable() { public void run() { download(); } });
        final String fullText = text;
        button(box, Ui.t(a, "Save to TXT file", "TXT ಫೈಲ್ ಸೇವ್"), new Runnable() {
            public void run() { Ui.saveTxtWithSaf(a, "TechVision_" + System.currentTimeMillis() + ".txt", fullText); }
        });
        TextView t = new TextView(a);
        t.setText(text);
        t.setTextSize(18);
        t.setTextIsSelectable(true);
        box.addView(t);
        ScrollView s = new ScrollView(a);
        s.addView(box);
        dialog = new AlertDialog.Builder(a).setTitle("Listen").setView(s).setCancelable(false).setNegativeButton("Close", new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) { closed = true; version++; stop(); }
        }).show();
        AlertDialog d = dialog;
        d.setOnDismissListener(new DialogInterface.OnDismissListener() { public void onDismiss(DialogInterface x) { closed = true; version++; stop(); } });
    }
    private void stop() {
        if (media != null) {
            try { media.stop(); } catch (Exception ignored) { }
            try { media.release(); } catch (Exception ignored) { }
        }
        media = null;
    }
    private void seek(int ms) {
        if (media == null) {
            if (ms > 0 && index + 1 < parts.size()) go(index + 1);
            else if (ms < 0 && index > 0) go(index - 1);
            return;
        }
        try {
            int dur = Math.max(0, media.getDuration());
            int cur = Math.max(0, media.getCurrentPosition());
            int to = cur + ms;
            if (to >= dur - 250 && index + 1 < parts.size()) go(index + 1);
            else if (to < 0 && cur < 2000 && index > 0) go(index - 1);
            else {
                media.seekTo(Math.max(0, Math.min(dur, to)));
                if (paused) { paused = false; media.start(); }
            }
        } catch (Exception ignored) { }
    }
    private void go(int i) {
        stop();
        index = i;
        paused = false;
        status.setText("Part " + (i + 1) + " of " + parts.size() + (ready.containsKey(i) ? "" : ", preparing"));
        if (ready.containsKey(i)) play(ready.get(i));
        fetch(i);
        if (i + 1 < parts.size()) fetch(i + 1);
    }
    private void play(File f) {
        final int myVer = version;
        final int myIdx = index;
        try {
            media = new MediaPlayer();
            media.setDataSource(f.getPath());
            media.prepare();
            media.setOnCompletionListener(new MediaPlayer.OnCompletionListener() { public void onCompletion(MediaPlayer m) {
                if (closed || paused || myVer != version || myIdx != index) return;
                if (index + 1 < parts.size()) go(index + 1);
                else if (onComplete != null) { final AlertDialog dd = dialog; if (dd != null) dd.dismiss(); onComplete.run(); }
            } });
            media.start();
            if (speed != 0) {
                try { media.setPlaybackParams(media.getPlaybackParams().setSpeed(SPEEDS[speed])); } catch (Throwable ignored) { }
            }
            status.setText("Part " + (index + 1) + " of " + parts.size());
        } catch (Exception e) { say("Cannot play: " + e.getMessage()); }
    }
    private void fetch(final int i) {
        if (ready.containsKey(i) || !loading.add(i)) return;
        final int v = version;
        final String name = voice;
        new Thread() { public void run() {
            File file = null;
            String problem = null;
            try {
                file = new File(a.getCacheDir(), "part" + v + "_" + i + ".wav");
                write(file, tools.pcm(parts.get(i), name));
            } catch (Exception e) { problem = String.valueOf(e.getMessage()); }
            final File done = file;
            final String error = problem;
            ui.post(new Runnable() { public void run() {
                if (closed || v != version) return;
                loading.remove(i);
                if (error != null) { if (i == index) { status.setText("Voice failed: " + error + ". Press Play to retry."); paused = true; say("Voice failed: " + error); } return; }
                ready.put(i, done);
                if (i == index && media == null && !paused) play(done);
            } });
        } }.start();
    }
    private static void le(OutputStream o, int v, int n) throws IOException { for (int i = 0; i < n; i++) o.write(v >> (8 * i)); }
    private static void write(File f, byte[] pcm) throws IOException {
        OutputStream w = new BufferedOutputStream(new FileOutputStream(f));
        w.write("RIFF".getBytes()); le(w, 36 + pcm.length, 4); w.write("WAVEfmt ".getBytes());
        le(w, 16, 4); le(w, 1, 2); le(w, 1, 2); le(w, 24000, 4); le(w, 48000, 4); le(w, 2, 2); le(w, 16, 2);
        w.write("data".getBytes()); le(w, pcm.length, 4); w.write(pcm);
        w.close();
    }
    private void download() {
        if (saving) return;
        saving = true;
        say("Preparing " + parts.size() + " parts for download");
        final String name = voice;
        new Thread() { public void run() {
            File file = new File(a.getCacheDir(), "complete.wav");
            String problem = null;
            try {
                ByteArrayOutputStream all = new ByteArrayOutputStream();
                for (String part : parts) {
                    if (closed) return;
                    all.write(tools.pcm(part, name));
                }
                write(file, all.toByteArray());
            } catch (Exception e) { problem = String.valueOf(e.getMessage()); }
            final File done = file;
            final String error = problem;
            ui.post(new Runnable() { public void run() {
                saving = false;
                if (error != null) say("Download failed: " + error); else tools.save(done);
            } });
        } }.start();
    }
}
