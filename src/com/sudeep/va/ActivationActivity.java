package com.sudeep.va;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import org.json.JSONObject;

public class ActivationActivity extends Activity {
    private EditText codeInput;
    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_activation);
        codeInput = findViewById(R.id.activationCode);
        status = findViewById(R.id.status);

        TextView whyFee = findViewById(R.id.whyFeeText);
        String whyText = Ui.t(this,
                LicenseManager.WHY_49_EN + "\n\n" + LicenseManager.WHY_49_KN,
                LicenseManager.WHY_49_KN + "\n\n" + LicenseManager.WHY_49_EN);
        whyFee.setText(whyText);

        findViewById(R.id.payUpiButton).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { openDirectUpiPayment(); }
        });

        findViewById(R.id.copyUpi).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) {
                ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                clipboard.setPrimaryClip(ClipData.newPlainText("Tech Vision UPI ID", "7795805513@ybl"));
                Toast.makeText(ActivationActivity.this,
                        Ui.t(ActivationActivity.this, "UPI ID copied: 7795805513@ybl", "UPI ID ಕಾಪಿ ಆಗಿದೆ: 7795805513@ybl"),
                        Toast.LENGTH_SHORT).show();
            }
        });

        findViewById(R.id.openWhatsApp).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) {
                String message = "Tech Vision Pro ₹49 monthly subscription payment screenshot. Device: "
                        + LicenseManager.getDeviceModel() + " (" + LicenseManager.getDeviceId(ActivationActivity.this) + ")";
                String waUrl = LicenseManager.WHATSAPP_URL + "?text=" + Uri.encode(message);
                try {
                    Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(waUrl));
                    intent.setPackage("com.whatsapp");
                    startActivity(intent);
                } catch (Exception e) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(waUrl)));
                    } catch (Exception ex) {
                        Toast.makeText(ActivationActivity.this,
                                Ui.t(ActivationActivity.this, "WhatsApp is not installed.", "WhatsApp ಆ್ಯಪ್ ಲಭ್ಯವಿಲ್ಲ."),
                                Toast.LENGTH_LONG).show();
                    }
                }
            }
        });

        Button activateBtn = findViewById(R.id.activateButton);
        activateBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { activate(false); }
        });

        findViewById(R.id.subHomeButton).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { goToMainMenu(); }
        });
        findViewById(R.id.subBackButton).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { finish(); }
        });

        refreshStatusBanner();
        handleDeepLinkIntent(getIntent());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatusBanner();
        LicenseManager.syncDeviceActivationAsync(this, true, new Runnable() {
            public void run() {
                if (isFinishing()) return;
                refreshStatusBanner();
                if (LicenseManager.isActivatedLocally(ActivationActivity.this)) {
                    goToMainMenu();
                }
            }
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleDeepLinkIntent(intent);
    }

    private void goToMainMenu() {
        Intent i = new Intent(this, Main.class);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra("go_home", true);
        startActivity(i);
        finish();
    }

    private void openDirectUpiPayment() {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(LicenseManager.UPI_PAY_URI));
            startActivity(Intent.createChooser(intent,
                    Ui.t(this, "Pay ₹49 via UPI (PhonePe / GPay / Paytm)", "₹49 UPI ಪಾವತಿ ಆ್ಯಪ್ ಆಯ್ಕೆಮಾಡಿ")));
        } catch (Throwable e) {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText("Tech Vision UPI ID", "7795805513@ybl"));
            String msg = Ui.t(this,
                    "No UPI app found on this phone. Please install PhonePe/Google Pay or pay to 7795805513@ybl (copied).",
                    "ಈ ಫೋನ್‌ನಲ್ಲಿ UPI ಆ್ಯಪ್ ಕಂಡುಬಂದಿಲ್ಲ. PhonePe/GPay ಬಳಸಿ 7795805513@ybl ಗೆ ₹49 ಪಾವತಿಸಿ (ಕಾಪಿ ಆಗಿದೆ).");
            status.setText(msg);
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            Ui.speakAnnouncement(this, msg);
        }
    }

    private void refreshStatusBanner() {
        if (LicenseManager.isActivatedLocally(this)) {
            String exp = getSharedPreferences("va", MODE_PRIVATE)
                    .getString(LicenseManager.PREF_LICENSE_EXPIRY, "");
            String savedKey = getSharedPreferences("va", MODE_PRIVATE)
                    .getString(LicenseManager.PREF_LICENSE_KEY, "");
            if (savedKey.length() > 0 && !savedKey.startsWith("DEVICE-")
                    && codeInput.getText().toString().trim().length() == 0) {
                codeInput.setText(savedKey);
            }
            status.setText(Ui.t(this,
                    "Status: Active ✓  (Valid until: " + exp + ")",
                    "ಸ್ಥಿತಿ: Active (ಸಕ್ರಿಯ ✓)  — ಅವಧಿ: " + exp + " ರವರೆಗೆ"));
            status.setTextColor(0xFF81C784);
        } else {
            String st = getSharedPreferences("va", MODE_PRIVATE)
                    .getString(LicenseManager.PREF_LICENSE_STATUS, "");
            String devId = LicenseManager.getDeviceId(this);
            String msg = "paused".equalsIgnoreCase(st)
                    ? Ui.t(this, LicenseManager.MSG_PAUSED_EN, LicenseManager.MSG_PAUSED_KN)
                    : "revoked".equalsIgnoreCase(st)
                    ? Ui.t(this, LicenseManager.MSG_REVOKED_EN, LicenseManager.MSG_REVOKED_KN)
                    : Ui.t(this, LicenseManager.MSG_INVALID_LICENSE_EN, LicenseManager.MSG_INVALID_LICENSE_KN);
            status.setText(msg + "\nDevice ID: " + devId);
            status.setTextColor(0xFFFFD54F);
        }
    }

    private void handleDeepLinkIntent(Intent intent) {
        if (intent == null || intent.getData() == null) return;
        Uri data = intent.getData();
        String keyParam = data.getQueryParameter("key");
        if (keyParam == null || keyParam.trim().length() == 0) {
            keyParam = data.getQueryParameter("code");
        }
        if (keyParam != null && keyParam.trim().length() > 0) {
            String clean = keyParam.trim().toUpperCase(Locale.US);
            codeInput.setText(clean);
            codeInput.setSelection(clean.length());
            activate(true);
        }
    }

    private void activate(final boolean fromDeepLink) {
        final String code = codeInput.getText().toString().trim().toUpperCase(Locale.US);
        if (code.length() == 0) {
            String msg = Ui.t(this, LicenseManager.MSG_INVALID_LICENSE_EN, LicenseManager.MSG_INVALID_LICENSE_KN);
            showStatus(msg, 0xFFFFAB91);
            Ui.speakAnnouncement(this, msg);
            return;
        }
        showStatus(Ui.t(this, "Verifying license key...", "ಲೈಸೆನ್ಸ್ ಕೀ ಪರಿಶೀಲಿಸಲಾಗುತ್ತಿದೆ..."), 0xFF4FC3F7);

        new Thread("TV_Activation") {
            public void run() {
                try {
                    String deviceId = LicenseManager.getDeviceId(ActivationActivity.this);
                    String deviceModel = LicenseManager.getDeviceModel();
                    String activatedAt = LicenseManager.nowIsoTimestamp();
                    JSONObject body = new JSONObject()
                            .put("license_key", code)
                            .put("device_id", deviceId)
                            .put("device_model", deviceModel)
                            .put("activated_at", activatedAt);
                    JSONObject result = postJson(LicenseManager.CLOUDFLARE_WORKER_URL + "/activate", body);
                    String serverStatus = result.optString("status", result.optBoolean("active", false) ? "active" : "revoked");
                    String expiry = result.optString("expiry_date", "");

                    if ("paused".equalsIgnoreCase(serverStatus)) {
                        LicenseManager.clearActivation(ActivationActivity.this, "paused");
                        final String msg = Ui.t(ActivationActivity.this, LicenseManager.MSG_PAUSED_EN, LicenseManager.MSG_PAUSED_KN);
                        showAndSpeak(msg, 0xFFFFAB91);
                        return;
                    }
                    if ("revoked".equalsIgnoreCase(serverStatus) || !result.optBoolean("active", false)) {
                        LicenseManager.clearActivation(ActivationActivity.this, "revoked");
                        final String msg = Ui.t(ActivationActivity.this, LicenseManager.MSG_REVOKED_EN, LicenseManager.MSG_REVOKED_KN);
                        showAndSpeak(msg, 0xFFFFAB91);
                        return;
                    }
                    if (!LicenseManager.isValidExpiryDate(expiry)) {
                        final String msg = Ui.t(ActivationActivity.this, LicenseManager.MSG_INVALID_LICENSE_EN, LicenseManager.MSG_INVALID_LICENSE_KN);
                        showAndSpeak(msg, 0xFFFFAB91);
                        return;
                    }

                    LicenseManager.saveActivation(ActivationActivity.this, code, expiry);
                    final String finalExp = expiry;
                    runOnUiThread(new Runnable() {
                        public void run() {
                            String okMsg = "ನಿಮ್ಮ Tech Vision Pro ಲೈಸೆನ್ಸ್ ಆಕ್ಟಿವೇಟ್ ಆಗಿದೆ";
                            status.setText(Ui.t(ActivationActivity.this,
                                    "Active ✓ — Valid until " + finalExp,
                                    okMsg + " (ಅವಧಿ: " + finalExp + " ರವರೆಗೆ)"));
                            status.setTextColor(0xFF81C784);
                            Ui.speakAnnouncement(ActivationActivity.this, okMsg);
                            new AlertDialog.Builder(ActivationActivity.this)
                                    .setTitle(Ui.t(ActivationActivity.this, "License Activated", "ಲೈಸೆನ್ಸ್ ಆಕ್ಟಿವೇಟ್ ಆಗಿದೆ"))
                                    .setMessage(okMsg + "\n\n" + Ui.t(ActivationActivity.this,
                                            "Valid until: " + finalExp, "ಅವಧಿ: " + finalExp + " ರವರೆಗೆ"))
                                    .setCancelable(false)
                                    .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                                        public void onClick(DialogInterface d, int w) {
                                            if (fromDeepLink) goToMainMenu();
                                            else finish();
                                        }
                                    })
                                    .show();
                        }
                    });
                } catch (Exception e) {
                    final String msg = LicenseManager.mapServerError(ActivationActivity.this, e.getMessage(), "");
                    showAndSpeak(msg, 0xFFFFAB91);
                }
            }
        }.start();
    }

    private void showAndSpeak(final String msg, final int color) {
        runOnUiThread(new Runnable() {
            public void run() {
                status.setText(msg);
                status.setTextColor(color);
                Toast.makeText(ActivationActivity.this, msg, Toast.LENGTH_LONG).show();
                Ui.speakAnnouncement(ActivationActivity.this, msg);
            }
        });
    }

    private void showStatus(final String message, final int color) {
        runOnUiThread(new Runnable() {
            public void run() {
                status.setText(message);
                status.setTextColor(color);
            }
        });
    }

    private JSONObject postJson(String urlString, JSONObject body) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(urlString).openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(10000);
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json");
        OutputStream output = connection.getOutputStream();
        output.write(body.toString().getBytes("UTF-8"));
        output.close();
        int code = connection.getResponseCode();
        InputStream stream = code >= 200 && code < 300
                ? connection.getInputStream() : connection.getErrorStream();
        if (stream == null) throw new Exception("HTTP " + code);
        BufferedReader reader = new BufferedReader(new InputStreamReader(stream, "UTF-8"));
        StringBuilder result = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) result.append(line);
        reader.close();
        String raw = result.toString();
        if (code < 200 || code >= 300) {
            String err = raw;
            try {
                JSONObject j = new JSONObject(raw);
                err = j.optString("status", "") + " " + j.optString("error", raw);
            } catch (Throwable ignored) { }
            throw new Exception(err);
        }
        return new JSONObject(raw);
    }
}
