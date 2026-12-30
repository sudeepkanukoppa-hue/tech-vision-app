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
            if (ownKey.length() == 0) {
                throw new IOException(LicenseManager.MSG_NEED_GEMINI_KEY_KN);
            }
            String endpoint = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent";
            HttpURLConnection connection = (HttpURLConnection) new URL(endpoint).openConnection();
            connection.setConnectTimeout(connectTimeout);
            connection.setReadTimeout(readTimeout);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("x-goog-api-key", ownKey);
            return connection;
        }

        if (!LicenseManager.isActivatedLocally(context)) {
            throw new IOException(LicenseManager.MSG_INVALID_LICENSE_KN);
        }
        String endpoint = LicenseManager.CLOUDFLARE_WORKER_URL + "/v1beta/models/" + model + ":generateContent";
        HttpURLConnection connection = (HttpURLConnection) new URL(endpoint).openConnection();
        connection.setConnectTimeout(connectTimeout);
        connection.setReadTimeout(readTimeout);
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json");
        SharedPreferences prefs = context.getSharedPreferences("va", Context.MODE_PRIVATE);
        connection.setRequestProperty("X-License-Key", prefs.getString(LicenseManager.PREF_LICENSE_KEY, ""));
        connection.setRequestProperty("X-Device-ID", LicenseManager.getDeviceId(context));
        return connection;
    }

    static void write(HttpURLConnection connection, byte[] payload) throws IOException {
        OutputStream output = connection.getOutputStream();
        output.write(payload);
        output.close();
    }
}
