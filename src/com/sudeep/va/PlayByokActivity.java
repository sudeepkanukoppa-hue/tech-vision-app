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
                "Tech Vision on Google Play includes a 5-minute free trial so you can test AI features right away without a key. "
                        + "For unlimited free use, enter your own Google Gemini API Key below. "
                        + "Your key stays stored privately only on this device and connects directly to Google.",
                "Google Play ನಲ್ಲಿ Tech Vision 5 ನಿಮಿಷಗಳ ಉಚಿತ ಟ್ರಯಲ್ ನೀಡುತ್ತದೆ, ಇದರಿಂದ ಕೀ ಇಲ್ಲದೆಯೇ AI ಫೀಚರ್‌ಗಳನ್ನು ಪರೀಕ್ಷಿಸಬಹುದು. "
                        + "ಅನಿಯಮಿತ ಉಚಿತ ಬಳಕೆಗಾಗಿ ಕೆಳಗೆ ನಿಮ್ಮದೇ ಆದ Google Gemini API Key ಹಾಕಿ. "
                        + "ನಿಮ್ಮ ಕೀ ನಿಮ್ಮ ಫೋನ್‌ನಲ್ಲೇ ಸುರಕ್ಷಿತವಾಗಿ ಉಳಿಯುತ್ತದೆ ಮತ್ತು ನೇರವಾಗಿ Google ಗೆ ಸಂಪರ್ಕಿಸುತ್ತದೆ."));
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
        keyInput.setHint(Ui.t(this, "Paste your Gemini API Key", "ನಿಮ್ಮ Gemini API Key ಪೇಸ್ಟ್ ಮಾಡಿ"));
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
        SharedPreferences prefs = getSharedPreferences("va", MODE_PRIVATE);
        String key = prefs.getString("key", "").trim();
        if (key.length() > 0) {
            statusTv.setText(Ui.t(this,
                    "Status: Your Google Gemini API Key is saved ✓ (Unlimited Direct BYOK Mode Active)",
                    "ಸ್ಥಿತಿ: ನಿಮ್ಮ Google Gemini API Key ಸೇವ್ ಆಗಿದೆ ✓ (ಅನಿಯಮಿತ ನೇರ BYOK ಮೋಡ್ ಸಕ್ರಿಯ)"));
            statusTv.setTextColor(0xFF81C784);
        } else if (!LicenseManager.isPlayTrialAvailableLocally(this)) {
            String reason = prefs.getString(LicenseManager.PREF_PLAY_TRIAL_REASON, "trial_expired");
            statusTv.setText(Ui.t(this, "Status: ", "ಸ್ಥಿತಿ: ") + LicenseManager.trialLimitMsg(this, reason));
            statusTv.setTextColor(0xFFFFAB91);
        } else {
            int remSec = prefs.getInt(LicenseManager.PREF_PLAY_TRIAL_REMAINING_SEC, 300);
            int remMin = (remSec + 59) / 60;
            statusTv.setText(Ui.t(this,
                    "Status: Free Trial Available (~" + remMin + " min left). Add your own Google Gemini API Key anytime for unlimited direct use.",
                    "ಸ್ಥಿತಿ: ಉಚಿತ ಟ್ರಯಲ್ ಲಭ್ಯವಿದೆ (ಸುಮಾರು " + remMin + " ನಿಮಿಷ ಉಳಿದಿದೆ). ಅನಿಯಮಿತ ನೇರ ಬಳಕೆಗೆ ನಿಮ್ಮ Google Gemini API Key ಸೇರಿಸಿ."));
            statusTv.setTextColor(0xFFFFD54F);
        }
    }

    private static boolean isValidGeminiKeyFormat(String key) {
        if (key == null || key.length() < 20) return false;
        for (int i = 0; i < key.length(); i++) {
            if (Character.isWhitespace(key.charAt(i))) return false;
        }
        return true;
    }

    private void saveKey() {
        String cleaned = keyInput.getText().toString().trim();
        if (!isValidGeminiKeyFormat(cleaned)) {
            String msg = Ui.t(this,
                    "Please enter a valid Gemini API Key (at least 20 characters, with no spaces or line breaks).",
                    "ದಯವಿಟ್ಟು ಮಾನ್ಯವಾದ Gemini API Key ಎಂಟ್ರಿ ಮಾಡಿ (ಕನಿಷ್ಠ 20 ಅಕ್ಷರಗಳು, ಯಾವುದೇ ಸ್ಪೇಸ್ ಅಥವಾ ಹೊಸ ಲೈನ್ ಇಲ್ಲದೆ).");
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            Ui.speakAnnouncement(this, msg);
            return;
        }
        getSharedPreferences("va", MODE_PRIVATE).edit().putString("key", cleaned).apply();
        LicenseManager.clearPlayTrialFlag(this);
        refreshStatus();
        String ok = Ui.t(this,
                "Google Gemini API Key saved! Unlimited direct mode is ready.",
                "Google Gemini API Key ಉಳಿಸಲಾಗಿದೆ! ಅನಿಯಮಿತ ನೇರ ಮೋಡ್ ಸಿದ್ಧವಾಗಿದೆ.");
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
