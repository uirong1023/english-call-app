package com.pickup.english;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;

/**
 * Talks to the conversation model. The API key is typed by the user in the app
 * and kept only in this phone's private storage.
 *
 * Errors are thrown as "CODE|detail": a short code the web UI turns into Korean
 * (NOKEY, BADKEY, QUOTA, CREDIT, MODEL, BLOCKED, BUSY, NETWORK, TIMEOUT, EMPTY, HTTP)
 * plus the provider's own message so the user can see what really went wrong.
 */
final class LlmClient {
    private LlmClient() {}

    static final String DEFAULT_GEMINI = "gemini-flash-latest";
    static final String DEFAULT_CLAUDE = "claude-sonnet-5-5";
    static final String DEFAULT_GROQ = "llama-3.3-70b-versatile";
    // Tried in order when the chosen Gemini model is missing or has no free quota.
    static final String[] GEMINI_BACKUPS = {"gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-flash-lite-latest", "gemini-2.0-flash"};

    static String prov(String p) {
        if ("claude".equals(p)) return "claude";
        if ("groq".equals(p)) return "groq";
        if ("gemini".equals(p)) return "gemini";
        return "local";
    }

    /** Pasted keys often carry spaces, line breaks or invisible characters. Keep only printable ASCII. */
    static String cleanKey(String k) {
        if (k == null) return null;
        StringBuilder sb = new StringBuilder();
        for (char ch : k.toCharArray()) if (ch > 32 && ch < 127) sb.append(ch);
        return sb.toString();
    }

    static Exception err(String code, String detail) {
        return new Exception(detail == null || detail.isEmpty() ? code : code + "|" + clip(detail));
    }

    static String call(Context c, JSONObject req) throws Exception {
        String provider = prov(Store.get(c, "provider", "local"));
        if ("local".equals(provider)) return local(c, req);
        String key = Store.get(c, "key_" + provider, "");
        String model = Store.get(c, "model_" + provider, "");
        return call(provider, key, model, req);
    }

    static String call(String provider, String key, String model, JSONObject req) throws Exception {
        key = cleanKey(key);
        if (key == null || key.isEmpty()) throw new Exception("NOKEY");
        String system = req.optString("system", "");
        JSONArray msgs = req.optJSONArray("messages");
        if (msgs == null) msgs = new JSONArray();
        boolean json = req.optBoolean("json", true);
        int maxTokens = req.optInt("maxTokens", 600);
        if ("claude".equals(provider)) {
            if (model == null || model.trim().isEmpty()) model = DEFAULT_CLAUDE;
            return claude(key, model.trim(), system, msgs, maxTokens);
        }
        if ("groq".equals(provider)) {
            if (model == null || model.trim().isEmpty()) model = DEFAULT_GROQ;
            return openai("https://api.groq.com/openai/v1/chat/completions", key, model.trim(), system, msgs, json, maxTokens);
        }
        boolean custom = model != null && !model.trim().isEmpty();
        String first = custom ? model.trim() : DEFAULT_GEMINI;
        Exception last = null;
        java.util.ArrayList<String> order = new java.util.ArrayList<>();
        order.add(first);
        for (String b : GEMINI_BACKUPS) if (!order.contains(b)) order.add(b);
        for (String m : order) {
            try {
                return gemini(key, m, system, msgs, json);
            } catch (Exception e) {
                String code = String.valueOf(e.getMessage());
                // Only move on when this model is missing or has no free quota; a bad key fails everywhere.
                if (!(code.startsWith("MODEL") || code.startsWith("QUOTA"))) throw e;
                last = e;
            }
        }
        throw last != null ? last : new Exception("EMPTY");
    }

