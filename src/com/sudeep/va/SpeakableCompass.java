package com.sudeep.va;

import android.content.Context;
import android.graphics.*;
import android.hardware.*;
import android.location.Location;
import android.location.LocationManager;
import android.view.*;
import android.widget.*;

/**
 * High-Accuracy Speakable Compass (Tech Vision v30.0):
 * - Uses exact 3D world-frame forward vector projection from TYPE_ROTATION_VECTOR
 *   (with ACCELEROMETER + MAGNETIC_FIELD fallback) so direction stays ACCURATE whether
 *   the phone is held FLAT, ANGLED in hand, or UPRIGHT (pointing the rear camera forward)!
 * - Applies GeomagneticField True-North declination automatically when last-known location
 *   is available (fixes 3°–10° magnetic offset).
 * - Uses SENSOR_DELAY_GAME for instant snappy direction updates + circular sin/cos smoothing
 *   (zero 359° <-> 0° jitter).
 * - Calibration notice when magnetometer accuracy is low.
 * - Close button strictly at Bottom Right (Gravity.BOTTOM | Gravity.END).
 */
class SpeakableCompass implements SensorEventListener {
    private final Main a;
    private SensorManager sm;
    private final float[] rotMat = new float[9];
    private final float[] accel = new float[3];
    private final float[] mag = new float[3];
    private static final float LOW_PASS = 0.28f;
    private float smoothSin = 0f, smoothCos = 1f;
    private float declinationDeg = 0f;
    private boolean hasAccel, hasMag, hasHeading, autoSpeak, closed, usingUprightMode;
    private float azimuthDeg;
    private long lastAutoAt, lastCalWarnAt;
    private String lastDir = "";
    private TextView degreeTv, dirTv, hintTv;
    private View dialView;

    SpeakableCompass(Main main) { a = main; }

