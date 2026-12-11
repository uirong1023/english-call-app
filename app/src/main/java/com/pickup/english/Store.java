package com.pickup.english;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

/** Small key-value store shared by the web UI and the native parts. */
final class Store {
    private Store() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("pickup", Context.MODE_PRIVATE);
    }

    static String get(Context c, String k) {
        return prefs(c).getString(k, null);
    }

    static String get(Context c, String k, String def) {
        String v = prefs(c).getString(k, null);
        return v == null || v.isEmpty() ? def : v;
    }

    static void set(Context c, String k, String v) {
        if (v == null) prefs(c).edit().remove(k).apply();
        else prefs(c).edit().putString(k, v).apply();
    }

    static long getLong(Context c, String k, long def) {
        return prefs(c).getLong(k, def);
    }

    static void setLong(Context c, String k, long v) {
        prefs(c).edit().putLong(k, v).apply();
    }

    /** Events that happened while the screen was not open (missed or declined calls). */
    static synchronized void addEvent(Context c, String type, String who, long at) {
        try {
            JSONArray a = new JSONArray(get(c, "events", "[]"));
            JSONObject o = new JSONObject();
            o.put("type", type);
            o.put("who", who);
            o.put("at", at);
            a.put(o);
            prefs(c).edit().putString("events", a.toString()).commit();
        } catch (Exception ignored) {
        }
    }

    static synchronized String takeEvents(Context c) {
        String v = get(c, "events", "[]");
        prefs(c).edit().remove("events").commit();
        return v;
    }

    // Ring state: which friend is calling, when, and how it ended.
    static synchronized void setRing(Context c, String who, long at, String state) {
        prefs(c).edit()
                .putString("ring_who", who)
                .putLong("ring_at", at)
                .putString("ring_state", state)
                .commit();
    }

    static synchronized void setRingState(Context c, String state) {
        prefs(c).edit().putString("ring_state", state).commit();
    }

    static String ringState(Context c) {
        return get(c, "ring_state", "");
    }

    static long ringAt(Context c) {
        return getLong(c, "ring_at", 0);
    }

    static String ringWho(Context c) {
        return get(c, "ring_who", "maya");
    }
}
