package com.sudeep.va;

import android.app.AlertDialog;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.speech.tts.TextToSpeech;
import android.view.*;
import android.widget.*;
import java.util.Locale;

/**
 * Standalone Battery Announcer (exact port of requested Lua behavior).
 * - Uses SharedPreferences("battery_announcer")
 * - Spinners for Announcer ON/OFF, Low Battery Alert (OFF, 10%, 15%, 20%, 25%, 30%),
 *   and Full Charge Alert (OFF, 90%, 95%, 100%)
 * - BroadcastReceiver for ACTION_BATTERY_CHANGED, ACTION_POWER_CONNECTED, ACTION_POWER_DISCONNECTED
 * - Hysteresis (+2% / -2%) to prevent repeated alerts
 * - Test Announcement, About (neutral, no developer credit), and Bottom-Right Close
 */
class BatteryAnnouncer {
    private static final String PREF_NAME = "battery_announcer";
    private final Main a;

    private SharedPreferences prefs;
    private boolean announcerEnabled = true;
    private boolean lowEnabled = true;
    private boolean fullEnabled = true;
    private int lowLevel = 20;
    private int fullLevel = 100;

    private TextToSpeech tts;
    private BroadcastReceiver receiver;
    private int batteryLevel = 0;
    private boolean charging = false;
    private boolean lowAnnounced = false;
    private boolean fullAnnounced = false;
    private boolean active = false;

    // Lazy constructor — never call Context methods before open()
    BatteryAnnouncer(Main main) {
        this.a = main;
    }

    private void loadPrefs() {
        prefs = a.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        announcerEnabled = prefs.getBoolean("announcerEnabled", true);
        lowEnabled = prefs.getBoolean("lowEnabled", true);
        fullEnabled = prefs.getBoolean("fullEnabled", true);
        lowLevel = prefs.getInt("lowLevel", 20);
        fullLevel = prefs.getInt("fullLevel", 100);
    }

