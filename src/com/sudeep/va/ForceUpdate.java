package com.sudeep.va;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.io.*;
import java.net.*;

/**
 * Full-screen, non-dismissable forced in-app auto-updater for Tech Vision.
 * - Blocks Back button so old versions cannot continue until updated.
 * - Downloads APK into internal storage (files/updates/update.apk) following HTTP redirects.
 * - Shows live progress % and MB, validates APK size (> 50 KB), checks unknown-apps permission,
 *   and re-prompts cleanly on onResume().
 */
public class ForceUpdate extends Activity {
    private static final long MIN_VALID_APK_BYTES = 50L * 1024L;
    private TextView status;
    private ProgressBar bar;
    private Button goBtn;
    private String apkUrl;
    private File downloadedApk;
    private boolean waitingInstallPerm;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        apkUrl = getIntent().getStringExtra("apk_url");
        String notice = getIntent().getStringExtra("notice");
        String verLabel = getIntent().getStringExtra("version_name");

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(0xFF0B1220);
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, pad, pad, pad);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(Ui.roundStroke(0xFF121E33, 0xFF29B6F6, 1, 18, this));
        card.setPadding(Ui.dp(this, 22), Ui.dp(this, 24), Ui.dp(this, 22), Ui.dp(this, 24));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_launcher);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(Ui.dp(this, 76), Ui.dp(this, 76));
        ip.bottomMargin = Ui.dp(this, 14);
        card.addView(icon, ip);

        TextView title = new TextView(this);
        title.setText(Ui.t(this,
                "Tech Vision Update Required",
                "Tech Vision ಹೊಸ ಅಪ್‌ಡೇಟ್ ಅಗತ್ಯವಿದೆ"));
        title.setTextColor(0xFF4FC3F7);
        title.setTextSize(22);
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        card.addView(title);

        if (verLabel != null && verLabel.trim().length() > 0) {
            TextView vt = new TextView(this);
            vt.setText("Version " + verLabel.trim());
            vt.setTextColor(0xFFFFD54F);
            vt.setTextSize(14);
            vt.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 6));
            card.addView(vt);
        }

        if (notice != null && notice.trim().length() > 0) {
            TextView n = new TextView(this);
            n.setText(notice.trim());
            n.setTextColor(0xFFE0E0E0);
            n.setTextSize(15);
            n.setGravity(Gravity.CENTER);
            n.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 12));
            card.addView(n);
        }

        status = new TextView(this);
        status.setText(Ui.t(this,
                "This older version can no longer be used. Download and install the latest update inside the app to continue.",
                "ಈ ಹಳೆಯ ಆವೃತ್ತಿಯನ್ನು ಇನ್ನು ಮುಂದೆ ಬಳಸಲು ಸಾಧ್ಯವಿಲ್ಲ. ಮುಂದುವರೆಯಲು ಹೊಸ ಅಪ್‌ಡೇಟ್ ಡೌನ್‌ಲೋಡ್ ಮಾಡಿ ಇನ್‌ಸ್ಟಾಲ್ ಮಾಡಿ."));
        status.setTextColor(0xFFB0BEC5);
        status.setTextSize(14);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 16));
        card.addView(status);

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 16));
        bp.bottomMargin = Ui.dp(this, 18);
        card.addView(bar, bp);

        goBtn = Ui.styledButton(this, "⬇ " + Ui.t(this, "Download & Update Now", "ಈಗಲೇ ಅಪ್‌ಡೇಟ್ ಮಾಡಿ"),
                0xFF0288D1, Color.WHITE, new Runnable() {
                    public void run() {
                        if (downloadedApk != null && downloadedApk.exists() && downloadedApk.length() >= MIN_VALID_APK_BYTES) {
                            install(downloadedApk);
                        } else {
                            goBtn.setEnabled(false);
                            download();
                        }
                    }
                });
        goBtn.setTextSize(16);
        goBtn.setTypeface(null, Typeface.BOLD);
        card.addView(goBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 52)));

        Button localBtn = Ui.styledButton(this, "📁 " + Ui.t(this, "Install APK from Storage", "ಸ್ಟೋರೇಜ್‌ನಿಂದ APK ಇನ್‌ಸ್ಟಾಲ್ ಮಾಡಿ"),
                0xFF1E3A5F, 0xFF4FC3F7, new Runnable() {
                    public void run() {
                        try {
                            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                    .addCategory(Intent.CATEGORY_OPENABLE)
                                    .setType("application/vnd.android.package-archive");
                            startActivityForResult(pick, 9101);
                        } catch (Throwable e) {
                            status.setText(Ui.t(ForceUpdate.this, "Picker error: ", "ಫೈಲ್ ಪಿಕ್ಕರ್ ದೋಷ: ") + e.getMessage());
                        }
                    }
                });
        localBtn.setTextSize(14);
        LinearLayout.LayoutParams lbp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lbp.topMargin = Ui.dp(this, 10);
        card.addView(localBtn, lbp);

        box.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(box);

        Ui.speakAnnouncement(this, Ui.t(this,
                "A new required update of Tech Vision is available. Please tap Download and Update Now.",
                "Tech Vision ನ ಹೊಸ ಅಪ್‌ಡೇಟ್ ಬಂದಿದೆ. ಮುಂದುವರೆಯಲು ದಯವಿಟ್ಟು ಅಪ್‌ಡೇಟ್ ಬಟನ್ ಒತ್ತಿ."));
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 9101 && res == RESULT_OK && data != null && data.getData() != null) {
            final Uri uri = data.getData();
            status.setText(Ui.t(this, "Copying APK from storage...", "ಸ್ಟೋರೇಜ್‌ನಿಂದ APK ಕಾಪಿ ಮಾಡಲಾಗುತ್ತಿದೆ..."));
            new Thread("TV_FU_Local") {
                public void run() {
                    String err = null;
                    File out = null;
                    try {
                        File dir = new File(getFilesDir(), "updates");
                        if (!dir.exists()) dir.mkdirs();
                        out = new File(dir, "update.apk");
                        if (out.exists()) out.delete();
                        InputStream in = getContentResolver().openInputStream(uri);
                        if (in == null) throw new IOException("Cannot open selected APK");
                        OutputStream os = new BufferedOutputStream(new FileOutputStream(out));
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                        os.flush(); os.close(); in.close();
                        if (out.length() < MIN_VALID_APK_BYTES) {
                            out.delete();
                            throw new IOException("Invalid APK file");
                        }
                    } catch (Throwable e) {
                        err = String.valueOf(e.getMessage());
                    }
                    final String fail = err;
                    final File apk = out;
                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (fail != null || apk == null) {
                                status.setText(Ui.t(ForceUpdate.this, "APK error: ", "APK ದೋಷ: ") + fail);
                                return;
                            }
                            downloadedApk = apk;
                            install(apk);
                        }
                    });
                }
            }.start();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (waitingInstallPerm && downloadedApk != null && downloadedApk.exists()) {
            waitingInstallPerm = false;
            if (Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls()) {
                install(downloadedApk);
            }
        }
    }

    @Override public void onBackPressed() {
        // Mandatory update — intentionally blocked
    }

    private HttpURLConnection openWithRedirects(String urlStr) throws IOException {
        String cur = urlStr;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(45000);
            c.setRequestProperty("User-Agent", "TechVision-Updater/17");
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null || loc.length() == 0) throw new IOException("Empty redirect");
                cur = new URL(new URL(cur), loc).toString();
                continue;
            }
            if (code != 200) {
                c.disconnect();
                throw new IOException("HTTP " + code);
            }
            return c;
        }
        throw new IOException("Too many redirects");
    }

    private void download() {
        if (apkUrl == null || apkUrl.trim().length() == 0) {
            status.setText(Ui.t(this,
                    "No download link was provided for this update. Please contact the developer.",
                    "ಈ ಅಪ್‌ಡೇಟ್‌ಗೆ ಡೌನ್‌ಲೋಡ್ ಲಿಂಕ್ ಲಭ್ಯವಿಲ್ಲ. ದಯವಿಟ್ಟು ಡೆವಲಪರ್‌ಗೆ ಸಂಪರ್ಕಿಸಿ."));
            goBtn.setEnabled(true);
            return;
        }
        status.setText(Ui.t(this, "Connecting to update server...", "ಅಪ್‌ಡೇಟ್ ಸರ್ವರ್‌ಗೆ ಸಂಪರ್ಕಿಸುತ್ತಿದೆ..."));
        new Thread() {
            public void run() {
                File dir = new File(getFilesDir(), "updates");
                if (!dir.exists()) dir.mkdirs();
                final File out = new File(dir, "update.apk");
                if (out.exists()) out.delete();
                String problem = null;
                HttpURLConnection c = null;
                try {
                    c = openWithRedirects(apkUrl.trim());
                    final long total = c.getContentLength();
                    InputStream in = new BufferedInputStream(c.getInputStream());
                    OutputStream o = new BufferedOutputStream(new FileOutputStream(out));
                    byte[] buf = new byte[16384];
                    long got = 0;
                    int n;
                    long lastUi = 0;
                    while ((n = in.read(buf)) > 0) {
                        o.write(buf, 0, n);
                        got += n;
                        long now = System.currentTimeMillis();
                        if (now - lastUi > 120) {
                            lastUi = now;
                            final int pct = total > 0 ? (int) Math.min(100L, 100L * got / total) : 0;
                            final String mb = String.format(java.util.Locale.US, "%.2f", got / (1024f * 1024f));
                            final String totalMb = total > 0 ? String.format(java.util.Locale.US, " / %.2f MB", total / (1024f * 1024f)) : " MB";
                            runOnUiThread(new Runnable() {
                                public void run() {
                                    bar.setIndeterminate(total <= 0);
                                    if (total > 0) bar.setProgress(pct);
                                    status.setText(Ui.t(ForceUpdate.this,
                                            "Downloading update: " + pct + "% (" + mb + totalMb + ")",
                                            "ಡೌನ್‌ಲೋಡ್ ಆಗುತ್ತಿದೆ: " + pct + "% (" + mb + totalMb + ")"));
                                }
                            });
                        }
                    }
                    o.flush();
                    o.close();
                    in.close();
                    if (out.length() < MIN_VALID_APK_BYTES) {
                        out.delete();
                        throw new IOException("Downloaded file is incomplete or invalid");
                    }
                } catch (Exception e) {
                    problem = String.valueOf(e.getMessage());
                } finally {
                    if (c != null) try { c.disconnect(); } catch (Throwable ignored) { }
                }
                final String error = problem;
                runOnUiThread(new Runnable() {
                    public void run() {
                        bar.setIndeterminate(false);
                        goBtn.setEnabled(true);
                        if (error != null) {
                            status.setText(Ui.t(ForceUpdate.this,
                                    "Download failed: " + error + ". Check internet and tap Update again.",
                                    "ಡೌನ್‌ಲೋಡ್ ವಿಫಲವಾಗಿದೆ: " + error + ". ಇಂಟರ್ನೆಟ್ ಪರಿಶೀಲಿಸಿ ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಿ."));
                            return;
                        }
                        bar.setProgress(100);
                        downloadedApk = out;
                        goBtn.setText("✓ " + Ui.t(ForceUpdate.this, "Install Update", "ಅಪ್‌ಡೇಟ್ ಇನ್‌ಸ್ಟಾಲ್ ಮಾಡಿ"));
                        install(out);
                    }
                });
            }
        }.start();
    }

    private void install(File apk) {
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            waitingInstallPerm = true;
            status.setText(Ui.t(this,
                    "Allow \"Install unknown apps\" for Tech Vision, then return here to finish installing.",
                    "Tech Vision ಗೆ \"Install unknown apps\" ಅನುಮತಿ ನೀಡಿ, ನಂತರ ಹಿಂತಿರುಗಿ ಇನ್‌ಸ್ಟಾಲ್ ಮಾಡಿ."));
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
            } catch (Throwable e) {
                waitingInstallPerm = false;
            }
            return;
        }
        try {
            Uri uri = Uri.parse("content://com.sudeep.va.fileprovider/" + apk.getName());
            Intent i = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
            status.setText(Ui.t(this,
                    "Follow the installer to update Tech Vision. All your permissions stay saved.",
                    "ಇನ್‌ಸ್ಟಾಲರ್ ಸೂಚನೆಗಳನ್ನು ಅನುಸರಿಸಿ. ನಿಮ್ಮ ಎಲ್ಲಾ ಅನುಮತಿಗಳು ಸುರಕ್ಷಿತವಾಗಿ ಉಳಿಯುತ್ತವೆ."));
        } catch (Throwable e) {
            status.setText(Ui.t(this,
                    "Installer error: " + e.getMessage() + ". Tap Install Update again.",
                    "ಇನ್‌ಸ್ಟಾಲ್ ದೋಷ: " + e.getMessage()));
        }
    }
}
