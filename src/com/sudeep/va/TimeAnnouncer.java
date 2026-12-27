package com.sudeep.va;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import java.util.Calendar;
import java.util.Locale;

/**
 * Time Announcer (Tech Vision v30.0) inside Smart Tools:
 * - Configurable ON/OFF, Interval (15m, 30m, 1h, 2h, 3h, 6h), Language (Kannada, English, Hindi),
 *   and Chime Sound ON/OFF + Sound Type (Bell, Soft Tone, Double Beep, Digital Tick).
 * - Uses AlarmManager via TimeAnnouncerReceiver so announcements continue cleanly even when
 *   Tech Vision is closed, and survive app updates & reboots via PackageReplacedReceiver.
 * - Close button strictly at Bottom Right (Gravity.BOTTOM | Gravity.END).
 */
class TimeAnnouncer {
    static final String PREF_NAME = "time_announcer";
    private static final int ALARM_REQ = 7301;
    private static final int[] INTERVAL_MINS = {15, 30, 60, 120, 180, 360};
    private static final String[] LANG_CODES = {"kn", "en", "hi"};

    private final Main a;
    private SharedPreferences prefs;

    TimeAnnouncer(Main main) {
        this.a = main;
    }

    void open() {
        prefs = a.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        boolean enabled = prefs.getBoolean("enabled", false);
        int intervalMins = prefs.getInt("intervalMins", 60);
        String langCode = prefs.getString("langCode", Ui.isKn(a) ? "kn" : "en");
        boolean chimeOn = prefs.getBoolean("chimeOn", true);
        int chimeType = prefs.getInt("chimeType", 0);

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(a, 18), Ui.dp(a, 18), Ui.dp(a, 18), Ui.dp(a, 12));
        box.setBackgroundColor(Ui.bgColor(a));

        TextView head = new TextView(a);
        head.setText("⏰ " + Ui.t(a, "Time Announcer", "ಟೈಮ್ ಅನೌನ್ಸರ್"));
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(Ui.textScale(a, 22));
        head.setTypeface(null, Typeface.BOLD);
        head.setPadding(0, 0, 0, Ui.dp(a, 12));
        box.addView(head);

        // 1. ON / OFF
        box.addView(label(Ui.t(a, "Time Announcer Status", "ಟೈಮ್ ಅನೌನ್ಸರ್ ಸ್ಥಿತಿ")));
        Spinner statusSp = makeSpinner(
                new String[]{
                        Ui.t(a, "OFF", "ಆಫ್ (OFF)"),
                        Ui.t(a, "ON", "ಆನ್ (ON)")
                },
                enabled ? 1 : 0,
                new OnPick() {
                    public void onPick(int pos) {
                        boolean on = (pos == 1);
                        prefs.edit().putBoolean("enabled", on).apply();
                        if (on) {
                            scheduleNext(a);
                            announceNow(a, true);
                        } else {
                            cancelSchedule(a);
                        }
                    }
                });
        box.addView(statusSp);

        // 2. Interval
        box.addView(label(Ui.t(a, "Announcement Interval", "ಸಮಯದ ಅಂತರ (Interval)")));
        int curIntPos = 2;
        for (int i = 0; i < INTERVAL_MINS.length; i++) {
            if (INTERVAL_MINS[i] == intervalMins) { curIntPos = i; break; }
        }
        Spinner intervalSp = makeSpinner(
                new String[]{
                        Ui.t(a, "Every 15 minutes", "ಪ್ರತಿ 15 ನಿಮಿಷಕ್ಕೆ"),
                        Ui.t(a, "Every 30 minutes", "ಪ್ರತಿ 30 ನಿಮಿಷಕ್ಕೆ"),
                        Ui.t(a, "Every 1 hour", "ಪ್ರತಿ 1 ಗಂಟೆಗೆ"),
                        Ui.t(a, "Every 2 hours", "ಪ್ರತಿ 2 ಗಂಟೆಗೆ"),
                        Ui.t(a, "Every 3 hours", "ಪ್ರತಿ 3 ಗಂಟೆಗೆ"),
                        Ui.t(a, "Every 6 hours", "ಪ್ರತಿ 6 ಗಂಟೆಗೆ")
                },
                curIntPos,
                new OnPick() {
                    public void onPick(int pos) {
                        prefs.edit().putInt("intervalMins", INTERVAL_MINS[pos]).apply();
                        if (prefs.getBoolean("enabled", false)) {
                            scheduleNext(a);
                        }
                    }
                });
        box.addView(intervalSp);

