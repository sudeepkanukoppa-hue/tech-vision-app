package com.sudeep.va;

import android.content.Intent;

class Trial {
    private final Main activity;

    Trial(Main main) {
        activity = main;
    }

    boolean allowed() {
        if (LicenseManager.hasOwnApiKey(activity)) return true;
        return LicenseManager.isActivatedLocally(activity);
    }

    void block() {
        activity.startActivity(new Intent(activity, ActivationActivity.class));
    }
}
