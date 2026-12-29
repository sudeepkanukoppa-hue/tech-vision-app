package com.sudeep.va;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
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

        findViewById(R.id.copyUpi).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) {
                ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                clipboard.setPrimaryClip(ClipData.newPlainText("Tech Vision UPI ID", "7795805513@ybl"));
                Toast.makeText(ActivationActivity.this, "UPI ID copied", Toast.LENGTH_SHORT).show();
            }
        });

        findViewById(R.id.openWhatsApp).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) {
                String message = "Tech Vision ₹20 activation payment screenshot. UPI: 7795805513@ybl";
                try {
                    Intent intent = new Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://wa.me/917795805513?text=" + Uri.encode(message)));
                    intent.setPackage("com.whatsapp");
                    startActivity(intent);
                } catch (Exception e) {
                    startActivity(new Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://wa.me/917795805513?text=" + Uri.encode(message))));
                }
            }
        });

        findViewById(R.id.activateButton).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { activate(); }
        });
        if (LicenseManager.isActivatedLocally(this)) {
            String exp = getSharedPreferences("va", MODE_PRIVATE)
                    .getString(LicenseManager.PREF_LICENSE_EXPIRY, "");
            status.setText(Ui.t(this,
                    "Active license valid until " + exp,
                    "ಸಕ್ರಿಯ ಲೈಸೆನ್ಸ್ ಅವಧಿ: " + exp + " ರವರೆಗೆ"));
        } else {
            status.setText(Ui.t(this,
                    LicenseManager.MSG_INVALID_LICENSE_EN,
                    LicenseManager.MSG_INVALID_LICENSE_KN));
        }
        codeInput.setHint(Ui.t(this, "License Key / Activation Code (e.g. TV-PRO-1001)", "ಲೈಸೆನ್ಸ್ ಕೀ / ಆ್ಯಕ್ಟಿವೇಷನ್ ಕೋಡ್"));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        codeInput.requestFocus();
    }

    private void activate() {
        final String code = codeInput.getText().toString().trim().toUpperCase(Locale.US);
        if (code.length() == 0) {
            showStatus(LicenseManager.MSG_INVALID_LICENSE_KN);
            Ui.speakAnnouncement(this, LicenseManager.MSG_INVALID_LICENSE_KN);
            return;
        }
        showStatus(Ui.t(this, "Verifying license key...", "ಲೈಸೆನ್ಸ್ ಕೀ ಪರಿಶೀಲಿಸಲಾಗುತ್ತಿದೆ..."));

        new Thread("TV_Activation") {
            public void run() {
                try {
                    String current = LicenseManager.getDeviceId(ActivationActivity.this);
                    JSONObject body = new JSONObject()
                            .put("license_key", code)
                            .put("device_id", current);
                    JSONObject result = postJson(LicenseManager.CLOUDFLARE_WORKER_URL + "/activate", body);
                    String expiry = result.optString("expiry_date", "");
                    if (!result.optBoolean("active", false) || !isValidExpiry(expiry)) {
                        showStatus(LicenseManager.MSG_INVALID_LICENSE_KN);
                        runOnUiThread(new Runnable() {
                            public void run() {
                                Ui.speakAnnouncement(ActivationActivity.this, LicenseManager.MSG_INVALID_LICENSE_KN);
                            }
                        });
                        return;
                    }

                    LicenseManager.saveActivation(ActivationActivity.this, code, expiry);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            String okMsg = Ui.t(ActivationActivity.this,
                                    "License activated successfully!",
                                    "ಲೈಸೆನ್ಸ್ ಯಶಸ್ವಿಯಾಗಿ ಆ್ಯಕ್ಟಿವೇಟ್ ಆಗಿದೆ!");
                            status.setText(okMsg);
                            Toast.makeText(ActivationActivity.this, okMsg, Toast.LENGTH_LONG).show();
                            Ui.speakAnnouncement(ActivationActivity.this, okMsg);
                            finish();
                        }
                    });
                } catch (Exception e) {
                    showStatus(LicenseManager.MSG_INVALID_LICENSE_KN);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            Ui.speakAnnouncement(ActivationActivity.this, LicenseManager.MSG_INVALID_LICENSE_KN);
                        }
                    });
                }
            }
        }.start();
    }

    private void showStatus(final String message) {
        runOnUiThread(new Runnable() {
            public void run() { status.setText(message); }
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
        java.io.InputStream stream = code >= 200 && code < 300
                ? connection.getInputStream() : connection.getErrorStream();
        if (stream == null) throw new Exception("HTTP " + code);
        java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(stream, "UTF-8"));
        StringBuilder result = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) result.append(line);
        reader.close();
        if (code < 200 || code >= 300) {
            String error = new JSONObject(result.toString()).optString("error", "Activation failed");
            throw new Exception(error);
        }
        return new JSONObject(result.toString());
    }

    private boolean isValidExpiry(String expiry) {
        if (expiry == null || expiry.length() == 0) return false;
        try {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            format.setLenient(false);
            Date date = format.parse(expiry);
            if (date == null) return false;
            Calendar calendar = Calendar.getInstance();
            calendar.setTime(date);
            calendar.set(Calendar.HOUR_OF_DAY, 23);
            calendar.set(Calendar.MINUTE, 59);
            calendar.set(Calendar.SECOND, 59);
            calendar.set(Calendar.MILLISECOND, 999);
            return System.currentTimeMillis() <= calendar.getTimeInMillis();
        } catch (ParseException e) {
            return false;
        }
    }
}
