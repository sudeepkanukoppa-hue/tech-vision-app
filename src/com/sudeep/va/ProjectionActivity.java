package com.sudeep.va;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;

/**
 * Tiny translucent activity that requests MediaProjection permission from the user
 * without bringing up the main Tech Vision UI, then hands the grant to Quick.
 */
public class ProjectionActivity extends Activity {
    private static final int REQ_PROJ = 101;
    private boolean launched;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState == null && !launched) {
            launched = true;
            try {
                MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
                startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJ);
            } catch (Exception e) {
                Ui.toast(this, Ui.t(this, "Screen share unavailable: ", "ಸ್ಕ್ರೀನ್ ಶೇರ್ ಲಭ್ಯವಿಲ್ಲ: ") + e.getMessage());
                Quick.onProjectionResult(this, RESULT_CANCELED, null);
                finish();
            }
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PROJ) {
            Quick.onProjectionResult(this, resultCode, data);
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
