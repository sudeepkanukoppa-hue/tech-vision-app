package com.sudeep.va;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.graphics.*;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.*;
import android.util.DisplayMetrics;
import android.view.*;
import android.widget.*;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

/**
 * Always-on-top Left-Edge floating overlay stack (above Overview/Back navigation bar).
 * Order from BOTTOM to TOP:
 *   (1) Bottom: Voice Typer (ವಾಯ್ಸ್ ಟೈಪರ್ / Type)
 *   (2) Middle: Live Assistant (ಲೈವ್ ಅಸಿಸ್ಟೆಂಟ್ / Live)
 *   (3) Top:    Article Reading (ಆರ್ಟಿಕಲ್ ರೀಡಿಂಗ್ / Read)
 * Uses FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL so videos, typing, and clicks are never blocked.
 */
public class Quick extends Service {
    static volatile boolean running;
    private static volatile Quick instance;
    private static volatile byte[] latestScreenJpeg;
    private static volatile long latestScreenAt;

    private WindowManager wm;
    private LinearLayout root;
    private WindowManager.LayoutParams rootParams;
    private Button readBtn, liveBtn, typeBtn;
    private LinearLayout voiceCloseBar;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;

    private VoiceTranscriber transcriber;
    private ArticleOverlay articleOverlay;

