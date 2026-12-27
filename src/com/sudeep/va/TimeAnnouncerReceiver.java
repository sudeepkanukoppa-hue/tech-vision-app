package com.sudeep.va;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Fires scheduled Time Announcer chime + speech and schedules the next interval cleanly. */
public class TimeAnnouncerReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) return;
        try {
            Context app = context.getApplicationContext();
            TimeAnnouncer.announceNow(app, false);
            TimeAnnouncer.scheduleNext(app);
        } catch (Throwable ignored) { }
    }
}
