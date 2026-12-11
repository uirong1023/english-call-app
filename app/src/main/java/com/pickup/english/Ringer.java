package com.pickup.english;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.service.notification.StatusBarNotification;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Posts the incoming-call notification that rings like a real phone call. */
final class Ringer {
    private Ringer() {}

    static final String CH_CALL = "incoming_call_v1";
    static final String CH_MISSED = "missed_call_v1";
    static final int NID_RING = 7, NID_MISSED = 8;
    static final long RING_MS = 45_000;

    static final String ACTION_RING = "com.pickup.english.RING";
    static final String ACTION_ANSWER = "com.pickup.english.ANSWER";
    static final String ACTION_DECLINE = "com.pickup.english.DECLINE";

    static String name(String who) {
        switch (who) {
            case "jordan": return "Jordan";
            case "theo": return "Theo";
            default: return "Maya";
        }
    }

    static String city(String who) {
        switch (who) {
            case "jordan": return "Austin, Texas";
            case "theo": return "Brooklyn, New York";
            default: return "Los Angeles";
        }
    }

    static int color(String who) {
        switch (who) {
            case "jordan": return 0xFF2459E0;
            case "theo": return 0xFFF2B705;
            default: return 0xFFFF5A3C;
        }
    }

    static void channels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CH_CALL) == null) {
            NotificationChannel ch = new NotificationChannel(CH_CALL, "영어 전화", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("정해둔 시간에 친구한테서 오는 영어 전화");
            Uri tone = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            ch.setSound(tone, new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            ch.enableVibration(true);
            ch.setVibrationPattern(new long[]{0, 900, 900, 900, 900});
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(ch);
        }
        if (nm.getNotificationChannel(CH_MISSED) == null) {
            NotificationChannel ch = new NotificationChannel(CH_MISSED, "부재중 전화", NotificationManager.IMPORTANCE_DEFAULT);
            nm.createNotificationChannel(ch);
        }
    }

    static Bitmap monogram(String who) {
        int s = 192;
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color(who));
        cv.drawCircle(s / 2f, s / 2f, s / 2f, p);
        p.setColor("theo".equals(who) ? 0xFF111111 : Color.WHITE);
        p.setTextSize(s * 0.46f);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        p.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = p.getFontMetrics();
        cv.drawText(name(who).substring(0, 1), s / 2f, s / 2f - (fm.ascent + fm.descent) / 2f, p);
        return b;
    }

    static boolean isNotifRinging(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        for (StatusBarNotification n : nm.getActiveNotifications()) if (n.getId() == NID_RING) return true;
        return false;
    }

    static void cancel(Context c) {
        c.getSystemService(NotificationManager.class).cancel(NID_RING);
    }

    static void ring(Context c, String who) {
        long at = System.currentTimeMillis();
        Store.setRing(c, who, at, "ringing");
        Store.set(c, "last_caller", who);
        Scheduler.scheduleMissedCheck(c, at);

        MainActivity a = MainActivity.current;
        if (a != null && a.isOpen() && a.isPageReady()) {
            a.dispatchLaunch(launchJson("ring", who, at));
            return;
        }
        channels(c);

        Intent ring = new Intent(c, MainActivity.class).setAction(ACTION_RING)
                .putExtra("who", who).putExtra("at", at)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_USER_ACTION);
        PendingIntent ringPi = PendingIntent.getActivity(c, 10, ring,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent answer = new Intent(c, MainActivity.class).setAction(ACTION_ANSWER)
                .putExtra("who", who).putExtra("at", at)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent answerPi = PendingIntent.getActivity(c, 11, answer,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent decline = new Intent(c, ActionReceiver.class).setAction(ACTION_DECLINE).putExtra("at", at);
        PendingIntent declinePi = PendingIntent.getBroadcast(c, 12, decline,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Bitmap avatar = monogram(who);
        Notification.Builder nb = new Notification.Builder(c, CH_CALL)
                .setSmallIcon(R.drawable.ic_stat_call)
                .setLargeIcon(avatar)
                .setContentTitle(name(who))
                .setContentText("영어 전화 · " + city(who))
                .setCategory(Notification.CATEGORY_CALL)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setAutoCancel(false)
                .setShowWhen(false)
                .setTimeoutAfter(RING_MS)
                .setColor(color(who))
                .setContentIntent(ringPi)
                .setFullScreenIntent(ringPi, true);

        if (Build.VERSION.SDK_INT >= 31) {
            Person caller = new Person.Builder()
                    .setName(name(who))
                    .setIcon(Icon.createWithBitmap(avatar))
                    .setImportant(true)
                    .build();
            nb.setStyle(Notification.CallStyle.forIncomingCall(caller, declinePi, answerPi));
        } else {
            nb.addAction(new Notification.Action.Builder(
                    Icon.createWithResource(c, R.drawable.ic_call_end), "거절", declinePi).build());
            nb.addAction(new Notification.Action.Builder(
                    Icon.createWithResource(c, R.drawable.ic_stat_call), "받기", answerPi).build());
        }

        Notification n = nb.build();
        n.flags |= Notification.FLAG_INSISTENT;
        try {
            c.getSystemService(NotificationManager.class).notify(NID_RING, n);
        } catch (SecurityException ignored) {
            // notifications turned off; the missed-call record still lands
        }
    }

    static String launchJson(String action, String who, long at) {
        try {
            return new JSONObject().put("action", action).put("who", who).put("at", at).toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    static void markMissed(Context c) {
        String who = Store.ringWho(c);
        long at = Store.ringAt(c);
        Store.setRingState(c, "missed");
        cancel(c);
        Store.addEvent(c, "missed", who, at);
        MainActivity a = MainActivity.current;
        if (a != null && a.isOpen()) {
            a.onRingEnded("missed");
            return;
        }
        channels(c);
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent openPi = PendingIntent.getActivity(c, 13, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String time = new SimpleDateFormat("a h:mm", Locale.KOREA).format(new Date(at));
        Notification n = new Notification.Builder(c, CH_MISSED)
                .setSmallIcon(R.drawable.ic_stat_call)
                .setLargeIcon(monogram(who))
                .setContentTitle("부재중 전화 · " + name(who))
                .setContentText(time + "에 걸려 온 영어 전화")
                .setColor(color(who))
                .setAutoCancel(true)
                .setContentIntent(openPi)
                .build();
        try {
            c.getSystemService(NotificationManager.class).notify(NID_MISSED, n);
        } catch (SecurityException ignored) {
        }
    }
}
