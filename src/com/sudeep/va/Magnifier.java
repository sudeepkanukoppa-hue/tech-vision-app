package com.sudeep.va;

import android.graphics.Color;
import android.hardware.Camera;
import android.view.*;
import android.widget.*;
import java.util.List;

/**
 * Live Camera Magnifier (Tech Vision v18):
 * - Smooth Pinch-to-Zoom (ScaleGestureDetector) + Zoom SeekBar + +/- buttons
 * - Torch on/off toggle
 * - Freeze / Unfreeze live preview
 * - Color Effect toggle (Normal / Negative / Mono / High Contrast)
 * - Close button strictly at Bottom Right (Gravity.BOTTOM | Gravity.END)
 */
class Magnifier {
    private final Main a;
    private Camera camera;
    private int maxZoom, curZoom, effectIdx;
    private boolean torchOn, frozen, closed;
    private TextView badge;
    private SeekBar seek;
    private ScaleGestureDetector scaleDet;
    private final String[] EFFECTS = {"none", "negative", "mono", "solarize"};

    Magnifier(Main main) { a = main; }

    void open() {
        if (a.checkSelfPermission("android.permission.CAMERA") != 0) {
            a.requestPermissions(new String[]{"android.permission.CAMERA"}, 1);
            return;
        }
        closed = false;
        torchOn = false;
        frozen = false;
        curZoom = 0;
        effectIdx = 0;
        a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        FrameLayout root = new FrameLayout(a);
        root.setBackgroundColor(Color.BLACK);

        SurfaceView sv = new SurfaceView(a);
        sv.getHolder().addCallback(new SurfaceHolder.Callback() {
            public void surfaceCreated(SurfaceHolder h) { startCam(h); }
            public void surfaceChanged(SurfaceHolder h, int f, int w, int ht) { }
            public void surfaceDestroyed(SurfaceHolder h) { releaseCam(); }
        });
        scaleDet = new ScaleGestureDetector(a, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                if (maxZoom <= 0) return false;
                int delta = Math.round((d.getScaleFactor() - 1f) * maxZoom);
                setZoom(curZoom + delta);
                return true;
            }
        });
        sv.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent ev) {
                if (scaleDet != null) scaleDet.onTouchEvent(ev);
                return true;
            }
        });
        root.addView(sv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        badge = new TextView(a);
        badge.setText("🔍 Magnifier · 1.0x");
        badge.setTextColor(0xFFFFD54F);
        badge.setTextSize(16);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(Ui.round(0xBB000000, 12, a));
        badge.setPadding(Ui.dp(a, 14), Ui.dp(a, 8), Ui.dp(a, 14), Ui.dp(a, 8));
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        bp.topMargin = Ui.dp(a, 18);
        root.addView(badge, bp);

        // Bottom panel with SeekBar + Controls + Bottom-Right Close
        LinearLayout panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(Ui.round(0xCC0B1220, 0, a));
        panel.setPadding(Ui.dp(a, 12), Ui.dp(a, 8), Ui.dp(a, 12), Ui.dp(a, 12));

        seek = new SeekBar(a);
        seek.setMax(100);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser && maxZoom > 0) setZoom(Math.round(maxZoom * p / 100f));
            }
            public void onStartTrackingTouch(SeekBar s) { }
            public void onStopTrackingTouch(SeekBar s) { }
        });
        panel.addView(seek);

        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        row.setPadding(0, Ui.dp(a, 6), 0, 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = Ui.dp(a, 4);

        final Button torchBtn = Ui.styledButton(a, "🔦", 0xFF37474F, Color.WHITE, null);
        torchBtn.setContentDescription(Ui.t(a, "Toggle torch", "ಟಾರ್ಚ್"));
        torchBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                toggleTorch(torchBtn);
            }
        });
        row.addView(torchBtn, lp);

        final Button freezeBtn = Ui.styledButton(a, "❄ " + Ui.t(a, "Freeze", "ಫ್ರೀಜ್"), 0xFF1565C0, Color.WHITE, null);
        freezeBtn.setTextSize(12);
        freezeBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (camera == null) return;
                frozen = !frozen;
                try {
                    if (frozen) camera.stopPreview();
                    else camera.startPreview();
                    freezeBtn.setText(frozen ? "▶ " + Ui.t(a, "Live", "ಲೈವ್") : "❄ " + Ui.t(a, "Freeze", "ಫ್ರೀಜ್"));
                } catch (Throwable ignored) { }
            }
        });
        row.addView(freezeBtn, lp);

        final Button fxBtn = Ui.styledButton(a, "◐ " + Ui.t(a, "Mode", "ಮೋಡ್"), 0xFF4A148C, Color.WHITE, null);
        fxBtn.setTextSize(12);
        fxBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { cycleEffect(); }
        });
        row.addView(fxBtn, lp);

        Button close = Ui.closeButton(a, "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Magnifier", "ಮ್ಯಾಗ್ನಿಫೈಯರ್ ಕ್ಲೋಸ್"),
                new Runnable() { public void run() { close(); a.showHome(); } });
        close.setTextSize(13);
        row.addView(close);

        panel.addView(row);
        root.addView(panel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        a.setContentView(root);
    }

    private void startCam(SurfaceHolder h) {
        if (closed) return;
        try {
            camera = Camera.open(0);
            camera.setDisplayOrientation(90);
            Camera.Parameters p = camera.getParameters();
            if (p.getSupportedFocusModes() != null && p.getSupportedFocusModes().contains("continuous-picture")) {
                p.setFocusMode("continuous-picture");
            }
            if (p.isZoomSupported()) maxZoom = p.getMaxZoom();
            camera.setParameters(p);
            camera.setPreviewDisplay(h);
            camera.startPreview();
        } catch (Throwable e) {
            Ui.toast(a, "Camera error: " + e.getMessage());
        }
    }

    private void setZoom(int z) {
        if (camera == null || maxZoom <= 0) return;
        try {
            curZoom = Math.max(0, Math.min(maxZoom, z));
            Camera.Parameters p = camera.getParameters();
            p.setZoom(curZoom);
            camera.setParameters(p);
            if (seek != null) seek.setProgress(Math.round(100f * curZoom / maxZoom));
            List<Integer> ratios = p.getZoomRatios();
            String label = (ratios != null && curZoom < ratios.size())
                    ? String.format(java.util.Locale.US, "%.1fx", ratios.get(curZoom) / 100f)
                    : Math.round(100f * curZoom / maxZoom) + "%";
            if (badge != null) badge.setText("🔍 Magnifier · " + label);
        } catch (Throwable ignored) { }
    }

    private void toggleTorch(Button btn) {
        if (camera == null) return;
        try {
            Camera.Parameters p = camera.getParameters();
            List<String> m = p.getSupportedFlashModes();
            if (m == null || !m.contains("torch")) return;
            torchOn = !torchOn;
            p.setFlashMode(torchOn ? "torch" : "off");
            camera.setParameters(p);
            btn.setBackground(Ui.round(torchOn ? 0xFFF9A825 : 0xFF37474F, 10, a));
        } catch (Throwable ignored) { }
    }

    private void cycleEffect() {
        if (camera == null) return;
        try {
            Camera.Parameters p = camera.getParameters();
            List<String> sup = p.getSupportedColorEffects();
            if (sup == null || sup.isEmpty()) return;
            for (int tries = 0; tries < EFFECTS.length; tries++) {
                effectIdx = (effectIdx + 1) % EFFECTS.length;
                String fx = EFFECTS[effectIdx];
                if (sup.contains(fx)) {
                    p.setColorEffect(fx);
                    camera.setParameters(p);
                    Ui.shortToast(a, fx.toUpperCase());
                    return;
                }
            }
        } catch (Throwable ignored) { }
    }

    private void releaseCam() {
        if (camera != null) {
            try { camera.stopPreview(); } catch (Throwable ignored) { }
            try { camera.release(); } catch (Throwable ignored) { }
            camera = null;
        }
    }

    void close() {
        closed = true;
        releaseCam();
        a.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
}
