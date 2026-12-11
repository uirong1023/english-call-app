package com.pickup.english;

import android.Manifest;
import android.app.AlarmManager;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.webkit.JavascriptInterface;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Everything the web screen can ask the phone to do, exposed as window.Native. */
public class Bridge {
    final MainActivity act;
    final Context ctx;
    final Handler ui = new Handler(Looper.getMainLooper());
    final ExecutorService io = Executors.newCachedThreadPool();

    TextToSpeech tts;
    volatile boolean ttsReady;
    String ttsEngine = "";
    final Map<String, Voice> voiceFor = new HashMap<>();
    final Map<String, Float> pitchFor = new HashMap<>();
    int seq = 0;

    SpeechRecognizer sr;
    long lastRms = 0;

    Ringtone ringtone;
    Vibrator vibrator;

    final Map<Integer, String> permWait = new HashMap<>();
    int permCode = 100;

    Bridge(MainActivity a) {
        act = a;
        ctx = a.getApplicationContext();
        ui.post(this::initTts);
    }

    // ---------- plumbing ----------

    void js(String code) {
        ui.post(() -> {
            if (act.web != null) act.web.evaluateJavascript(code, null);
        });
    }

    void resolve(String id, boolean ok, String payload) {
        js("window.__nr&&window.__nr(" + JSONObject.quote(id) + "," + ok + ","
                + JSONObject.quote(payload == null ? "" : payload) + ")");
    }

    void emit(String type, JSONObject o) {
        emit(type, o.toString());
    }

    void emit(String type, String json) {
        js("window.__ne&&window.__ne(" + JSONObject.quote(type) + "," + JSONObject.quote(json) + ")");
    }

    static JSONObject obj(Object... kv) {
        JSONObject o = new JSONObject();
        try {
            for (int i = 0; i + 1 < kv.length; i += 2) o.put(String.valueOf(kv[i]), kv[i + 1]);
        } catch (Exception ignored) {
        }
        return o;
    }

    void destroy() {
        ui.post(() -> {
            if (sr != null) { sr.destroy(); sr = null; }
            if (tts != null) { tts.stop(); tts.shutdown(); tts = null; }
            stopRingSound();
        });
        io.shutdown();
    }

    // ---------- app state ----------

    @JavascriptInterface public void ready() { act.markReady(); }

    @JavascriptInterface public String consumeLaunch() { return act.takeLaunch(); }

    @JavascriptInterface public String get(String k) { return Store.get(ctx, "kv_" + k); }

    @JavascriptInterface public void set(String k, String v) { Store.set(ctx, "kv_" + k, v); }

    @JavascriptInterface public String takeEvents() { return Store.takeEvents(ctx); }

    @JavascriptInterface public String info() {
        String ver = "";
        try { ver = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName; } catch (Exception ignored) {}
        return obj("version", ver, "sdk", Build.VERSION.SDK_INT, "tts", ttsEngine,
                "maker", Build.MANUFACTURER).toString();
    }

    // ---------- AI settings (kept in native storage, never shown back in full) ----------

    @JavascriptInterface public String aiConfig() {
        String p = LlmClient.prov(Store.get(ctx, "provider", "local"));
        return obj("provider", p,
                "hasGemini", !Store.get(ctx, "key_gemini", "").isEmpty(),
                "hasGroq", !Store.get(ctx, "key_groq", "").isEmpty(),
                "hasClaude", !Store.get(ctx, "key_claude", "").isEmpty(),
                "tailGemini", tail(Store.get(ctx, "key_gemini", "")),
                "tailGroq", tail(Store.get(ctx, "key_groq", "")),
                "tailClaude", tail(Store.get(ctx, "key_claude", "")),
                "modelGemini", Store.get(ctx, "model_gemini", ""),
                "modelGroq", Store.get(ctx, "model_groq", ""),
                "modelClaude", Store.get(ctx, "model_claude", ""),
                "defGemini", LlmClient.DEFAULT_GEMINI,
                "defGroq", LlmClient.DEFAULT_GROQ,
                "defClaude", LlmClient.DEFAULT_CLAUDE).toString();
    }

    static String tail(String k) {
        return k == null || k.length() < 6 ? "" : k.substring(k.length() - 4);
    }

    @JavascriptInterface public void setProvider(String p) {
        Store.set(ctx, "provider", LlmClient.prov(p));
    }

