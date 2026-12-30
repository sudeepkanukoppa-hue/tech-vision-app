package com.sudeep.va;

import android.app.Activity;
import android.content.Context;

/**
 * Future Google Play Billing Library (₹49/month) integration hook.
 * Currently inactive in the Play flavor (100% Free + BYOK Google Gemini API Key mode).
 * To enable later: add billingclient dependency, flip FlavorConfig.ENABLE_PLAY_BILLING = true,
 * and implement SKU "tech_vision_pro_monthly" purchase verification here.
 */
final class BillingHook {
    static final String MONTHLY_SKU = "tech_vision_pro_monthly";

    private BillingHook() {}

    static boolean isPlayBillingEnabled() {
        return FlavorConfig.IS_PLAY_STORE && FlavorConfig.ENABLE_PLAY_BILLING;
    }

    static boolean hasActivePlaySubscription(Context context) {
        if (!isPlayBillingEnabled() || context == null) return false;
        return context.getSharedPreferences("va", Context.MODE_PRIVATE)
                .getBoolean("play_sub_active", false);
    }

    static void launchMonthlySubscription(Activity activity) {
        if (!isPlayBillingEnabled() || activity == null) return;
        Ui.toast(activity, Ui.t(activity,
                "Google Play Billing will be enabled in a future update.",
                "Google Play Billing ಮುಂದಿನ ಅಪ್‌ಡೇಟ್‌ನಲ್ಲಿ ಸಕ್ರಿಯವಾಗಲಿದೆ."));
    }
}