    /** On-phone model. Call turns reuse one running context; other requests are one-off. */
    static String local(Context c, JSONObject req) throws Exception {
        if (!LocalLlm.ready(c)) throw new Exception("NOMODEL");
        String system = req.optString("system", "");
        JSONArray msgs = req.optJSONArray("messages");
        if (msgs == null) msgs = new JSONArray();
        try {
            if (req.optBoolean("chat", false)) return LocalLlm.generate(c, system, msgs);
            StringBuilder u = new StringBuilder();
            for (int i = 0; i < msgs.length(); i++) {
                JSONObject m = msgs.getJSONObject(i);
                if (u.length() > 0) u.append("\n\n");
                u.append(m.optString("text", ""));
            }
            String out = LocalLlm.oneShot(c, system, u.toString());
            if (out.isEmpty()) throw new Exception("EMPTY");
            return out;
        } catch (OutOfMemoryError e) {
            LocalLlm.release();
            throw err("LOCALFAIL", "메모리가 모자란다");
        } catch (Exception e) {
            String m = String.valueOf(e.getMessage());
            if (m.startsWith("NOMODEL") || m.startsWith("EMPTY")) throw e;
            throw err("LOCALFAIL", m);
        }
    }

    // ---------- Gemini ----------

    static String gemini(String key, String model, String system, JSONArray msgs, boolean json) throws Exception {
        if (model.startsWith("models/")) model = model.substring(7);
        JSONArray contents = new JSONArray();
        String lastRole = null;
        StringBuilder buf = new StringBuilder();
        for (int i = 0; i < msgs.length(); i++) {
            JSONObject m = msgs.getJSONObject(i);
            String role = "assistant".equals(m.optString("role")) ? "model" : "user";
            String text = m.optString("text", "");
            if (role.equals(lastRole)) {
                buf.append("\n").append(text);
            } else {
                if (lastRole != null) contents.put(part(lastRole, buf.toString()));
                lastRole = role;
                buf = new StringBuilder(text);
            }
        }
        if (lastRole != null) contents.put(part(lastRole, buf.toString()));

        boolean thinkingOff = true;
        for (int attempt = 0; attempt < 2; attempt++) {
            JSONObject body = new JSONObject();
            if (!system.isEmpty()) {
                body.put("systemInstruction", new JSONObject()
                        .put("parts", new JSONArray().put(new JSONObject().put("text", system))));
            }
            body.put("contents", contents);
            JSONObject gc = new JSONObject();
            if (json) gc.put("responseMimeType", "application/json");
            if (thinkingOff) gc.put("thinkingConfig", new JSONObject().put("thinkingBudget", 0));
            body.put("generationConfig", gc);

            Resp r = post("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent",
                    new String[][]{{"x-goog-api-key", key}}, body.toString());
            if (r.code == 200) {
                JSONObject o = new JSONObject(r.body);
                JSONArray cands = o.optJSONArray("candidates");
                if (cands == null || cands.length() == 0) {
                    JSONObject pf = o.optJSONObject("promptFeedback");
                    if (pf != null && pf.has("blockReason")) throw err("BLOCKED", pf.optString("blockReason"));
                    throw err("EMPTY", "no candidates");
                }
                JSONObject cand = cands.getJSONObject(0);
                String finish = cand.optString("finishReason", "");
                StringBuilder sb = new StringBuilder();
                JSONObject content = cand.optJSONObject("content");
                JSONArray parts = content == null ? null : content.optJSONArray("parts");
                if (parts != null) {
                    for (int i = 0; i < parts.length(); i++) {
                        JSONObject p = parts.getJSONObject(i);
                        if (p.optBoolean("thought", false)) continue;
                        sb.append(p.optString("text", ""));
                    }
                }
                if (sb.length() == 0) {
                    if ("SAFETY".equals(finish) || "PROHIBITED_CONTENT".equals(finish) || "BLOCKLIST".equals(finish))
                        throw err("BLOCKED", finish);
                    throw err("EMPTY", "finishReason " + finish);
                }
                return sb.toString();
            }
            String msg = errMsg(r.body);
            if (r.code == 400 && thinkingOff && msg.toLowerCase().contains("think")) {
                thinkingOff = false; // this model can't switch thinking off; ask again without that setting
                continue;
            }
            throw err(mapGemini(r.code, msg), model + ": " + msg);
        }
        throw new Exception("EMPTY");
    }

