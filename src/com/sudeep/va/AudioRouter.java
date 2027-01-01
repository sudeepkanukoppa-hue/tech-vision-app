package com.sudeep.va;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.util.List;

/**
 * Centralized audio routing and smooth speech playback helper for Tech Vision.
 * - Uses MODE_NORMAL + USAGE_MEDIA for speech playback, and manages
 *   MODE_IN_COMMUNICATION plus a live output route while a microphone session runs.
 * - Uses AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK to coexist cleanly with TalkBack / Jieshuo.
 */
final class AudioRouter {
    private static AudioFocusRequest activeFocusReq;
    private static final Object LIVE_ROUTE_LOCK = new Object();
    private static int liveRouteUsers;
    private static AudioManager liveAudioManager;
    private static AudioDeviceCallback liveDeviceCallback;
    private static int previousAudioMode = AudioManager.MODE_NORMAL;
    private static boolean previousSpeakerphoneOn;
    private static boolean previousBluetoothScoOn;
    private static boolean startedLiveSco;
    private static boolean changedAudioMode;

    private AudioRouter() {}

    /** Ensure MODE_NORMAL media routing and request gentle ducking focus without blocking screen readers. */
    static void prepareMediaPlayback(Context c) {
        if (c == null) return;
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            int curMode = am.getMode();
            // Never disturb an active carrier/VoIP phone call
            if (curMode != AudioManager.MODE_IN_CALL && curMode != AudioManager.MODE_RINGTONE
                    && (Build.VERSION.SDK_INT < 30 || curMode != AudioManager.MODE_CALL_SCREENING)) {
                if (curMode == AudioManager.MODE_IN_COMMUNICATION) {
                    try { am.setMode(AudioManager.MODE_NORMAL); } catch (Throwable ignored) { }
                }
                // Stop stale Bluetooth SCO so wireless headphones stay in crisp A2DP media mode
                try {
                    if (am.isBluetoothScoOn()) {
                        am.setBluetoothScoOn(false);
                        am.stopBluetoothSco();
                    }
                } catch (Throwable ignored) { }
            }
            requestSpeechFocus(c, am);
        } catch (Throwable ignored) { }
    }

    private static void requestSpeechFocus(Context c, AudioManager am) {
        if (am == null || Ui.isScreenReaderActive(c)) return;
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                if (activeFocusReq != null) return;
                AudioAttributes attrs = makeMediaPlayerAttrs();
                activeFocusReq = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(attrs)
                        .setAcceptsDelayedFocusGain(false)
                        .setWillPauseWhenDucked(false)
                        .build();
                am.requestAudioFocus(activeFocusReq);
            } else {
                am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
            }
        } catch (Throwable ignored) { }
    }

    static void abandonFocus(Context c) {
        if (c == null) return;
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                if (activeFocusReq != null) {
                    am.abandonAudioFocusRequest(activeFocusReq);
                    activeFocusReq = null;
                }
            } else {
                am.abandonAudioFocus(null);
            }
        } catch (Throwable ignored) { }
    }

    static void beginLiveCommunication(Context c) {
        if (c == null) return;
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        synchronized (LIVE_ROUTE_LOCK) {
            if (liveRouteUsers++ > 0) return;
            liveAudioManager = am;
            previousAudioMode = am.getMode();
            previousSpeakerphoneOn = am.isSpeakerphoneOn();
            previousBluetoothScoOn = am.isBluetoothScoOn();
            startedLiveSco = false;
            changedAudioMode = previousAudioMode != AudioManager.MODE_IN_CALL
                    && previousAudioMode != AudioManager.MODE_RINGTONE
                    && (Build.VERSION.SDK_INT < 30 || previousAudioMode != AudioManager.MODE_CALL_SCREENING);
            if (changedAudioMode) {
                try { am.setMode(AudioManager.MODE_IN_COMMUNICATION); } catch (Throwable ignored) { }
                routeLiveCommunication(am);
            }
            requestSpeechFocus(c, am);
            if (Build.VERSION.SDK_INT >= 23) {
                liveDeviceCallback = new AudioDeviceCallback() {
                    @Override public void onAudioDevicesAdded(AudioDeviceInfo[] addedDevices) {
                        rerouteLiveCommunication();
                    }
                    @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removedDevices) {
                        rerouteLiveCommunication();
                    }
                };
                try { am.registerAudioDeviceCallback(liveDeviceCallback, new Handler(Looper.getMainLooper())); }
                catch (Throwable ignored) { liveDeviceCallback = null; }
            }
        }
    }

    static void endLiveCommunication(Context c) {
        synchronized (LIVE_ROUTE_LOCK) {
            if (liveRouteUsers == 0 || --liveRouteUsers > 0) return;
            AudioManager am = liveAudioManager;
            liveAudioManager = null;
            if (am == null) return;
            if (Build.VERSION.SDK_INT >= 23 && liveDeviceCallback != null) {
                try { am.unregisterAudioDeviceCallback(liveDeviceCallback); } catch (Throwable ignored) { }
            }
            liveDeviceCallback = null;
            if (Build.VERSION.SDK_INT >= 31) {
                try { am.clearCommunicationDevice(); } catch (Throwable ignored) { }
            }
            if (startedLiveSco && !previousBluetoothScoOn) {
                try { am.setBluetoothScoOn(false); am.stopBluetoothSco(); } catch (Throwable ignored) { }
            } else if (previousBluetoothScoOn) {
                try { am.setBluetoothScoOn(true); } catch (Throwable ignored) { }
            }
            try { am.setSpeakerphoneOn(previousSpeakerphoneOn); } catch (Throwable ignored) { }
            if (changedAudioMode && am.getMode() == AudioManager.MODE_IN_COMMUNICATION) {
                try { am.setMode(previousAudioMode); } catch (Throwable ignored) { }
            }
            changedAudioMode = false;
        }
    }

    private static void rerouteLiveCommunication() {
        synchronized (LIVE_ROUTE_LOCK) {
            if (liveRouteUsers > 0 && liveAudioManager != null && changedAudioMode) {
                routeLiveCommunication(liveAudioManager);
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static void routeLiveCommunication(AudioManager am) {
        if (am.getMode() == AudioManager.MODE_IN_CALL || am.getMode() == AudioManager.MODE_RINGTONE
                || (Build.VERSION.SDK_INT >= 30 && am.getMode() == AudioManager.MODE_CALL_SCREENING)) return;
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                List<AudioDeviceInfo> available = am.getAvailableCommunicationDevices();
                AudioDeviceInfo speaker = null;
                for (AudioDeviceInfo device : available) {
                    if (isExternalCommunicationDevice(device.getType())) {
                        if (am.setCommunicationDevice(device)) return;
                    } else if (device.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                        speaker = device;
                    }
                }
                if (speaker != null && am.setCommunicationDevice(speaker)) return;
            } catch (Throwable ignored) { }
        }
        boolean external = isExternalAudioConnectedFromManager(am);
        boolean bluetooth = isBluetoothAudioConnectedFromManager(am);
        if (bluetooth && am.isBluetoothScoAvailableOffCall()) {
            try {
                am.setBluetoothScoOn(true);
                am.startBluetoothSco();
                startedLiveSco = true;
                return;
            } catch (Throwable ignored) { }
        } else if (startedLiveSco && !bluetooth) {
            try { am.setBluetoothScoOn(false); am.stopBluetoothSco(); } catch (Throwable ignored) { }
            startedLiveSco = false;
        }
        try { am.setSpeakerphoneOn(!external); } catch (Throwable ignored) { }
    }

    private static boolean isExternalCommunicationDevice(int type) {
        return type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                || type == AudioDeviceInfo.TYPE_WIRED_HEADSET
                || type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                || type == AudioDeviceInfo.TYPE_USB_HEADSET
                || (Build.VERSION.SDK_INT >= 31 && type == AudioDeviceInfo.TYPE_BLE_HEADSET);
    }

    @SuppressWarnings("deprecation")
    private static boolean isExternalAudioConnectedFromManager(AudioManager am) {
        if (Build.VERSION.SDK_INT >= 23) {
            AudioDeviceInfo[] devs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
            if (devs != null) {
                for (AudioDeviceInfo d : devs) {
                    if (isExternalCommunicationDevice(d.getType())
                            || d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) return true;
                }
            }
            return false;
        }
        return am.isBluetoothA2dpOn() || am.isWiredHeadsetOn();
    }

    @SuppressWarnings("deprecation")
    private static boolean isBluetoothAudioConnectedFromManager(AudioManager am) {
        if (Build.VERSION.SDK_INT >= 23) {
            AudioDeviceInfo[] devs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
            if (devs != null) {
                for (AudioDeviceInfo d : devs) {
                    if (d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                            || d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                            || (Build.VERSION.SDK_INT >= 31 && d.getType() == AudioDeviceInfo.TYPE_BLE_HEADSET)) return true;
                }
            }
            return false;
        }
        return am.isBluetoothA2dpOn();
    }

    /** Returns true when a Bluetooth A2DP / BLE / wired / USB headset is actively connected. */
    @SuppressWarnings("deprecation")
    static boolean isExternalAudioConnected(Context c) {
        if (c == null) return false;
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return false;
            if (Build.VERSION.SDK_INT >= 23) {
                AudioDeviceInfo[] devs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
                if (devs != null) {
                    for (AudioDeviceInfo d : devs) {
                        int type = d.getType();
                        if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                                || type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                                || type == AudioDeviceInfo.TYPE_WIRED_HEADSET
                                || type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                                || type == AudioDeviceInfo.TYPE_USB_HEADSET
                                || (Build.VERSION.SDK_INT >= 31 && type == AudioDeviceInfo.TYPE_BLE_HEADSET)) {
                            return true;
                        }
                    }
                }
                return false;
            }
            return am.isBluetoothA2dpOn() || am.isWiredHeadsetOn();
        } catch (Throwable ignored) {
            return false;
        }
    }

    static AudioAttributes makeMediaPlayerAttrs() {
        return new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
    }

    private static AudioAttributes makeCommunicationAttrs() {
        return new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
    }

    /** Creates a smooth, glitch-free AudioTrack sized at least minMultiplier * getMinBufferSize(). */
    @SuppressWarnings("deprecation")
    static AudioTrack makeSpeechAudioTrack(int sampleRate, int channelMask, int minMultiplier, int floorBytes, int mode) {
        return buildSpeechAudioTrack(sampleRate, channelMask, minMultiplier, floorBytes, mode, false);
    }

    static AudioTrack makeLiveAudioTrack(int sampleRate, int channelMask, int minMultiplier, int floorBytes, int mode) {
        return buildSpeechAudioTrack(sampleRate, channelMask, minMultiplier, floorBytes, mode, true);
    }

    @SuppressWarnings("deprecation")
    private static AudioTrack buildSpeechAudioTrack(
            int sampleRate, int channelMask, int minMultiplier, int floorBytes, int mode, boolean communication) {
        int minBuf = AudioTrack.getMinBufferSize(sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) minBuf = 4800;
        int targetBuf;
        if (mode == AudioTrack.MODE_STATIC) {
            targetBuf = Math.max(floorBytes, minBuf);
        } else {
            int mult = Math.max(2, minMultiplier);
            targetBuf = Math.max(floorBytes, minBuf * mult);
        }
        // Keep 16-bit mono frame alignment
        targetBuf &= ~1;
        if (targetBuf < 2) targetBuf = minBuf;

        if (Build.VERSION.SDK_INT >= 26) {
            AudioFormat fmt = new AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(channelMask)
                    .build();
            return new AudioTrack.Builder()
                    .setAudioAttributes(communication ? makeCommunicationAttrs() : makeMediaPlayerAttrs())
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(targetBuf)
                    .setTransferMode(mode)
                    .build();
        }
        return new AudioTrack(communication ? AudioManager.STREAM_VOICE_CALL : AudioManager.STREAM_MUSIC, sampleRate, channelMask,
                AudioFormat.ENCODING_PCM_16BIT, targetBuf, mode);
    }
}
