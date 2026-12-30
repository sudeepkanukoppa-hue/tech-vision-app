package com.sudeep.va;

/**
 * Direct distribution flavor (WhatsApp / GitHub / YouTube):
 * - ₹49 Direct UPI (7795805513@ybl) + WhatsApp Screenshot + One-Click Deep Link
 * - Manual License Key + Firebase Device ID Lock (Active / Pause / Revoke)
 * - 100% Cloudflare Worker AI routing (no BYOK)
 */
final class FlavorConfig {
    static final String FLAVOR = "direct";
    static final boolean IS_PLAY_STORE = false;
    static final boolean ALLOW_DIRECT_UPI_BILLING = true;
    static final boolean USE_PLAY_BYOK = false;
    static final boolean ENABLE_PLAY_BILLING = false;

    private FlavorConfig() {}
}
