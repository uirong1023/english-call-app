package com.pickup.english;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        String action = intent.getAction();
        long now = System.currentTimeMillis();

        if (Scheduler.ACTION_MISSED.equals(action)) {
            long at = intent.getLongExtra("at", 0);
            if (at == Store.ringAt(c) && "ringing".equals(Store.ringState(c))) {
                Ringer.markMissed(c);
            }
            return;
        }

        String who;
        if (intent.getBooleanExtra("test", false)) {
            who = intent.getStringExtra("who");
        } else {
            long target = intent.getLongExtra("target", now);
            String sid = intent.getStringExtra("sid");
            who = Scheduler.find(c, sid);
            Scheduler.rescheduleAll(c, target + 60_000);
            if (who == null) return;              // deleted or switched off
            if (now - target > 30 * 60_000) return; // far too late, skip this one
        }
        Ringer.ring(c, Scheduler.resolve(c, who));
    }
}
