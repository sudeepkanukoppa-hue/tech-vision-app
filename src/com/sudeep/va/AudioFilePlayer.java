package com.sudeep.va;

import android.app.Dialog;
import android.content.ContentUris;
import android.content.DialogInterface;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.*;

/**
 * Standalone Audio Player (exact port of requested Lua behavior).
 * - Queries MediaStore.Audio.Media.EXTERNAL_CONTENT_URI (Android 12–17+ Scoped Storage compliant)
 * - Folder selector dialog (All Files + every distinct audio folder)
 * - Live search bar with clear (×) button
 * - Player dialog: Previous / Next track, MM:SS / MM:SS timer, SeekBar,
 *   Speed popup menu (0.5x, 1.0x, 1.5x, 2.0x, 3.0x, 4.0x, 5.0x), Rewind 10s, Play/Pause, Forward 10s
 * - Bottom-Right Close button (Gravity.BOTTOM | Gravity.END)
 */
class AudioFilePlayer {
    static final int REQ_AUDIO_PERM = 1003;

    static class AudioItem {
        final String name;
        final String path;
        final Uri uri;
        AudioItem(String name, String path, Uri uri) {
            this.name = name;
            this.path = path == null ? "" : path;
            this.uri = uri;
        }
    }

    private final Main a;
    private final List<AudioItem> allFiles = new ArrayList<AudioItem>();
    private final List<AudioItem> filteredFiles = new ArrayList<AudioItem>();
    private ArrayAdapter<String> listAdapter;
    private MediaPlayer activePlayer;
    private Dialog activeDialog;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean active;

    // Lazy constructor — never call Context methods before open()
    AudioFilePlayer(Main main) {
        this.a = main;
    }

    private boolean hasPerm() {
        if (Build.VERSION.SDK_INT < 23) return true;
        if (Build.VERSION.SDK_INT >= 33) {
            return a.checkSelfPermission("android.permission.READ_MEDIA_AUDIO") == PackageManager.PERMISSION_GRANTED;
        }
        return a.checkSelfPermission("android.permission.READ_EXTERNAL_STORAGE") == PackageManager.PERMISSION_GRANTED;
    }

    private void requestPerm() {
        if (Build.VERSION.SDK_INT >= 33) {
            a.requestPermissions(new String[]{"android.permission.READ_MEDIA_AUDIO"}, REQ_AUDIO_PERM);
        } else {
            a.requestPermissions(new String[]{
                    "android.permission.READ_EXTERNAL_STORAGE"
            }, REQ_AUDIO_PERM);
        }
    }

    void onPermissionResult(int code) {
        if (!active || code != REQ_AUDIO_PERM) return;
        loadAudioFiles();
        updateList();
    }

