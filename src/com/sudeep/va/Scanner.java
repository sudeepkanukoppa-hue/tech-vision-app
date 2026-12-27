package com.sudeep.va;

import android.app.AlertDialog;
import android.content.*;
import android.graphics.*;
import android.hardware.*;
import android.hardware.Camera;
import android.media.MediaPlayer;
import android.os.*;
import android.speech.*;
import android.view.*;
import android.widget.*;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.*;
import org.json.*;

/**
 * "ಫೋಟೋ ಗೈಡರ್" (Photo Guider) — Tech Vision v17:
 * - On open, AI speaks: "ನೀವು ಯಾವ ಫೋಟೋ ತೆಗೆಯಬೇಕು? ಮನುಷ್ಯ, ವಸ್ತು ಅಥವಾ ಡಾಕ್ಯುಮೆಂಟ್?"
 *   with quick tap buttons (Person / Object / Document) and voice recognition.
 * - Real-time subject-aware guidance (Kannada/English):
 *   "ಕ್ಯಾಮೆರಾನ ಮುಂದೆ ತಗೊಳ್ಳಿ", "ಹಿಂದೆ ತಗೊಳ್ಳಿ", "ಎಡಕ್ಕೆ ಸರಿಸಿ", "ಬಲಕ್ಕೆ ಸರಿಸಿ".
 * - Manual Pinch-to-Zoom (ScaleGestureDetector) + Zoom +/- buttons with live zoom badge.
 * - When framed cleanly, speaks: "ಫೋಟೋ ಸರಿಯಾಗಿದೆ, ಈಗ ಫೋಟೋ ತೆಗಿಯಿರಿ" with a prominent Take Photo button.
 * - Saves captured photo to Pictures/TechVision/ (MediaStore on API 29+) and announces via TTS,
 *   plus offers immediate OCR / Describe option!
 * - Ambient Light Sensor (TYPE_LIGHT) + Auto-Torch + Voice Commands.
 * - Close button strictly at Bottom Right (Gravity.BOTTOM | Gravity.END).
 */
class Scanner implements SensorEventListener, Live.Listener {
    private static final float DIM_LUX = 22f;
    private static final float DARK_AUTO_TORCH_LUX = 12f;
    private static final String LIVE_TOOLS = "[{\"functionDeclarations\":["
            + "{\"name\":\"adjust_zoom\",\"description\":\"Adjust camera zoom percentage (0 to 100) only if helpful\",\"parameters\":{\"type\":\"OBJECT\",\"properties\":{\"percent\":{\"type\":\"INTEGER\"}}}},"
            + "{\"name\":\"toggle_torch\",\"description\":\"Turn camera flashlight torch on or off\",\"parameters\":{\"type\":\"OBJECT\",\"properties\":{\"on\":{\"type\":\"BOOLEAN\"}}}},"
            + "{\"name\":\"mark_ready\",\"description\":\"Call when the chosen subject (person, object, or document) is completely inside the frame, clear, and ready for the user to take the photo\"}"
            + "]}]";

    private final Main a;
    private final Tools tools;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Camera camera;
    private SurfaceView preview;
    private TextView guideText, zoomBadge;
    private LinearLayout subjectBar;
    private Button torchBtn, takePhotoBtn;
    private SensorManager sensors;
    private MediaPlayer voicePlayer;
    private int voiceGen;
    private SpeechRecognizer voiceCmd;
    private Live live;
    private ScaleGestureDetector scaleDetector;

    private boolean closed, torchOn, capturing, liveReady, readyAnnounced;
    private int readyStreak, maxZoom, currentZoom;
    private long lastSpokenAt, lastLightWarnAt, lastFrameAt, lastLiveFrameAt, lastReadyAnnounceAt;
    private String targetSubject = ""; // "person", "object", "document"

    Scanner(Main main, Tools t) { a = main; tools = t; }

