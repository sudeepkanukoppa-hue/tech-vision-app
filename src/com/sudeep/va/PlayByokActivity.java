package com.sudeep.va;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Google Play Store Flavor — 100% Free + BYOK ("Google Gemini API Key") Settings Page.
 * Contains ZERO Direct UPI links, ZERO WhatsApp screenshot payment prompts, and ZERO license keys.
 */
public class PlayByokActivity extends Activity {
    static final String AI_STUDIO_KEY_URL = "https://aistudio.google.com/app/apikey";
    private EditText keyInput;
    private TextView statusTv;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundColor(0xFF0B1220);
        content.setPadding(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16));

        TextView title = new TextView(this);
        title.setText(Ui.t(this,
                "Google Gemini API Key (100% Free Mode)",
                "Google Gemini API Key (100% ಉಚಿತ ಮೋಡ್)"));
        title.setTextColor(0xFF4FC3F7);
        title.setTextSize(22);
        title.setTypeface(null, Typeface.BOLD);
        content.addView(title);

        TextView desc = new TextView(this);
        desc.setText(Ui.t(this,
                "Tech Vision on Google Play is currently 100% FREE with no subscription required. "
                        + "Enter your own free Google Gemini API Key below to power Walking Assistant, "
                        + "Live Assistant, Live Documents Reader, and all AI features. "
                        + "Your key stays stored privately only on this device.",
                "Google Play ನಲ್ಲಿ Tech Vision ಪ್ರಸ್ತುತ 100% ಉಚಿತವಾಗಿದೆ. "
                        + "Walking Assistant, Live Assistant, Live Documents Reader ಮತ್ತು ಎಲ್ಲಾ AI ಫೀಚರ್‌ಗಳನ್ನು "
                        + "ಉಚಿತವಾಗಿ ಬಳಸಲು ಕೆಳಗೆ ನಿಮ್ಮದೇ ಆದ Google Gemini API Key ಹಾಕಿ. "
                        + "ನಿಮ್ಮ ಕೀ ನಿಮ್ಮ ಫೋನ್‌ನಲ್ಲೇ ಸುರಕ್ಷಿತವಾಗಿ ಉಳಿಯುತ್ತದೆ."));
        desc.setTextColor(0xFFE0E0E0);
        desc.setTextSize(14.5f);
        desc.setLineSpacing(Ui.dp(this, 4), 1.05f);
        desc.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 12));
        content.addView(desc);

        statusTv = new TextView(this);
        statusTv.setBackground(Ui.roundStroke(0xFF1A2636, 0x664FC3F7, 1, 10, this));
        statusTv.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        statusTv.setTextSize(14.5f);
        statusTv.setTypeface(null, Typeface.BOLD);
        statusTv.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(statusTv);

        TextView label = new TextView(this);
        label.setText(Ui.t(this, "Google Gemini API Key:", "Google Gemini API Key:"));
        label.setTextColor(Color.WHITE);
        label.setTextSize(15);
        label.setTypeface(null, Typeface.BOLD);
        label.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 6));
        content.addView(label);

        keyInput = new EditText(this);
        keyInput.setSingleLine(true);
        keyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        keyInput.setHint("AIzaSy...");
        keyInput.setHintTextColor(0xFF90A4AE);
        keyInput.setTextColor(Color.WHITE);
        keyInput.setBackground(Ui.roundStroke(0xFF1A2636, 0xFF4FC3F7, 1, 10, this));
        keyInput.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12));
        keyInput.setMinimumHeight(Ui.dp(this, 52));
        keyInput.setContentDescription(Ui.t(this,
                "Enter your Google Gemini API Key",
                "ನಿಮ್ಮ Google Gemini API Key ಎಂಟ್ರಿ ಮಾಡಿ"));
        String existing = getSharedPreferences("va", MODE_PRIVATE).getString("key", "").trim();
        if (existing.length() > 0) keyInput.setText(existing);
        content.addView(keyInput);

        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = Ui.dp(this, 10);

        Button saveBtn = Ui.styledButton(this,
                "✓ " + Ui.t(this, "Save Google Gemini API Key", "Google Gemini API Key ಸೇವ್ ಮಾಡಿ"),
                0xFF2E7D32, Color.WHITE, new Runnable() {
                    public void run() { saveKey(); }
                });
        saveBtn.setMinimumHeight(Ui.dp(this, 52));
        saveBtn.setTextSize(15);
        content.addView(saveBtn, bp);

        Button getKeyBtn = Ui.styledButton(this,
                "🌐 " + Ui.t(this, "Get Free Google Gemini API Key (Google AI Studio)",
                        "ಉಚಿತ Google Gemini API Key ಪಡೆಯಿರಿ (Google AI Studio)"),
                0xFF0288D1, Color.WHITE, new Runnable() {
                    public void run() { openUrl(AI_STUDIO_KEY_URL); }
                });
        getKeyBtn.setMinimumHeight(Ui.dp(this, 52));
        getKeyBtn.setTextSize(14.5f);
        getKeyBtn.setContentDescription(Ui.t(this,
                "Open Google AI Studio to get your free Google Gemini API Key",
                "Google AI Studio ಓಪನ್ ಮಾಡಿ ಉಚಿತ Google Gemini API Key ಪಡೆಯಿರಿ"));
        content.addView(getKeyBtn, bp);

        Button videoBtn = Ui.styledButton(this,
                "▶ " + Ui.t(this, "API ಕೀ ಪಡೆಯುವ ವಿಡಿಯೋ ನೋಡಿ (Kannada Tutorial)",
                        "API ಕೀ ಪಡೆಯುವ ವಿಡಿಯೋ ನೋಡಿ"),
                0xFFB71C1C, Color.WHITE, new Runnable() {
                    public void run() { openUrl(Main.YOUTUBE_CHANNEL_URL); }
                });
        videoBtn.setMinimumHeight(Ui.dp(this, 52));
        videoBtn.setTextSize(14.5f);
        videoBtn.setContentDescription(Ui.t(this,
                "Watch Kannada tutorial video on how to get a Google Gemini API Key",
                "API ಕೀ ಪಡೆಯುವ ಕನ್ನಡ ವಿಡಿಯೋ ಟ್ಯುಟೋರಿಯಲ್ ನೋಡಿ"));
        content.addView(videoBtn, bp);

        Button clearBtn = Ui.styledButton(this,
                "🗑 " + Ui.t(this, "Clear API Key / Delete Local Data",
                        "API ಕೀ / ಡೇಟಾ ಅಳಿಸಿ (Clear API Key / Data)"),
                0xFF4E342E, 0xFFFFCDD2, new Runnable() {
                    public void run() { confirmClearKey(); }
                });
        clearBtn.setMinimumHeight(Ui.dp(this, 50));
        clearBtn.setTextSize(14);
        content.addView(clearBtn, bp);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFF0B1220);
        sv.addView(content);

        FrameLayout root = Ui.wrapWithAccessibleNav(this, sv,
                new Runnable() { public void run() { finish(); } },
                new Runnable() {
                    public void run() {
                        Intent i = new Intent(PlayByokActivity.this, Main.class);
                        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                        i.putExtra("go_home", true);
                        startActivity(i);
                        finish();
                    }
                });
        setContentView(root);
        refreshStatus();
    }

    private void refreshStatus() {
        String key = getSharedPreferences("va", MODE_PRIVATE).getString("key", "").trim();
        if (key.length() > 0) {
            statusTv.setText(Ui.t(this,
                    "Status: Google Gemini API Key saved ✓ (100% Free Mode Active)",
                    "ಸ್ಥಿತಿ: Google Gemini API Key ಸೇವ್ ಆಗಿದೆ ✓ (100% ಉಚಿತ ಮೋಡ್ ಸಕ್ರಿಯ)"));
            statusTv.setTextColor(0xFF81C784);
        } else {
            statusTv.setText(Ui.t(this,
                    "Status: Enter your Google Gemini API Key to enable AI features (No payment required).",
                    "ಸ್ಥಿತಿ: AI ಫೀಚರ್‌ಗಳಿಗಾಗಿ ನಿಮ್ಮ Google Gemini API Key ಎಂಟ್ರಿ ಮಾಡಿ (ಯಾವುದೇ ಶುಲ್ಕವಿಲ್ಲ)."));
            statusTv.setTextColor(0xFFFFD54F);
        }
    }

    private void saveKey() {
        String cleaned = keyInput.getText().toString().replaceAll("\\s+", "");
        if (cleaned.length() < 10) {
            String msg = Ui.t(this,
                    "Please enter a valid Google Gemini API Key.",
                    "ದಯವಿಟ್ಟು ಸರಿಯಾದ Google Gemini API Key ಎಂಟ್ರಿ ಮಾಡಿ.");
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            Ui.speakAnnouncement(this, msg);
            return;
        }
        getSharedPreferences("va", MODE_PRIVATE).edit().putString("key", cleaned).apply();
        refreshStatus();
        String ok = Ui.t(this,
                "Google Gemini API Key saved! All AI features are ready.",
                "Google Gemini API Key ಉಳಿಸಲಾಗಿದೆ! ಎಲ್ಲಾ AI ಫೀಚರ್‌ಗಳು ಸಿದ್ಧವಾಗಿವೆ.");
        Toast.makeText(this, ok, Toast.LENGTH_LONG).show();
        Ui.speakAnnouncement(this, ok);
        finish();
    }

    private void confirmClearKey() {
        new AlertDialog.Builder(this)
                .setTitle(Ui.t(this, "Clear API Key / Local Data", "API ಕೀ / ಡೇಟಾ ಅಳಿಸಿ"))
                .setMessage(Ui.t(this,
                        "This removes your saved Google Gemini API Key from this phone immediately.",
                        "ಇದು ಈ ಫೋನ್‌ನಲ್ಲಿ ಉಳಿಸಿರುವ ನಿಮ್ಮ Google Gemini API Key ಅನ್ನು ತಕ್ಷಣ ಅಳಿಸುತ್ತದೆ."))
                .setPositiveButton(Ui.t(this, "Delete Key", "ಕೀ ಅಳಿಸಿ"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        SharedPreferences.Editor ed = getSharedPreferences("va", MODE_PRIVATE).edit();
                        ed.remove("key");
                        ed.apply();
                        keyInput.setText("");
                        refreshStatus();
                        String msg = Ui.t(PlayByokActivity.this,
                                "Google Gemini API Key deleted.",
                                "Google Gemini API Key ಅಳಿಸಲಾಗಿದೆ.");
                        Toast.makeText(PlayByokActivity.this, msg, Toast.LENGTH_SHORT).show();
                        Ui.speakAnnouncement(PlayByokActivity.this, msg);
                    }
                })
                .setNegativeButton(Ui.t(this, "Cancel", "ರದ್ದು"), null)
                .show();
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable e) {
            Toast.makeText(this,
                    Ui.t(this, "No browser app available.", "ಬ್ರೌಸರ್ ಆ್ಯಪ್ ಲಭ್ಯವಿಲ್ಲ."),
                    Toast.LENGTH_SHORT).show();
        }
    }
}
