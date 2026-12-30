package com.sudeep.va;

/**
 * Google Play Store flavor:
 * - Zero Direct UPI / WhatsApp Screenshot / Manual License Key (100% Play Payments compliant)
 * - Currently 100% Free using user's own Google Gemini API Key (BYOK)
 * - Clean hook ready for Google Play Billing Library (₹49/month) in a future release
 */
final class FlavorConfig {
    static final String FLAVOR = "play";
    static final boolean IS_PLAY_STORE = true;
    static final boolean ALLOW_DIRECT_UPI_BILLING = false;
    static final boolean USE_PLAY_BYOK = true;
    static final boolean ENABLE_PLAY_BILLING = false;

    private FlavorConfig() {}
}
