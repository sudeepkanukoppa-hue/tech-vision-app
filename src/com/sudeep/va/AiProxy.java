package com.sudeep.va;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

final class AiProxy {
    private AiProxy() {}

    static String getOwnKey(Context context) {
        if (!FlavorConfig.USE_PLAY_BYOK || context == null) return "";
        return context.getSharedPreferences("va", Context.MODE_PRIVATE)
                .getString("key", "").trim();
    }

    static HttpURLConnection open(Context context, String model, int connectTimeout, int readTimeout) throws IOException {
        if (context == null) context = VaApp.context();
        if (FlavorConfig.USE_PLAY_BYOK) {
            String ownKey = getOwnKey(context);
            if (ownKey.length() > 0) {
                String endpoint = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent";
                HttpURLConnection connection = (HttpURLConnection) new URL(endpoint).openConnection();
                connection.setConnectTimeout(connectTimeout);
                connection.setReadTimeout(readTimeout);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setRequestProperty("Connection", "keep-alive");
                connection.setRequestProperty("x-goog-api-key", ownKey);
                return connection;
            }
            if (!LicenseManager.isPlayTrialAvailableLocally(context)) {
                throw new IOException(LicenseManager.needGeminiKeyMsg(context));
            }
            String trialEndpoint = LicenseManager.CLOUDFLARE_WORKER_URL + "/v1beta/models/" + model + ":generateContent";
            HttpURLConnection connection = (HttpURLConnection) new URL(trialEndpoint).openConnection();
            connection.setConnectTimeout(connectTimeout);
            connection.setReadTimeout(readTimeout);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("Connection", "keep-alive");
            connection.setRequestProperty("X-Trial-Mode", "play");
            connection.setRequestProperty("X-Device-ID", LicenseManager.getDeviceId(context));
            return connection;
        }

        if (!LicenseManager.isActivatedLocally(context)) {
            throw new IOException(Ui.t(context, LicenseManager.MSG_INVALID_LICENSE_EN, LicenseManager.MSG_INVALID_LICENSE_KN));
        }
        String endpoint = LicenseManager.CLOUDFLARE_WORKER_URL + "/v1beta/models/" + model + ":generateContent";
        HttpURLConnection connection = (HttpURLConnection) new URL(endpoint).openConnection();
        connection.setConnectTimeout(connectTimeout);
        connection.setReadTimeout(readTimeout);
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("Connection", "keep-alive");
        SharedPreferences prefs = context.getSharedPreferences("va", Context.MODE_PRIVATE);
        connection.setRequestProperty("X-License-Key", prefs.getString(LicenseManager.PREF_LICENSE_KEY, ""));
        connection.setRequestProperty("X-Device-ID", LicenseManager.getDeviceId(context));
        return connection;
    }

    static int checkStatus(Context context, HttpURLConnection connection) throws IOException {
        if (context == null) context = VaApp.context();
        int code = connection.getResponseCode();
        if (FlavorConfig.USE_PLAY_BYOK && getOwnKey(context).length() == 0) {
            if (code >= 200 && code < 300) {
                LicenseManager.recordPlayTrialHeaders(context, connection);
            } else if (code == 429 || code == 402) {
                LicenseManager.checkAndHandleTrialHttpConnectionError(context, connection);
            }
        }
        return code;
    }

    static int parseHttpStatus(String statusLine) {
        if (statusLine == null) return 0;
        String[] parts = statusLine.trim().split("\\s+");
        if (parts.length >= 2) {
            try { return Integer.parseInt(parts[1]); } catch (Throwable ignored) { }
        }
        return 0;
    }

    static String readWsErrorBody(java.io.DataInputStream in) {
        int contentLength = -1;
        try {
            String line;
            while ((line = in.readLine()) != null && line.length() > 0) {
                if (line.toLowerCase(java.util.Locale.US).startsWith("content-length:")) {
                    try { contentLength = Integer.parseInt(line.substring(15).trim()); } catch (Throwable ignored) { }
                }
            }
            if (contentLength > 0) {
                int toRead = Math.min(contentLength, 4096);
                byte[] buf = new byte[toRead];
                in.readFully(buf);
                return new String(buf, "UTF-8");
            }
            int avail = in.available();
            if (avail > 0) {
                int toRead = Math.min(avail, 4096);
                byte[] buf = new byte[toRead];
                int n = in.read(buf, 0, toRead);
                if (n > 0) return new String(buf, 0, n, "UTF-8");
            }
        } catch (Throwable ignored) { }
        return "";
    }

    static void write(HttpURLConnection connection, byte[] payload) throws IOException {
        OutputStream output = connection.getOutputStream();
        output.write(payload);
        output.close();
    }
}
