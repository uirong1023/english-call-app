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
 * Errors are thrown as short codes the web UI turns into Korean messages:
 * NOKEY, BADKEY, QUOTA, CREDIT, MODEL, BLOCKED, BUSY, NETWORK, TIMEOUT, EMPTY, or "HTTP n: message".
 */
final class LlmClient {
    private LlmClient() {}

    static final String DEFAULT_GEMINI = "gemini-flash-latest";
    static final String DEFAULT_CLAUDE = "claude-sonnet-5-5";

    static String call(Context c, JSONObject req) throws Exception {
        String provider = Store.get(c, "provider", "gemini");
        String key = Store.get(c, "key_" + provider, "");
        String model = Store.get(c, "model_" + provider, "");
        return call(provider, key, model, req);
    }

    static String call(String provider, String key, String model, JSONObject req) throws Exception {
        if (key == null || key.trim().isEmpty()) throw new Exception("NOKEY");
        key = key.trim();
        String system = req.optString("system", "");
        JSONArray msgs = req.optJSONArray("messages");
        if (msgs == null) msgs = new JSONArray();
        boolean json = req.optBoolean("json", true);
        int maxTokens = req.optInt("maxTokens", 600);
        if ("claude".equals(provider)) {
            if (model == null || model.trim().isEmpty()) model = DEFAULT_CLAUDE;
            return claude(key, model.trim(), system, msgs, maxTokens);
        }
        if (model == null || model.trim().isEmpty()) model = DEFAULT_GEMINI;
        return gemini(key, model.trim(), system, msgs, json);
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
                    if (pf != null && pf.has("blockReason")) throw new Exception("BLOCKED");
                    throw new Exception("EMPTY");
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
                        throw new Exception("BLOCKED");
                    throw new Exception("EMPTY");
                }
                return sb.toString();
            }
            String msg = errMsg(r.body);
            if (r.code == 400 && thinkingOff && msg.toLowerCase().contains("think")) {
                thinkingOff = false; // this model can't switch thinking off; ask again without that setting
                continue;
            }
            throw new Exception(mapGemini(r.code, msg));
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
        if (code == 401 || code == 403) return "BADKEY";
        if (code == 404) return "MODEL";
        if (code == 429) return "QUOTA";
        if (code >= 500) return "BUSY";
        return "HTTP " + code + ": " + clip(msg);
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
                if ("refusal".equals(o.optString("stop_reason"))) throw new Exception("BLOCKED");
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
            if (r.code == 401 || r.code == 403) throw new Exception("BADKEY");
            if (r.code == 404) throw new Exception("MODEL");
            if (r.code == 429) throw new Exception("QUOTA");
            if (r.code == 400 && low.contains("credit")) throw new Exception("CREDIT");
            if (r.code >= 500) throw new Exception("BUSY");
            throw new Exception("HTTP " + r.code + ": " + clip(msg));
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
            throw new Exception("NETWORK");
        } catch (SocketTimeoutException e) {
            throw new Exception("TIMEOUT");
        } catch (java.io.IOException e) {
            throw new Exception("NETWORK");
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
        return s.length() > 160 ? s.substring(0, 160) : s;
    }
}
