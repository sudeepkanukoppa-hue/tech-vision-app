package com.sudeep.va;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import java.io.*;
import java.lang.reflect.Method;
import java.util.*;

/**
 * Reflection-safe On-Device Offline OCR Engine (Tesseract4Android 4.9.0 + Google ML Kit).
 *
 * - Automatically copies bundled traineddata models (eng.traineddata, kan.traineddata,
 *   hin.traineddata if present) from assets/tessdata/ into app-private files/tessdata/
 *   atomically on first launch (safe across app updates!).
 * - Uses Tesseract4Android (com.googlecode.tesseract.android.TessBaseAPI) via reflection
 *   when compiled with Gradle / GitHub Actions.
 * - Falls back to Google ML Kit Text Recognition (Latin / Devanagari) via reflection
 *   when present.
 * - Compiles cleanly with zero external jars under build.sh too!
 */
class LocalTessOcr {
    private static final String[] MODEL_FILES = {"eng.traineddata", "kan.traineddata", "hin.traineddata"};
    private static final Object COPY_LOCK = new Object();
    private static volatile boolean copyAttempted;

    /** Ensures bundled traineddata models are copied to files/tessdata/ asynchronously. */
    static void ensureModelsAsync(final Context ctx) {
        if (copyAttempted || ctx == null) return;
        final Context app = ctx.getApplicationContext();
        Thread t = new Thread("TV_TessCopy") {
            public void run() {
                ensureModelsSync(app);
            }
        };
        t.setDaemon(true);
        t.start();
    }

    /** Copies any bundled assets/tessdata/*.traineddata files into files/tessdata/ atomically. */
    static boolean ensureModelsSync(Context ctx) {
        if (ctx == null) return false;
        synchronized (COPY_LOCK) {
            copyAttempted = true;
            try {
                File outDir = new File(ctx.getFilesDir(), "tessdata");
                if (!outDir.exists() && !outDir.mkdirs()) return false;
                AssetManager am = ctx.getAssets();
                String[] list;
                try {
                    list = am.list("tessdata");
                } catch (Throwable e) {
                    return false;
                }
                if (list == null || list.length == 0) return false;
                boolean anyReady = false;
                for (String name : list) {
                    if (name == null || !name.toLowerCase(Locale.US).endsWith(".traineddata")) continue;
                    File dest = new File(outDir, name);
                    long expected = assetSize(am, "tessdata/" + name);
                    if (dest.exists() && dest.length() > 100000L && (expected <= 0 || dest.length() == expected)) {
                        anyReady = true;
                        continue;
                    }
                    File tmp = new File(outDir, name + ".tmp");
                    InputStream in = null;
                    FileOutputStream fos = null;
                    try {
                        in = am.open("tessdata/" + name);
                        fos = new FileOutputStream(tmp);
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                        fos.flush();
                        fos.close();
                        fos = null;
                        if (dest.exists()) dest.delete();
                        if (tmp.renameTo(dest) && dest.length() > 100000L) {
                            anyReady = true;
                        }
                    } catch (Throwable ignored) {
                        try { tmp.delete(); } catch (Throwable ig2) { }
                    } finally {
                        if (in != null) try { in.close(); } catch (Throwable ignored) { }
                        if (fos != null) try { fos.close(); } catch (Throwable ignored) { }
                    }
                }
                return anyReady;
            } catch (Throwable e) {
                return false;
            }
        }
    }

    private static long assetSize(AssetManager am, String path) {
        android.content.res.AssetFileDescriptor afd = null;
        try {
            afd = am.openFd(path);
            return afd.getLength();
        } catch (Throwable ignored) {
            return -1L;
        } finally {
            if (afd != null) try { afd.close(); } catch (Throwable ignored) { }
        }
    }

    /** Returns true if at least one offline model file exists inside files/tessdata/. */
    static boolean hasBundledModels(Context ctx) {
        if (ctx == null) return false;
        File dir = new File(ctx.getFilesDir(), "tessdata");
        for (String m : MODEL_FILES) {
            File f = new File(dir, m);
            if (f.exists() && f.length() > 100000L) return true;
        }
        return false;
    }

