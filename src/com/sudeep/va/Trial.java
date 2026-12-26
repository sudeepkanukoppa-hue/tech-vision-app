package com.sudeep.va;
import android.app.AlertDialog;
import android.content.*;
import android.widget.Toast;

/**
 * A simple on-phone 7-day free trial, then a paid period the developer can extend by hand
 * (type a code sent by the developer). There is no server, so a factory reset or a fresh
 * install resets the trial; that is the honest limit of a local-only trial.
 */
class Trial {
    private static final long DAY = 24L * 60 * 60 * 1000;
    private static final long TRIAL_DAYS = 7, PAID_DAYS = 183; // 6 months
    private final Main a;
    Trial(Main main) { a = main; }

    private long started() {
        long t = a.prefs.getLong("trial_start", 0);
        if (t == 0) { t = System.currentTimeMillis(); a.prefs.edit().putLong("trial_start", t).apply(); }
        return t;
    }
    private long extendedUntil() { return a.prefs.getLong("extended_until", 0); }

    /** Returns true if the app may be used right now. */
    boolean allowed() {
        long now = System.currentTimeMillis();
        if (now < started() + TRIAL_DAYS * DAY) return true;
        return now < extendedUntil();
    }
    long daysLeftInTrial() { return Math.max(0, (started() + TRIAL_DAYS * DAY - System.currentTimeMillis()) / DAY + 1); }

    /** Shows a full-screen, unclosable notice; Cancel/Back do nothing. */
    void block() {
        AlertDialog d = new AlertDialog.Builder(a).setTitle("Trial period over")
                .setMessage("Your 7-day free trial of Tech Vision has ended.\n\n"
                        + "To keep using the app, contact the developer, Sudeep, for a continue code.")
                .setCancelable(false)
                .setPositiveButton("Enter continue code", null)
                .setNegativeButton("Contact developer", null)
                .show();
        // set after show() so a blank click does not auto-dismiss the dialog
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new android.view.View.OnClickListener() { public void onClick(android.view.View v) { enterCode(); } });
        d.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(new android.view.View.OnClickListener() { public void onClick(android.view.View v) {
            try { a.startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://wa.me/917795805513?text=Tech%20Vision%20trial%20code%20please"))); }
            catch (ActivityNotFoundException e) { Toast.makeText(a, "No app can open WhatsApp", Toast.LENGTH_LONG).show(); }
        } });
    }
    // A single shared word the developer gives out by WhatsApp after payment. Change this before each build
    // if it leaks; this is a simple honour-system lock, not real payment security (see the chat notes).
    private static final String CONTINUE_CODE = "SUDEEP-VISION-2026";

    private void enterCode() {
        final android.widget.EditText e = new android.widget.EditText(a);
        new AlertDialog.Builder(a).setTitle("Continue code").setView(e)
                .setPositiveButton("Apply", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        if (e.getText().toString().trim().equalsIgnoreCase(CONTINUE_CODE)) {
                            a.prefs.edit().putLong("extended_until", System.currentTimeMillis() + PAID_DAYS * DAY).apply();
                            Toast.makeText(a, "Thank you. Access extended 6 months.", Toast.LENGTH_LONG).show();
                            a.showHome();
                        } else {
                            Toast.makeText(a, "That code did not match. Please ask the developer for it.", Toast.LENGTH_LONG).show();
                            block();
                        }
                    }
                }).setNegativeButton("Cancel", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int i) { block(); } }).show();
    }
}
