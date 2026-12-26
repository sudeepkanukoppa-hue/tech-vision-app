package com.sudeep.va;
import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import java.util.*;

/** All on-phone history, notes, article queue, and Knowledge Hub bookmarks. Never uploaded anywhere. */
class Db extends SQLiteOpenHelper {
    static class Row {
        long id; String a, b; long time;
        Row(long id, String a, String b, long time) { this.id = id; this.a = a; this.b = b; this.time = time; }
    }
    static class NoteRow {
        long id, time; String title, folder, text, audio;
        NoteRow(long id, String title, String folder, String text, String audio, long time) {
            this.id = id; this.title = title; this.folder = folder; this.text = text; this.audio = audio; this.time = time;
        }
    }
    static class BookmarkRow {
        long id, time; String title, body, source, link, lang;
        BookmarkRow(long id, String title, String body, String source, String link, String lang, long time) {
            this.id = id; this.title = title; this.body = body; this.source = source;
            this.link = link; this.lang = lang; this.time = time;
        }
    }

    Db(Context c) { super(c, "vision_assistant.db", null, 3); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE history(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT, text TEXT, time INTEGER)");
        db.execSQL("CREATE TABLE notes(id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT, audio TEXT, title TEXT DEFAULT '', folder TEXT DEFAULT 'General', time INTEGER)");
        db.execSQL("CREATE TABLE articles(id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT, hash TEXT UNIQUE, time INTEGER)");
        db.execSQL("CREATE TABLE IF NOT EXISTS bookmarks(id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, body TEXT, source TEXT, link TEXT, lang TEXT, hash TEXT UNIQUE, time INTEGER)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {
        if (oldV < 2) {
            try { db.execSQL("ALTER TABLE notes ADD COLUMN title TEXT DEFAULT ''"); } catch (Exception ignored) { }
            try { db.execSQL("ALTER TABLE notes ADD COLUMN folder TEXT DEFAULT 'General'"); } catch (Exception ignored) { }
        }
        if (oldV < 3) {
            try {
                db.execSQL("CREATE TABLE IF NOT EXISTS bookmarks(id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, body TEXT, source TEXT, link TEXT, lang TEXT, hash TEXT UNIQUE, time INTEGER)");
            } catch (Exception ignored) { }
        }
    }

    void addHistory(String kind, String text) {
        ContentValues v = new ContentValues();
        v.put("kind", kind); v.put("text", text); v.put("time", System.currentTimeMillis());
        getWritableDatabase().insert("history", null, v);
        trim("history", 300);
    }

    void addNote(String text, String audio) { addNote("", "General", text, audio); }
    long addNote(String title, String folder, String text, String audio) {
        ContentValues v = new ContentValues();
        v.put("title", title == null ? "" : title);
        v.put("folder", folder == null || folder.length() == 0 ? "General" : folder);
        v.put("text", text); v.put("audio", audio); v.put("time", System.currentTimeMillis());
        return getWritableDatabase().insert("notes", null, v);
    }
    void updateNote(long id, String title, String folder, String text) {
        ContentValues v = new ContentValues();
        v.put("title", title == null ? "" : title);
        v.put("folder", folder == null || folder.length() == 0 ? "General" : folder);
        v.put("text", text); v.put("time", System.currentTimeMillis());
        getWritableDatabase().update("notes", v, "id=?", new String[]{String.valueOf(id)});
    }
    List<NoteRow> listNotes() {
        List<NoteRow> out = new ArrayList<NoteRow>();
        Cursor c = getReadableDatabase().rawQuery("SELECT id,title,folder,text,audio,time FROM notes ORDER BY time DESC", null);
        while (c.moveToNext()) out.add(new NoteRow(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5)));
        c.close();
        return out;
    }

    /** Returns false if this exact text was already queued (no duplicates). */
    boolean addArticle(String text) {
        String hash = String.valueOf(text.trim().hashCode());
        ContentValues v = new ContentValues();
        v.put("text", text); v.put("hash", hash); v.put("time", System.currentTimeMillis());
        long id = getWritableDatabase().insertWithOnConflict("articles", null, v, SQLiteDatabase.CONFLICT_IGNORE);
        return id != -1;
    }

    // ---- Knowledge Hub Bookmarks (Offline persistent) ----
    boolean addBookmark(String title, String body, String source, String link, String lang) {
        String t = title == null ? "" : title.trim();
        String l = link == null ? "" : link.trim();
        String hash = String.valueOf((t + "|" + l).hashCode());
        ContentValues v = new ContentValues();
        v.put("title", t);
        v.put("body", body == null ? "" : body.trim());
        v.put("source", source == null ? "" : source.trim());
        v.put("link", l);
        v.put("lang", lang == null ? "English" : lang);
        v.put("hash", hash);
        v.put("time", System.currentTimeMillis());
        long id = getWritableDatabase().insertWithOnConflict("bookmarks", null, v, SQLiteDatabase.CONFLICT_IGNORE);
        return id != -1;
    }

    boolean isBookmarked(String title, String link) {
        String t = title == null ? "" : title.trim();
        String l = link == null ? "" : link.trim();
        String hash = String.valueOf((t + "|" + l).hashCode());
        Cursor c = getReadableDatabase().rawQuery("SELECT id FROM bookmarks WHERE hash=? LIMIT 1", new String[]{hash});
        boolean found = c.moveToFirst();
        c.close();
        return found;
    }

    void removeBookmarkByKey(String title, String link) {
        String t = title == null ? "" : title.trim();
        String l = link == null ? "" : link.trim();
        String hash = String.valueOf((t + "|" + l).hashCode());
        getWritableDatabase().delete("bookmarks", "hash=?", new String[]{hash});
    }

    void deleteBookmark(long id) {
        getWritableDatabase().delete("bookmarks", "id=?", new String[]{String.valueOf(id)});
    }

    List<BookmarkRow> listBookmarks() {
        List<BookmarkRow> out = new ArrayList<BookmarkRow>();
        Cursor c = getReadableDatabase().rawQuery("SELECT id,title,body,source,link,lang,time FROM bookmarks ORDER BY time DESC", null);
        while (c.moveToNext()) {
            out.add(new BookmarkRow(c.getLong(0), c.getString(1), c.getString(2), c.getString(3),
                    c.getString(4), c.getString(5), c.getLong(6)));
        }
        c.close();
        return out;
    }

    private void trim(String table, int max) {
        getWritableDatabase().execSQL("DELETE FROM " + table + " WHERE id NOT IN (SELECT id FROM " + table + " ORDER BY id DESC LIMIT " + max + ")");
    }
    List<Row> list(String table, String a, String b) {
        List<Row> out = new ArrayList<Row>();
        Cursor c = getReadableDatabase().rawQuery("SELECT id," + a + "," + b + ",time FROM " + table + " ORDER BY id DESC", null);
        while (c.moveToNext()) out.add(new Row(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3)));
        c.close();
        return out;
    }
    void delete(String table, long id) { getWritableDatabase().delete(table, "id=?", new String[]{String.valueOf(id)}); }
    void clear(String table) { getWritableDatabase().delete(table, null, null); }
}
