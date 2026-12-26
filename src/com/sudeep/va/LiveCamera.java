package com.sudeep.va;

import android.content.Context;
import android.graphics.*;
import android.hardware.camera2.*;
import android.media.Image;
import android.media.ImageReader;
import android.os.*;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.*;

/**
 * Dual-camera capture helper using Camera2:
 * Uses concurrent front + back cameras when supported (API 30+ getConcurrentCameraIds),
 * and gracefully falls back to ultra-fast single-camera switching between back and front.
 */
class LiveCamera {
    private final Context ctx;
    private final CameraManager cm;
    private HandlerThread thread;
    private Handler handler;

    private String backId, frontId;
    private CameraDevice backDev, frontDev;
    private CameraCaptureSession backSession, frontSession;
    private ImageReader backReader, frontReader;
    private volatile byte[] latestBackJpeg, latestFrontJpeg;
    private volatile long backAt, frontAt;
    private volatile boolean concurrentActive, started, useFront = false, torchOn = false;

    LiveCamera(Context context) {
        this.ctx = context.getApplicationContext();
        this.cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
        discoverCameras();
    }

    private void discoverCameras() {
        try {
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                if (facing == null) continue;
                if (facing == CameraCharacteristics.LENS_FACING_BACK && backId == null) backId = id;
                if (facing == CameraCharacteristics.LENS_FACING_FRONT && frontId == null) frontId = id;
            }
        } catch (Exception ignored) { }
    }

    boolean isStarted() { return started; }
    boolean isConcurrent() { return concurrentActive; }
    boolean isUsingFront() { return useFront; }
    byte[] getLatestBack() { return latestBackJpeg; }
    byte[] getLatestFront() { return latestFrontJpeg; }
    byte[] getLatestActive() { return useFront ? (latestFrontJpeg != null ? latestFrontJpeg : latestBackJpeg) : (latestBackJpeg != null ? latestBackJpeg : latestFrontJpeg); }

    synchronized void start() {
        if (started) return;
        if (ctx.checkSelfPermission("android.permission.CAMERA") != 0) return;
        if (backId == null && frontId == null) return;
        started = true;
        thread = new HandlerThread("VA_LiveCam");
        thread.start();
        handler = new Handler(thread.getLooper());

        boolean tryConcurrent = false;
        if (Build.VERSION.SDK_INT >= 30 && backId != null && frontId != null) {
            try {
                Set<Set<String>> sets = cm.getConcurrentCameraIds();
                for (Set<String> s : sets) {
                    if (s.contains(backId) && s.contains(frontId)) { tryConcurrent = true; break; }
                }
            } catch (Exception ignored) { }
        }
        if (tryConcurrent) {
            concurrentActive = true;
            openCamera(backId, false);
            openCamera(frontId, true);
        } else {
            concurrentActive = false;
            String id = (useFront && frontId != null) ? frontId : (backId != null ? backId : frontId);
            openCamera(id, id.equals(frontId));
        }
    }

    synchronized String switchCamera(String target) {
        if (target != null) {
            String t = target.toLowerCase();
            if (t.contains("front") || t.contains("selfie") || t.contains("ಮುಂ")) useFront = true;
            else if (t.contains("back") || t.contains("rear") || t.contains("ಹಿಂ")) useFront = false;
            else useFront = !useFront;
        } else {
            useFront = !useFront;
        }
        if (concurrentActive) {
            return useFront ? "Using front camera (both cameras active)" : "Using back camera (both cameras active)";
        }
        if (!started) { start(); return useFront ? "Front camera" : "Back camera"; }
        closeDevicesOnly();
        String id = (useFront && frontId != null) ? frontId : (backId != null ? backId : frontId);
        if (id != null) openCamera(id, id.equals(frontId));
        return useFront ? "Switched to front camera" : "Switched to back camera";
    }

    synchronized String setTorch(boolean on) {
        torchOn = on;
        try {
            if (backId != null) {
                if (backSession != null && backDev != null) {
                    CaptureRequest.Builder b = backDev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                    b.addTarget(backReader.getSurface());
                    b.set(CaptureRequest.FLASH_MODE, on ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
                    backSession.setRepeatingRequest(b.build(), null, handler);
                } else {
                    cm.setTorchMode(backId, on);
                }
                return on ? "Torch turned on" : "Torch turned off";
            }
        } catch (Exception e) {
            return "Torch error: " + e.getMessage();
        }
        return "No flash available";
    }

    private void openCamera(final String id, final boolean isFront) {
        try {
            final ImageReader reader = ImageReader.newInstance(480, 360, ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                public void onImageAvailable(ImageReader r) {
                    Image img = null;
                    try {
                        img = r.acquireLatestImage();
                        if (img == null) return;
                        long now = System.currentTimeMillis();
                        long prev = isFront ? frontAt : backAt;
                        if (now - prev < 900) return; // throttle to ~1 fps per camera for speed & low memory
                        byte[] jpeg = yuvToJpeg(img, isFront ? 270 : 90, isFront);
                        if (jpeg != null) {
                            if (isFront) { latestFrontJpeg = jpeg; frontAt = now; }
                            else { latestBackJpeg = jpeg; backAt = now; }
                        }
                    } catch (Exception ignored) {
                    } finally {
                        if (img != null) img.close();
                    }
                }
            }, handler);

            if (isFront) frontReader = reader; else backReader = reader;

            cm.openCamera(id, new CameraDevice.StateCallback() {
                public void onOpened(final CameraDevice device) {
                    if (!started) { device.close(); return; }
                    if (isFront) frontDev = device; else backDev = device;
                    try {
                        final CaptureRequest.Builder req = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        req.addTarget(reader.getSurface());
                        req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                        if (!isFront && torchOn) req.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH);
                        device.createCaptureSession(Collections.singletonList(reader.getSurface()),
                                new CameraCaptureSession.StateCallback() {
                                    public void onConfigured(CameraCaptureSession session) {
                                        if (!started) { session.close(); return; }
                                        if (isFront) frontSession = session; else backSession = session;
                                        try { session.setRepeatingRequest(req.build(), null, handler); }
                                        catch (Exception ignored) { }
                                    }
                                    public void onConfigureFailed(CameraCaptureSession session) { }
                                }, handler);
                    } catch (Exception ignored) { }
                }
                public void onDisconnected(CameraDevice device) {
                    device.close();
                }
                public void onError(CameraDevice device, int error) {
                    device.close();
                    // If concurrent open failed on the second camera, fall back cleanly to single camera
                    if (concurrentActive && isFront) {
                        concurrentActive = false;
                    }
                }
            }, handler);
        } catch (Exception e) {
            if (concurrentActive) concurrentActive = false;
        }
    }

    private void closeDevicesOnly() {
        try { if (backSession != null) backSession.close(); } catch (Exception ignored) { }
        try { if (frontSession != null) frontSession.close(); } catch (Exception ignored) { }
        try { if (backDev != null) backDev.close(); } catch (Exception ignored) { }
        try { if (frontDev != null) frontDev.close(); } catch (Exception ignored) { }
        try { if (backReader != null) backReader.close(); } catch (Exception ignored) { }
        try { if (frontReader != null) frontReader.close(); } catch (Exception ignored) { }
        backSession = frontSession = null;
        backDev = frontDev = null;
        backReader = frontReader = null;
    }

    synchronized void stop() {
        started = false;
        concurrentActive = false;
        closeDevicesOnly();
        if (thread != null) {
            try { thread.quitSafely(); } catch (Exception ignored) { }
            thread = null;
            handler = null;
        }
        latestBackJpeg = latestFrontJpeg = null;
    }

    private static byte[] yuvToJpeg(Image image, int rotation, boolean mirror) {
        int w = image.getWidth(), h = image.getHeight();
        Image.Plane yP = image.getPlanes()[0];
        Image.Plane uP = image.getPlanes()[1];
        Image.Plane vP = image.getPlanes()[2];
        byte[] nv21 = new byte[w * h * 3 / 2];

        ByteBuffer yBuf = yP.getBuffer();
        int yRowStride = yP.getRowStride();
        int pos = 0;
        for (int row = 0; row < h; row++) {
            yBuf.position(row * yRowStride);
            yBuf.get(nv21, pos, w);
            pos += w;
        }

        ByteBuffer uBuf = uP.getBuffer();
        ByteBuffer vBuf = vP.getBuffer();
        int uvRowStride = uP.getRowStride();
        int uvPixelStride = uP.getPixelStride();
        int uvH = h / 2, uvW = w / 2;
        for (int row = 0; row < uvH; row++) {
            for (int col = 0; col < uvW; col++) {
                int idx = row * uvRowStride + col * uvPixelStride;
                nv21[pos++] = vBuf.get(idx);
                nv21[pos++] = uBuf.get(idx);
            }
        }

        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        new YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(new Rect(0, 0, w, h), 65, raw);
        Bitmap bmp = BitmapFactory.decodeByteArray(raw.toByteArray(), 0, raw.size());
        if (bmp == null) return null;
        Matrix m = new Matrix();
        m.postRotate(rotation);
        if (mirror) m.postScale(-1f, 1f);
        Bitmap outBmp = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        outBmp.compress(Bitmap.CompressFormat.JPEG, 60, out);
        bmp.recycle();
        if (outBmp != bmp) outBmp.recycle();
        return out.toByteArray();
    }
}