    void open() {
        closed = false;
        autoSpeak = true;
        lastDir = "";
        lastAutoAt = 0;
        lastCalWarnAt = 0;
        hasAccel = false;
        hasMag = false;
        hasHeading = false;
        usingUprightMode = false;
        declinationDeg = lookupDeclination();

        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        content.setBackgroundColor(Ui.bgColor(a));
        content.setPadding(Ui.dp(a, 18), Ui.dp(a, 20), Ui.dp(a, 18), Ui.dp(a, 10));

        TextView head = new TextView(a);
        head.setText("🧭 " + Ui.t(a, "Speakable Compass", "ಧ್ವನಿ ದಿಕ್ಸೂಚಿ (Compass)"));
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(Ui.textScale(a, 22));
        head.setTypeface(null, Typeface.BOLD);
        content.addView(head);

        hintTv = new TextView(a);
        hintTv.setText(Ui.t(a,
                "Works accurately held flat or upright (shows where top/camera faces).",
                "ಫೋನ್ ಸಮತಟ್ಟಾಗಿ ಅಥವಾ ನೇರವಾಗಿ ಹಿಡಿದರೂ ಮುಂಭಾಗ/ಕ್ಯಾಮೆರಾ ದಿಕ್ಕನ್ನು ನಿಖರವಾಗಿ ತೋರಿಸುತ್ತದೆ."));
        hintTv.setTextColor(Ui.subTextColor(a));
        hintTv.setTextSize(12);
        hintTv.setGravity(Gravity.CENTER);
        hintTv.setPadding(0, Ui.dp(a, 4), 0, 0);
        content.addView(hintTv);

        dialView = new View(a) {
            @Override protected void onDraw(Canvas c) {
                super.onDraw(c);
                int cx = getWidth() / 2, cy = getHeight() / 2;
                int r = Math.min(cx, cy) - Ui.dp(a, 12);
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                p.setColor(0xFF121E33);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(cx, cy, r, p);
                p.setColor(0xFF29B6F6);
                p.setStrokeWidth(Ui.dp(a, 3));
                p.setStyle(Paint.Style.STROKE);
                c.drawCircle(cx, cy, r, p);

                p.setStyle(Paint.Style.FILL);
                p.setTextAlign(Paint.Align.CENTER);
                p.setTextSize(Ui.dp(a, 18));
                p.setTypeface(Typeface.DEFAULT_BOLD);
                p.setColor(0xFFEF5350);
                c.drawText("N", cx, cy - r + Ui.dp(a, 26), p);
                p.setColor(Color.WHITE);
                c.drawText("S", cx, cy + r - Ui.dp(a, 12), p);
                c.drawText("E", cx + r - Ui.dp(a, 18), cy + Ui.dp(a, 6), p);
                c.drawText("W", cx - r + Ui.dp(a, 18), cy + Ui.dp(a, 6), p);

                // Rotating needle pointing toward True North
                c.save();
                c.rotate(-azimuthDeg, cx, cy);
                Path north = new Path();
                north.moveTo(cx, cy - r + Ui.dp(a, 34));
                north.lineTo(cx - Ui.dp(a, 12), cy);
                north.lineTo(cx + Ui.dp(a, 12), cy);
                north.close();
                p.setColor(0xFFEF5350);
                c.drawPath(north, p);

                Path south = new Path();
                south.moveTo(cx, cy + r - Ui.dp(a, 34));
                south.lineTo(cx - Ui.dp(a, 12), cy);
                south.lineTo(cx + Ui.dp(a, 12), cy);
                south.close();
                p.setColor(0xFF90A4AE);
                c.drawPath(south, p);
                c.restore();

                p.setColor(0xFFFFD54F);
                c.drawCircle(cx, cy, Ui.dp(a, 7), p);
            }
        };
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(Ui.dp(a, 240), Ui.dp(a, 240));
        dp.topMargin = Ui.dp(a, 12);
        dp.bottomMargin = Ui.dp(a, 10);
        content.addView(dialView, dp);

        degreeTv = new TextView(a);
        degreeTv.setText("0°");
        degreeTv.setTextColor(0xFFFFD54F);
        degreeTv.setTextSize(Ui.textScale(a, 34));
        degreeTv.setTypeface(null, Typeface.BOLD);
        content.addView(degreeTv);

        dirTv = new TextView(a);
        dirTv.setText(directionDisplay(0));
        dirTv.setTextColor(Ui.textColor(a));
        dirTv.setTextSize(Ui.textScale(a, 21));
        dirTv.setGravity(Gravity.CENTER);
        dirTv.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 16));
        content.addView(dirTv);

        Button speakBtn = Ui.styledButton(a, "🔊 " + Ui.t(a, "Speak Direction Now", "ದಿಕ್ಕನ್ನು ಈಗ ಹೇಳಿ"), 0xFF0288D1, Color.WHITE, new Runnable() {
            public void run() {
                String msg = directionSpoken(azimuthDeg) + ", " + Math.round(azimuthDeg) + " degrees";
                Ui.speakAnnouncement(a, msg);
            }
        });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 54));
        bp.bottomMargin = Ui.dp(a, 10);
        content.addView(speakBtn, bp);

        final Button autoBtn = Ui.styledButton(a, "🔔 Auto-Announce: ON", 0xFF2E7D32, Color.WHITE, null);
        autoBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                autoSpeak = !autoSpeak;
                autoBtn.setText(autoSpeak ? "🔔 Auto-Announce: ON" : "🔕 Auto-Announce: OFF");
                autoBtn.setBackground(Ui.round(autoSpeak ? 0xFF2E7D32 : 0xFF37474F, 10, a));
            }
        });
        content.addView(autoBtn, bp);

        sm = (SensorManager) a.getSystemService(Context.SENSOR_SERVICE);
        if (sm != null) {
            Sensor rv = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            Sensor mg = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
            if (rv != null) {
                sm.registerListener(this, rv, SensorManager.SENSOR_DELAY_GAME);
                if (mg != null) sm.registerListener(this, mg, SensorManager.SENSOR_DELAY_UI);
            } else {
                Sensor ac = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
                if (ac != null) sm.registerListener(this, ac, SensorManager.SENSOR_DELAY_GAME);
                if (mg != null) sm.registerListener(this, mg, SensorManager.SENSOR_DELAY_GAME);
            }
        }

        FrameLayout root = Ui.wrapWithBottomRightClose(a, content,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Compass", "ದಿಕ್ಸೂಚಿ ಕ್ಲೋಸ್"),
                new Runnable() { public void run() { close(); a.showHome(); } });
        a.setContentView(root);
    }

    private float lookupDeclination() {
        try {
            LocationManager lm = (LocationManager) a.getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return 0f;
            Location best = null;
            for (String prov : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                try {
                    Location l = lm.getLastKnownLocation(prov);
                    if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
                } catch (SecurityException ignored) { }
            }
            if (best != null) {
                GeomagneticField gf = new GeomagneticField(
                        (float) best.getLatitude(),
                        (float) best.getLongitude(),
                        (float) best.getAltitude(),
                        System.currentTimeMillis());
                return gf.getDeclination();
            }
        } catch (Throwable ignored) { }
        return 0f;
    }

    private String directionDisplay(float deg) {
        int i = Math.round(((deg % 360) + 360) % 360 / 45f) % 8;
        String[] both = {
                "ಉತ್ತರ · North", "ಈಶಾನ್ಯ · North-East", "ಪೂರ್ವ · East", "ಆಗ್ನೇಯ · South-East",
                "ದಕ್ಷಿಣ · South", "ನೈಋತ್ಯ · South-West", "ಪಶ್ಚಿಮ · West", "ವಾಯುವ್ಯ · North-West"
        };
        return both[i];
    }

    private String directionSpoken(float deg) {
        int i = Math.round(((deg % 360) + 360) % 360 / 45f) % 8;
        String[] both = {
                "ಉತ್ತರ, North", "ಈಶಾನ್ಯ, North-East", "ಪೂರ್ವ, East", "ಆಗ್ನೇಯ, South-East",
                "ದಕ್ಷಿಣ, South", "ನೈಋತ್ಯ, South-West", "ಪಶ್ಚಿಮ, West", "ವಾಯುವ್ಯ, North-West"
        };
        return both[i];
    }

    private static void lowPass(float[] src, float[] dst) {
        for (int i = 0; i < 3; i++) {
            dst[i] = dst[i] + LOW_PASS * (src[i] - dst[i]);
        }
    }

    public void onSensorChanged(SensorEvent e) {
        if (closed) return;
        boolean gotMatrix = false;
        int type = e.sensor.getType();
        if (type == Sensor.TYPE_ROTATION_VECTOR) {
            SensorManager.getRotationMatrixFromVector(rotMat, e.values);
            gotMatrix = true;
        } else if (type == Sensor.TYPE_ACCELEROMETER) {
            if (!hasAccel) {
                System.arraycopy(e.values, 0, accel, 0, 3);
                hasAccel = true;
            } else {
                lowPass(e.values, accel);
            }
            if (hasMag) gotMatrix = SensorManager.getRotationMatrix(rotMat, null, accel, mag);
        } else if (type == Sensor.TYPE_MAGNETIC_FIELD) {
            if (!hasMag) {
                System.arraycopy(e.values, 0, mag, 0, 3);
                hasMag = true;
            } else {
                lowPass(e.values, mag);
            }
            if (hasAccel) gotMatrix = SensorManager.getRotationMatrix(rotMat, null, accel, mag);
        }
        if (!gotMatrix) return;

        // World coordinates from row-major Android rotation matrix:
        //   Device +Y (top edge)  -> (rotMat[1], rotMat[4], rotMat[7]) = (East, North, Up)
        //   Device -Z (rear cam)  -> (-rotMat[2], -rotMat[5], -rotMat[8]) = (East, North, Up)
        // Pick with hysteresis so flat, angled, and upright holds ALL report the exact forward direction!
        double topVertical = Math.abs(rotMat[7]); // ~0 flat, ~1 upright
        if (!usingUprightMode && topVertical > 0.78) usingUprightMode = true;
        else if (usingUprightMode && topVertical < 0.62) usingUprightMode = false;

        double east = usingUprightMode ? -rotMat[2] : rotMat[1];
        double north = usingUprightMode ? -rotMat[5] : rotMat[4];
        if (Math.hypot(east, north) < 0.05) return; // near singularity

        // atan2(east, north): 0° = North, 90° = East, 180° = South, 270° = West
        double rawDeg = Math.toDegrees(Math.atan2(east, north)) + declinationDeg;
        double rawRad = Math.toRadians(rawDeg);
        float s = (float) Math.sin(rawRad);
        float c = (float) Math.cos(rawRad);
        if (!hasHeading) {
            smoothSin = s;
            smoothCos = c;
            hasHeading = true;
        } else {
            smoothSin = smoothSin + LOW_PASS * (s - smoothSin);
            smoothCos = smoothCos + LOW_PASS * (c - smoothCos);
        }
        azimuthDeg = (float) ((Math.toDegrees(Math.atan2(smoothSin, smoothCos)) + 360.0) % 360.0);

        String dirDisp = directionDisplay(azimuthDeg);
        String dirSpeak = directionSpoken(azimuthDeg);
        if (degreeTv != null) degreeTv.setText(Math.round(azimuthDeg) + "°");
        if (dirTv != null) dirTv.setText(dirDisp);
        if (dialView != null) dialView.invalidate();

        long now = System.currentTimeMillis();
        if (!dirSpeak.equals(lastDir) && now - lastAutoAt > 1400) {
            lastDir = dirSpeak;
            lastAutoAt = now;
            if (azimuthDeg < 6 || azimuthDeg > 354) Ui.pulseVibrate(a, 50);
            if (autoSpeak) Ui.speakAnnouncement(a, dirSpeak);
        }
    }

    public void onAccuracyChanged(Sensor s, int accuracy) {
        if (closed || s.getType() != Sensor.TYPE_MAGNETIC_FIELD) return;
        long now = System.currentTimeMillis();
        if (accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE && now - lastCalWarnAt > 15000) {
            lastCalWarnAt = now;
            if (hintTv != null) {
                hintTv.setText(Ui.t(a,
                        "Move phone in a figure-8 to calibrate compass.",
                        "ನಿಖರ ದಿಕ್ಕಿಗಾಗಿ ಫೋನ್ ಅನ್ನು 8 ಆಕಾರದಲ್ಲಿ ತಿರುಗಿಸಿ ಕ್ಯಾಲಿಬ್ರೇಟ್ ಮಾಡಿ."));
            }
        }
    }

    void close() {
        closed = true;
        if (sm != null) {
            try { sm.unregisterListener(this); } catch (Throwable ignored) { }
            sm = null;
        }
    }
}
