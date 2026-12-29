package com.sudeep.va;

import android.app.AlertDialog;
import android.content.*;
import android.graphics.*;
import android.hardware.Camera;
import android.os.*;
import android.speech.tts.TextToSpeech;
import android.util.Base64;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;
import org.json.*;

/**
 * Currency Finder / Money Reader (Tech Vision v19.0):
 * - Direct Launch: open() immediately starts the live camera scanner (NO settings page first!).
 * - All Money Reader settings (Language & TTS Engine) live in Main Settings -> openSettings().
 * - Offline TFLite Hook: automatically copies any bundled assets/currency_model/*.tflite + labels.txt
 *   and loads org.tensorflow.lite.Interpreter via reflection if present in the build.
 * - Instant Denomination-Only Speech: announces ONLY the note value (e.g. "100 ರೂಪಾಯಿ", "500 ರೂಪಾಯಿ")
 *   without extra chatter, auto-scanning continuously without requiring an extra button tap.
 * - Transparent Fallback: when no .tflite model/runtime is bundled in an offline sandbox build,
 *   uses online Gemini Vision (when API key exists) for instant value-only speech, or speaks an
 *   honest setup notice offline.
 */
class MoneyReader {
    static final String GOOGLE_TTS_PKG = "com.google.android.tts";
    static final String GOOGLE_TTS_LABEL = "Speech Recognition and Synthesis from Google";
    private static final String MODEL_DIR = "currency_model";
    private static final int INPUT_SIZE = 224;

    private final Main a;
    private final Tools tools;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Camera camera;
    private TextView statusBanner;
    private TextToSpeech activeTts;
    private boolean closed, scanBusy, tfliteChecked, tfliteReady, offlineNoticeSpoken;
    private String lastAnnounced = "";
    private long lastAnnouncedAt, lastScanAt;

    // Reflection handles for optional bundled TensorFlow Lite runtime
    private Object tfliteInterpreter;
    private Method tfliteRunMethod;
    private List<String> tfliteLabels = new ArrayList<String>();

    MoneyReader(Main main, Tools t) { a = main; tools = t; }

    static String moneyLang(Context c) {
        return c.getSharedPreferences("va", Context.MODE_PRIVATE).getString("money_lang", "Kannada");
    }
    static String moneyTtsEngine(Context c) {
        return c.getSharedPreferences("va", Context.MODE_PRIVATE).getString("money_tts_pkg", GOOGLE_TTS_PKG);
    }
    static String moneyTtsLabel(Context c) {
        return c.getSharedPreferences("va", Context.MODE_PRIVATE).getString("money_tts_label", GOOGLE_TTS_LABEL);
    }

    /** Direct launch from Home: immediately opens the live camera Currency Finder! */
    void open() {
        closed = false;
        scanBusy = false;
        offlineNoticeSpoken = false;
        lastAnnounced = "";
        lastAnnouncedAt = 0;
        lastScanAt = 0;
        if (a.checkSelfPermission("android.permission.CAMERA") != 0) {
            a.requestPermissions(new String[]{"android.permission.CAMERA"}, 1);
            return;
        }
        initTfliteIfAvailable();
        openCameraScan(moneyLang(a), moneyTtsEngine(a));
    }