    // MediaProjection screen capture
    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private ImageReader screenReader;
    private HandlerThread screenThread;
    private Handler screenHandler;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        try {
            instance = this;
            running = true;
            prefs = getSharedPreferences("va", MODE_PRIVATE);
            startFg(false);
            wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            transcriber = new VoiceTranscriber(this);
            articleOverlay = new ArticleOverlay(this);
            build();
        } catch (Throwable e) {
            VaApp.saveCrash(this, "Quick.onCreate", e);
            running = false;
            stopSelf();
        }
    }

    @Override public int onStartCommand(Intent i, int flags, int id) { return START_STICKY; }

    @Override public void onDestroy() {
        running = false;
        instance = null;
        ui.removeCallbacks(keyboardWatcher);
        if (transcriber != null) transcriber.cancel(null);
        hideVoiceCloseBar();
        if (articleOverlay != null) articleOverlay.close();
        stopProjectionInternal();
        if (root != null) {
            try { wm.removeView(root); } catch (Exception ignored) { }
            root = null;
        }
        super.onDestroy();
    }

    private volatile boolean suspendedForBanking = false;

    static void updateFgTypes(boolean withProjection, boolean withCamera, boolean withMic) {
        final Quick q = instance;
        if (q != null) q.startFg(withProjection, withCamera, withMic);
    }

    /** Immediately removes all floating overlays on banking/UPI apps and restores them afterwards. */
    static void setSuspendedForBankingApp(final boolean suspend) {
        final Quick q = instance;
        if (q == null) return;
        q.ui.post(new Runnable() {
            public void run() {
                q.applyBankingSuspension(suspend);
            }
        });
    }

    private void applyBankingSuspension(boolean suspend) {
        if (suspendedForBanking == suspend) return;
        suspendedForBanking = suspend;
        if (suspend) {
            hideVoiceCloseBar();
            if (articleOverlay != null) {
                try { articleOverlay.close(); } catch (Throwable ignored) { }
            }
            if (root != null && root.getParent() != null) {
                try { wm.removeViewImmediate(root); } catch (Throwable e) {
                    try { wm.removeView(root); } catch (Throwable ignored) { }
                }
            }
        } else {
            if (root != null && root.getParent() == null && running) {
                try {
                    if (Build.VERSION.SDK_INT < 23 || android.provider.Settings.canDrawOverlays(this)) {
                        wm.addView(root, rootParams);
                    }
                } catch (Throwable ignored) { }
            }
        }
    }

    private void startFg(boolean withProjection) {
        boolean hasCam = Build.VERSION.SDK_INT < 23 || checkSelfPermission("android.permission.CAMERA") == 0;
        boolean hasMic = Build.VERSION.SDK_INT < 23 || checkSelfPermission("android.permission.RECORD_AUDIO") == 0;
        startFg(withProjection, false && hasCam, false && hasMic);
    }

    private void startFg(boolean withProjection, boolean withCamera, boolean withMic) {
        String id = "quick";
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(id, "Tech Vision quick buttons", NotificationManager.IMPORTANCE_LOW);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(ch);
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, id) : new Notification.Builder(this);
        Notification n = b.setContentTitle(Ui.t(this, "Tech Vision quick buttons ON", "Tech Vision ಫ್ಲೋಟಿಂಗ್ ಬಟನ್‌ಗಳು ಆನ್"))
                .setContentText(Ui.t(this, "Read, Live and Voice Type on left edge.", "ಎಡಭಾಗದಲ್ಲಿ ಓದು, ಲೈವ್ ಮತ್ತು ವಾಯ್ಸ್ ಟೈಪ್ ಬಟನ್‌ಗಳಿವೆ."))
                .setSmallIcon(R.drawable.ic_launcher)
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
            if (withProjection) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            if (Build.VERSION.SDK_INT >= 30) {
                if (withCamera && checkSelfPermission("android.permission.CAMERA") == 0) {
                    type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
                }
                if (withMic && checkSelfPermission("android.permission.RECORD_AUDIO") == 0) {
                    type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
                }
            }
            try {
                startForeground(42, n, type);
            } catch (Throwable e) {
                VaApp.saveCrash(this, "Quick.startFg(" + type + ")", e);
                try {
                    startForeground(42, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                } catch (Throwable e2) {
                    try { startForeground(42, n); } catch (Throwable ignored) { }
                }
            }
        } else {
            try { startForeground(42, n); } catch (Throwable ignored) { }
        }
    }

    private final Runnable keyboardWatcher = new Runnable() {
        private boolean lastKbOpen;
        public void run() {
            if (!running || root == null) return;
            boolean kbOpen = false;
            try {
                if (Assist.running != null) {
                    kbOpen = Assist.running.isKeyboardOpen();
                }
            } catch (Throwable ignored) { }
            if (kbOpen != lastKbOpen) {
                lastKbOpen = kbOpen;
                int vis = kbOpen ? View.GONE : View.VISIBLE;
                if (readBtn != null) readBtn.setVisibility(vis);
                if (liveBtn != null) liveBtn.setVisibility(vis);
                if (typeBtn != null) typeBtn.setVisibility(View.VISIBLE);
            }
            ui.postDelayed(this, 260);
        }
    };

    private Button makeStackButton(String text, String desc, int bgColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setContentDescription(desc);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(12);
        b.setBackground(Ui.roundStroke(bgColor, 0x66FFFFFF, 1, 14, this));
        b.setElevation(Ui.dp(this, 6));
        b.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 60), Ui.dp(this, 48));
        lp.leftMargin = 0;
        lp.setMarginStart(0);
        lp.bottomMargin = Ui.dp(this, 6);
        b.setLayoutParams(lp);
        return b;
    }

    private void build() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 2));

        // Exact order from BOTTOM to TOP:
        //   Top:    (3) Article Reading
        //   Middle: (2) Live Assistant
        //   Bottom: (1) Voice Typer
        readBtn = makeStackButton(
                "📖\n" + Ui.t(this, "Read", "ಓದು"),
                Ui.t(this, "Article Reader. Reads copied link or article as floating overlay.", "ಆರ್ಟಿಕಲ್ ರೀಡಿಂಗ್ ಬಟನ್"),
                0xDD00695C);
        liveBtn = makeStackButton(
                "👁\n" + Ui.t(this, "Live", "ಲೈವ್"),
                Ui.t(this, "Live Assistant. Press to start or stop.", "ಲೈವ್ ಅಸಿಸ್ಟೆಂಟ್ ಬಟನ್"),
                0xDD1565C0);
        typeBtn = makeStackButton(
                "🎤\n" + Ui.t(this, "Type", "ಟೈಪ್"),
                Ui.t(this, "Voice Typer. Press to speak, press again to stop and paste.", "ವಾಯ್ಸ್ ಟೈಪರ್ ಬಟನ್"),
                0xDD4A148C);

        root.addView(readBtn);
        root.addView(liveBtn);
        root.addView(typeBtn);

        int defaultY = Ui.navBarHeight(this) + Ui.dp(this, 10);
        rootParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        rootParams.gravity = Gravity.BOTTOM | Gravity.START;
        rootParams.x = 0; // Extreme left edge (x = 0, marginStart = 0dp)
        rootParams.y = prefs.getInt("quick_bottom_y", defaultY);

        View.OnTouchListener drag = makeDragListener();
        root.setOnTouchListener(drag);
        readBtn.setOnTouchListener(drag);
        liveBtn.setOnTouchListener(drag);
        typeBtn.setOnTouchListener(drag);

        readBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { readNow(); } });
        liveBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { toggleLive(); } });
        typeBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { toggleType(); } });

        if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.canDrawOverlays(this)) {
            stopSelf();
            return;
        }
        try {
            wm.addView(root, rootParams);
        } catch (Exception e) {
            root = null;
            stopSelf();
            return;
        }
        ui.postDelayed(keyboardWatcher, 300);
        refreshLive();
    }

    private View.OnTouchListener makeDragListener() {
        return new View.OnTouchListener() {
            float startY; int origY; boolean moved;
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startY = e.getRawY();
                        origY = rootParams.y;
                        moved = false;
                        return false;
                    case MotionEvent.ACTION_MOVE:
                        int dy = (int) (e.getRawY() - startY);
                        if (moved || Math.abs(dy) > 18) {
                            moved = true;
                            // Always locked to extreme left edge (x = 0)!
                            rootParams.x = 0;
                            rootParams.y = Math.max(Ui.navBarHeight(Quick.this), origY - dy);
                            try { wm.updateViewLayout(root, rootParams); } catch (Exception ignored) { }
                            return true;
                        }
                        return false;
                    case MotionEvent.ACTION_UP:
                        if (moved) {
                            prefs.edit().putInt("quick_bottom_y", rootParams.y).apply();
                            return true;
                        }
                        return false;
                }
                return false;
            }
        };
    }

    static void refreshAllStates() {
        final Quick q = instance;
        if (q != null) q.ui.post(new Runnable() { public void run() { q.refreshLive(); } });
    }

    private void refreshLive() {
        if (liveBtn == null) return;
        boolean on = Assist.running != null && Assist.running.isLive();
        liveBtn.setBackground(Ui.roundStroke(on ? 0xEEC62828 : 0xDD1565C0, 0x88FFFFFF, 1, 14, this));
        liveBtn.setText(on ? "■\n" + Ui.t(this, "Stop", "ನಿಲ್ಲಿಸಿ") : "👁\n" + Ui.t(this, "Live", "ಲೈವ್"));
    }

    // ---- (2) Live Assistant ----
    private void toggleLive() {
        if (Assist.running == null) {
            if (Ui.isAccessibilityEnabled(this)) {
                Ui.toast(this, Ui.t(this,
                        "Reconnecting service, please tap again in 2 seconds.",
                        "ಸರ್ವೀಸ್ ರೀ-ಕನೆಕ್ಟ್ ಆಗುತ್ತಿದೆ, 2 ಸೆಕೆಂಡ್‌ನಲ್ಲಿ ಮತ್ತೆ ಒತ್ತಿ."));
                return;
            }
            Ui.toast(this, Ui.t(this,
                    "Open Tech Vision > Settings > Accessibility to review disclosure and enable.",
                    "Tech Vision > Settings > Accessibility ತೆರೆದು ಮಾಹಿತಿ ಒಪ್ಪಿ ಆನ್ ಮಾಡಿ."));
            Ui.speakAnnouncement(this, Ui.t(this,
                    "Tech Vision uses the Android AccessibilityService API solely to assist visually impaired and PwD users. Open Tech Vision settings to agree and enable.",
                    "ಆಕ್ಸೆಸಿಬಿಲಿಟಿ ಸೇವೆ ಮಾಹಿತಿ ಓದಿ ಒಪ್ಪಲು Tech Vision ಸೆಟ್ಟಿಂಗ್ಸ್ ತೆರೆಯಿರಿ."));
            startActivity(new Intent(this, Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return;
        }
        if (Assist.running.isLive()) {
            Assist.running.stop();
            refreshLive();
            return;
        }
        String key = prefs.getString("key", "");
        if (!LicenseManager.requireProAccess(this)) return;
        Assist.running.start(key, Ui.lang(this), prefs.getString("voice", "Aoede"));
        ui.postDelayed(new Runnable() { public void run() { refreshLive(); } }, 350);
    }

    // ---- MediaProjection screen share & internal audio capture ----
    static MediaProjection getActiveProjection() {
        Quick q = instance;
        return q != null ? q.projection : null;
    }

    static byte[] getLatestScreenFrame() {
        if (latestScreenJpeg == null) return null;
        if (System.currentTimeMillis() - latestScreenAt > 15000) return null;
        return latestScreenJpeg;
    }

    static void requestScreenShareIfNeeded(Context ctx) {
        Quick q = instance;
        if (q == null || q.projection != null) return;
        try {
            Intent i = new Intent(ctx, ProjectionActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            ctx.startActivity(i);
        } catch (Exception ignored) { }
    }

    static void onProjectionResult(Context ctx, int resultCode, Intent data) {
        Quick q = instance;
        if (q == null) return;
        if (resultCode != Activity.RESULT_OK || data == null) {
            Ui.shortToast(ctx, Ui.t(ctx, "Screen share skipped", "ಸ್ಕ್ರೀನ್ ಶೇರ್ ಬಿಡಲಾಗಿದೆ"));
            return;
        }
        q.startProjectionInternal(resultCode, data);
    }

    static void stopScreenShare() {
        Quick q = instance;
        if (q != null) q.stopProjectionInternal();
    }

    private void startProjectionInternal(int resultCode, Intent data) {
        stopProjectionInternal();
        try {
            // Upgrade foreground service type for Android 14+ compliance
            startFg(true);
            MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            projection = mpm.getMediaProjection(resultCode, data);
            if (projection == null) return;
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() {
                    ui.post(new Runnable() {
                        public void run() {
                            stopProjectionInternal();
                            updateFgTypes(false, Assist.running != null && Assist.running.isLive(),
                                    Assist.running != null && Assist.running.isLive());
                        }
                    });
                }
            }, ui);

            DisplayMetrics dm = getResources().getDisplayMetrics();
            int maxDim = 720;
            float scale = Math.min(1f, (float) maxDim / Math.max(dm.widthPixels, dm.heightPixels));
            final int w = Math.max(320, Math.round(dm.widthPixels * scale));
            final int h = Math.max(320, Math.round(dm.heightPixels * scale));

            screenThread = new HandlerThread("VA_ScreenShare");
            screenThread.start();
            screenHandler = new Handler(screenThread.getLooper());
            screenReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
            screenReader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                public void onImageAvailable(ImageReader r) {
                    Image img = null;
                    try {
                        img = r.acquireLatestImage();
                        if (img == null) return;
                        long now = System.currentTimeMillis();
                        if (now - latestScreenAt < 900) return;
                        Image.Plane p = img.getPlanes()[0];
                        ByteBuffer buf = p.getBuffer();
                        int pixelStride = p.getPixelStride();
                        int rowStride = p.getRowStride();
                        int rowPadding = rowStride - pixelStride * w;
                        Bitmap rawBmp = Bitmap.createBitmap(w + rowPadding / pixelStride, h, Bitmap.Config.ARGB_8888);
                        rawBmp.copyPixelsFromBuffer(buf);
                        Bitmap cropped = Bitmap.createBitmap(rawBmp, 0, 0, w, h);
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        cropped.compress(Bitmap.CompressFormat.JPEG, 58, out);
                        latestScreenJpeg = out.toByteArray();
                        latestScreenAt = now;
                        rawBmp.recycle();
                        if (cropped != rawBmp) cropped.recycle();
                    } catch (Exception ignored) {
                    } finally {
                        if (img != null) img.close();
                    }
                }
            }, screenHandler);

            virtualDisplay = projection.createVirtualDisplay("VA_Screen",
                    w, h, dm.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    screenReader.getSurface(), null, screenHandler);
            Ui.shortToast(this, Ui.t(this, "Screen share active", "ಸ್ಕ್ರೀನ್ ಶೇರ್ ಆನ್ ಆಗಿದೆ"));
        } catch (Exception e) {
            Ui.toast(this, Ui.t(this, "Screen share error: ", "ಸ್ಕ್ರೀನ್ ಶೇರ್ ದೋಷ: ") + e.getMessage());
            stopProjectionInternal();
        }
    }

    private void stopProjectionInternal() {
        latestScreenJpeg = null;
        latestScreenAt = 0;
        try { if (virtualDisplay != null) virtualDisplay.release(); } catch (Exception ignored) { }
        try { if (screenReader != null) screenReader.close(); } catch (Exception ignored) { }
        try { if (projection != null) projection.stop(); } catch (Exception ignored) { }
        virtualDisplay = null;
        screenReader = null;
        projection = null;
        if (screenThread != null) {
            try { screenThread.quitSafely(); } catch (Exception ignored) { }
            screenThread = null;
            screenHandler = null;
        }
    }

    // ---- (3) Article Reading — Floating Overlay WITHOUT opening Main app! ----
    private void readNow() {
        String text = readClipboardDirect();
        if (text.length() >= 4) {
            articleOverlay.openAndRead(text);
            return;
        }
        // On Android 10+, clipboard requires temporary window focus.
        // Briefly allow overlay focus for ~90ms while staying inside the current app,
        // then immediately restore FLAG_NOT_FOCUSABLE so focus returns cleanly!
        try {
            rootParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            wm.updateViewLayout(root, rootParams);
            ui.postDelayed(new Runnable() {
                public void run() {
                    String clip = readClipboardDirect();
                    try {
                        rootParams.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                        wm.updateViewLayout(root, rootParams);
                    } catch (Exception ignored) { }
                    if (clip.length() >= 4) {
                        articleOverlay.openAndRead(clip);
                    } else {
                        Ui.toast(Quick.this, Ui.t(Quick.this,
                                "Copy an article or link first, then press Read",
                                "ಮೊದಲು ಆರ್ಟಿಕಲ್ ಅಥವಾ ಲಿಂಕ್ ಕಾಪಿ ಮಾಡಿ, ನಂತರ ಓದು ಬಟನ್ ಒತ್ತಿ"));
                    }
                }
            }, 90);
        } catch (Exception e) {
            Ui.toast(this, Ui.t(this, "Copy an article or link first", "ಮೊದಲು ಆರ್ಟಿಕಲ್ ಅಥವಾ ಲಿಂಕ್ ಕಾಪಿ ಮಾಡಿ"));
        }
    }

    private String readClipboardDirect() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null) return "";
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return "";
            CharSequence cs = clip.getItemAt(0).coerceToText(this);
            return cs == null ? "" : cs.toString().trim();
        } catch (Exception e) {
            return "";
        }
    }

    // ---- (1) Voice Typer ----
    private final VoiceTranscriber.Listener voiceListener = new VoiceTranscriber.Listener() {
        public void onRecordingStarted() {
            typeBtn.setBackground(Ui.roundStroke(0xEEC62828, 0x88FFFFFF, 1, 14, Quick.this));
            typeBtn.setText("■\n" + Ui.t(Quick.this, "Stop", "ನಿಲ್ಲಿಸಿ"));
            String modeLbl = transcriber.isCapturingInternalAudio()
                    ? Ui.t(Quick.this, "Mic + Internal Audio...", "ಮೈಕ್ + ಇಂಟರ್ನಲ್ ಆಡಿಯೋ...")
                    : Ui.t(Quick.this, "Listening (Mic)...", "ಕೇಳುತ್ತಿದೆ (ಮೈಕ್)...");
            showVoiceCloseBar(modeLbl);
            Ui.shortToast(Quick.this, modeLbl);
        }
        public void onTranscribing() {
            typeBtn.setBackground(Ui.roundStroke(0xEEEF6C00, 0x88FFFFFF, 1, 14, Quick.this));
            typeBtn.setText("...\n" + Ui.t(Quick.this, "Wait", "ಕಾಯಿರಿ"));
            showVoiceCloseBar(Ui.t(Quick.this, "Converting...", "ಪರಿವರ್ತಿಸುತ್ತಿದೆ..."));
        }
        public void onResult(final String text) {
            resetTypeBtn();
            hideVoiceCloseBar();
            updateFgTypes(projection != null, Assist.running != null && Assist.running.isLive(), Assist.running != null && Assist.running.isLive());
            // Always save to ClipboardManager + persistent ClipboardVault
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("va", text));
                prefs.edit().putString("own_text", text.trim()).apply();
                ClipboardVault.save(Quick.this, "Voice", text);
            } catch (Exception ignored) { }
            // Wait briefly so Android commits clipboard before Accessibility ACTION_PASTE
            if (Assist.running != null) {
                ui.postDelayed(new Runnable() {
                    public void run() {
                        boolean pasted = Assist.running != null && Assist.running.pasteIntoFocused(text);
                        if (pasted) {
                            Ui.playOpenChime();
                        } else {
                            Ui.playClipboardSavedChime();
                            Ui.speakAnnouncement(Quick.this, Ui.t(Quick.this,
                                    "Saved to clipboard",
                                    "ಕ್ಲಿಪ್‌ಬೋರ್ಡ್‌ನಲ್ಲಿ ಸೇವ್ ಆಗಿದೆ"));
                        }
                    }
                }, 120);
            } else {
                Ui.playClipboardSavedChime();
                Ui.speakAnnouncement(Quick.this, Ui.t(Quick.this,
                        "Saved to clipboard",
                        "ಕ್ಲಿಪ್‌ಬೋರ್ಡ್‌ನಲ್ಲಿ ಸೇವ್ ಆಗಿದೆ"));
                Ui.toast(Quick.this, Ui.t(Quick.this,
                        "Saved to clipboard: ",
                        "ಕ್ಲಿಪ್‌ಬೋರ್ಡ್‌ನಲ್ಲಿ ಸೇವ್ ಆಗಿದೆ: ") + text);
            }
        }
        public void onError(String message) {
            resetTypeBtn();
            hideVoiceCloseBar();
            updateFgTypes(projection != null, Assist.running != null && Assist.running.isLive(), Assist.running != null && Assist.running.isLive());
            Ui.toast(Quick.this, Ui.t(Quick.this, "Voice typing: ", "ವಾಯ್ಸ್ ಟೈಪಿಂಗ್: ") + message);
        }
        public void onCancelled() {
            resetTypeBtn();
            hideVoiceCloseBar();
            updateFgTypes(projection != null, Assist.running != null && Assist.running.isLive(), Assist.running != null && Assist.running.isLive());
        }
    };

    static void refreshVoiceButton(final boolean listening, final boolean converting) {
        final Quick q = instance;
        if (q == null) return;
        q.ui.post(new Runnable() {
            public void run() {
                if (q.typeBtn == null) return;
                if (listening) {
                    q.typeBtn.setBackground(Ui.roundStroke(0xEEC62828, 0x88FFFFFF, 1, 14, q));
                    q.typeBtn.setText("■\n" + Ui.t(q, "Stop", "ನಿಲ್ಲಿಸಿ"));
                } else if (converting) {
                    q.typeBtn.setBackground(Ui.roundStroke(0xEEEF6C00, 0x88FFFFFF, 1, 14, q));
                    q.typeBtn.setText("...\n" + Ui.t(q, "Wait", "ಕಾಯಿರಿ"));
                } else {
                    q.resetTypeBtn();
                }
            }
        });
    }

    static void deliverVoiceResult(final String text) {
        final Quick q = instance;
        if (q == null || text == null || text.trim().length() == 0) return;
        final String clean = text.trim();
        q.ui.post(new Runnable() {
            public void run() {
                try {
                    ClipboardManager cm = (ClipboardManager) q.getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("va", clean));
                    q.prefs.edit().putString("own_text", clean).apply();
                    ClipboardVault.save(q, "Voice", clean);
                } catch (Exception ignored) { }
                final String savedMsg = Ui.t(q, "Saved to clipboard", "ಕ್ಲಿಪ್‌ಬೋರ್ಡ್‌ನಲ್ಲಿ ಸೇವ್ ಆಗಿದೆ");
                // Wait 280ms so VoiceMicActivity finishes and focus returns cleanly to underlying EditText!
                if (Assist.running != null) {
                    q.ui.postDelayed(new Runnable() {
                        public void run() {
                            boolean pasted = Assist.running != null && Assist.running.pasteIntoFocused(clean);
                            Ui.speakAnnouncementSequence(q, clean, savedMsg, !pasted);
                        }
                    }, 280);
                } else {
                    Ui.speakAnnouncementSequence(q, clean, savedMsg, true);
                    Ui.toast(q, savedMsg + ": " + clean);
                }
            }
        });
    }

    private void resetTypeBtn() {
        if (typeBtn == null) return;
        typeBtn.setBackground(Ui.roundStroke(0xDD4A148C, 0x66FFFFFF, 1, 14, this));
        typeBtn.setText("🎤\n" + Ui.t(this, "Type", "ಟೈಪ್"));
    }

    private void toggleType() {
        if (VoiceMicActivity.isActive()) {
            VoiceMicActivity.stopActive();
            return;
        }
        if (transcriber != null && transcriber.isRecording()) {
            transcriber.stopAndTranscribe(voiceListener);
            return;
        }
        if (transcriber != null && transcriber.isBusy()) {
            transcriber.cancel(voiceListener);
            return;
        }
        // Android 12-17+ REQUIRE top foreground state for reliable AudioRecord & SpeechRecognizer!
        try {
            Intent micIntent = new Intent(this, VoiceMicActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_NO_ANIMATION
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(micIntent);
        } catch (Throwable e) {
            // Emergency fallback if Activity launch is blocked
            startFg(projection != null, Assist.running != null && Assist.running.isLive(), true);
            transcriber.start(voiceListener);
        }
    }

    private void showVoiceCloseBar(String label) {
        if (voiceCloseBar != null) {
            TextView tv = (TextView) voiceCloseBar.getChildAt(0);
            if (tv != null) tv.setText(label);
            return;
        }
        voiceCloseBar = new LinearLayout(this);
        voiceCloseBar.setOrientation(LinearLayout.HORIZONTAL);
        voiceCloseBar.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        voiceCloseBar.setBackground(Ui.roundStroke(0xE6212121, 0x88FFFFFF, 1, 14, this));
        voiceCloseBar.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));

        TextView status = new TextView(this);
        status.setText(label);
        status.setTextColor(Color.WHITE);
        status.setTextSize(13);
        status.setPadding(0, 0, Ui.dp(this, 8), 0);
        voiceCloseBar.addView(status);

        if (Build.VERSION.SDK_INT >= 29 && projection == null && transcriber.isRecording()) {
            Button intBtn = Ui.styledButton(this, "🎧 " + Ui.t(this, "Int. Audio", "ಆಡಿಯೋ"), 0xFF00695C, Color.WHITE, new Runnable() {
                public void run() {
                    requestScreenShareIfNeeded(Quick.this);
                    Ui.shortToast(Quick.this, Ui.t(Quick.this,
                            "Allow once so Voice Typer hears media and messaging app audio next time!",
                            "ಮೀಡಿಯಾ ಮತ್ತು ಮೆಸೇಜಿಂಗ್ ಆ್ಯಪ್ ಆಡಿಯೋ ಕೇಳಲು ಒಮ್ಮೆ ಅನುಮತಿ ನೀಡಿ"));
                }
            });
            intBtn.setTextSize(11);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ip.rightMargin = Ui.dp(this, 6);
            voiceCloseBar.addView(intBtn, ip);
        }

        Button close = Ui.closeButton(this, "✕ " + Ui.t(this, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(this, "Close Voice Input", "ವಾಯ್ಸ್ ಇನ್ಪುಟ್ ಕ್ಲೋಸ್"),
                new Runnable() {
                    public void run() { transcriber.cancel(voiceListener); }
                });
        close.setTextSize(13);
        voiceCloseBar.addView(close);

        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.BOTTOM | Gravity.END;
        p.x = Ui.dp(this, 12);
        p.y = Ui.navBarHeight(this) + Ui.dp(this, 12);
        try { wm.addView(voiceCloseBar, p); } catch (Exception ignored) { voiceCloseBar = null; }
    }

    private void hideVoiceCloseBar() {
        if (voiceCloseBar != null) {
            try { wm.removeView(voiceCloseBar); } catch (Exception ignored) { }
            voiceCloseBar = null;
        }
    }
}