    void open() {
        close();
        active = true;

        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 12), Ui.dp(a, 10), Ui.dp(a, 12), Ui.dp(a, 6));

        TextView heading = new TextView(a);
        heading.setText("Audio Player");
        heading.setTextSize(22);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(0xFF4FC3F7);
        heading.setGravity(Gravity.CENTER);
        heading.setPadding(0, 0, 0, Ui.dp(a, 8));
        content.addView(heading);

        Button folderButton = Ui.styledButton(a, "📁 Select Folder", 0xFF1565C0, Color.WHITE, new Runnable() {
            public void run() { showFolderPicker(); }
        });
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fp.bottomMargin = Ui.dp(a, 8);
        content.addView(folderButton, fp);

        LinearLayout searchLayout = new LinearLayout(a);
        searchLayout.setOrientation(LinearLayout.HORIZONTAL);
        searchLayout.setGravity(Gravity.CENTER_VERTICAL);
        final EditText searchEdit = new EditText(a);
        searchEdit.setHint("Search audio files...");
        searchEdit.setSingleLine(true);
        searchEdit.setTextColor(Color.WHITE);
        searchEdit.setHintTextColor(0xFF90A4AE);
        searchEdit.setBackground(Ui.roundStroke(0xFF1A222B, 0x44FFFFFF, 1, 8, a));
        searchEdit.setPadding(Ui.dp(a, 10), Ui.dp(a, 8), Ui.dp(a, 10), Ui.dp(a, 8));
        searchLayout.addView(searchEdit, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Button clearButton = Ui.styledButton(a, "×", 0xFF455A64, Color.WHITE, null);
        clearButton.setVisibility(View.GONE);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.leftMargin = Ui.dp(a, 6);
        searchLayout.addView(clearButton, cp);
        content.addView(searchLayout);

        ListView listView = new ListView(a);
        listView.setBackground(Ui.roundStroke(0xFF1A222B, 0x33FFFFFF, 1, 10, a));
        listAdapter = new ArrayAdapter<String>(a, android.R.layout.simple_list_item_1) {
            @Override public View getView(int pos, View convertView, ViewGroup parent) {
                View v = super.getView(pos, convertView, parent);
                if (v instanceof TextView) {
                    TextView tv = (TextView) v;
                    tv.setTextColor(Color.WHITE);
                    tv.setTextSize(15);
                }
                return v;
            }
        };
        listView.setAdapter(listAdapter);
        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < filteredFiles.size()) {
                    showPlayerDialog(filteredFiles.get(position), position);
                }
            }
        });
        LinearLayout.LayoutParams lvp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lvp.topMargin = Ui.dp(a, 8);
        content.addView(listView, lvp);

        searchEdit.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            public void afterTextChanged(Editable s) { }
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String query = s == null ? "" : s.toString().toLowerCase(Locale.ROOT);
                filteredFiles.clear();
                if (query.length() > 0) {
                    clearButton.setVisibility(View.VISIBLE);
                    for (AudioItem item : allFiles) {
                        if (item.name.toLowerCase(Locale.ROOT).contains(query)) {
                            filteredFiles.add(item);
                        }
                    }
                } else {
                    clearButton.setVisibility(View.GONE);
                    filteredFiles.addAll(allFiles);
                }
                updateList();
            }
        });

        clearButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                searchEdit.setText("");
                filteredFiles.clear();
                filteredFiles.addAll(allFiles);
                updateList();
            }
        });

        FrameLayout root = Ui.wrapWithBottomRightClose(a, content,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Audio Player", "ಆಡಿಯೋ ಪ್ಲೇಯರ್ ಕ್ಲೋಸ್"),
                new Runnable() {
                    public void run() {
                        close();
                        a.showHome();
                    }
                });
        a.setContentView(root);

        if (!hasPerm()) {
            requestPerm();
        } else {
            loadAudioFiles();
            updateList();
        }
    }

    private void loadAudioFiles() {
        allFiles.clear();
        filteredFiles.clear();
        String[] projection = {
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.DATA
        };
        Cursor cursor = null;
        try {
            cursor = a.getContentResolver().query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    null,
                    null,
                    MediaStore.Audio.Media.DISPLAY_NAME);
            if (cursor != null) {
                int idCol = cursor.getColumnIndex(MediaStore.Audio.Media._ID);
                int nameCol = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME);
                int dataCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATA);
                while (cursor.moveToNext()) {
                    long id = idCol >= 0 ? cursor.getLong(idCol) : -1L;
                    String name = nameCol >= 0 ? cursor.getString(nameCol) : null;
                    String path = dataCol >= 0 ? cursor.getString(dataCol) : "";
                    if (name != null) {
                        Uri uri = id >= 0
                                ? ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                                : Uri.fromFile(new File(path));
                        allFiles.add(new AudioItem(name, path, uri));
                    }
                }
            }
        } catch (Throwable e) {
            Toast.makeText(a, "Cannot load audio: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        } finally {
            if (cursor != null) cursor.close();
        }
        filteredFiles.addAll(allFiles);
    }

    private void updateList() {
        if (listAdapter == null) return;
        listAdapter.clear();
        for (AudioItem item : filteredFiles) {
            listAdapter.add(item.name);
        }
        listAdapter.notifyDataSetChanged();
    }

    private void showFolderPicker() {
        final List<String> folderNames = new ArrayList<String>();
        final List<String> folderPaths = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        folderNames.add("📁 All Files");
        folderPaths.add("");

        for (AudioItem item : allFiles) {
            if (item.path.length() == 0) continue;
            File parent = new File(item.path).getParentFile();
            if (parent != null) {
                String p = parent.getAbsolutePath();
                if (seen.add(p)) {
                    folderNames.add("📁 " + parent.getName());
                    folderPaths.add(p);
                }
            }
        }

        final Dialog dlg = new Dialog(a);
        dlg.setTitle("Select Folder");
        ListView lv = new ListView(a);
        lv.setAdapter(new ArrayAdapter<String>(a, android.R.layout.simple_list_item_1, folderNames));
        lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                filteredFiles.clear();
                if (position == 0) {
                    filteredFiles.addAll(allFiles);
                } else {
                    String wantPath = folderPaths.get(position);
                    for (AudioItem it : allFiles) {
                        if (it.path.startsWith(wantPath)) filteredFiles.add(it);
                    }
                }
                updateList();
                dlg.dismiss();
            }
        });
        dlg.setContentView(lv);
        dlg.show();
    }

    private void showSpeedPopupMenu(final Button anchor, final SpeedSetter setter) {
        PopupMenu popup = new PopupMenu(a, anchor);
        Menu menu = popup.getMenu();
        final String[] titles = {"0.5x", "1.0x", "1.5x", "2.0x", "3.0x", "4.0x", "5.0x"};
        final float[] speeds = {0.5f, 1.0f, 1.5f, 2.0f, 3.0f, 4.0f, 5.0f};
        for (int i = 0; i < titles.length; i++) {
            menu.add(1, i, i, titles[i]);
        }
        popup.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            public boolean onMenuItemClick(MenuItem item) {
                int id = item.getItemId();
                setter.set(speeds[id]);
                anchor.setText("Speed: " + titles[id]);
                return true;
            }
        });
        popup.show();
    }

    private interface SpeedSetter { void set(float speed); }

    private void showPlayerDialog(final AudioItem audioFile, final int currentIndex) {
        releasePlayer();
        final Dialog dialog = new Dialog(a);
        activeDialog = dialog;
        dialog.setTitle(audioFile.name);

        LinearLayout dl = new LinearLayout(a);
        dl.setOrientation(LinearLayout.VERTICAL);
        dl.setPadding(Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 16));
        dl.setGravity(Gravity.CENTER);

        LinearLayout trackLayout = new LinearLayout(a);
        trackLayout.setOrientation(LinearLayout.HORIZONTAL);
        trackLayout.setPadding(0, 0, 0, Ui.dp(a, 12));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp.setMargins(Ui.dp(a, 4), 0, Ui.dp(a, 4), 0);

        Button prevBtn = new Button(a);
        prevBtn.setText("⏮ Previous");
        prevBtn.setAllCaps(false);
        Button nextBtn = new Button(a);
        nextBtn.setText("Next ⏭");
        nextBtn.setAllCaps(false);
        trackLayout.addView(prevBtn, tp);
        trackLayout.addView(nextBtn, tp);
        dl.addView(trackLayout);

        final TextView timeText = new TextView(a);
        timeText.setGravity(Gravity.CENTER);
        timeText.setText("00:00 / 00:00");
        timeText.setTextSize(16);
        dl.addView(timeText);

        final SeekBar seekBar = new SeekBar(a);
        seekBar.setMax(100);
        dl.addView(seekBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final Button speedButton = new Button(a);
        speedButton.setText("Speed: 1.0x");
        speedButton.setAllCaps(false);
        dl.addView(speedButton);

        LinearLayout controls = new LinearLayout(a);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(0, Ui.dp(a, 12), 0, Ui.dp(a, 8));

        Button rewindBtn = new Button(a);
        rewindBtn.setText("⏪ 10s");
        rewindBtn.setAllCaps(false);
        final Button playBtn = new Button(a);
        playBtn.setText("▶");
        playBtn.setTextSize(20);
        Button forwardBtn = new Button(a);
        forwardBtn.setText("10s ⏩");
        forwardBtn.setAllCaps(false);

        controls.addView(rewindBtn);
        controls.addView(playBtn);
        controls.addView(forwardBtn);
        dl.addView(controls);

        dialog.setContentView(dl);

        final MediaPlayer mp = new MediaPlayer();
        activePlayer = mp;
        final float[] currentSpeed = {1.0f};
        try {
            mp.setDataSource(a, audioFile.uri);
            mp.prepare();
            mp.start();
            playBtn.setText("⏸");
        } catch (Throwable e) {
            try {
                mp.reset();
                mp.setDataSource(audioFile.path);
                mp.prepare();
                mp.start();
                playBtn.setText("⏸");
            } catch (Throwable e2) {
                Toast.makeText(a, "Cannot play audio: " + e2.getMessage(), Toast.LENGTH_SHORT).show();
            }
        }

        final SpeedSetter setter = new SpeedSetter() {
            public void set(float speed) {
                try {
                    if (Build.VERSION.SDK_INT >= 23) {
                        PlaybackParams p = mp.getPlaybackParams();
                        p.setSpeed(speed);
                        mp.setPlaybackParams(p);
                        currentSpeed[0] = speed;
                    }
                } catch (Throwable ignored) { }
            }
        };

        prevBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (currentIndex - 1 >= 0) {
                    dialog.dismiss();
                    showPlayerDialog(filteredFiles.get(currentIndex - 1), currentIndex - 1);
                } else {
                    Toast.makeText(a, "No previous track available", Toast.LENGTH_SHORT).show();
                }
            }
        });

        nextBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (currentIndex + 1 < filteredFiles.size()) {
                    dialog.dismiss();
                    showPlayerDialog(filteredFiles.get(currentIndex + 1), currentIndex + 1);
                } else {
                    Toast.makeText(a, "No next track available", Toast.LENGTH_SHORT).show();
                }
            }
        });

        speedButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showSpeedPopupMenu(speedButton, setter); }
        });

        playBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    if (mp.isPlaying()) {
                        mp.pause();
                        playBtn.setText("▶");
                    } else {
                        mp.start();
                        if (currentSpeed[0] != 1.0f) setter.set(currentSpeed[0]);
                        playBtn.setText("⏸");
                    }
                } catch (Throwable ignored) { }
            }
        });

        forwardBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    int pos = Math.min(mp.getDuration(), mp.getCurrentPosition() + 10000);
                    mp.seekTo(pos);
                } catch (Throwable ignored) { }
            }
        });

        rewindBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    int pos = Math.max(0, mp.getCurrentPosition() - 10000);
                    mp.seekTo(pos);
                } catch (Throwable ignored) { }
            }
        });

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser) {
                    try {
                        int dur = mp.getDuration();
                        if (dur > 0) mp.seekTo((progress * dur) / 100);
                    } catch (Throwable ignored) { }
                }
            }
            public void onStartTrackingTouch(SeekBar sb) { }
            public void onStopTrackingTouch(SeekBar sb) { }
        });

        final Runnable tick = new Runnable() {
            public void run() {
                if (!dialog.isShowing() || activePlayer != mp) return;
                try {
                    int dur = mp.getDuration();
                    int cur = mp.getCurrentPosition();
                    if (dur > 0) {
                        seekBar.setProgress((int) ((cur * 100L) / dur));
                        timeText.setText(String.format(Locale.US, "%02d:%02d / %02d:%02d",
                                (cur / 1000) / 60, (cur / 1000) % 60,
                                (dur / 1000) / 60, (dur / 1000) % 60));
                    }
                } catch (Throwable ignored) { }
                handler.postDelayed(this, 1000L);
            }
        };
        handler.post(tick);

        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface d) {
                handler.removeCallbacks(tick);
                if (activePlayer == mp) {
                    try { mp.release(); } catch (Throwable ignored) { }
                    activePlayer = null;
                }
                if (activeDialog == dialog) activeDialog = null;
            }
        });

        dialog.show();
    }

    private void releasePlayer() {
        handler.removeCallbacksAndMessages(null);
        if (activeDialog != null) {
            try { activeDialog.dismiss(); } catch (Throwable ignored) { }
            activeDialog = null;
        }
        if (activePlayer != null) {
            try { activePlayer.release(); } catch (Throwable ignored) { }
            activePlayer = null;
        }
    }

    void close() {
        active = false;
        releasePlayer();
    }
}
