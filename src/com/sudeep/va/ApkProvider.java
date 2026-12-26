package com.sudeep.va;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;

/** Serves the downloaded update APK safely from internal storage (files/updates/) or cache fallback. */
public class ApkProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    private File file(Uri uri) throws FileNotFoundException {
        if (uri == null || getContext() == null) throw new FileNotFoundException("Invalid URI");
        String name = uri.getLastPathSegment();
        if (name == null || name.trim().length() == 0 || name.contains("..") || name.contains("/")) {
            throw new FileNotFoundException("Invalid file name");
        }
        File updatesDir = new File(getContext().getFilesDir(), "updates");
        File f1 = new File(updatesDir, name);
        if (f1.exists() && isInside(updatesDir, f1)) return f1;
        File cacheDir = getContext().getCacheDir();
        File f2 = new File(cacheDir, name);
        if (f2.exists() && isInside(cacheDir, f2)) return f2;
        return f1;
    }

    private static boolean isInside(File parent, File child) {
        try {
            String p = parent.getCanonicalPath() + File.separator;
            return child.getCanonicalPath().startsWith(p);
        } catch (Throwable e) {
            return false;
        }
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) { return "application/vnd.android.package-archive"; }

    @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String o) {
        MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        try {
            File f = file(uri);
            c.addRow(new Object[]{f.getName(), f.length()});
        } catch (Throwable ignored) { }
        return c;
    }

    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