    @JavascriptInterface public void setKey(String p, String key) {
        Store.set(ctx, "key_" + LlmClient.prov(p), LlmClient.cleanKey(key));
    }

    @JavascriptInterface public void setModel(String p, String model) {
        Store.set(ctx, "model_" + LlmClient.prov(p), model == null ? null : model.trim());
    }

    // ---------- on-phone model ----------

    @JavascriptInterface public String modelInfo() { return LocalLlm.status(ctx).toString(); }

    @JavascriptInterface public void modelDownload() {
        if (LocalLlm.downloading) return;
        new Thread(() -> LocalLlm.download(ctx, st -> emit("model", st)), "model-dl").start();
    }

    @JavascriptInterface public void modelCancel() { LocalLlm.cancel = true; }

    @JavascriptInterface public void modelDelete() {
        io.execute(() -> {
            LocalLlm.delete(ctx);
            emit("model", LocalLlm.status(ctx));
        });
    }

    @JavascriptInterface public void llmWarm() {
        if (!"local".equals(LlmClient.prov(Store.get(ctx, "provider", "local")))) return;
        if (!LocalLlm.ready(ctx)) return;
        io.execute(() -> LocalLlm.warm(ctx));
    }

    @JavascriptInterface public void llm(String id, String req) {
        io.execute(() -> {
            try {
                resolve(id, true, LlmClient.call(ctx, new JSONObject(req)));
            } catch (Exception e) {
                resolve(id, false, String.valueOf(e.getMessage()));
            }
        });
    }

    // ---------- schedule ----------

    @JavascriptInterface public void saveSchedules(String json) {
        Store.set(ctx, "schedules", json);
        Scheduler.rescheduleAll(ctx, System.currentTimeMillis());
    }

    @JavascriptInterface public String nextRing() {
        return obj("at", Store.getLong(ctx, "next_at", 0), "sid", Store.get(ctx, "next_sid", "")).toString();
    }

    @JavascriptInterface public void testRing(int seconds, String who) {
        Scheduler.scheduleTest(ctx, seconds, who);
    }

    // ---------- ringing ----------

    @JavascriptInterface public void ring(boolean on) {
        ui.post(() -> {
            if (on) startRingSound(); else stopRingSound();
        });
    }

    /** The call screen was answered, declined or timed out. */
    @JavascriptInterface public void endRing(String state) {
        ui.post(this::stopRingSound);
        Ringer.cancel(ctx);
        if ("ringing".equals(Store.ringState(ctx))) Store.setRingState(ctx, state);
    }

    void startRingSound() {
        if (Ringer.isNotifRinging(ctx) || ringtone != null) return;
        try {
            Uri u = RingtoneManager.getActualDefaultRingtoneUri(ctx, RingtoneManager.TYPE_RINGTONE);
            if (u == null) u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            ringtone = RingtoneManager.getRingtone(ctx, u);
            if (ringtone != null) {
                ringtone.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
                if (Build.VERSION.SDK_INT >= 28) ringtone.setLooping(true);
                ringtone.play();
            }
        } catch (Exception ignored) {
        }
        try {
            vibrator = Build.VERSION.SDK_INT >= 31
                    ? ((VibratorManager) ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE)).getDefaultVibrator()
                    : (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (vibrator != null) vibrator.vibrate(VibrationEffect.createWaveform(new long[]{0, 900, 900}, 0));
        } catch (Exception ignored) {
        }
    }

    void stopRingSound() {
        try { if (ringtone != null) ringtone.stop(); } catch (Exception ignored) {}
        ringtone = null;
        try { if (vibrator != null) vibrator.cancel(); } catch (Exception ignored) {}
        vibrator = null;
    }

    @JavascriptInterface public void lockMode(boolean on) { ui.post(() -> act.showOverLock(on)); }

    @JavascriptInterface public void keepAwake(boolean on) { ui.post(() -> act.keepAwake(on)); }

    @JavascriptInterface public void bars(boolean darkIcons) { ui.post(() -> act.setBarIcons(darkIcons)); }

