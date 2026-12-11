package com.pickup.english;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Decline button on the incoming-call notification. */
public class ActionReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        if (!Ringer.ACTION_DECLINE.equals(intent.getAction())) return;
        long at = intent.getLongExtra("at", 0);
        Ringer.cancel(c);
        if (at == Store.ringAt(c) && "ringing".equals(Store.ringState(c))) {
            Store.setRingState(c, "declined");
            Store.addEvent(c, "declined", Store.ringWho(c), at);
            MainActivity a = MainActivity.current;
            if (a != null) a.onRingEnded("declined");
        }
    }
}
