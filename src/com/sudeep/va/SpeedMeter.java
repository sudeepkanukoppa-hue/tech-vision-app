package com.sudeep.va;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.TrafficStats;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.*;
import android.telephony.TelephonyManager;
import android.view.*;
import android.widget.*;
import java.util.Locale;

/**
 * Standalone Check Internet Speed Monitor (exact port of requested Lua behavior).
 * - Requests ACCESS_FINE_LOCATION for Wi-Fi SSID/BSSID visibility on Android 8+
 * - Auto-refreshes every 3 seconds while open
 * - Shows Network Status, Wi-Fi SSID, Wi-Fi BSSID, Signal Strength (dBm), Signal Quality,
 *   Frequency (2.4 / 5 / 6 GHz), Download/Upload link speeds (Mbps), Ping latency (8.8.8.8 ms),
 *   Total Data Consumed (MB), and Device Uptime (Xh Ym)
 * - Uses announceForAccessibility(...) on open, network changes, and close
 * - Neutral About dialog — NO third-party developer credits or external links shown anywhere
 * - Close button strictly at Bottom Right (Gravity.BOTTOM | Gravity.END)
 */
class SpeedMeter {
    static final int REQ_LOC = 1002;
    private final Main a;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile boolean running;
    private String lastAnnouncedNetwork = "";

    private TextView tvNetwork, tvSSID, tvBSSID, tvSignal, tvSignalQuality, tvFreq;
    private TextView tvDownload, tvUpload, tvLatency, tvDataUsage;
    private View rootView;

    // Lazy constructor — never call Context methods before open()
    SpeedMeter(Main main) {
        this.a = main;
    }

    private void speakText(String txt) {
        try {
            if (rootView != null) {
                rootView.announceForAccessibility(txt);
            } else {
                a.getWindow().getDecorView().announceForAccessibility(txt);
            }
        } catch (Throwable ignored) { }
    }

    void open() {
        close();
        running = true;
        lastAnnouncedNetwork = "";

        if (Build.VERSION.SDK_INT >= 23
                && a.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, REQ_LOC);
        }