    static JSONObject part(String role, String text) throws Exception {
        return new JSONObject().put("role", role)
                .put("parts", new JSONArray().put(new JSONObject().put("text", text)));
    }

    static String mapGemini(int code, String msg) {
        String low = msg.toLowerCase();
        if (code == 400 && (low.contains("api key") || low.contains("api_key"))) return "BADKEY";
        if (low.contains("location") || low.contains("region") || low.contains("country")) return "REGION";
        if (code == 401 || code == 403) return "BADKEY";
        if (code == 404) return "MODEL";
        if (code == 429) return "QUOTA";
        if (code >= 500) return "BUSY";
        return "HTTP " + code;
    }

    // ---------- Claude ----------

    static String claude(String key, String model, String system, JSONArray msgs, int maxTokens) throws Exception {
        JSONArray messages = new JSONArray();
        String lastRole = null;
        StringBuilder buf = new StringBuilder();
        for (int i = 0; i < msgs.length(); i++) {
            JSONObject m = msgs.getJSONObject(i);
            String role = "assistant".equals(m.optString("role")) ? "assistant" : "user";
            String text = m.optString("text", "");
            if (role.equals(lastRole)) {
                buf.append("\n").append(text);
            } else {
                if (lastRole != null) messages.put(new JSONObject().put("role", lastRole).put("content", buf.toString()));
                lastRole = role;
                buf = new StringBuilder(text);
            }
        }
        if (lastRole != null) messages.put(new JSONObject().put("role", lastRole).put("content", buf.toString()));

        boolean useEffort = true, useFallbacks = true;
        for (int attempt = 0; attempt < 3; attempt++) {
            JSONObject body = new JSONObject();
            body.put("model", model);
            body.put("max_tokens", Math.max(2048, maxTokens * 3));
            if (!system.isEmpty()) body.put("system", system);
            body.put("messages", messages);
            if (useEffort) body.put("output_config", new JSONObject().put("effort", "low"));
            if (useFallbacks) body.put("fallbacks", "default");

            String[][] headers = useFallbacks
                    ? new String[][]{{"x-api-key", key}, {"anthropic-version", "2023-06-01"},
                        {"anthropic-beta", "server-side-fallback-2026-07-01"}}
                    : new String[][]{{"x-api-key", key}, {"anthropic-version", "2023-06-01"}};

            Resp r = post("https://api.anthropic.com/v1/messages", headers, body.toString());
            if (r.code == 200) {
                JSONObject o = new JSONObject(r.body);
                if ("refusal".equals(o.optString("stop_reason"))) throw err("BLOCKED", "refusal");
                JSONArray content = o.optJSONArray("content");
                StringBuilder sb = new StringBuilder();
                if (content != null) {
                    for (int i = 0; i < content.length(); i++) {
                        JSONObject b = content.getJSONObject(i);
                        if ("text".equals(b.optString("type"))) sb.append(b.optString("text", ""));
                    }
                }
                if (sb.length() == 0) throw new Exception("EMPTY");
                return sb.toString();
            }
            String msg = errMsg(r.body);
            String low = msg.toLowerCase();
            if (r.code == 400 && useFallbacks && (low.contains("fallback") || low.contains("beta"))) {
                useFallbacks = false;
                continue;
            }
            if (r.code == 400 && useEffort && (low.contains("effort") || low.contains("output_config"))) {
                useEffort = false;
                continue;
            }
            throw err(mapCommon(r.code, low), msg);
        }
        throw new Exception("EMPTY");
    }

    static String mapCommon(int code, String low) {
        if (code == 401 || code == 403) return low.contains("region") || low.contains("country") || low.contains("location") ? "REGION" : "BADKEY";
        if (code == 404) return "MODEL";
        if (code == 429) return "QUOTA";
        if (code == 400 && low.contains("credit")) return "CREDIT";
        if (code == 402) return "CREDIT";
        if (code >= 500) return "BUSY";
        return "HTTP " + code;
    }