    private void speak(String text) {
        if (tts != null) {
            try {
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "battery_announcement");
            } catch (Throwable ignored) { }
        }
    }

    void open() {
        close();
        active = true;
        loadPrefs();

        tts = new TextToSpeech(a.getApplicationContext(), new TextToSpeech.OnInitListener() {
            public void onInit(int status) {
                if (!active) return;
                if (status == TextToSpeech.SUCCESS) {
                    try {
                        tts.setLanguage(Locale.getDefault());
                        tts.setSpeechRate(1.0f);
                    } catch (Throwable ignored) { }
                }
            }
        });

        ScrollView scroll = new ScrollView(a);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(a, 18), Ui.dp(a, 16), Ui.dp(a, 18), Ui.dp(a, 12));

        TextView title = new TextView(a);
        title.setText("Battery Announcer");
        title.setTextSize(24);
        title.setTextColor(0xFF4FC3F7);
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 12));
        box.addView(title);

        // Announcer ON/OFF Spinner
        box.addView(label("Battery Announcer"));
        Spinner announceSpinner = makeSpinner(
                new String[]{"Announcer ON", "Announcer OFF"},
                announcerEnabled ? 0 : 1,
                new PosListener() {
                    public void onSelected(int position) {
                        if (position == 0) {
                            boolean wasOff = !announcerEnabled;
                            announcerEnabled = true;
                            prefs.edit().putBoolean("announcerEnabled", true).apply();
                            if (wasOff) speak("Battery announcer turned on");
                        } else {
                            announcerEnabled = false;
                            prefs.edit().putBoolean("announcerEnabled", false).apply();
                        }
                    }
                });
        box.addView(announceSpinner);

        // Low Battery Spinner
        box.addView(label("Low Battery Alert"));
        int lowPos = 3;
        if (!lowEnabled) lowPos = 0;
        else if (lowLevel == 10) lowPos = 1;
        else if (lowLevel == 15) lowPos = 2;
        else if (lowLevel == 20) lowPos = 3;
        else if (lowLevel == 25) lowPos = 4;
        else if (lowLevel == 30) lowPos = 5;

        Spinner lowSpinner = makeSpinner(
                new String[]{
                        "Low Battery OFF",
                        "Low Battery 10%",
                        "Low Battery 15%",
                        "Low Battery 20%",
                        "Low Battery 25%",
                        "Low Battery 30%"
                },
                lowPos,
                new PosListener() {
                    public void onSelected(int position) {
                        if (position == 0) {
                            lowEnabled = false;
                            prefs.edit().putBoolean("lowEnabled", false).apply();
                        } else {
                            int[] levels = {10, 15, 20, 25, 30};
                            lowEnabled = true;
                            lowLevel = levels[position - 1];
                            prefs.edit().putBoolean("lowEnabled", true).putInt("lowLevel", lowLevel).apply();
                        }
                        lowAnnounced = false;
                    }
                });
        box.addView(lowSpinner);

        // Full Charge Spinner
        box.addView(label("Full Charge Alert"));
        int fullPos = 3;
        if (!fullEnabled) fullPos = 0;
        else if (fullLevel == 90) fullPos = 1;
        else if (fullLevel == 95) fullPos = 2;
        else if (fullLevel == 100) fullPos = 3;

        Spinner fullSpinner = makeSpinner(
                new String[]{
                        "Full Charge OFF",
                        "Full Charge 90%",
                        "Full Charge 95%",
                        "Full Charge 100%"
                },
                fullPos,
                new PosListener() {
                    public void onSelected(int position) {
                        if (position == 0) {
                            fullEnabled = false;
                            prefs.edit().putBoolean("fullEnabled", false).apply();
                        } else {
                            int[] levels = {90, 95, 100};
                            fullEnabled = true;
                            fullLevel = levels[position - 1];
                            prefs.edit().putBoolean("fullEnabled", true).putInt("fullLevel", fullLevel).apply();
                        }
                        fullAnnounced = false;
                    }
                });
        box.addView(fullSpinner);

        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = Ui.dp(a, 14);

        box.addView(Ui.styledButton(a, "🔊 Test Announcement", 0xFF2E7D32, Color.WHITE, new Runnable() {
            public void run() {
                String text = charging
                        ? "Battery is charging. Current battery level is " + batteryLevel + " percent."
                        : "Current battery level is " + batteryLevel + " percent.";
                speak(text);
                Toast.makeText(a, text, Toast.LENGTH_SHORT).show();
            }
        }), bp);

        LinearLayout.LayoutParams bp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp2.topMargin = Ui.dp(a, 8);

        box.addView(Ui.styledButton(a, "About", 0xFF37474F, Color.WHITE, new Runnable() {
            public void run() {
                new AlertDialog.Builder(a)
                        .setTitle("About Battery Announcer")
                        .setMessage("Battery Announcer\n\n"
                                + "This tool uses the device's built-in Text to Speech engine to announce battery status.\n\n"
                                + "Features:\n"
                                + "• Battery Announcer ON/OFF\n"
                                + "• Low Battery Alert\n"
                                + "• Full Charge Alert\n"
                                + "• Test Announcement\n"
                                + "• Device Text to Speech")
                        .setPositiveButton("OK", null)
                        .show();
            }
        }), bp2);

        scroll.addView(box);

        registerReceiver();

        FrameLayout root = Ui.wrapWithBottomRightClose(a, scroll,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Battery Announcer", "ಬ್ಯಾಟರಿ ಅನೌನ್ಸರ್ ಕ್ಲೋಸ್"),
                new Runnable() {
                    public void run() {
                        close();
                        a.showHome();
                    }
                });
        a.setContentView(root);
    }

    private interface PosListener {
        void onSelected(int pos);
    }

    private TextView label(String text) {
        TextView tv = new TextView(a);
        tv.setText(text);
        tv.setTextSize(17);
        tv.setTextColor(0xFFCFD8DC);
        tv.setPadding(0, Ui.dp(a, 14), 0, Ui.dp(a, 4));
        return tv;
    }

    private Spinner makeSpinner(String[] items, int selectedPosition, final PosListener cb) {
        Spinner spinner = new Spinner(a);
        spinner.setBackground(Ui.roundStroke(0xFF1A222B, 0x44FFFFFF, 1, 8, a));
        spinner.setPadding(Ui.dp(a, 8), Ui.dp(a, 6), Ui.dp(a, 8), Ui.dp(a, 6));
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(a, android.R.layout.simple_spinner_item, items) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                View v = super.getView(position, convertView, parent);
                if (v instanceof TextView) {
                    TextView tv = (TextView) v;
                    tv.setTextColor(Color.WHITE);
                    tv.setTextSize(16);
                }
                return v;
            }
            @Override public View getDropDownView(int position, View convertView, ViewGroup parent) {
                View v = super.getDropDownView(position, convertView, parent);
                if (v instanceof TextView) {
                    TextView tv = (TextView) v;
                    tv.setTextSize(16);
                    tv.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 12));
                }
                return v;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        int pos = selectedPosition;
        if (pos < 0 || pos >= items.length) pos = 0;
        spinner.setSelection(pos);
        final boolean[] firstFire = {true};
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (firstFire[0]) {
                    firstFire[0] = false;
                    return;
                }
                cb.onSelected(pos);
            }
            public void onNothingSelected(AdapterView<?> parent) { }
        });
        return spinner;
    }

    private void registerReceiver() {
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (!active || intent == null) return;
                int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                if (level < 0 || scale <= 0) return;

                batteryLevel = (level * 100) / scale;
                charging = (status == BatteryManager.BATTERY_STATUS_CHARGING
                        || status == BatteryManager.BATTERY_STATUS_FULL);

                if (!announcerEnabled) return;

                if (!charging) {
                    if (batteryLevel > lowLevel + 2) lowAnnounced = false;
                    if (lowEnabled && batteryLevel <= lowLevel && !lowAnnounced) {
                        lowAnnounced = true;
                        speak("Battery low. Battery level is " + batteryLevel + " percent.");
                    }
                } else {
                    if (batteryLevel < fullLevel - 2) fullAnnounced = false;
                    if (fullEnabled && batteryLevel >= fullLevel && !fullAnnounced) {
                        fullAnnounced = true;
                        speak("Battery is " + batteryLevel + " percent. Full charge alert.");
                    }
                }
            }
        };

        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_BATTERY_CHANGED);
        filter.addAction(Intent.ACTION_POWER_CONNECTED);
        filter.addAction(Intent.ACTION_POWER_DISCONNECTED);
        try {
            a.registerReceiver(receiver, filter);
        } catch (Throwable ignored) { }
    }

    void close() {
        active = false;
        if (receiver != null) {
            try { a.unregisterReceiver(receiver); } catch (Throwable ignored) { }
            receiver = null;
        }
        if (tts != null) {
            try { tts.stop(); tts.shutdown(); } catch (Throwable ignored) { }
            tts = null;
        }
    }
}
