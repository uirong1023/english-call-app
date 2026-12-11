package com.pickup.english;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.Random;

/** Turns the saved call times into one exact alarm for the next call. */
final class Scheduler {
    private Scheduler() {}

    static final String[] FRIENDS = {"maya", "jordan", "theo"};
    static final int RC_NEXT = 1, RC_TEST = 2, RC_MISSED = 3;
    static final String ACTION_FIRE = "com.pickup.english.FIRE";
    static final String ACTION_MISSED = "com.pickup.english.MISSED_CHECK";

    static final class Slot {
        String id;
        int h, m;
        boolean[] days = new boolean[7]; // 0 = Sunday
        String who;
        boolean on;
    }

    static Slot[] load(Context c) {
        try {
            JSONArray a = new JSONArray(Store.get(c, "schedules", "[]"));
            Slot[] out = new Slot[a.length()];
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Slot s = new Slot();
                s.id = o.optString("id");
                String[] t = o.optString("time", "21:00").split(":");
                s.h = Integer.parseInt(t[0]);
                s.m = Integer.parseInt(t[1]);
                JSONArray d = o.optJSONArray("days");
                boolean any = false;
                if (d != null) {
                    for (int j = 0; j < d.length(); j++) {
                        int k = d.optInt(j, -1);
                        if (k >= 0 && k < 7) { s.days[k] = true; any = true; }
                    }
                }
                if (!any) for (int k = 0; k < 7; k++) s.days[k] = true;
                s.who = o.optString("who", "random");
                s.on = o.optBoolean("on", true);
                out[i] = s;
            }
            return out;
        } catch (Exception e) {
            return new Slot[0];
        }
    }

    static long next(Slot s, long from) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(from);
        for (int i = 0; i < 8; i++) {
            cal.set(Calendar.HOUR_OF_DAY, s.h);
            cal.set(Calendar.MINUTE, s.m);
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            int dow = cal.get(Calendar.DAY_OF_WEEK) - 1;
            if (cal.getTimeInMillis() > from && s.days[dow]) return cal.getTimeInMillis();
            cal.add(Calendar.DATE, 1);
        }
        return -1;
    }

    static PendingIntent firePi(Context c, int rc, Intent i) {
        return PendingIntent.getBroadcast(c, rc, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static boolean canExact(AlarmManager am) {
        return Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
    }

    /** Sets one alarm for the earliest upcoming call. */
    static void rescheduleAll(Context c, long notBefore) {
        long from = Math.max(System.currentTimeMillis(), notBefore);
        Slot best = null;
        long bestAt = Long.MAX_VALUE;
        for (Slot s : load(c)) {
            if (!s.on) continue;
            long t = next(s, from);
            if (t > 0 && t < bestAt) { bestAt = t; best = s; }
        }
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        Intent i = new Intent(c, AlarmReceiver.class).setAction(ACTION_FIRE);
        if (best == null) {
            am.cancel(firePi(c, RC_NEXT, i));
            Store.setLong(c, "next_at", 0);
            Store.set(c, "next_sid", null);
            return;
        }
        i.putExtra("sid", best.id).putExtra("target", bestAt);
        PendingIntent pi = firePi(c, RC_NEXT, i);
        setAlarm(c, am, bestAt, pi);
        Store.setLong(c, "next_at", bestAt);
        Store.set(c, "next_sid", best.id);
    }

    static void setAlarm(Context c, AlarmManager am, long at, PendingIntent pi) {
        try {
            if (canExact(am)) {
                Intent show = new Intent(c, MainActivity.class);
                PendingIntent showPi = PendingIntent.getActivity(c, 20, show,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, showPi), pi);
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        }
    }

    static void scheduleTest(Context c, int seconds, String who) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        Intent i = new Intent(c, AlarmReceiver.class).setAction(ACTION_FIRE)
                .putExtra("test", true).putExtra("who", who == null ? "random" : who);
        long at = System.currentTimeMillis() + Math.max(3, seconds) * 1000L;
        setAlarm(c, am, at, firePi(c, RC_TEST, i));
    }

    static void scheduleMissedCheck(Context c, long ringAt) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        Intent i = new Intent(c, AlarmReceiver.class).setAction(ACTION_MISSED).putExtra("at", ringAt);
        PendingIntent pi = firePi(c, RC_MISSED, i);
        long at = ringAt + Ringer.RING_MS + 1500;
        try {
            if (canExact(am)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        }
    }

    static String find(Context c, String sid) {
        for (Slot s : load(c)) if (s.id.equals(sid)) return s.on ? s.who : null;
        return null;
    }

    /** "random" becomes a friend, avoiding whoever called last. */
    static String resolve(Context c, String who) {
        for (String f : FRIENDS) if (f.equals(who)) return who;
        String last = Store.get(c, "last_caller", "");
        Random r = new Random();
        String pick;
        do { pick = FRIENDS[r.nextInt(FRIENDS.length)]; } while (pick.equals(last));
        return pick;
    }
}
