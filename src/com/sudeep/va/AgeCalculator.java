package com.sudeep.va;

import android.graphics.Color;
import android.graphics.Typeface;
import android.speech.tts.TextToSpeech;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.Calendar;
import java.util.Locale;

/**
 * Standalone Age Calculator (exact port of requested Lua behavior).
 * - Numeric inputs: Day, Month, Year, Hour, Minute
 * - Clear and Calculate Age buttons
 * - Calculates exact difference (years, months, days, hours, minutes)
 * - Displays and speaks result via device TextToSpeech
 * - Bottom-Right Close button (Gravity.BOTTOM | Gravity.END)
 */
class AgeCalculator {
    private final Main a;
    private TextToSpeech tts;
    private boolean active;

    // Lazy constructor — never call Context methods before open()
    AgeCalculator(Main main) {
        this.a = main;
    }

    void open() {
        close();
        active = true;
        tts = new TextToSpeech(a.getApplicationContext(), new TextToSpeech.OnInitListener() {
            public void onInit(int status) {
                if (!active) return;
                if (status == TextToSpeech.SUCCESS) {
                    try { tts.setLanguage(Locale.getDefault()); } catch (Throwable ignored) { }
                }
            }
        });

        ScrollView scroll = new ScrollView(a);
        LinearLayout layout = new LinearLayout(a);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 10));

        TextView heading = new TextView(a);
        heading.setText("Age Calculator");
        heading.setTextSize(22);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(0xFF4FC3F7);
        heading.setGravity(Gravity.CENTER);
        heading.setPadding(0, 0, 0, Ui.dp(a, 12));
        layout.addView(heading);

        final EditText dayInput = numField(layout, "Enter Day (1–31)");
        final EditText monthInput = numField(layout, "Enter Month (1–12)");
        final EditText yearInput = numField(layout, "Enter Year (e.g. 2000)");
        final EditText hourInput = numField(layout, "Enter Hour (0–23)");
        final EditText minuteInput = numField(layout, "Enter Minute (0–59)");

        final TextView resultTextView = new TextView(a);
        resultTextView.setTextSize(18);
        resultTextView.setTextColor(Color.WHITE);
        resultTextView.setTextIsSelectable(true);
        resultTextView.setPadding(Ui.dp(a, 8), Ui.dp(a, 14), Ui.dp(a, 8), Ui.dp(a, 10));

        LinearLayout btnRow = new LinearLayout(a);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bp.setMargins(Ui.dp(a, 4), Ui.dp(a, 10), Ui.dp(a, 4), Ui.dp(a, 4));

        btnRow.addView(Ui.styledButton(a, "Clear", 0xFF455A64, Color.WHITE, new Runnable() {
            public void run() {
                dayInput.setText("");
                monthInput.setText("");
                yearInput.setText("");
                hourInput.setText("");
                minuteInput.setText("");
                resultTextView.setText("");
            }
        }), bp);

        btnRow.addView(Ui.styledButton(a, "Calculate Age", 0xFF2E7D32, Color.WHITE, new Runnable() {
            public void run() {
                Integer day = parseInt(dayInput);
                Integer month = parseInt(monthInput);
                Integer year = parseInt(yearInput);
                Integer hour = parseInt(hourInput);
                Integer minute = parseInt(minuteInput);

                if (day != null && month != null && year != null && hour != null && minute != null
                        && month >= 1 && month <= 12 && day >= 1 && day <= 31
                        && hour >= 0 && hour <= 23 && minute >= 0 && minute <= 59) {
                    String ageInfo = calculateAge(day, month, year, hour, minute);
                    if (ageInfo == null) {
                        String msg = "Birth date and time cannot be in the future";
                        resultTextView.setText(msg);
                        speakOut(msg);
                    } else {
                        resultTextView.setText("Your age is: " + ageInfo);
                        speakOut("You are " + ageInfo);
                    }
                } else {
                    String msg = "Please enter a valid date and time";
                    resultTextView.setText(msg);
                    speakOut(msg);
                }
            }
        }), bp);

        layout.addView(btnRow);
        layout.addView(resultTextView);
        scroll.addView(layout);

        FrameLayout root = Ui.wrapWithBottomRightClose(a, scroll,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Age Calculator", "ಏಜ್ ಕ್ಯಾಲ್ಕುಲೇಟರ್ ಕ್ಲೋಸ್"),
                new Runnable() {
                    public void run() {
                        close();
                        a.showHome();
                    }
                });
        a.setContentView(root);
    }

    private EditText numField(LinearLayout parent, String hint) {
        EditText et = new EditText(a);
        et.setHint(hint);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setTextColor(Color.WHITE);
        et.setHintTextColor(0xFF90A4AE);
        et.setBackground(Ui.roundStroke(0xFF1A222B, 0x44FFFFFF, 1, 8, a));
        et.setPadding(Ui.dp(a, 12), Ui.dp(a, 10), Ui.dp(a, 12), Ui.dp(a, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(a, 8);
        parent.addView(et, lp);
        return et;
    }

    private static Integer parseInt(EditText et) {
        try {
            String s = et.getText().toString().trim();
            if (s.length() == 0) return null;
            return Integer.parseInt(s);
        } catch (Throwable e) {
            return null;
        }
    }

    private static String calculateAge(int day, int month, int year, int hour, int minute) {
        Calendar birth = Calendar.getInstance();
        birth.set(year, month - 1, day, hour, minute, 0);
        birth.set(Calendar.MILLISECOND, 0);

        long diffSec = (System.currentTimeMillis() - birth.getTimeInMillis()) / 1000L;
        if (diffSec < 0) return null;

        long years = (long) Math.floor(diffSec / (365.25 * 24.0 * 3600.0));
        long days = (diffSec / (24L * 3600L)) % 365L;
        long months = (long) Math.floor(days / 30.44);
        long hours = (diffSec / 3600L) % 24L;
        long minutes = (diffSec / 60L) % 60L;

        return years + " years, " + months + " months, " + days + " days, "
                + hours + " hours, " + minutes + " minutes";
    }

    private void speakOut(String text) {
        if (tts != null) {
            try { tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "age_calc"); } catch (Throwable ignored) { }
        }
    }

    void close() {
        active = false;
        if (tts != null) {
            try { tts.stop(); tts.shutdown(); } catch (Throwable ignored) { }
            tts = null;
        }
    }
}
