package com.pickup.english;

import android.content.Context;

import com.google.mediapipe.tasks.genai.llminference.LlmInference;
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession;
import com.google.mediapipe.tasks.genai.llminference.PromptTemplates;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Runs the conversation model on the phone itself (MediaPipe LLM Inference), so no
 * account or API key is needed. The model file is downloaded once on first use.
 */
final class LocalLlm {
    private LocalLlm() {}

    interface Listener { void onStatus(JSONObject status); }

    /** Model repos tried in order; the first open one with a MediaPipe .task file wins. */
    static final String[] REPOS = {
            "litert-community/Qwen2.5-1.5B-Instruct",
            "litert-community/Qwen2.5-0.5B-Instruct",
    };

    static volatile boolean downloading;
    static volatile boolean cancel;
    static volatile long got, total;
    static volatile String error = "";

    static LlmInference engine;
    static LlmInferenceSession session;
    static String fedSystem;
    static final List<String> fed = new ArrayList<>(); // "role\ttext" already in the session's context
    static int fedChars;

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "models");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static File modelFile(Context c) {
        String name = Store.get(c, "llm_file", "");
        if (name.isEmpty()) return null;
        File f = new File(dir(c), name);
        return f.exists() ? f : null;
    }

    static boolean ready(Context c) { return modelFile(c) != null; }

    static JSONObject status(Context c) {
        JSONObject o = new JSONObject();
        try {
            File f = modelFile(c);
            if (downloading) {
                o.put("state", "downloading").put("got", got).put("total", total);
            } else if (f != null) {
                o.put("state", "ready").put("total", f.length()).put("name", Store.get(c, "llm_label", ""));
            } else if (!error.isEmpty()) {
                o.put("state", "error").put("msg", error);
            } else {
                o.put("state", "none");
            }
            o.put("estimate", Store.getLong(c, "llm_estimate", 1_600_000_000L));
            o.put("free", dir(c).getUsableSpace());
        } catch (Exception ignored) {
        }
        return o;
    }

    // ---------- download ----------

    static void download(Context c, Listener l) {
        if (downloading) return;
        downloading = true;
        cancel = false;
        error = "";
        got = 0;
        total = 0;
        l.onStatus(status(c));
        try {
            String[] pick = pickFile();
            String repo = pick[0], file = pick[1];
            int kv = Integer.parseInt(pick[2]);
            long size = Long.parseLong(pick[3]);
            total = size;
            Store.setLong(c, "llm_estimate", size);
            File part = new File(dir(c), file + ".part");
            String url = "https://huggingface.co/" + repo + "/resolve/main/" + file;
            fetch(url, part, size, l, c);
            if (cancel) throw new Exception("CANCEL");
            File done = new File(dir(c), file);
            if (!part.renameTo(done)) throw new Exception("파일을 저장하지 못했다");
            // clear any older model file
            File[] all = dir(c).listFiles();
            if (all != null) for (File x : all) if (!x.getName().equals(file)) x.delete();
            Store.set(c, "llm_file", file);
            Store.set(c, "llm_kv", String.valueOf(kv));
            Store.set(c, "llm_label", repo.substring(repo.indexOf('/') + 1));
            release();
        } catch (Exception e) {
            String m = String.valueOf(e.getMessage());
            error = "CANCEL".equals(m) ? "" : m;
        } finally {
            downloading = false;
            l.onStatus(status(c));
        }
    }

    /** Looks up the repos' file lists and returns {repo, file, kvSize, bytes}. */
    static String[] pickFile() throws Exception {
        String lastErr = "모델 목록을 못 받았다";
        for (String repo : REPOS) {
            try {
                String body = get("https://huggingface.co/api/models/" + repo + "?blobs=true");
                JSONObject o = new JSONObject(body);
                Object gated = o.opt("gated");
                if (gated != null && !Boolean.FALSE.equals(gated) && !"false".equals(String.valueOf(gated))) continue;
                JSONArray sib = o.optJSONArray("siblings");
                if (sib == null) continue;
                String best = null;
                int bestKv = 0;
                long bestSize = 0;
                for (int i = 0; i < sib.length(); i++) {
                    JSONObject s = sib.getJSONObject(i);
                    String n = s.optString("rfilename");
                    if (!n.endsWith(".task") || n.contains("/")) continue;
                    String low = n.toLowerCase();
                    if (low.contains("gpu") || low.contains("web")) continue;
                    int kv = 1280;
                    Matcher m = Pattern.compile("ekv(\\d+)").matcher(low);
                    if (m.find()) kv = Integer.parseInt(m.group(1));
                    long size = s.optLong("size", 0);
                    if (size > 3_000_000_000L) continue; // unquantized copies are too big for a phone
                    // prefer a context near 4096 (bigger costs memory, smaller fills up mid-call), then the smaller file
                    int score = kv > 4096 ? 4096 - (kv - 4096) / 2 : kv;
                    int bestScore = bestKv > 4096 ? 4096 - (bestKv - 4096) / 2 : bestKv;
                    if (best == null || score > bestScore || (score == bestScore && size > 0 && size < bestSize)) {
                        best = n;
                        bestKv = kv;
                        bestSize = s.optLong("size", 0);
                    }
                }
                if (best != null) return new String[]{repo, best, String.valueOf(bestKv), String.valueOf(bestSize)};
            } catch (Exception e) {
                lastErr = String.valueOf(e.getMessage());
            }
        }
        throw new Exception(lastErr);
    }

    static String get(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15_000);
        h.setReadTimeout(30_000);
        try {
            int code = h.getResponseCode();
            if (code != 200) throw new Exception("모델 서버 응답 " + code);
            return LlmClient.readAll(h.getInputStream());
        } finally {
            h.disconnect();
        }
    }

    static void fetch(String url, File part, long size, Listener l, Context c) throws Exception {
        for (int attempt = 0; attempt < 6 && !cancel; attempt++) {
            long have = part.exists() ? part.length() : 0;
            if (size > 0 && have >= size) return;
            got = have;
            HttpURLConnection h = null;
            try {
                h = (HttpURLConnection) new URL(url).openConnection();
                h.setInstanceFollowRedirects(true);
                h.setConnectTimeout(20_000);
                h.setReadTimeout(60_000);
                if (have > 0) h.setRequestProperty("Range", "bytes=" + have + "-");
                int code = h.getResponseCode();
                if (code == 302 || code == 301 || code == 307 || code == 308) {
                    String loc = h.getHeaderField("Location");
                    h.disconnect();
                    h = (HttpURLConnection) new URL(new URL(url), loc).openConnection();
                    h.setConnectTimeout(20_000);
                    h.setReadTimeout(60_000);
                    if (have > 0) h.setRequestProperty("Range", "bytes=" + have + "-");
                    code = h.getResponseCode();
                }
                boolean append = code == 206;
                if (code != 200 && code != 206) throw new Exception("다운로드 응답 " + code);
                if (!append) have = 0;
                long len = h.getContentLengthLong();
                if (size <= 0 && len > 0) total = have + len;
                got = have;
                long lastPing = 0;
                try (InputStream in = h.getInputStream(); FileOutputStream out = new FileOutputStream(part, append)) {
                    byte[] b = new byte[1 << 16];
                    int n;
                    while ((n = in.read(b)) > 0) {
                        if (cancel) return;
                        out.write(b, 0, n);
                        got += n;
                        long now = System.currentTimeMillis();
                        if (now - lastPing > 400) {
                            lastPing = now;
                            l.onStatus(status(c));
                        }
                    }
                }
                if (total <= 0 || got >= total) return;
            } catch (Exception e) {
                if (attempt == 5) throw new Exception("다운로드가 끊겼다 (" + e.getMessage() + ")");
                Thread.sleep(2000L * (attempt + 1));
            } finally {
                if (h != null) h.disconnect();
            }
        }
    }

    static void delete(Context c) {
        release();
        File[] all = dir(c).listFiles();
        if (all != null) for (File x : all) x.delete();
        Store.set(c, "llm_file", null);
        error = "";
    }

    // ---------- inference ----------

    static synchronized void warm(Context c) {
        try {
            engine(c);
        } catch (Exception ignored) {
        }
    }

    static synchronized void release() {
        try { if (session != null) session.close(); } catch (Exception ignored) {}
        try { if (engine != null) engine.close(); } catch (Exception ignored) {}
        session = null;
        engine = null;
        fedSystem = null;
        fed.clear();
        fedChars = 0;
    }

    static int kv(Context c) {
        try { return Integer.parseInt(Store.get(c, "llm_kv", "1280")); } catch (Exception e) { return 1280; }
    }

    static LlmInference engine(Context c) throws Exception {
        if (engine != null) return engine;
        File f = modelFile(c);
        if (f == null) throw new Exception("NOMODEL");
        LlmInference.LlmInferenceOptions opts = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(f.getAbsolutePath())
                .setMaxTokens(kv(c))
                .setMaxTopK(64)
                .build();
        engine = LlmInference.createFromOptions(c, opts);
        return engine;
    }

    static LlmInferenceSession newSession() throws Exception {
        LlmInferenceSession.LlmInferenceSessionOptions so = LlmInferenceSession.LlmInferenceSessionOptions.builder()
                .setTopK(40)
                .setTopP(0.95f)
                .setTemperature(0.8f)
                // We write the chat markup ourselves (system prompt, history, turns), so the
                // model file's own per-message wrapping is switched off.
                .setPromptTemplates(PromptTemplates.builder()
                        .setUserPrefix("").setUserSuffix("")
                        .setModelPrefix("").setModelSuffix("")
                        .setSystemPrefix("").setSystemSuffix("")
                        .build())
                .build();
        return LlmInferenceSession.createFromOptions(engine, so);
    }

    static String turn(String role, String text) {
        return "<|im_start|>" + role + "\n" + text + "<|im_end|>\n";
    }

    /**
     * Same request shape as the online models: a system prompt and the whole message list.
     * During a call each request extends the last one, so only the new lines are fed in
     * and the long system prompt isn't processed again every turn.
     */
    static synchronized String generate(Context c, String system, JSONArray msgs) throws Exception {
        engine(c);
        List<String> want = new ArrayList<>();
        for (int i = 0; i < msgs.length(); i++) {
            JSONObject m = msgs.getJSONObject(i);
            String role = "assistant".equals(m.optString("role")) ? "assistant" : "user";
            want.add(role + "\t" + m.optString("text", ""));
        }
        int limitChars = (int) (kv(c) * 3.2) - 700; // rough tokens to characters, leaving room to answer

        boolean reuse = session != null && system.equals(fedSystem) && want.size() > fed.size();
        if (reuse) {
            for (int i = 0; i < fed.size(); i++) {
                String a = fed.get(i), b = want.get(i);
                boolean sameRole = a.substring(0, a.indexOf('\t')).equals(b.substring(0, b.indexOf('\t')));
                if (!sameRole || (b.startsWith("user") && !a.equals(b))) { reuse = false; break; }
            }
        }
        StringBuilder chunk = new StringBuilder();
        if (reuse) {
            chunk.append("<|im_end|>\n");
            for (int i = fed.size(); i < want.size(); i++) chunk.append(fmt(want.get(i)));
            if (fedChars + chunk.length() > limitChars) reuse = false;
        }
        if (!reuse) {
            // start over: system prompt plus as many recent lines as fit
            try { if (session != null) session.close(); } catch (Exception ignored) {}
            session = newSession();
            fed.clear();
            int budget = limitChars - system.length();
            int from = want.size();
            int used = 0;
            while (from > 0) {
                int len = want.get(from - 1).length() + 30;
                if (used + len > budget && from < want.size()) break;
                used += len;
                from--;
            }
            if (from > 0 && want.get(from).startsWith("assistant")) from++;
            chunk.setLength(0);
            chunk.append(turn("system", system));
            for (int i = from; i < want.size(); i++) chunk.append(fmt(want.get(i)));
            fedSystem = system;
            fedChars = 0;
            for (int i = 0; i < from; i++) fed.add(want.get(i)); // treated as already handled
        }
        chunk.append("<|im_start|>assistant\n");
        String out;
        try {
            session.addQueryChunk(chunk.toString());
            out = session.generateResponse();
        } catch (Exception e) {
            // context full or session broken: one fresh try with only the latest lines
            try { if (session != null) session.close(); } catch (Exception ignored) {}
            session = newSession();
            fed.clear();
            StringBuilder s = new StringBuilder(turn("system", system));
            int from = Math.max(0, want.size() - 4);
            if (from > 0 && want.get(from).startsWith("assistant")) from++;
            for (int i = from; i < want.size(); i++) s.append(fmt(want.get(i)));
            s.append("<|im_start|>assistant\n");
            session.addQueryChunk(s.toString());
            out = session.generateResponse();
            for (int i = 0; i < from; i++) fed.add(want.get(i));
            fedChars = s.length();
            fedSystem = system;
            for (int i = from; i < want.size(); i++) fed.add(want.get(i));
            String clean = clean(out);
            fed.add("assistant\t" + clean);
            fedChars += clean.length() + 20;
            return clean;
        }
        if (reuse) {
            for (int i = fed.size(); i < want.size(); i++) fed.add(want.get(i));
        } else {
            for (int i = fed.size(); i < want.size(); i++) fed.add(want.get(i));
        }
        String clean = clean(out);
        fed.add("assistant\t" + clean);
        fedChars += chunk.length() + clean.length() + 20;
        if (clean.isEmpty()) throw new Exception("EMPTY");
        return clean;
    }

    static String fmt(String roleText) {
        int t = roleText.indexOf('\t');
        return turn(roleText.substring(0, t), roleText.substring(t + 1));
    }

    static String clean(String s) {
        if (s == null) return "";
        int cut = s.indexOf("<|im_end|>");
        if (cut >= 0) s = s.substring(0, cut);
        cut = s.indexOf("<|im_start|>");
        if (cut >= 0) s = s.substring(0, cut);
        return s.replace("<|endoftext|>", "").trim();
    }

    /** One-off request that shouldn't disturb a running call's context. */
    static synchronized String oneShot(Context c, String system, String user) throws Exception {
        engine(c);
        LlmInferenceSession s = newSession();
        try {
            s.addQueryChunk(turn("system", system) + turn("user", user) + "<|im_start|>assistant\n");
            return clean(s.generateResponse());
        } finally {
            try { s.close(); } catch (Exception ignored) {}
        }
    }
}