    /** Returns true if Tesseract4Android native library is linked in this build. */
    static boolean isTesseractAvailable() {
        try {
            Class.forName("com.googlecode.tesseract.android.TessBaseAPI");
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** Returns true if Google ML Kit Text Recognition is linked in this build. */
    static boolean isMlKitAvailable() {
        try {
            Class.forName("com.google.mlkit.vision.text.TextRecognition");
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    static boolean isAnyEngineAvailable() {
        return isTesseractAvailable() || isMlKitAvailable();
    }

    /** Recognizes text from raw image bytes using offline Tesseract4Android (kan+eng / hin+eng / eng) or ML Kit. */
    static String recognizeImage(Context ctx, byte[] imageBytes, String langPref) {
        if (ctx == null || imageBytes == null || imageBytes.length == 0 || !isAnyEngineAvailable()) return "";
        Bitmap bmp = null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.length, bounds);
            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            while (maxDim / sample > 2000) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            bmp = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.length, opts);
            if (bmp == null) return "";
            return recognizeBitmap(ctx, bmp, langPref);
        } catch (Throwable e) {
            return "";
        } finally {
            if (bmp != null) try { bmp.recycle(); } catch (Throwable ignored) { }
        }
    }

    /** Recognizes text from a Bitmap using offline Tesseract4Android first, then ML Kit fallback. */
    static String recognizeBitmap(Context ctx, Bitmap bmp, String langPref) {
        if (ctx == null || bmp == null) return "";
        ensureModelsSync(ctx);

        if (isTesseractAvailable() && hasBundledModels(ctx)) {
            String tText = recognizeWithTesseract(ctx, bmp, langPref);
            if (tText != null && tText.trim().length() > 0) return tText.trim();
        }
        if (isMlKitAvailable()) {
            String mText = recognizeWithMlKit(bmp, langPref);
            if (mText != null && mText.trim().length() > 0) return mText.trim();
        }
        return "";
    }

    /** Renders scanned PDF pages via PdfRenderer and runs offline OCR on each page. */
    static String ocrPdf(Context ctx, byte[] rawPdf, String langPref) {
        if (ctx == null || rawPdf == null || rawPdf.length == 0 || !isAnyEngineAvailable()) return "";
        ensureModelsSync(ctx);
        File tmp = null;
        ParcelFileDescriptor pfd = null;
        PdfRenderer renderer = null;
        try {
            tmp = new File(ctx.getCacheDir(), "tv_local_ocr_" + System.currentTimeMillis() + ".pdf");
            FileOutputStream fos = new FileOutputStream(tmp);
            fos.write(rawPdf);
            fos.close();
            pfd = ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY);
            renderer = new PdfRenderer(pfd);
            int count = Math.min(renderer.getPageCount(), 40);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < count; i++) {
                PdfRenderer.Page page = renderer.openPage(i);
                int w = Math.min(1650, Math.max(1000, page.getWidth() * 2));
                int h = Math.round((float) page.getHeight() * w / Math.max(1, page.getWidth()));
                Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                bmp.eraseColor(0xFFFFFFFF);
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                page.close();
                String pt = recognizeBitmap(ctx, bmp, langPref);
                bmp.recycle();
                if (pt != null && pt.trim().length() > 0) {
                    if (sb.length() > 0) sb.append("\n\n");
                    if (count > 1) sb.append("--- Page ").append(i + 1).append(" ---\n");
                    sb.append(pt.trim());
                }
            }
            return sb.toString().trim();
        } catch (Throwable e) {
            return "";
        } finally {
            try { if (renderer != null) renderer.close(); } catch (Throwable ignored) { }
            try { if (pfd != null) pfd.close(); } catch (Throwable ignored) { }
            if (tmp != null) try { tmp.delete(); } catch (Throwable ignored) { }
        }
    }

    private static String pickLanguages(Context ctx, String langPref) {
        File dir = new File(ctx.getFilesDir(), "tessdata");
        boolean hasKan = new File(dir, "kan.traineddata").length() > 100000L;
        boolean hasEng = new File(dir, "eng.traineddata").length() > 100000L;
        boolean hasHin = new File(dir, "hin.traineddata").length() > 100000L;
        String pref = langPref == null ? "" : langPref.toLowerCase(Locale.US);
        if (pref.contains("kannada") || pref.contains("kn")) {
            if (hasKan && hasEng) return "kan+eng";
            if (hasKan) return "kan";
        } else if (pref.contains("hindi") || pref.contains("hi")) {
            if (hasHin && hasEng) return "hin+eng";
            if (hasHin) return "hin";
        }
        // Mixed fallback: Kannada + English when both exist, else English
        if (hasKan && hasEng) return "kan+eng";
        if (hasEng) return "eng";
        if (hasKan) return "kan";
        if (hasHin) return "hin";
        return "eng";
    }

    private static String recognizeWithTesseract(Context ctx, Bitmap bmp, String langPref) {
        Object api = null;
        try {
            Class<?> cls = Class.forName("com.googlecode.tesseract.android.TessBaseAPI");
            api = cls.getDeclaredConstructor().newInstance();
            Method init = cls.getMethod("init", String.class, String.class);
            String dataPath = ctx.getFilesDir().getAbsolutePath();
            String langs = pickLanguages(ctx, langPref);
            Boolean ok = (Boolean) init.invoke(api, dataPath, langs);
            if (ok == null || !ok) return "";
            cls.getMethod("setImage", Bitmap.class).invoke(api, bmp);
            Object res = cls.getMethod("getUTF8Text").invoke(api);
            return res == null ? "" : String.valueOf(res).trim();
        } catch (Throwable e) {
            return "";
        } finally {
            if (api != null) {
                try { api.getClass().getMethod("recycle").invoke(api); } catch (Throwable ignored) { }
            }
        }
    }

    private static String recognizeWithMlKit(Bitmap bmp, String langPref) {
        Object recognizer = null;
        try {
            Class<?> imgCls = Class.forName("com.google.mlkit.vision.common.InputImage");
            Object image = imgCls.getMethod("fromBitmap", Bitmap.class, int.class).invoke(null, bmp, 0);

            String pref = langPref == null ? "" : langPref.toLowerCase(Locale.US);
            Object options = null;
            if (pref.contains("hindi") || pref.contains("hi")) {
                try {
                    Class<?> devBuilderCls = Class.forName("com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions$Builder");
                    Object b = devBuilderCls.getDeclaredConstructor().newInstance();
                    options = devBuilderCls.getMethod("build").invoke(b);
                } catch (Throwable ignored) { }
            }
            if (options == null) {
                Class<?> latCls = Class.forName("com.google.mlkit.vision.text.latin.TextRecognizerOptions");
                options = latCls.getField("DEFAULT_OPTIONS").get(null);
            }

            Class<?> optIface = Class.forName("com.google.mlkit.vision.text.TextRecognizerOptionsInterface");
            Class<?> recFactory = Class.forName("com.google.mlkit.vision.text.TextRecognition");
            recognizer = recFactory.getMethod("getClient", optIface).invoke(null, options);
            Object task = recognizer.getClass().getMethod("process", imgCls).invoke(recognizer, image);

            Class<?> tasksCls = Class.forName("com.google.android.gms.tasks.Tasks");
            Class<?> taskCls = Class.forName("com.google.android.gms.tasks.Task");
            Object textObj = tasksCls.getMethod("await", taskCls).invoke(null, task);
            Object res = textObj.getClass().getMethod("getText").invoke(textObj);
            return res == null ? "" : String.valueOf(res).trim();
        } catch (Throwable e) {
            return "";
        } finally {
            if (recognizer != null) {
                try { recognizer.getClass().getMethod("close").invoke(recognizer); } catch (Throwable ignored) { }
            }
        }
    }
}