        ScrollView scroll = new ScrollView(a);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 12));

        TextView heading = new TextView(a);
        heading.setText("Check Internet Speed");
        heading.setTextSize(22);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(0xFF4FC3F7);
        heading.setPadding(0, 0, 0, Ui.dp(a, 12));
        box.addView(heading);

        tvNetwork = makeLine(box, "Network Status: Checking...", 18, Color.WHITE);
        tvSSID = makeLine(box, "Wi-Fi SSID: Checking...", 16, 0xFF90CAF9);
        tvBSSID = makeLine(box, "Wi-Fi BSSID: Checking...", 16, 0xFF90CAF9);
        tvSignal = makeLine(box, "Signal Strength: Checking...", 16, 0xFF90CAF9);
        tvSignalQuality = makeLine(box, "Signal Quality: Checking...", 16, 0xFFF48FB1);
        tvFreq = makeLine(box, "Frequency: Checking...", 16, 0xFF90CAF9);
        tvDownload = makeLine(box, "Download Speed: -- Mbps", 18, 0xFF81C784);
        tvUpload = makeLine(box, "Upload Speed: -- Mbps", 18, 0xFFE57373);
        tvLatency = makeLine(box, "Latency (Ping): -- ms", 18, 0xFFFFB74D);
        tvDataUsage = makeLine(box, "Data Usage & Uptime: Checking...", 16, 0xFFB39DDB);

        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = Ui.dp(a, 14);
        Button btnAbout = Ui.styledButton(a, "About", 0xFF37474F, Color.WHITE, new Runnable() {
            public void run() { showAbout(); }
        });
        btnAbout.setContentDescription("About Check Internet Speed.");
        box.addView(btnAbout, bp);

        scroll.addView(box);

        FrameLayout root = Ui.wrapWithBottomRightClose(a, scroll,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Internet Speed Meter", "ಇಂಟರ್ನೆಟ್ ಸ್ಪೀಡ್ ಮೀಟರ್ ಕ್ಲೋಸ್"),
                new Runnable() {
                    public void run() {
                        close();
                        a.showHome();
                    }
                });
        rootView = root;
        a.setContentView(root);

        speakText("Check Internet Speed opened. Fetching details.");
        runAutoRefresh();
    }

    void onPermissionResult(int requestCode) {
        if (!running || requestCode != REQ_LOC) return;
        runAutoRefresh();
    }

    private TextView makeLine(LinearLayout box, String text, int sizeSp, int color) {
        TextView tv = new TextView(a);
        tv.setText(text);
        tv.setTextSize(sizeSp);
        tv.setTextColor(color);
        tv.setPadding(0, Ui.dp(a, 6), 0, Ui.dp(a, 6));
        tv.setTextIsSelectable(true);
        box.addView(tv);
        return tv;
    }

    private void showAbout() {
        new AlertDialog.Builder(a)
                .setTitle("Check Internet Speed")
                .setMessage("Monitors active network details automatically in the background:\n\n"
                        + "• Wi-Fi SSID, BSSID, Frequency & Signal Quality\n"
                        + "• Mobile Carrier & Link Speeds (Download / Upload)\n"
                        + "• Live Ping Latency (8.8.8.8)\n"
                        + "• Total Data Usage & Device Uptime\n\n"
                        + "Refreshes automatically every 3 seconds.")
                .setPositiveButton("Close", null)
                .show();
    }

    private void runAutoRefresh() {
        if (!running) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) a.getSystemService(Context.CONNECTIVITY_SERVICE);
            WifiManager wm = (WifiManager) a.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            TelephonyManager tm = (TelephonyManager) a.getSystemService(Context.TELEPHONY_SERVICE);
            LocationManager locManager = (LocationManager) a.getSystemService(Context.LOCATION_SERVICE);

            String netType = "No Active Connection";
            String downStr = "0.00";
            String upStr = "0.00";
            String ssidStr = "N/A";
            String bssidStr = "N/A";
            String signalStr = "N/A";
            String freqStr = "N/A";
            String qualityStr = "Unknown";
            String carrierName = "";

            if (tm != null) {
                try { carrierName = tm.getNetworkOperatorName(); } catch (Throwable ignored) { }
            }

            if (cm != null && Build.VERSION.SDK_INT >= 23) {
                Network network = cm.getActiveNetwork();
                NetworkCapabilities caps = cm.getNetworkCapabilities(network);
                if (caps != null) {
                    double downMbpsCalc = caps.getLinkDownstreamBandwidthKbps() / 1000.0;
                    double upMbpsCalc = caps.getLinkUpstreamBandwidthKbps() / 1000.0;
                    downStr = String.format(Locale.US, "%.2f", downMbpsCalc);
                    upStr = String.format(Locale.US, "%.2f", upMbpsCalc);

                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && wm != null) {
                        WifiInfo wifiInfo = wm.getConnectionInfo();
                        if (wifiInfo != null) {
                            if (Build.VERSION.SDK_INT >= 29) {
                                downStr = String.format(Locale.US, "%.2f", (double) wifiInfo.getRxLinkSpeedMbps());
                                upStr = String.format(Locale.US, "%.2f", (double) wifiInfo.getTxLinkSpeedMbps());
                            } else {
                                downStr = String.format(Locale.US, "%.2f", (double) wifiInfo.getLinkSpeed());
                                upStr = String.format(Locale.US, "%.2f", (double) wifiInfo.getLinkSpeed());
                            }

                            ssidStr = wifiInfo.getSSID() != null ? wifiInfo.getSSID() : "<unknown>";
                            bssidStr = wifiInfo.getBSSID() != null ? wifiInfo.getBSSID() : "N/A";
                            if (ssidStr.startsWith("\"") && ssidStr.endsWith("\"") && ssidStr.length() >= 2) {
                                ssidStr = ssidStr.substring(1, ssidStr.length() - 1);
                            }

                            if ("<unknown ssid>".equals(ssidStr) || "02:00:00:00:00:00".equals(bssidStr)) {
                                boolean gpsOn = false;
                                try {
                                    if (Build.VERSION.SDK_INT >= 28 && locManager != null) {
                                        gpsOn = locManager.isLocationEnabled();
                                    } else if (locManager != null) {
                                        gpsOn = locManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
                                                || locManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
                                    }
                                } catch (Throwable ignored) { }
                                if (!gpsOn) {
                                    ssidStr = "<unknown ssid> (Please Turn ON GPS/Location)";
                                } else {
                                    ssidStr = "<unknown ssid> (Location Permission Denied)";
                                }
                            }

                            if (ssidStr.startsWith("<unknown ssid>")) {
                                netType = "Wi-Fi";
                            } else {
                                netType = "Wi-Fi (" + ssidStr + ")";
                            }

                            int rssi = wifiInfo.getRssi();
                            signalStr = rssi + " dBm";
                            if (rssi >= -55) qualityStr = "Good";
                            else if (rssi >= -70) qualityStr = "Accelerating";
                            else if (rssi >= -85) qualityStr = "Bad";
                            else qualityStr = "Very Bad";

                            int freq = wifiInfo.getFrequency();
                            if (freq >= 2400 && freq < 2500) freqStr = "2.4 GHz (" + freq + " MHz)";
                            else if (freq >= 4900 && freq < 5900) freqStr = "5 GHz (" + freq + " MHz)";
                            else if (freq >= 5900) freqStr = "6 GHz (" + freq + " MHz)";
                            else freqStr = freq + " MHz";
                        }
                    } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                        netType = (carrierName != null && carrierName.length() > 0)
                                ? "Mobile Data (" + carrierName + ")"
                                : "Mobile Data";
                        signalStr = "Managed by Cellular Radio";
                        if (downMbpsCalc >= 15) qualityStr = "Good";
                        else if (downMbpsCalc >= 5) qualityStr = "Accelerating";
                        else if (downMbpsCalc >= 1) qualityStr = "Bad";
                        else qualityStr = "Very Bad";
                    }
                }
            }

            long rxBytes = TrafficStats.getTotalRxBytes();
            long txBytes = TrafficStats.getTotalTxBytes();
            double totalMB = (Math.max(0L, rxBytes) + Math.max(0L, txBytes)) / (1024.0 * 1024.0);
            String dataString = String.format(Locale.US, "%.2f MB", totalMB);

            long uptimeSec = SystemClock.elapsedRealtime() / 1000L;
            long hours = uptimeSec / 3600L;
            long minutes = (uptimeSec % 3600L) / 60L;
            String uptimeString = hours + "h " + minutes + "m";

            if (tvNetwork != null) tvNetwork.setText("Network Status: " + netType);
            if (tvSSID != null) tvSSID.setText("Wi-Fi SSID: " + ssidStr);
            if (tvBSSID != null) tvBSSID.setText("Wi-Fi BSSID: " + bssidStr);
            if (tvSignal != null) tvSignal.setText("Signal Strength: " + signalStr);
            if (tvSignalQuality != null) tvSignalQuality.setText("Signal Quality: " + qualityStr);
            if (tvFreq != null) tvFreq.setText("Frequency: " + freqStr);
            if (tvDownload != null) tvDownload.setText("Download Speed: " + downStr + " Mbps");
            if (tvUpload != null) tvUpload.setText("Upload Speed: " + upStr + " Mbps");
            if (tvDataUsage != null) tvDataUsage.setText("Data Consumed: " + dataString + " | Uptime: " + uptimeString);

            if (!"No Active Connection".equals(netType) && !netType.equals(lastAnnouncedNetwork)) {
                speakText("Currently connected to " + netType);
                lastAnnouncedNetwork = netType;
            }
        } catch (Throwable ignored) { }

        new Thread() {
            public void run() {
                String pingText = "Latency (Ping): Failed";
                try {
                    long startTime = System.currentTimeMillis();
                    java.lang.Process process = Runtime.getRuntime().exec("ping -c 1 8.8.8.8");
                    int pingResult = process.waitFor();
                    long endTime = System.currentTimeMillis();
                    if (pingResult == 0) {
                        pingText = "Latency (Ping): " + (endTime - startTime) + " ms";
                    }
                } catch (Throwable ignored) { }

                final String finalPing = pingText;
                handler.post(new Runnable() {
                    public void run() {
                        if (!running) return;
                        if (tvLatency != null) tvLatency.setText(finalPing);
                        handler.postDelayed(new Runnable() {
                            public void run() { runAutoRefresh(); }
                        }, 3000L);
                    }
                });
            }
        }.start();
    }

    void close() {
        boolean wasRunning = running;
        running = false;
        handler.removeCallbacksAndMessages(null);
        if (wasRunning) speakText("Speed meter closed.");
        rootView = null;
    }
}
