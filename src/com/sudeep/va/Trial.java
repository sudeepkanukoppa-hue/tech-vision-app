package com.sudeep.va;

import android.content.Intent;

class Trial {
    private final Main activity;

    Trial(Main main) {
        activity = main;
    }

    boolean allowed() {
        return LicenseManager.hasProAccess(activity);
    }

    void block() {
        LicenseManager.openAccessSettings(activity);
    }
}