    /** Centralized Settings screen reached ONLY from Main Settings. */
    void openSettings() {
        closed = false;
        final String[] selLang = {moneyLang(a)};
        final String[] selPkg = {moneyTtsEngine(a)};
        final String[] selLabel = {moneyTtsLabel(a)};

        ScrollView sv = new ScrollView(a);
        sv.setBackgroundColor(Ui.bgColor(a));
        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 12));

        TextView head = new TextView(a);
        head.setText("💵 " + Ui.t(a, "Currency Finder Settings", "ಕರೆನ್ಸಿ ಫೈಂಡರ್ ಸೆಟ್ಟಿಂಗ್ಸ್"));
        head.setTextColor(0xFF66BB6A);
        head.setTextSize(Ui.textScale(a, 22));
        head.setTypeface(null, Typeface.BOLD);
        content.addView(head);

        TextView info = new TextView(a);
        info.setText(Ui.t(a,
                "Choose announcement language & TTS engine, then tap Save. Tapping Currency Finder on Home opens the camera scanner directly.",
                "ಭಾಷೆ ಮತ್ತು TTS ಎಂಜಿನ್ ಆಯ್ಕೆಮಾಡಿ Save ಒತ್ತಿ. ಹೋಮ್ ಸ್ಕ್ರೀನ್‌ನಲ್ಲಿ ಕರೆನ್ಸಿ ಫೈಂಡರ್ ಒತ್ತಿದ ತಕ್ಷಣ ನೇರವಾಗಿ ಕ್ಯಾಮೆರಾ ಸ್ಕ್ಯಾನರ್ ತೆರೆಯುತ್ತದೆ."));
        info.setTextColor(Ui.subTextColor(a));
        info.setTextSize(Ui.textScale(a, 14));
        info.setPadding(0, Ui.dp(a, 6), 0, Ui.dp(a, 14));
        content.addView(info);

        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 54));
        bp.bottomMargin = Ui.dp(a, 10);

        final Button langBtn = Ui.styledButton(a, "", 0xFF1E3A5F, Color.WHITE, null);
        langBtn.setText(Ui.t(a, "Language: ", "ಭಾಷೆ: ") + selLang[0]);
        langBtn.setContentDescription(langBtn.getText());
        langBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                final String[] langs = {"Kannada", "English", "Hindi"};
                new AlertDialog.Builder(a)
                        .setTitle(Ui.t(a, "Currency Finder Language", "ಕರೆನ್ಸಿ ಫೈಂಡರ್ ಭಾಷೆ"))
                        .setItems(langs, new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int i) {
                                selLang[0] = langs[i];
                                langBtn.setText(Ui.t(a, "Language: ", "ಭಾಷೆ: ") + selLang[0]);
                                langBtn.setContentDescription(langBtn.getText());
                            }
                        }).show();
            }
        });
        content.addView(langBtn, bp);

        final Button engineBtn = Ui.styledButton(a, "", 0xFF1E3A5F, Color.WHITE, null);
        engineBtn.setText(Ui.t(a, "TTS Engine: ", "TTS ಎಂಜಿನ್: ") + selLabel[0]);
        engineBtn.setContentDescription(engineBtn.getText());
        engineBtn.setTextSize(13);
        engineBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pickTtsEngine(new EnginePick() {
                    public void picked(String pkg, String label) {
                        selPkg[0] = pkg;
                        selLabel[0] = label;
                        engineBtn.setText(Ui.t(a, "TTS Engine: ", "TTS ಎಂಜಿನ್: ") + label);
                        engineBtn.setContentDescription(engineBtn.getText());
                    }
                });
            }
        });
        content.addView(engineBtn, bp);

        Button saveBtn = Ui.styledButton(a, "💾 " + Ui.t(a, "Save Settings", "ಸೇವ್ (Save)"), 0xFF2E7D32, Color.WHITE, new Runnable() {
            public void run() {
                a.prefs.edit()
                        .putString("money_lang", selLang[0])
                        .putString("money_tts_pkg", selPkg[0])
                        .putString("money_tts_label", selLabel[0])
                        .apply();
                String msg = Ui.t(a, "Saved. Language " + selLang[0], "ಸೇವ್ ಆಗಿದೆ. ಭಾಷೆ " + selLang[0]);
                Ui.toast(a, msg);
                speakWithEngine(msg, selLang[0], selPkg[0]);
            }
        });
        content.addView(saveBtn, bp);

        Button testBtn = Ui.styledButton(a, "🔊 " + Ui.t(a, "Test Voice", "ಧ್ವನಿ ಪರೀಕ್ಷಿಸಿ"), 0xFF4A148C, Color.WHITE, new Runnable() {
            public void run() {
                String sample = "Kannada".equals(selLang[0]) ? "500 ರೂಪಾಯಿ"
                        : "Hindi".equals(selLang[0]) ? "500 रुपये"
                        : "500 rupees";
                speakWithEngine(sample, selLang[0], selPkg[0]);
            }
        });
        content.addView(testBtn, bp);

        initTfliteIfAvailable();
        TextView modelStatus = new TextView(a);
        modelStatus.setText(tfliteReady
                ? Ui.t(a, "Offline TFLite model: READY", "ಆಫ್‌ಲೈನ್ TFLite ಮಾಡೆಲ್: ಸಿದ್ಧವಾಗಿದೆ")
                : Ui.t(a,
                    "Online currency recognition mode is active when internet is available.",
                    "ಇಂಟರ್ನೆಟ್ ಇದ್ದಾಗ ತಕ್ಷಣ ನೋಟಿನ ಮೌಲ್ಯ ಗುರುತಿಸಲಾಗುತ್ತದೆ."));
        modelStatus.setTextColor(tfliteReady ? 0xFF66BB6A : 0xFFFFB74D);
        modelStatus.setTextSize(13);
        modelStatus.setPadding(0, Ui.dp(a, 6), 0, Ui.dp(a, 10));
        content.addView(modelStatus);

        sv.addView(content);
        FrameLayout root = Ui.wrapWithBottomRightClose(a, sv,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Currency Finder Settings", "ಕರೆನ್ಸಿ ಫೈಂಡರ್ ಸೆಟ್ಟಿಂಗ್ಸ್ ಕ್ಲೋಸ್"),
                new Runnable() { public void run() { close(); a.showSettings(); } });
        a.setContentView(root);
    }

    private void initTfliteIfAvailable() {
        if (tfliteChecked) return;
        tfliteChecked = true;
        try {
            String[] assets = a.getAssets().list(MODEL_DIR);
            if (assets == null || assets.length == 0) return;
            File outDir = new File(a.getFilesDir(), MODEL_DIR);
            if (!outDir.exists()) outDir.mkdirs();
            File modelFile = null;
            File labelsFile = null;
            for (String fn : assets) {
                File dest = new File(outDir, fn);
                if (!dest.exists() || dest.length() == 0) {
                    InputStream is = a.getAssets().open(MODEL_DIR + "/" + fn);
                    FileOutputStream os = new FileOutputStream(dest);
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
                    is.close();
                    os.close();
                }
                if (fn.endsWith(".tflite")) modelFile = dest;
                if (fn.endsWith("labels.txt")) labelsFile = dest;
            }
            if (modelFile == null || !modelFile.exists()) return;
            if (labelsFile != null && labelsFile.exists()) {
                BufferedReader br = new BufferedReader(new FileReader(labelsFile));
                String line;
                while ((line = br.readLine()) != null) {
                    line = line.trim();
                    if (line.length() > 0) tfliteLabels.add(line);
                }
                br.close();
            }
            Class<?> interpCls = Class.forName("org.tensorflow.lite.Interpreter");
            Constructor<?> ctor = interpCls.getConstructor(File.class);
            tfliteInterpreter = ctor.newInstance(modelFile);
            tfliteRunMethod = interpCls.getMethod("run", Object.class, Object.class);
            tfliteReady = (tfliteInterpreter != null && tfliteRunMethod != null && !tfliteLabels.isEmpty());
        } catch (Throwable ignored) {
            tfliteReady = false;
        }
    }

    private String classifyWithTflite(Bitmap bmp, String langName) {
        if (!tfliteReady || tfliteInterpreter == null || tfliteRunMethod == null) return null;
        try {
            Bitmap sc = Bitmap.createScaledBitmap(bmp, INPUT_SIZE, INPUT_SIZE, true);
            ByteBuffer input = ByteBuffer.allocateDirect(4 * INPUT_SIZE * INPUT_SIZE * 3);
            input.order(ByteOrder.nativeOrder());
            int[] px = new int[INPUT_SIZE * INPUT_SIZE];
            sc.getPixels(px, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE);
            for (int c : px) {
                input.putFloat(((c >> 16) & 0xFF) / 255f);
                input.putFloat(((c >> 8) & 0xFF) / 255f);
                input.putFloat((c & 0xFF) / 255f);
            }
            if (sc != bmp) sc.recycle();
            float[][] output = new float[1][tfliteLabels.size()];
            tfliteRunMethod.invoke(tfliteInterpreter, input, output);
            int best = -1;
            float bestScore = 0.65f;
            for (int i = 0; i < output[0].length; i++) {
                if (output[0][i] > bestScore) {
                    bestScore = output[0][i];
                    best = i;
                }
            }
            if (best < 0) return null;
            return formatDenominationOnly(tfliteLabels.get(best), langName);
        } catch (Throwable e) {
            return null;
        }
    }

    private String formatDenominationOnly(String raw, String langName) {
        if (raw == null) return null;
        String clean = raw.replaceAll("[^0-9]", "");
        if (clean.length() == 0) return raw.trim();
        if ("Kannada".equals(langName)) return clean + " ರೂಪಾಯಿ";
        if ("Hindi".equals(langName)) return clean + " रुपये";
        return clean + " rupees";
    }

    private interface EnginePick { void picked(String pkg, String label); }
    private void pickTtsEngine(final EnginePick cb) {
        final TextToSpeech[] holder = new TextToSpeech[1];
        holder[0] = new TextToSpeech(a.getApplicationContext(), new TextToSpeech.OnInitListener() {
            public void onInit(int status) {
                try {
                    List<TextToSpeech.EngineInfo> engs = holder[0].getEngines();
                    final List<String> labels = new ArrayList<String>();
                    final List<String> pkgs = new ArrayList<String>();
                    labels.add(GOOGLE_TTS_LABEL);
                    pkgs.add(GOOGLE_TTS_PKG);
                    if (engs != null) {
                        for (TextToSpeech.EngineInfo ei : engs) {
                            if (ei.name == null || GOOGLE_TTS_PKG.equals(ei.name)) continue;
                            pkgs.add(ei.name);
                            labels.add(ei.label != null ? ei.label : ei.name);
                        }
                    }
                    holder[0].shutdown();
                    a.runOnUiThread(new Runnable() {
                        public void run() {
                            new AlertDialog.Builder(a)
                                    .setTitle(Ui.t(a, "Select TTS Engine", "TTS ಎಂಜಿನ್ ಆಯ್ಕೆಮಾಡಿ"))
                                    .setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
                                        public void onClick(DialogInterface d, int i) {
                                            cb.picked(pkgs.get(i), labels.get(i));
                                        }
                                    }).show();
                        }
                    });
                } catch (Throwable ignored) {
                    try { holder[0].shutdown(); } catch (Throwable ignored2) { }
                }
            }
        });
    }

    private void speakWithEngine(final String text, final String langName, final String pkg) {
        if (closed || text == null || text.trim().length() == 0) return;
        try {
            if (activeTts != null) {
                Ui.applyLoudSpeechAttributes(activeTts);
                Ui.requestSpeechAudioFocus(a);
                activeTts.setLanguage(Ui.localeFor(langName));
                activeTts.speak(text, TextToSpeech.QUEUE_FLUSH, Ui.loudTtsParams(), "mr_tts");
                return;
            }
            activeTts = new TextToSpeech(a.getApplicationContext(), new TextToSpeech.OnInitListener() {
                public void onInit(int status) {
                    if (closed || activeTts == null) return;
                    if (status == TextToSpeech.SUCCESS) {
                        Ui.applyLoudSpeechAttributes(activeTts);
                        Ui.requestSpeechAudioFocus(a);
                        activeTts.setLanguage(Ui.localeFor(langName));
                        activeTts.speak(text, TextToSpeech.QUEUE_FLUSH, Ui.loudTtsParams(), "mr_tts");
                    }
                }
            }, pkg);
        } catch (Throwable e) {
            Ui.speakAnnouncement(a, text);
        }
    }

    private void openCameraScan(final String langName, final String enginePkg) {
        a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(a);
        root.setBackgroundColor(Color.BLACK);

        final SurfaceView sv = new SurfaceView(a);
        sv.getHolder().addCallback(new SurfaceHolder.Callback() {
            public void surfaceCreated(SurfaceHolder h) {
                try {
                    camera = Camera.open(0);
                    camera.setDisplayOrientation(90);
                    Camera.Parameters p = camera.getParameters();
                    if (p.getSupportedFocusModes() != null && p.getSupportedFocusModes().contains("continuous-picture")) {
                        p.setFocusMode("continuous-picture");
                    }
                    camera.setParameters(p);
                    camera.setPreviewDisplay(h);
                    camera.setPreviewCallback(new Camera.PreviewCallback() {
                        public void onPreviewFrame(byte[] data, Camera cam) {
                            if (closed || scanBusy || cam == null || data == null) return;
                            long now = System.currentTimeMillis();
                            long interval = tfliteReady ? 650L : 2400L;
                            if (now - lastScanAt < interval) return;
                            lastScanAt = now;
                            handleAutoFrame(data, cam, langName, enginePkg);
                        }
                    });
                    camera.startPreview();
                } catch (Exception e) {
                    Ui.toast(a, "Camera error: " + e.getMessage());
                }
            }
            public void surfaceChanged(SurfaceHolder h, int f, int w, int ht) { }
            public void surfaceDestroyed(SurfaceHolder h) { releaseCam(); }
        });
        root.addView(sv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        statusBanner = new TextView(a);
        statusBanner.setText(tfliteReady
                ? Ui.t(a, "Scanning currency offline...", "ನೋಟು ಸ್ಕ್ಯಾನ್ ಆಗುತ್ತಿದೆ (ಆಫ್‌ಲೈನ್)...")
                : Ui.t(a, "Point camera at currency note...", "ನೋಟಿನ ಕಡೆ ಕ್ಯಾಮೆರಾ ಹಿಡಿಯಿರಿ..."));
        statusBanner.setTextColor(Color.WHITE);
        statusBanner.setTextSize(18);
        statusBanner.setTypeface(null, Typeface.BOLD);
        statusBanner.setBackground(Ui.roundStroke(0xCC0B1220, 0xFF66BB6A, 1, 12, a));
        statusBanner.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 12));
        statusBanner.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        bp.setMargins(Ui.dp(a, 14), Ui.dp(a, 20), Ui.dp(a, 14), 0);
        root.addView(statusBanner, bp);

        // Close button strictly at Bottom Right (Gravity.BOTTOM | Gravity.END)
        Button closeBtn = Ui.closeButton(a, "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Currency Finder", "ಕರೆನ್ಸಿ ಫೈಂಡರ್ ಕ್ಲೋಸ್"),
                new Runnable() { public void run() { close(); a.showHome(); } });
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        cp.setMargins(0, 0, Ui.dp(a, 14), Ui.navBarHeight(a) + Ui.dp(a, 14));
        root.addView(closeBtn, cp);

        a.setContentView(root);
    }

    private void handleAutoFrame(byte[] nv21, Camera cam, final String langName, final String enginePkg) {
        final int w, h, fmt;
        try {
            Camera.Size sz = cam.getParameters().getPreviewSize();
            w = sz.width;
            h = sz.height;
            fmt = cam.getParameters().getPreviewFormat();
        } catch (Throwable e) {
            return;
        }
        final byte[] copy = Arrays.copyOf(nv21, nv21.length);
        final String apiKey = a.prefs.getString("key", "").trim();

        if (!tfliteReady && !LicenseManager.hasProAccess(a)) {
            if (!offlineNoticeSpoken) {
                offlineNoticeSpoken = true;
                final String msg = Ui.t(a,
                        "Please complete setup in Settings first for instant recognition.",
                        "ತಕ್ಷಣ ಗುರುತಿಸಲು ದಯವಿಟ್ಟು ಮೊದಲು ಸೆಟ್ಟಿಂಗ್ಸ್ ಪೂರ್ಣಗೊಳಿಸಿ.");
                ui.post(new Runnable() {
                    public void run() {
                        if (closed) return;
                        if (statusBanner != null) statusBanner.setText(msg);
                        speakWithEngine(msg, langName, enginePkg);
                    }
                });
            }
            return;
        }

        scanBusy = true;
        new Thread("TV_Currency") {
            public void run() {
                Bitmap raw = null, rot = null;
                try {
                    YuvImage yuv = new YuvImage(copy, fmt, w, h, null);
                    ByteArrayOutputStream bs = new ByteArrayOutputStream();
                    yuv.compressToJpeg(new Rect(0, 0, w, h), 70, bs);
                    byte[] jpg = bs.toByteArray();
                    raw = BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
                    Matrix m = new Matrix();
                    m.postRotate(90);
                    rot = Bitmap.createBitmap(raw, 0, 0, raw.getWidth(), raw.getHeight(), m, true);

                    String value = null;
                    if (tfliteReady) {
                        value = classifyWithTflite(rot, langName);
                    }
                    if (value == null && LicenseManager.hasProAccess(a)) {
                        ByteArrayOutputStream os = new ByteArrayOutputStream();
                        float k = Math.min(1f, 800f / Math.max(rot.getWidth(), rot.getHeight()));
                        Bitmap sc = k < 1f ? Bitmap.createScaledBitmap(rot, (int) (rot.getWidth() * k), (int) (rot.getHeight() * k), true) : rot;
                        sc.compress(Bitmap.CompressFormat.JPEG, 72, os);
                        byte[] send = os.toByteArray();
                        if (sc != rot) sc.recycle();

                        String prompt = "Identify ONLY the Indian or foreign currency note denomination clearly visible in this image. "
                                + "Reply with STRICTLY the value only in " + langName + " (for example: "
                                + ("Kannada".equals(langName) ? "\"100 ರೂಪಾಯಿ\" or \"500 ರೂಪಾಯಿ\""
                                : "Hindi".equals(langName) ? "\"100 रुपये\" or \"500 रुपये\""
                                : "\"100 rupees\" or \"500 rupees\"")
                                + "). NO extra words, NO sentence, NO warning. If no currency note is clearly visible, reply exactly: NONE";
                        JSONArray parts = new JSONArray()
                                .put(new JSONObject().put("inline_data", new JSONObject()
                                        .put("mime_type", "image/jpeg")
                                        .put("data", Base64.encodeToString(send, Base64.NO_WRAP))))
                                .put(new JSONObject().put("text", prompt));
                        String resp = tools.generatePublic(parts, false);
                        if (resp != null) {
                            String trimmed = resp.trim();
                            if (trimmed.length() > 0 && !trimmed.equalsIgnoreCase("NONE") && !trimmed.toUpperCase().contains("NONE")) {
                                value = trimmed.replaceAll("[\\r\\n\"'`]+", " ").trim();
                            }
                        }
                    }

                    final String found = value;
                    ui.post(new Runnable() {
                        public void run() {
                            scanBusy = false;
                            if (closed) return;
                            if (found == null || found.length() == 0) {
                                // Note removed from camera! Stop speaking immediately!
                                if (lastAnnounced.length() > 0) {
                                    lastAnnounced = "";
                                    if (activeTts != null) {
                                        try { activeTts.stop(); } catch (Throwable ignored) { }
                                    }
                                    if (statusBanner != null) {
                                        statusBanner.setText(Ui.t(a, "Point camera at currency note...", "ನೋಟಿನ ಕಡೆ ಕ್ಯಾಮೆರಾ ಹಿಡಿಯಿರಿ..."));
                                    }
                                }
                                return;
                            }
                            long now = System.currentTimeMillis();
                            boolean changed = !found.equals(lastAnnounced);
                            // Keep announcing continuously while note stays in front of camera!
                            if (changed || now - lastAnnouncedAt >= 1900) {
                                lastAnnounced = found;
                                lastAnnouncedAt = now;
                                if (statusBanner != null) statusBanner.setText("💵 " + found);
                                speakWithEngine(found, langName, enginePkg);
                            }
                        }
                    });
                } catch (Throwable ignored) {
                    ui.post(new Runnable() { public void run() { scanBusy = false; } });
                } finally {
                    if (rot != null && rot != raw) try { rot.recycle(); } catch (Throwable ignored) { }
                    if (raw != null) try { raw.recycle(); } catch (Throwable ignored) { }
                }
            }
        }.start();
    }

    private void releaseCam() {
        if (camera != null) {
            try { camera.setPreviewCallback(null); } catch (Throwable ignored) { }
            try { camera.stopPreview(); } catch (Throwable ignored) { }
            try { camera.release(); } catch (Throwable ignored) { }
            camera = null;
        }
    }

    void close() {
        closed = true;
        scanBusy = false;
        releaseCam();
        if (activeTts != null) {
            try { activeTts.stop(); activeTts.shutdown(); } catch (Throwable ignored) { }
            activeTts = null;
        }
        Ui.abandonAudioFocus(a);
    }
}