    void start() {
        if (a.checkSelfPermission("android.permission.CAMERA") != 0) {
            a.requestPermissions(new String[]{"android.permission.CAMERA"}, 1);
            return;
        }
        closed = false;
        capturing = false;
        torchOn = false;
        liveReady = false;
        readyAnnounced = false;
        readyStreak = 0;
        currentZoom = 0;
        maxZoom = 0;
        targetSubject = "";
        lastSpokenAt = 0;
        lastLightWarnAt = 0;
        lastLiveFrameAt = 0;
        lastReadyAnnounceAt = 0;

        a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        FrameLayout root = new FrameLayout(a);
        root.setBackgroundColor(Color.BLACK);

        // Live camera preview surface with Pinch-to-Zoom!
        preview = new SurfaceView(a);
        preview.getHolder().addCallback(new SurfaceHolder.Callback() {
            public void surfaceCreated(SurfaceHolder holder) { openCamera(holder); }
            public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) { }
            public void surfaceDestroyed(SurfaceHolder holder) { releaseCamera(); }
        });
        scaleDetector = new ScaleGestureDetector(a, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                if (camera == null || maxZoom <= 0) return false;
                float factor = d.getScaleFactor();
                int delta = Math.round((factor - 1f) * maxZoom * 0.85f);
                if (delta == 0 && Math.abs(factor - 1f) > 0.02f) delta = factor > 1f ? 1 : -1;
                setZoomRaw(currentZoom + delta);
                return true;
            }
        });
        preview.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY; long downAt;
            public boolean onTouch(View v, MotionEvent ev) {
                if (scaleDetector != null) scaleDetector.onTouchEvent(ev);
                if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                    downX = ev.getX(); downY = ev.getY(); downAt = System.currentTimeMillis();
                } else if (ev.getAction() == MotionEvent.ACTION_UP) {
                    long dt = System.currentTimeMillis() - downAt;
                    float dist = Math.abs(ev.getX() - downX) + Math.abs(ev.getY() - downY);
                    int pw = Math.max(1, v.getWidth());
                    // Side-edge tap repeats / continues live guidance without speaking!
                    if (dt < 380 && dist < Ui.dp(a, 24) && (ev.getX() < pw * 0.24f || ev.getX() > pw * 0.76f)) {
                        requestFreshGuidance("side tap");
                    }
                }
                return true;
            }
        });
        root.addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Framing guide border overlay
        View guideBox = new View(a);
        guideBox.setBackground(Ui.roundStroke(0x00000000, 0xCC29B6F6, 3, 14, a));
        FrameLayout.LayoutParams gbp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        int m = Ui.dp(a, 24);
        gbp.setMargins(m, Ui.dp(a, 124), m, Ui.dp(a, 126));
        root.addView(guideBox, gbp);

        // Top Header + Live Guidance Banner
        LinearLayout topWrap = new LinearLayout(a);
        topWrap.setOrientation(LinearLayout.VERTICAL);

        guideText = new TextView(a);
        guideText.setText(Ui.t(a,
                "Photo Guider: Which photo do you want to take? (Person, Object, or Document)",
                "ಫೋಟೋ ಗೈಡರ್: ನೀವು ಯಾವ ಫೋಟೋ ತೆಗೆಯಬೇಕು? (ಮನುಷ್ಯ, ವಸ್ತು ಅಥವಾ ಡಾಕ್ಯುಮೆಂಟ್)"));
        guideText.setTextColor(Color.WHITE);
        guideText.setTextSize(16);
        guideText.setGravity(Gravity.CENTER);
        guideText.setBackground(Ui.roundStroke(0xDD0B1220, 0xFF29B6F6, 1, 12, a));
        guideText.setPadding(Ui.dp(a, 12), Ui.dp(a, 9), Ui.dp(a, 12), Ui.dp(a, 9));
        topWrap.addView(guideText);

        // Quick Subject Selector Chips
        subjectBar = new LinearLayout(a);
        subjectBar.setOrientation(LinearLayout.HORIZONTAL);
        subjectBar.setGravity(Gravity.CENTER);
        subjectBar.setPadding(0, Ui.dp(a, 6), 0, 0);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sp.setMargins(Ui.dp(a, 3), 0, Ui.dp(a, 3), 0);

        Button pBtn = Ui.styledButton(a, "👤 " + Ui.t(a, "Person", "ಮನುಷ್ಯ"), 0xFF1565C0, Color.WHITE, new Runnable() {
            public void run() { selectSubject("person"); }
        });
        pBtn.setTextSize(12);
        subjectBar.addView(pBtn, sp);

        Button oBtn = Ui.styledButton(a, "📦 " + Ui.t(a, "Object", "ವಸ್ತು"), 0xFF6A1B9A, Color.WHITE, new Runnable() {
            public void run() { selectSubject("object"); }
        });
        oBtn.setTextSize(12);
        subjectBar.addView(oBtn, sp);

        Button dBtn = Ui.styledButton(a, "📄 " + Ui.t(a, "Document", "ಡಾಕ್ಯುಮೆಂಟ್"), 0xFF2E7D32, Color.WHITE, new Runnable() {
            public void run() { selectSubject("document"); }
        });
        dBtn.setTextSize(12);
        subjectBar.addView(dBtn, sp);
        topWrap.addView(subjectBar);

        FrameLayout.LayoutParams gp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        gp.setMargins(Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 14), 0);
        root.addView(topWrap, gp);

        // Right-side Manual Zoom +/- controls + Live % badge
        LinearLayout zoomCol = new LinearLayout(a);
        zoomCol.setOrientation(LinearLayout.VERTICAL);
        zoomCol.setGravity(Gravity.CENTER_HORIZONTAL);
        zoomCol.setBackground(Ui.round(0xAA0B1220, 12, a));
        zoomCol.setPadding(Ui.dp(a, 4), Ui.dp(a, 6), Ui.dp(a, 4), Ui.dp(a, 6));

        Button zIn = Ui.styledButton(a, "+", 0xFF1E3A5F, Color.WHITE, new Runnable() {
            public void run() { adjustZoomStep(1); }
        });
        zIn.setMinHeight(Ui.dp(a, 38));
        zIn.setMinimumWidth(Ui.dp(a, 42));
        zIn.setTextSize(18);
        zoomCol.addView(zIn);

        zoomBadge = new TextView(a);
        zoomBadge.setText("1.0x");
        zoomBadge.setTextColor(0xFFFFD54F);
        zoomBadge.setTextSize(12);
        zoomBadge.setGravity(Gravity.CENTER);
        zoomBadge.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 4));
        zoomCol.addView(zoomBadge);

        Button zOut = Ui.styledButton(a, "−", 0xFF1E3A5F, Color.WHITE, new Runnable() {
            public void run() { adjustZoomStep(-1); }
        });
        zOut.setMinHeight(Ui.dp(a, 38));
        zOut.setMinimumWidth(Ui.dp(a, 42));
        zOut.setTextSize(18);
        zoomCol.addView(zOut);

        FrameLayout.LayoutParams zp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL | Gravity.END);
        zp.rightMargin = Ui.dp(a, 10);
        root.addView(zoomCol, zp);

        // Bottom Controls Bar: Torch, Voice, Take Photo (prominent), Close (strictly Bottom Right)
        LinearLayout bottomRow = new LinearLayout(a);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        bottomRow.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        bottomRow.setBackground(Ui.round(0xCC0B1220, 0, a));
        bottomRow.setPadding(Ui.dp(a, 8), Ui.dp(a, 8), Ui.dp(a, 10), Ui.dp(a, 12));

        torchBtn = Ui.styledButton(a, "🔦", 0xFF37474F, Color.WHITE, new Runnable() {
            public void run() { setTorch(!torchOn, true); }
        });
        torchBtn.setContentDescription(Ui.t(a, "Torch", "ಟಾರ್ಚ್"));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f);
        bp.rightMargin = Ui.dp(a, 5);
        bottomRow.addView(torchBtn, bp);

        Button voiceBtn = Ui.styledButton(a, "🎤", 0xFF4A148C, Color.WHITE, new Runnable() {
            public void run() { listenForCommand(); }
        });
        voiceBtn.setContentDescription(Ui.t(a, "Voice command", "ಧ್ವನಿ ಆಜ್ಞೆ"));
        bottomRow.addView(voiceBtn, bp);

        takePhotoBtn = Ui.styledButton(a, "📸 " + Ui.t(a, "Capture Photo", "ಫೋಟೋ ಕ್ಯಾಪ್ಚರ್"), 0xFF2E7D32, Color.WHITE, new Runnable() {
            public void run() { triggerCapture(); }
        });
        takePhotoBtn.setTextSize(14);
        takePhotoBtn.setContentDescription(Ui.t(a, "Capture Photo", "ಫೋಟೋ ಕ್ಯಾಪ್ಚರ್"));
        LinearLayout.LayoutParams tpp = new LinearLayout.LayoutParams(0, Ui.dp(a, 52), 1.9f);
        tpp.rightMargin = Ui.dp(a, 6);
        bottomRow.addView(takePhotoBtn, tpp);

        Button closeBtn = Ui.closeButton(a, "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Photo Guider", "ಫೋಟೋ ಗೈಡರ್ ಕ್ಲೋಸ್"),
                new Runnable() {
                    public void run() { close(); a.showHome(); }
                });
        closeBtn.setTextSize(13);
        bottomRow.addView(closeBtn);

        FrameLayout.LayoutParams brp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        root.addView(bottomRow, brp);

        a.setContentView(root);

        initTts();
        registerLightSensor();
        startGeminiLiveGuidance();
    }

    private void selectSubject(String subject) {
        targetSubject = subject;
        readyStreak = 0;
        readyAnnounced = false;
        String label = "person".equals(subject) ? Ui.t(a, "Person", "ಮನುಷ್ಯ")
                : "object".equals(subject) ? Ui.t(a, "Object", "ವಸ್ತು")
                : Ui.t(a, "Document", "ಡಾಕ್ಯುಮೆಂಟ್");
        if (guideText != null) {
            guideText.setText(Ui.t(a,
                    "Photo Guider: " + label + " — Pinch or tap +/- to zoom",
                    "ಫೋಟೋ ಗೈಡರ್: " + label + " — ಜೂಮ್‌ಗೆ ಪಿಂಚ್ ಅಥವಾ +/- ಒತ್ತಿ"));
        }
        speak(Ui.t(a,
                "Okay, point the camera at the " + label + ". I will guide you live.",
                "ಸರಿ, " + label + " ಕಡೆಗೆ ಕ್ಯಾಮೆರಾ ಹಿಡಿಯಿರಿ. ನಾನು ಲೈವ್ ಗೈಡ್ ಮಾಡುತ್ತೇನೆ."), true);
        startGeminiLiveGuidance();
    }

    private void startGeminiLiveGuidance() {
        String key = a.prefs.getString("key", "").trim();
        if (key.length() == 0) {
            Ui.toast(a, Ui.t(a,
                    "Please complete setup in Settings first.",
                    "ದಯವಿಟ್ಟು ಮೊದಲು ಸೆಟ್ಟಿಂಗ್ಸ್ ಪೂರ್ಣಗೊಳಿಸಿ."));
            return;
        }
        if (live != null) { live.close(); live = null; liveReady = false; }
        String lang = Ui.lang(a);
        String subj = targetSubject.length() == 0 ? "object or document" : targetSubject;
        boolean hasMic = a.checkSelfPermission("android.permission.RECORD_AUDIO") == 0;
        String rules = "You are Tech Vision Photo Guider, a continuous real-time camera framing assistant for a blind user. "
                + "Target subject: " + subj + ". Speak concisely and continuously in " + lang + ". "
                + "NEVER mention Gemini, API keys, or internal technologies. NEVER auto-capture the photo. "
                + "Analyze the live camera video frames every few seconds and guide the user clearly using exact phrases like: "
                + (Ui.isKn(a)
                    ? "\"ವ್ಯಕ್ತಿ ಕಾಣಿಸುತ್ತಿಲ್ಲ, ಮುಂದೆ ಹೋಗಿ\", \"ಹಿಂದೆ ಹೋಗಿ\", \"ಮೇಲೆ / ಅಪ್ ಇದೆ\", \"ಕೆಳಗೆ ತಿರುಗಿಸಿ\", \"ಎಡಕ್ಕೆ ಸರಿಸಿ\", \"ಬಲಕ್ಕೆ ಸರಿಸಿ\", \"ಇಲ್ಲಿ ಸರಿಯಾಗಿ ಬೆಳಕಿಲ್ಲ\". "
                    : "\"Person not visible, move forward\", \"Move back\", \"It is too high\", \"Tilt down slightly\", \"Move slightly left\", \"Move slightly right\", \"Lighting is low here\". ")
                + "When the ENTIRE " + subj + " fits cleanly, straight, and sharply inside the frame, call mark_ready and say: "
                + (Ui.isKn(a)
                    ? "\"ಈಗ ಕರೆಕ್ಟ್ ಆಗಿ ಕಾಣಿಸುತ್ತಿದ್ದಾರೆ, ಫೋಟೋ ತೆಗೆಯಬಹುದು\"."
                    : "\"Framed correctly now, you can take the photo.\"");
        live = new Live(key, rules, LIVE_TOOLS, Ui.selectedVoice(a), hasMic, this);
    }

    // ---- Live.Listener ----
    public void ready() {
        liveReady = true;
        if (live != null) {
            String subj = targetSubject.length() == 0 ? "person, object, or document" : targetSubject;
            live.sendText(Ui.isKn(a)
                    ? "ಆನ್‌ಲೈನ್ ಫೋಟೋ ಮತ್ತು ಡಾಕ್ಯುಮೆಂಟ್ ಗೈಡರ್ ಶುರುವಾಗಿದೆ. " + subj + " ಸರಿಯಾಗಿ ಕಾಣಿಸುತ್ತಿದೆಯೇ ಎಂದು ನಿರಂತರವಾಗಿ ಗೈಡ್ ಮಾಡಿ ('ಕ್ಯಾಮೆರಾ ಸರಿಯಾಗಿ ಇಡಿ', 'ಸ್ವಲ್ಪ ರೈಟ್‌ಗೆ ಹೋಗಿ'). ಚೆನ್ನಾಗಿ ಕಂಡ ತಕ್ಷಣ mark_ready ಕಾಲ್ ಮಾಡಿ 'ಈಗ ಚೆನ್ನಾಗಿ ಕಾಣಿಸುತ್ತಿದೆ, ಈಗ ಕ್ಯಾಪ್ಚರ್ ಮಾಡಿ' ಎಂದು ಹೇಳಿ."
                    : "Online Photo & Document Guider started. Continuously guide framing for the " + subj + ". Call mark_ready when clear and say capture now.");
        }
    }
    public void heard() { }
    public void turnDone() { }
    public void failed(String why) {
        liveReady = false;
        live = null;
    }
    public void tools(JSONArray calls) {
        if (closed || capturing || live == null) return;
        JSONArray done = new JSONArray();
        try {
            for (int i = 0; i < calls.length(); i++) {
                JSONObject c = calls.getJSONObject(i);
                String name = c.getString("name");
                JSONObject args = c.optJSONObject("args");
                String res = "OK";
                if ("adjust_zoom".equals(name)) {
                    int pct = args != null ? args.optInt("percent", 0) : 0;
                    res = setZoomPercent(pct);
                } else if ("toggle_torch".equals(name)) {
                    boolean on = args == null || args.optBoolean("on", true);
                    setTorch(on, false);
                    res = on ? "Torch ON" : "Torch OFF";
                } else if ("mark_ready".equals(name)) {
                    announcePhotoReady();
                    res = "Ready announced to user";
                }
                done.put(new JSONObject().put("id", c.optString("id")).put("name", name)
                        .put("response", new JSONObject().put("result", res)));
            }
            live.send(new JSONObject().put("toolResponse", new JSONObject().put("functionResponses", done)).toString());
        } catch (Exception ignored) { }
    }

    private void announcePhotoReady() {
        long now = System.currentTimeMillis();
        if (now - lastReadyAnnounceAt < 4500) return;
        lastReadyAnnounceAt = now;
        readyAnnounced = true;
        ui.post(new Runnable() {
            public void run() {
                if (closed) return;
                String msg = Ui.t(a,
                        "It is clear and straight now, the photo looks great, you can capture the photo now.",
                        "ಈಗ ಕ್ಲಿಯರ್ ಆಗಿ / ನೇರವಾಗಿ ಕಾಣಿಸ್ತಾ ಇದೆ, ಫೋಟೋದಲ್ಲಿ ಸರಿಯಾಗಿ ಕಾಣುತ್ತೆ, ಇವಾಗ ಫೋಟೋ ತೆಗಿಬಹುದು");
                if (guideText != null) {
                    guideText.setText(msg);
                    guideText.setBackground(Ui.roundStroke(0xDD1B5E20, 0xFF00E676, 2, 12, a));
                }
                if (takePhotoBtn != null) takePhotoBtn.setBackground(Ui.round(0xFF00C853, 10, a));
                Ui.playOpenChime();
                if (!liveReady) speak(msg, true);
            }
        });
    }

    private void adjustZoomStep(int dir) {
        if (maxZoom <= 0) {
            Ui.shortToast(a, Ui.t(a, "Zoom not supported", "ಜೂಮ್ ಲಭ್ಯವಿಲ್ಲ"));
            return;
        }
        int step = Math.max(1, maxZoom / 8);
        setZoomRaw(currentZoom + dir * step);
    }

    private String setZoomPercent(int pct) {
        if (maxZoom <= 0) return "Zoom not supported";
        int target = Math.round(maxZoom * (Math.max(0, Math.min(100, pct)) / 100f));
        setZoomRaw(target);
        return "Zoom set";
    }

    private void setZoomRaw(int target) {
        if (camera == null || maxZoom <= 0) return;
        try {
            int clamped = Math.max(0, Math.min(maxZoom, target));
            Camera.Parameters p = camera.getParameters();
            if (!p.isZoomSupported()) return;
            p.setZoom(clamped);
            camera.setParameters(p);
            currentZoom = clamped;
            final String ratioStr;
            List<Integer> ratios = p.getZoomRatios();
            if (ratios != null && clamped < ratios.size()) {
                ratioStr = String.format(Locale.US, "%.1fx", ratios.get(clamped) / 100f);
            } else {
                ratioStr = Math.round(100f * clamped / maxZoom) + "%";
            }
            ui.post(new Runnable() {
                public void run() {
                    if (zoomBadge != null) zoomBadge.setText(ratioStr);
                }
            });
        } catch (Exception ignored) { }
    }

    private void initTts() {
        // Backend voice prompt only (no system TextToSpeech!)
        speak(Ui.t(a,
                "Which photo do you want to take? Person, object, or document?",
                "ನೀವು ಯಾವ ಫೋಟೋ ತೆಗೆಯಬೇಕು? ಮನುಷ್ಯ, ವಸ್ತು ಅಥವಾ ಡಾಕ್ಯುಮೆಂಟ್?"), true);
    }

    private void stopVoicePlayer() {
        if (voicePlayer != null) {
            try { voicePlayer.stop(); } catch (Throwable ignored) { }
            try { voicePlayer.release(); } catch (Throwable ignored) { }
            voicePlayer = null;
        }
    }

    private void speakBackendVoice(final android.content.Context ctx, final String msg, final boolean allowAfterClose) {
        final String key = ctx.getSharedPreferences("va", android.content.Context.MODE_PRIVATE).getString("key", "").trim();
        if (key.length() == 0) return;
        final String voice = Ui.selectedVoice(ctx);
        final int myGen = ++voiceGen;
        new Thread("TV_ScannerVoice") {
            public void run() {
                try {
                    byte[] pcm = Ui.fetchGeminiTtsPcm(key, msg, voice);
                    final File wav = new File(ctx.getCacheDir(), "pg_v_" + System.currentTimeMillis() + ".wav");
                    Ui.writeWavFile(wav, pcm);
                    final MediaPlayer mp = new MediaPlayer();
                    mp.setDataSource(wav.getPath());
                    mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                        public void onCompletion(MediaPlayer m) {
                            try { m.release(); } catch (Throwable ignored) { }
                            if (voicePlayer == m) voicePlayer = null;
                            try { wav.delete(); } catch (Throwable ignored) { }
                        }
                    });
                    mp.prepare();
                    ui.post(new Runnable() {
                        public void run() {
                            if ((!allowAfterClose && closed) || myGen != voiceGen) {
                                try { mp.release(); } catch (Throwable ignored) { }
                                return;
                            }
                            stopVoicePlayer();
                            voicePlayer = mp;
                            mp.start();
                        }
                    });
                } catch (Throwable ignored) { }
            }
        }.start();
    }

    private void speak(String msg, boolean force) {
        if (closed) return;
        if (liveReady && !force) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastSpokenAt < 2200) return;
        lastSpokenAt = now;
        if (guideText != null) guideText.setText(msg);
        if (!liveReady) speakBackendVoice(a.getApplicationContext(), msg, false);
    }

    private long lastShakeAt;

    private void requestFreshGuidance(String reason) {
        long now = System.currentTimeMillis();
        if (closed || capturing || now - lastShakeAt < 1800) return;
        lastShakeAt = now;
        Ui.pulseVibrate(a, 45);
        if (liveReady && live != null && live.open) {
            String subj = targetSubject.length() == 0 ? "person, object, or document" : targetSubject;
            live.sendText(Ui.isKn(a)
                    ? "ಈಗ ಕ್ಯಾಮೆರಾ ಫ್ರೇಮ್ ಪರಿಶೀಲಿಸಿ " + subj + " ಬಗ್ಗೆ ತಕ್ಷಣ ಮಾರ್ಗದರ್ಶನ ನೀಡಿ (ಮುಂದೆ ಹೋಗಿ, ಹಿಂದೆ ಹೋಗಿ, ಎಡಕ್ಕೆ/ಬಲಕ್ಕೆ, ಅಥವಾ ಈಗ ಕರೆಕ್ಟ್ ಆಗಿ ಕಾಣಿಸುತ್ತಿದ್ದಾರೆ, ಫೋಟೋ ತೆಗೆಯಬಹುದು)."
                    : "Check the current camera frame right now and continue guiding framing for the " + subj + " immediately.");
        } else {
            lastSpokenAt = 0;
            String fallbackMsg = Ui.t(a,
                    "Hold steady — guiding you now. Tap Capture Photo when ready.",
                    "ಸ್ಥಿರವಾಗಿ ಹಿಡಿಯಿರಿ — ಗೈಡ್ ಮಾಡುತ್ತಿದ್ದೇನೆ. ಸರಿಯಾದಾಗ ಫೋಟೋ ಕ್ಯಾಪ್ಚರ್ ಒತ್ತಿ.");
            speak(fallbackMsg, true);
        }
    }

    private void registerLightSensor() {
        sensors = (SensorManager) a.getSystemService(Context.SENSOR_SERVICE);
        if (sensors == null) return;
        Sensor light = sensors.getDefaultSensor(Sensor.TYPE_LIGHT);
        if (light != null) sensors.registerListener(this, light, SensorManager.SENSOR_DELAY_NORMAL);
        Sensor lin = sensors.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION);
        if (lin != null) sensors.registerListener(this, lin, SensorManager.SENSOR_DELAY_UI);
        else {
            Sensor acc = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (acc != null) sensors.registerListener(this, acc, SensorManager.SENSOR_DELAY_UI);
        }
    }

    public void onSensorChanged(SensorEvent e) {
        if (closed) return;
        int type = e.sensor.getType();
        if (type == Sensor.TYPE_LINEAR_ACCELERATION || type == Sensor.TYPE_ACCELEROMETER) {
            double mag = Math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]);
            double linear = type == Sensor.TYPE_LINEAR_ACCELERATION ? mag : Math.abs(mag - 9.81);
            if (linear > 11.0) {
                requestFreshGuidance("shake");
            }
            return;
        }
        if (type != Sensor.TYPE_LIGHT) return;
        float lux = e.values[0];
        long now = System.currentTimeMillis();
        if (lux < DARK_AUTO_TORCH_LUX && !torchOn && camera != null) {
            setTorch(true, true);
        } else if (lux < DIM_LUX && !torchOn && now - lastLightWarnAt > 6500) {
            lastLightWarnAt = now;
            speak(Ui.t(a, "Lighting is low here", "ಇಲ್ಲಿ ಸರಿಯಾಗಿ ಬೆಳಕಿಲ್ಲ"), true);
        }
    }

    public void onAccuracyChanged(Sensor sensor, int accuracy) { }

    private void setTorch(boolean on, boolean announce) {
        if (camera == null) return;
        try {
            Camera.Parameters p = camera.getParameters();
            List<String> modes = p.getSupportedFlashModes();
            if (modes == null || !modes.contains("torch")) return;
            p.setFlashMode(on ? "torch" : "off");
            camera.setParameters(p);
            torchOn = on;
            if (torchBtn != null) {
                torchBtn.setBackground(Ui.round(on ? 0xFFF9A825 : 0xFF37474F, 10, a));
            }
            if (announce) {
                speak(on ? Ui.t(a, "Torch turned on", "ಟಾರ್ಚ್ ಆನ್ ಆಗಿದೆ")
                        : Ui.t(a, "Torch turned off", "ಟಾರ್ಚ್ ಆಫ್ ಆಗಿದೆ"), true);
            }
        } catch (Exception ignored) { }
    }

    private void listenForCommand() {
        if (a.checkSelfPermission("android.permission.RECORD_AUDIO") != 0) {
            a.requestPermissions(new String[]{"android.permission.RECORD_AUDIO"}, 1);
            return;
        }
        try {
            if (voiceCmd != null) voiceCmd.destroy();
            voiceCmd = SpeechRecognizer.createSpeechRecognizer(a);
            voiceCmd.setRecognitionListener(new RecognitionListener() {
                public void onReadyForSpeech(Bundle b) {
                    Ui.shortToast(a, Ui.t(a,
                            "Say: Person, Object, Document, Torch on, or Take photo",
                            "ಹೇಳಿ: ಮನುಷ್ಯ, ವಸ್ತು, ಡಾಕ್ಯುಮೆಂಟ್, ಟಾರ್ಚ್, ಅಥವಾ ಫೋಟೋ ತೆಗೆಯಿರಿ"));
                }
                public void onBeginningOfSpeech() { }
                public void onRmsChanged(float v) { }
                public void onBufferReceived(byte[] b) { }
                public void onEndOfSpeech() { }
                public void onError(int e) { }
                public void onResults(Bundle results) {
                    ArrayList<String> list = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list == null || list.isEmpty()) return;
                    String cmd = list.get(0).toLowerCase();
                    if (cmd.contains("person") || cmd.contains("human") || cmd.contains("man") || cmd.contains("woman")
                            || cmd.contains("ಮನುಷ್ಯ") || cmd.contains("ವ್ಯಕ್ತಿ")) {
                        selectSubject("person");
                    } else if (cmd.contains("object") || cmd.contains("thing") || cmd.contains("ವಸ್ತು")) {
                        selectSubject("object");
                    } else if (cmd.contains("doc") || cmd.contains("paper") || cmd.contains("page")
                            || cmd.contains("ಡಾಕ್ಯುಮೆಂಟ್") || cmd.contains("ಪೇಪರ್")) {
                        selectSubject("document");
                    } else if (cmd.contains("off") || cmd.contains("ಆಫ್")) {
                        setTorch(false, true);
                    } else if (cmd.contains("torch") || cmd.contains("flash") || cmd.contains("light") || cmd.contains("ಟಾರ್ಚ್")) {
                        setTorch(true, true);
                    } else if (cmd.contains("photo") || cmd.contains("capture") || cmd.contains("take")
                            || cmd.contains("click") || cmd.contains("ಫೋಟೋ") || cmd.contains("ಸ್ಕ್ಯಾನ್")) {
                        triggerCapture();
                    }
                }
                public void onPartialResults(Bundle b) { }
                public void onEvent(int i, Bundle b) { }
            });
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Ui.isKn(a) ? "kn-IN" : "en-IN");
            voiceCmd.startListening(intent);
        } catch (Exception e) {
            Ui.shortToast(a, Ui.t(a, "Voice command unavailable", "ಧ್ವನಿ ಆಜ್ಞೆ ಲಭ್ಯವಿಲ್ಲ"));
        }
    }

    private void openCamera(SurfaceHolder holder) {
        if (closed) return;
        try {
            camera = Camera.open(0);
            camera.setDisplayOrientation(90);
            Camera.Parameters p = camera.getParameters();
            Camera.Size best = p.getPreviewSize();
            for (Camera.Size z : p.getSupportedPreviewSizes()) {
                if (Math.abs(z.width - 1280) < Math.abs(best.width - 1280)) best = z;
            }
            p.setPreviewSize(best.width, best.height);
            List<String> focus = p.getSupportedFocusModes();
            if (focus != null && focus.contains("continuous-picture")) p.setFocusMode("continuous-picture");
            if (p.isZoomSupported()) {
                maxZoom = p.getMaxZoom();
            }
            camera.setParameters(p);
            camera.setPreviewDisplay(holder);
            camera.startPreview();
            ui.postDelayed(loop, 550);
        } catch (Exception e) {
            close();
            Ui.toast(a, Ui.t(a, "Camera did not open: ", "ಕ್ಯಾಮೆರಾ ತೆರೆಯಲಿಲ್ಲ: ") + e.getMessage());
            a.showHome();
        }
    }

    private final Runnable loop = new Runnable() {
        public void run() {
            if (closed || capturing || camera == null) return;
            long now = System.currentTimeMillis();
            if (now - lastFrameAt > 390) {
                lastFrameAt = now;
                try {
                    camera.setOneShotPreviewCallback(new Camera.PreviewCallback() {
                        public void onPreviewFrame(byte[] data, Camera c) {
                            if (!closed && !capturing) analyzeFrame(data, c);
                        }
                    });
                } catch (Exception ignored) { }
            }
            ui.postDelayed(this, 420);
        }
    };

    private void analyzeFrame(byte[] yData, Camera c) {
        try {
            Camera.Size s = c.getParameters().getPreviewSize();
            int w = s.width, h = s.height;
            long now = System.currentTimeMillis();

            if (liveReady && live != null && live.open && now - lastLiveFrameAt > 650) {
                lastLiveFrameAt = now;
                final byte[] nv21 = yData;
                final int fw = w, fh = h;
                new Thread() {
                    public void run() {
                        try {
                            ByteArrayOutputStream raw = new ByteArrayOutputStream(32768);
                            new YuvImage(nv21, ImageFormat.NV21, fw, fh, null)
                                    .compressToJpeg(new Rect(0, 0, fw, fh), 48, raw);
                            Bitmap bmp = BitmapFactory.decodeByteArray(raw.toByteArray(), 0, raw.size());
                            Matrix m = new Matrix();
                            m.postRotate(90);
                            float scale = Math.min(1f, 512f / Math.max(bmp.getWidth(), bmp.getHeight()));
                            m.postScale(scale, scale);
                            Bitmap rot = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
                            ByteArrayOutputStream out = new ByteArrayOutputStream(24576);
                            rot.compress(Bitmap.CompressFormat.JPEG, 50, out);
                            if (live != null && live.open) live.sendFrame(out.toByteArray());
                            bmp.recycle();
                            if (rot != bmp) rot.recycle();
                        } catch (Throwable ignored) { }
                    }
                }.start();
            }

            int step = Math.max(4, w / 80);
            int topE = 0, botE = 0, leftE = 0, rightE = 0, centerE = 0;
            int topC = 0, botC = 0, leftC = 0, rightC = 0, centerC = 0;
            long lumSum = 0;
            int lumCount = 0;

            for (int row = step; row < h - step; row += step) {
                for (int col = step; col < w - step; col += step) {
                    int idx = row * w + col;
                    int y = yData[idx] & 0xFF;
                    int gx = Math.abs((yData[idx + step] & 0xFF) - (yData[idx - step] & 0xFF));
                    int gy = Math.abs((yData[idx + step * w] & 0xFF) - (yData[idx - step * w] & 0xFF));
                    int grad = gx + gy;
                    lumSum += y;
                    lumCount++;
                    boolean strong = grad > 36;
                    float pn = (float) col / w;
                    float pm = 1f - (float) row / h;
                    if (pn < 0.14f) { topC++; if (strong) topE++; }
                    else if (pn > 0.86f) { botC++; if (strong) botE++; }
                    if (pm < 0.14f) { leftC++; if (strong) leftE++; }
                    else if (pm > 0.86f) { rightC++; if (strong) rightE++; }
                    if (pn >= 0.25f && pn <= 0.75f && pm >= 0.25f && pm <= 0.75f) {
                        centerC++;
                        if (strong) centerE++;
                    }
                }
            }
            int avgLum = lumCount > 0 ? (int) (lumSum / lumCount) : 128;
            if (avgLum < 42 && !torchOn) {
                setTorch(true, true);
            } else if (avgLum < 58 && !torchOn && now - lastLightWarnAt > 6500) {
                lastLightWarnAt = now;
                speak(Ui.t(a, "Lighting is low here", "ಇಲ್ಲಿ ಸರಿಯಾಗಿ ಬೆಳಕಿಲ್ಲ"), true);
            }

            if (liveReady || targetSubject.length() == 0) return;

            float topR = topC > 0 ? (float) topE / topC : 0;
            float botR = botC > 0 ? (float) botE / botC : 0;
            float leftR = leftC > 0 ? (float) leftE / leftC : 0;
            float rightR = rightC > 0 ? (float) rightE / rightC : 0;
            float cenR = centerC > 0 ? (float) centerE / centerC : 0;

            String cue;
            boolean isReady = false;
            if (cenR < 0.035f) {
                cue = Ui.t(a, "Too far, move closer or zoom in", "ದೂರ ಇದೆ, ಸ್ವಲ್ಪ ಹತ್ರ ತನ್ನಿ / ಜೂಮ್ ಮಾಡಿ");
            } else if (topR > 0.28f && botR > 0.28f && leftR > 0.28f && rightR > 0.28f) {
                cue = Ui.t(a, "Move back slightly", "ಹಿಂದೆ ತಗೊಳ್ಳಿ");
            } else if (leftR > 0.26f && rightR < 0.12f) {
                cue = Ui.t(a, "Move left", "ಎಡಕ್ಕೆ ಸರಿಸಿ");
            } else if (rightR > 0.26f && leftR < 0.12f) {
                cue = Ui.t(a, "Move right", "ಬಲಕ್ಕೆ ಸರಿಸಿ");
            } else if (topR > 0.26f && botR < 0.12f) {
                cue = Ui.t(a, "It is too high", "ಮೇಲೆ / ಅಪ್ ಇದೆ");
            } else if (botR > 0.26f && topR < 0.12f) {
                cue = Ui.t(a, "Tilt down slightly", "ಕೆಳಗೆ ತಿರುಗಿಸಿ");
            } else {
                isReady = true;
                cue = Ui.t(a,
                        "It is clear and straight now, the photo looks great, you can capture the photo now.",
                        "ಈಗ ಕ್ಲಿಯರ್ ಆಗಿ / ನೇರವಾಗಿ ಕಾಣಿಸ್ತಾ ಇದೆ, ಫೋಟೋದಲ್ಲಿ ಸರಿಯಾಗಿ ಕಾಣುತ್ತೆ, ಇವಾಗ ಫೋಟೋ ತೆಗಿಬಹುದು");
            }

            if (isReady) {
                readyStreak++;
                if (readyStreak >= 2 && !readyAnnounced) {
                    announcePhotoReady();
                }
            } else {
                readyStreak = 0;
                readyAnnounced = false;
                if (guideText != null) guideText.setBackground(Ui.roundStroke(0xDD0B1220, 0xFF29B6F6, 1, 12, a));
                speak(cue, false);
            }
        } catch (Exception ignored) { }
    }

    private void triggerCapture() {
        if (closed || capturing || camera == null) return;
        capturing = true;
        Ui.playOpenChime();
        speak(Ui.t(a, "Capturing photo", "ಫೋಟೋ ತೆಗೆಯುತ್ತಿದೆ"), true);
        try {
            camera.takePicture(null, null, new Camera.PictureCallback() {
                public void onPictureTaken(byte[] data, Camera c) {
                    processCaptured(data);
                }
            });
        } catch (Exception e) {
            capturing = false;
            Ui.toast(a, Ui.t(a, "Capture failed: ", "ಕ್ಯಾಪ್ಚರ್ ವಿಫಲ: ") + e.getMessage());
        }
    }

    private void processCaptured(byte[] rawJpeg) {
        if (closed) return;
        close();
        try {
            Bitmap bmp = BitmapFactory.decodeByteArray(rawJpeg, 0, rawJpeg.length);
            Matrix m = new Matrix();
            m.postRotate(90);
            Bitmap rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
            ByteArrayOutputStream saveStream = new ByteArrayOutputStream();
            rotated.compress(Bitmap.CompressFormat.JPEG, 92, saveStream);
            final byte[] fullJpeg = saveStream.toByteArray();

            // Save directly to Pictures/TechVision/ and announce via backend voice!
            String fileName = "TechVision_Photo_" + System.currentTimeMillis() + ".jpg";
            String savedPath = "";
            try {
                savedPath = Ui.saveImageToPictures(a, fileName, fullJpeg);
                String voiceMsg = Ui.t(a,
                        "Photo saved in Pictures TechVision folder",
                        "ಫೋಟೋ ಸೇವ್ ಆಗಿದೆ");
                Ui.toast(a, Ui.t(a, "Photo saved: " + savedPath, "ಫೋಟೋ ಸೇವ್ ಆಗಿದೆ: " + savedPath));
                speakBackendVoice(a.getApplicationContext(), voiceMsg, true);
            } catch (Throwable se) {
                Ui.toast(a, Ui.t(a, "Photo save failed: ", "ಫೋಟೋ ಸೇವ್ ವಿಫಲ: ") + se.getMessage());
            }

            float scale = Math.min(1f, 1600f / Math.max(rotated.getWidth(), rotated.getHeight()));
            Bitmap scaled = scale < 1f
                    ? Bitmap.createScaledBitmap(rotated, (int) (rotated.getWidth() * scale), (int) (rotated.getHeight() * scale), true)
                    : rotated;
            ByteArrayOutputStream ocrStream = new ByteArrayOutputStream();
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, ocrStream);
            final byte[] ocrJpeg = ocrStream.toByteArray();
            bmp.recycle();
            if (rotated != bmp) rotated.recycle();
            if (scaled != rotated) scaled.recycle();

            final String finalSaved = savedPath;
            new AlertDialog.Builder(a)
                    .setTitle(Ui.t(a, "Photo Saved!", "ಫೋಟೋ ಸೇವ್ ಆಗಿದೆ!"))
                    .setMessage(Ui.t(a,
                            "Saved to: " + finalSaved + "\n\nWhat would you like to do?",
                            "ಸೇವ್ ಆದ ಜಾಗ: " + finalSaved + "\n\nಈಗ ಏನು ಮಾಡಬೇಕು?"))
                    .setPositiveButton(Ui.t(a, "Read / Describe (OCR)", "ಓದಿ / ವಿವರಿಸಿ (OCR)"), new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int i) {
                            if (tools.readyPublic()) {
                                tools.ocrAndOpenView(
                                        Ui.t(a, "Photo Guider Result", "ಫೋಟೋ ಗೈಡರ್ ಫಲಿತಾಂಶ"),
                                        "image/jpeg", ocrJpeg,
                                        Ui.dualColumnVisionPrompt(Ui.lang(a),
                                                "Extract all text or describe clearly what is in this captured image."));
                            }
                        }
                    })
                    .setNeutralButton(Ui.t(a, "Take Another", "ಇನ್ನೊಂದು ಫೋಟೋ"), new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int i) { start(); }
                    })
                    .setNegativeButton(Ui.t(a, "Done", "ಮುಗಿಯಿತು"), new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int i) { a.showHome(); }
                    })
                    .show();
        } catch (Exception e) {
            Ui.toast(a, Ui.t(a, "Failed to process photo: ", "ಫೋಟೋ ಪ್ರಕ್ರಿಯೆ ವಿಫಲ: ") + e.getMessage());
            a.showHome();
        }
    }

    private void releaseCamera() {
        if (camera != null) {
            try { camera.setOneShotPreviewCallback(null); } catch (Exception ignored) { }
            try { camera.stopPreview(); } catch (Exception ignored) { }
            try { camera.release(); } catch (Exception ignored) { }
            camera = null;
        }
        torchOn = false;
    }

    private void close() {
        closed = true;
        liveReady = false;
        ui.removeCallbacks(loop);
        if (live != null) { live.close(); live = null; }
        if (sensors != null) {
            try { sensors.unregisterListener(this); } catch (Exception ignored) { }
            sensors = null;
        }
        if (voiceCmd != null) {
            try { voiceCmd.destroy(); } catch (Exception ignored) { }
            voiceCmd = null;
        }
        stopVoicePlayer();
        releaseCamera();
        a.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
}
