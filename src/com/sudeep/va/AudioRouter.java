package com.sudeep.va;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;

/**
 * Centralized audio routing and smooth speech playback helper for Tech Vision.
 * - Uses MODE_NORMAL + USAGE_MEDIA + CONTENT_TYPE_SPEECH so audio plays loudly
 *   on the main loudspeaker OR seamlessly through connected Bluetooth A2DP / wired headsets
 *   without forcing MODE_IN_COMMUNICATION earpiece routing or chopping.
 * - Uses AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK to coexist cleanly with TalkBack / Jieshuo.
 */
final class AudioRouter {
    private static AudioFocusRequest activeFocusReq;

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

    /** Creates a smooth, glitch-free AudioTrack sized at least minMultiplier * getMinBufferSize(). */
    @SuppressWarnings("deprecation")
    static AudioTrack makeSpeechAudioTrack(int sampleRate, int channelMask, int minMultiplier, int floorBytes, int mode) {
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
                    .setAudioAttributes(makeMediaPlayerAttrs())
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(targetBuf)
                    .setTransferMode(mode)
                    .build();
        }
        return new AudioTrack(AudioManager.STREAM_MUSIC, sampleRate, channelMask,
                AudioFormat.ENCODING_PCM_16BIT, targetBuf, mode);
    }
}