    @JavascriptInterface public void haptic() {
        ui.post(() -> { if (act.web != null) act.web.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); });
    }

    @JavascriptInterface public void openUrl(String url) {
        if (url == null || !url.startsWith("https://")) return;
        ui.post(() -> {
            try {
                act.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception ignored) {
            }
        });
    }

    // ---------- permissions ----------

    boolean granted(String p) {
        return ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    @JavascriptInterface public String perms() {
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        boolean notif = nm.areNotificationsEnabled()
                && (Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS));
        boolean full = Build.VERSION.SDK_INT < 34 || nm.canUseFullScreenIntent();
        boolean exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
        return obj("notif", notif, "fullscreen", full, "exact", exact,
                "mic", granted(Manifest.permission.RECORD_AUDIO),
                "battery", pm.isIgnoringBatteryOptimizations(ctx.getPackageName()),
                "stt", SpeechRecognizer.isRecognitionAvailable(ctx),
                "tts", ttsReady).toString();
    }

    @JavascriptInterface public void openPerm(String which) {
        ui.post(() -> {
            String pkg = ctx.getPackageName();
            Intent i;
            switch (which) {
                case "notif":
                    i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg);
                    break;
                case "fullscreen":
                    i = Build.VERSION.SDK_INT >= 34
                            ? new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + pkg))
                            : appDetails(pkg);
                    break;
                case "exact":
                    i = Build.VERSION.SDK_INT >= 31
                            ? new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + pkg))
                            : appDetails(pkg);
                    break;
                case "battery":
                    i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + pkg));
                    break;
                case "tts":
                    i = new Intent("com.android.settings.TTS_SETTINGS");
                    break;
                default:
                    i = appDetails(pkg);
            }
            try {
                act.startActivity(i);
            } catch (Exception e) {
                try { act.startActivity(appDetails(pkg)); } catch (Exception ignored) {}
            }
        });
    }

    static Intent appDetails(String pkg) {
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg));
    }

    @JavascriptInterface public void askPerm(String id, String which) {
        String p = "mic".equals(which) ? Manifest.permission.RECORD_AUDIO
                : (Build.VERSION.SDK_INT >= 33 ? Manifest.permission.POST_NOTIFICATIONS : null);
        if (p == null || granted(p)) { resolve(id, true, "granted"); return; }
        ui.post(() -> {
            int code = ++permCode;
            permWait.put(code, id);
            act.requestPermissions(new String[]{p}, code);
        });
    }

    void onPermResult(int code, boolean ok) {
        String id = permWait.remove(code);
        if (id != null) resolve(id, ok, ok ? "granted" : "denied");
    }

    // ---------- text to speech ----------

    void initTts() {
        String engine = null;
        try {
            ctx.getPackageManager().getPackageInfo("com.google.android.tts", 0);
            engine = "com.google.android.tts";
        } catch (Exception ignored) {
        }
        TextToSpeech.OnInitListener onInit = status -> {
            if (status == TextToSpeech.SUCCESS && tts != null) {
                tts.setLanguage(Locale.US);
                ttsEngine = tts.getDefaultEngine();
                pickVoices();
                ttsReady = true;
                emit("tts", obj("state", "ready"));
            } else {
                emit("tts", obj("state", "initerror"));
            }
        };
        tts = engine != null ? new TextToSpeech(ctx, onInit, engine) : new TextToSpeech(ctx, onInit);
        tts.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { emit("tts", obj("state", "start", "id", id)); }
            @Override public void onDone(String id) { emit("tts", obj("state", "done", "id", id)); }
            @Override public void onError(String id) { emit("tts", obj("state", "error", "id", id)); }
            @Override public void onError(String id, int code) { emit("tts", obj("state", "error", "id", id, "code", code)); }
            @Override public void onStop(String id, boolean interrupted) { emit("tts", obj("state", "stopped", "id", id)); }
        });
    }

    static boolean has(String name, String... keys) {
        for (String k : keys) if (name.contains(k)) return true;
        return false;
    }

    /** Gives each friend a different US English voice when the phone has several. */
    void pickVoices() {
        voiceFor.clear();
        Set<Voice> all;
        try { all = tts.getVoices(); } catch (Exception e) { all = null; }
        List<Voice> local = new ArrayList<>(), net = new ArrayList<>();
        if (all != null) {
            for (Voice v : all) {
                Locale l = v.getLocale();
                if (l == null || !"en".equals(l.getLanguage()) || !"US".equals(l.getCountry())) continue;
                Set<String> f = v.getFeatures();
                if (f != null && f.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) continue;
                (v.isNetworkConnectionRequired() ? net : local).add(v);
            }
        }
        List<Voice> pool = local.isEmpty() ? net : local;
        Collections.sort(pool, (a, b) -> a.getName().compareTo(b.getName()));
        List<Voice> fem = new ArrayList<>(), male = new ArrayList<>();
        for (Voice v : pool) {
            String n = v.getName().toLowerCase(Locale.US);
            if (has(n, "sfg", "tpf", "iob", "tpc", "iog", "female", "smtf", "-f0", "_f0")) fem.add(v);
            else if (has(n, "iom", "tpd", "iol", "male", "smtm", "-m0", "_m0")) male.add(v);
        }
        boolean distinct = true;
        voiceFor.put("maya", !fem.isEmpty() ? fem.get(0) : pick(pool, 0));
        voiceFor.put("jordan", fem.size() > 1 ? fem.get(1) : pick(pool, 1));
        voiceFor.put("theo", !male.isEmpty() ? male.get(0) : pick(pool, 2));
        if (fem.isEmpty() || male.isEmpty()) distinct = false;
        pitchFor.put("maya", distinct ? 1.06f : 1.16f);
        pitchFor.put("jordan", distinct ? 0.98f : 1.02f);
        pitchFor.put("theo", distinct ? 0.94f : 0.82f);
    }

    static Voice pick(List<Voice> pool, int i) {
        if (pool.isEmpty()) return null;
        return pool.get(i % pool.size());
    }

    @JavascriptInterface public String speak(String text, String who, float rate) {
        final String id = "u" + (++seq);
        ui.post(() -> {
            if (!ttsReady || tts == null) {
                emit("tts", obj("state", "error", "id", id, "code", -100));
                return;
            }
            Voice v = voiceFor.get(who);
            if (v != null) {
                try { tts.setVoice(v); } catch (Exception e) { tts.setLanguage(Locale.US); }
            } else {
                tts.setLanguage(Locale.US);
            }
            Float p = pitchFor.get(who);
            tts.setPitch(p == null ? 1f : p);
            tts.setSpeechRate(rate <= 0 ? 1f : rate);
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, new Bundle(), id);
        });
        return id;
    }

    @JavascriptInterface public void stopSpeak() {
        ui.post(() -> { if (tts != null) tts.stop(); });
    }

    // ---------- speech to text ----------

    final RecognitionListener listener = new RecognitionListener() {
        @Override public void onReadyForSpeech(Bundle params) { emit("stt", obj("type", "ready")); }
        @Override public void onBeginningOfSpeech() { emit("stt", obj("type", "begin")); }
        @Override public void onRmsChanged(float rms) {
            long now = SystemClock.uptimeMillis();
            if (now - lastRms < 90) return;
            lastRms = now;
            emit("stt", obj("type", "rms", "v", rms));
        }
        @Override public void onBufferReceived(byte[] buffer) {}
        @Override public void onEndOfSpeech() { emit("stt", obj("type", "end")); }
        @Override public void onError(int error) {
            if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) {
                if (sr != null) { sr.destroy(); sr = null; }
            }
            emit("stt", obj("type", "error", "code", error));
        }
        @Override public void onResults(Bundle b) { emit("stt", obj("type", "final", "text", first(b))); }
        @Override public void onPartialResults(Bundle b) { emit("stt", obj("type", "partial", "text", first(b))); }
        @Override public void onEvent(int eventType, Bundle params) {}
    };

    static String first(Bundle b) {
        if (b == null) return "";
        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return r == null || r.isEmpty() || r.get(0) == null ? "" : r.get(0);
    }

    @JavascriptInterface public void listen() {
        ui.post(() -> {
            if (!granted(Manifest.permission.RECORD_AUDIO)) {
                emit("stt", obj("type", "error", "code", SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS));
                return;
            }
            if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
                emit("stt", obj("type", "error", "code", -1));
                return;
            }
            if (tts != null) tts.stop();
            if (sr == null) {
                sr = SpeechRecognizer.createSpeechRecognizer(ctx);
                sr.setRecognitionListener(listener);
            }
            Intent it = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            it.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            it.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US");
            it.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "en-US");
            it.putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, true);
            it.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            it.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            it.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L);
            it.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L);
            it.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.getPackageName());
            try {
                sr.startListening(it);
            } catch (Exception e) {
                emit("stt", obj("type", "error", "code", -2));
            }
        });
    }

    /** Stop and keep what was said so far. */
    @JavascriptInterface public void stopListen() {
        ui.post(() -> { if (sr != null) sr.stopListening(); });
    }

    /** Stop and throw it away. */
    @JavascriptInterface public void cancelListen() {
        ui.post(() -> { if (sr != null) sr.cancel(); });
    }
}