        // 3. Language
        box.addView(label(Ui.t(a, "Announcement Language", "ಭಾಷೆಯ ಆಯ್ಕೆ")));
        int curLangPos = 0;
        for (int i = 0; i < LANG_CODES.length; i++) {
            if (LANG_CODES[i].equals(langCode)) { curLangPos = i; break; }
        }
        Spinner langSp = makeSpinner(
                new String[]{"ಕನ್ನಡ (Kannada)", "English", "हिन्दी (Hindi)"},
                curLangPos,
                new OnPick() {
                    public void onPick(int pos) {
                        prefs.edit().putString("langCode", LANG_CODES[pos]).apply();
                    }
                });
        box.addView(langSp);

        // 4. Sound ON/OFF
        box.addView(label(Ui.t(a, "Chime / Alert Sound", "ಸೌಂಡ್ (ಚೈಮ್ / ಅಲರ್ಟ್)")));
        Spinner chimeOnSp = makeSpinner(
                new String[]{
                        Ui.t(a, "Sound OFF", "ಸೌಂಡ್ ಆಫ್"),
                        Ui.t(a, "Sound ON", "ಸೌಂಡ್ ಆನ್")
                },
                chimeOn ? 1 : 0,
                new OnPick() {
                    public void onPick(int pos) {
                        prefs.edit().putBoolean("chimeOn", pos == 1).apply();
                    }
                });
        box.addView(chimeOnSp);

        // 5. Sound Type
        box.addView(label(Ui.t(a, "Sound Type", "ಯಾವ ರೀತಿಯ ಸೌಂಡ್")));
        Spinner chimeTypeSp = makeSpinner(
                new String[]{
                        Ui.t(a, "Bell Chime", "ಘಂಟೆ ಸೌಂಡ್ (Bell)"),
                        Ui.t(a, "Soft Tone", "ಸೌಮ್ಯ ನಾದ (Soft Tone)"),
                        Ui.t(a, "Double Beep", "ಡಬಲ್ ಬೀಪ್ (Double Beep)"),
                        Ui.t(a, "Digital Tick", "ಡಿಜಿಟಲ್ ಟಿಕ್ (Digital Tick)")
                },
                Math.max(0, Math.min(3, chimeType)),
                new OnPick() {
                    public void onPick(int pos) {
                        prefs.edit().putInt("chimeType", pos).apply();
                        if (prefs.getBoolean("chimeOn", true)) {
                            playChime(pos);
                        }
                    }
                });
        box.addView(chimeTypeSp);