    // ---------- OpenAI-style (Groq) ----------

    static String openai(String url, String key, String model, String system, JSONArray msgs, boolean json, int maxTokens) throws Exception {
        JSONArray messages = new JSONArray();
        if (!system.isEmpty()) messages.put(new JSONObject().put("role", "system").put("content", system));
        for (int i = 0; i < msgs.length(); i++) {
            JSONObject m = msgs.getJSONObject(i);
            String role = "assistant".equals(m.optString("role")) ? "assistant" : "user";
            messages.put(new JSONObject().put("role", role).put("content", m.optString("text", "")));
        }
        boolean jsonMode = json;
        for (int attempt = 0; attempt < 2; attempt++) {
            JSONObject body = new JSONObject();
            body.put("model", model);
            body.put("messages", messages);
            body.put("temperature", 0.9);
            body.put("max_tokens", Math.max(800, maxTokens * 2));
            if (jsonMode) body.put("response_format", new JSONObject().put("type", "json_object"));
            Resp r = post(url, new String[][]{{"authorization", "Bearer " + key}}, body.toString());
            if (r.code == 200) {
                JSONObject o = new JSONObject(r.body);
                JSONArray ch = o.optJSONArray("choices");
                if (ch == null || ch.length() == 0) throw err("EMPTY", "no choices");
                JSONObject msg = ch.getJSONObject(0).optJSONObject("message");
                String text = msg == null ? "" : msg.optString("content", "");
                if (text.isEmpty()) throw err("EMPTY", ch.getJSONObject(0).optString("finish_reason"));
                return text;
            }
            String msg = errMsg(r.body);
            String low = msg.toLowerCase();
            // JSON mode can fail when the model's reply doesn't parse; ask again without it and parse ourselves.
            if (r.code == 400 && jsonMode && (low.contains("json") || low.contains("response_format"))) {
                jsonMode = false;
                continue;
            }
            throw err(mapCommon(r.code, low), model + ": " + msg);
        }
        throw new Exception("EMPTY");
    }

    // ---------- HTTP ----------

    static final class Resp {
        int code;
        String body;
    }

    static Resp post(String url, String[][] headers, String body) throws Exception {
        HttpURLConnection h = null;
        try {
            h = (HttpURLConnection) new URL(url).openConnection();
            h.setConnectTimeout(15_000);
            h.setReadTimeout(60_000);
            h.setRequestMethod("POST");
            h.setDoOutput(true);
            h.setRequestProperty("content-type", "application/json; charset=utf-8");
            for (String[] kv : headers) h.setRequestProperty(kv[0], kv[1]);
            byte[] out = body.getBytes(StandardCharsets.UTF_8);
            h.setFixedLengthStreamingMode(out.length);
            try (OutputStream os = h.getOutputStream()) {
                os.write(out);
            }
            Resp r = new Resp();
            r.code = h.getResponseCode();
            InputStream is = r.code >= 400 ? h.getErrorStream() : h.getInputStream();
            r.body = is == null ? "" : readAll(is);
            return r;
        } catch (UnknownHostException e) {
            throw err("NETWORK", "can't reach " + e.getMessage());
        } catch (SocketTimeoutException e) {
            throw new Exception("TIMEOUT");
        } catch (java.io.IOException e) {
            throw err("NETWORK", e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            if (h != null) h.disconnect();
        }
    }

    static String readAll(InputStream is) throws java.io.IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = is.read(b)) > 0) bo.write(b, 0, n);
        is.close();
        return bo.toString("UTF-8");
    }

    static String errMsg(String body) {
        try {
            JSONObject o = new JSONObject(body);
            JSONObject e = o.optJSONObject("error");
            if (e != null) return e.optString("message", body);
        } catch (Exception ignored) {
        }
        return body == null ? "" : body;
    }

    static String clip(String s) {
        if (s == null) return "";
        s = s.replace('|', '/').replace('\n', ' ');
        return s.length() > 220 ? s.substring(0, 220) : s;
    }
}
