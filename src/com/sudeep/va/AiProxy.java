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
        return context.getSharedPreferences("va", Context.MODE_PRIVATE)
                .getString("key", "").trim();
    }

    static HttpURLConnection open(Context context, String model, int connectTimeout, int readTimeout) throws IOException {
        if (context == null) context = VaApp.context();
        String ownKey = getOwnKey(context);
        String endpoint;
        if (ownKey.length() > 0) {
            endpoint = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent";
        } else {
            if (!LicenseManager.isActivatedLocally(context)) throw new IOException("Activation required");
            endpoint = LicenseManager.CLOUDFLARE_WORKER_URL + "/v1beta/models/" + model + ":generateContent";
        }

        HttpURLConnection connection = (HttpURLConnection) new URL(endpoint).openConnection();
        connection.setConnectTimeout(connectTimeout);
        connection.setReadTimeout(readTimeout);
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json");
        if (ownKey.length() > 0) {
            connection.setRequestProperty("x-goog-api-key", ownKey);
        } else {
            SharedPreferences prefs = context.getSharedPreferences("va", Context.MODE_PRIVATE);
            connection.setRequestProperty("X-License-Key", prefs.getString(LicenseManager.PREF_LICENSE_KEY, ""));
            connection.setRequestProperty("X-Device-ID", LicenseManager.getDeviceId(context));
        }
        return connection;
    }

    static void write(HttpURLConnection connection, byte[] payload) throws IOException {
        OutputStream output = connection.getOutputStream();
        output.write(payload);
        output.close();
    }
}
