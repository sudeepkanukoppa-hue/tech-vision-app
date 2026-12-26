package com.sudeep.va;

import android.content.Context;
import android.content.SharedPreferences;
import java.text.SimpleDateFormat;
import java.util.*;
import org.json.*;

/**
 * Persistent Clipboard Vault (Tech Vision v22.0):
 * Automatically saves all Voice Typing transcriptions and Translated texts
 * so the user can view, Read (Gemini Voice), Copy, or Delete them anytime inside
 * Saved Documents -> Clipboard.
 */
class ClipboardVault {
    private static final String PREF_KEY = "va_clipboard_vault_json";
    private static final int MAX_ITEMS = 200;

    static class Entry {
        final String id;
        final String source; // "Voice" or "Translate" or "Copied"
        final String text;
        final long time;
        Entry(String id, String source, String text, long time) {
            this.id = id;
            this.source = source;
            this.text = text;
            this.time = time;
        }
        String formattedTime() {
            return new SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(new Date(time));
        }
    }

    static synchronized void save(Context c, String source, String text) {
        if (c == null || text == null) return;
        String clean = text.trim();
        if (clean.length() == 0) return;
        try {
            List<Entry> items = list(c);
            // Avoid exact back-to-back duplicates
            if (!items.isEmpty() && clean.equals(items.get(0).text)) return;
            JSONArray arr = new JSONArray();
            arr.put(new JSONObject()
                    .put("id", String.valueOf(System.currentTimeMillis()) + "_" + (int) (Math.random() * 999))
                    .put("source", source == null ? "Saved" : source)
                    .put("text", clean)
                    .put("time", System.currentTimeMillis()));
            for (int i = 0; i < Math.min(items.size(), MAX_ITEMS - 1); i++) {
                Entry e = items.get(i);
                arr.put(new JSONObject()
                        .put("id", e.id)
                        .put("source", e.source)
                        .put("text", e.text)
                        .put("time", e.time));
            }
            c.getSharedPreferences("va", Context.MODE_PRIVATE).edit()
                    .putString(PREF_KEY, arr.toString()).apply();
        } catch (Throwable ignored) { }
    }

    static synchronized List<Entry> list(Context c) {
        List<Entry> out = new ArrayList<Entry>();
        if (c == null) return out;
        try {
            SharedPreferences sp = c.getSharedPreferences("va", Context.MODE_PRIVATE);
            String raw = sp.getString(PREF_KEY, "[]");
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String t = o.optString("text", "").trim();
                if (t.length() > 0) {
                    out.add(new Entry(
                            o.optString("id", String.valueOf(i)),
                            o.optString("source", "Saved"),
                            t,
                            o.optLong("time", System.currentTimeMillis())));
                }
            }
        } catch (Throwable ignored) { }
        return out;
    }

    static synchronized void delete(Context c, String id) {
        try {
            List<Entry> items = list(c);
            JSONArray arr = new JSONArray();
            for (Entry e : items) {
                if (e.id.equals(id)) continue;
                arr.put(new JSONObject()
                        .put("id", e.id)
                        .put("source", e.source)
                        .put("text", e.text)
                        .put("time", e.time));
            }
            c.getSharedPreferences("va", Context.MODE_PRIVATE).edit()
                    .putString(PREF_KEY, arr.toString()).apply();
        } catch (Throwable ignored) { }
    }

    static synchronized void clearAll(Context c) {
        if (c == null) return;
        c.getSharedPreferences("va", Context.MODE_PRIVATE).edit()
                .remove(PREF_KEY).apply();
    }
}