        // 6. Test Button
        Button testBtn = Ui.styledButton(a,
                "🔊 " + Ui.t(a, "Test Time Announcement", "ಈಗ ಸಮಯ ಪರೀಕ್ಷಿಸಿ (Test)"),
                0xFF0288D1, Color.WHITE,
                new Runnable() {
                    public void run() { announceNow(a, true); }
                });
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 54));
        tp.topMargin = Ui.dp(a, 20);
        box.addView(testBtn, tp);

        ScrollView sv = new ScrollView(a);
        sv.addView(box);
        FrameLayout root = Ui.wrapWithBottomRightClose(a, sv,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Time Announcer", "ಟೈಮ್ ಅನೌನ್ಸರ್ ಕ್ಲೋಸ್"),
                new Runnable() { public void run() { a.showHome(); } });
        a.setContentView(root);
    }

    private TextView label(String txt) {
        TextView tv = new TextView(a);
        tv.setText(txt);
        tv.setTextColor(Ui.textColor(a));
        tv.setTextSize(15);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(0, Ui.dp(a, 14), 0, Ui.dp(a, 4));
        return tv;
    }

    private interface OnPick { void onPick(int pos); }

    private Spinner makeSpinner(String[] items, int initial, final OnPick cb) {
        final Spinner sp = new Spinner(a);
        ArrayAdapter<String> ad = new ArrayAdapter<String>(a, android.R.layout.simple_spinner_item, items);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(ad);
        int safe = Math.max(0, Math.min(items.length - 1, initial));
        sp.setSelection(safe, false);
        sp.setBackground(Ui.roundStroke(0xFF1F2A36, 0x664FC3F7, 1, 10, a));
        sp.setPadding(Ui.dp(a, 8), Ui.dp(a, 8), Ui.dp(a, 8), Ui.dp(a, 8));
        final boolean[] ready = {false};
        sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (view instanceof TextView) {
                    ((TextView) view).setTextColor(Color.WHITE);
                }
                if (!ready[0]) { ready[0] = true; return; }
                cb.onPick(pos);
            }
            public void onNothingSelected(AdapterView<?> parent) { }
        });
        return sp;
    }

    static void scheduleNext(Context ctx) {
        if (ctx == null) return;
        SharedPreferences p = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        if (!p.getBoolean("enabled", false)) {
            cancelSchedule(ctx);
            return;
        }
        int intervalMins = Math.max(15, p.getInt("intervalMins", 60));
        long now = System.currentTimeMillis();
        long intervalMs = intervalMins * 60_000L;
        // Align cleanly to next clock interval boundary (e.g., top of the hour for 60 min)
        long next = ((now / intervalMs) + 1) * intervalMs;
        if (next - now < 20_000L) next += intervalMs;

        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = alarmIntent(ctx);
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi);
            } else if (Build.VERSION.SDK_INT >= 23) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi);
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, next, pi);
            }
        } catch (Throwable ignored) {
            try { am.set(AlarmManager.RTC_WAKEUP, next, pi); } catch (Throwable ig2) { }
        }
    }

    static void cancelSchedule(Context ctx) {
        if (ctx == null) return;
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am != null) {
            try { am.cancel(alarmIntent(ctx)); } catch (Throwable ignored) { }
        }
    }

    private static PendingIntent alarmIntent(Context ctx) {
        Intent i = new Intent(ctx, TimeAnnouncerReceiver.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, ALARM_REQ, i, flags);
    }

    static void announceNow(final Context ctx, boolean force) {
        if (ctx == null) return;
        final SharedPreferences p = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        if (!force && !p.getBoolean("enabled", false)) return;

        final String langCode = p.getString("langCode", "kn");
        final boolean chimeOn = p.getBoolean("chimeOn", true);
        final int chimeType = p.getInt("chimeType", 0);

        final String msg = formatTimeMessage(langCode);
        final Locale loc = "hi".equals(langCode) ? new Locale("hi", "IN")
                : "en".equals(langCode) ? new Locale("en", "IN")
                : new Locale("kn", "IN");

        if (chimeOn) {
            playChime(chimeType);
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                public void run() {
                    Ui.speakAnnouncementWithLocale(ctx, msg, loc);
                }
            }, 420);
        } else {
            Ui.speakAnnouncementWithLocale(ctx, msg, loc);
        }
    }

    private static String formatTimeMessage(String langCode) {
        Calendar cal = Calendar.getInstance();
        int h24 = cal.get(Calendar.HOUR_OF_DAY);
        int m = cal.get(Calendar.MINUTE);
        int h12 = h24 % 12;
        if (h12 == 0) h12 = 12;
        boolean pm = h24 >= 12;

        if ("kn".equals(langCode)) {
            String period = h24 < 5 ? "ಮಧ್ಯರಾತ್ರಿ" : h24 < 12 ? "ಬೆಳಗ್ಗೆ" : h24 < 16 ? "ಮಧ್ಯಾಹ್ನ" : h24 < 19 ? "ಸಂಜೆ" : "ರಾತ್ರಿ";
            if (m == 0) return "ಈಗ ಸಮಯ " + period + " " + h12 + " ಗಂಟೆ";
            return "ಈಗ ಸಮಯ " + period + " " + h12 + " ಗಂಟೆ " + m + " ನಿಮಿಷ";
        }
        if ("hi".equals(langCode)) {
            String period = h24 < 12 ? "सुबह" : h24 < 16 ? "दोपहर" : h24 < 19 ? "शाम" : "रात";
            if (m == 0) return "अभी समय " + period + " के " + h12 + " बजे हैं";
            return "अभी समय " + period + " के " + h12 + " बजकर " + m + " मिनट हुए हैं";
        }
        String ampm = pm ? "PM" : "AM";
        if (m == 0) return "The time is " + h12 + " o'clock " + ampm;
        return "The time is " + h12 + ":" + String.format(Locale.US, "%02d", m) + " " + ampm;
    }

    static void playChime(final int type) {
        if (type == 0) {
            Ui.playOpenChime();
            return;
        }
        new Thread("TV_TimeChime") {
            public void run() {
                ToneGenerator tg = null;
                try {
                    tg = new ToneGenerator(AudioManager.STREAM_MUSIC, 85);
                    if (type == 1) {
                        tg.startTone(ToneGenerator.TONE_PROP_ACK, 260);
                        Thread.sleep(320);
                    } else if (type == 2) {
                        tg.startTone(ToneGenerator.TONE_PROP_BEEP, 130);
                        Thread.sleep(190);
                        tg.startTone(ToneGenerator.TONE_PROP_BEEP, 130);
                        Thread.sleep(220);
                    } else {
                        tg.startTone(ToneGenerator.TONE_CDMA_PIP, 140);
                        Thread.sleep(200);
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (tg != null) try { tg.release(); } catch (Throwable ignored) { }
                }
            }
        }.start();
    }

    void close() { }
}
