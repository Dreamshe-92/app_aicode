package com.gyp.desktop.pet;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Minimal dependency-free OpenAI-compatible chat client with SSE streaming. */
final class LlmClient {
    interface StreamCallback {
        void onToken(String delta, String fullSoFar);
        void onDone(String fullText);
        void onError(String error);
    }

    interface PingCallback {
        void onResult(boolean ok, String message);
    }

    private volatile boolean cancelled = false;
    private volatile HttpURLConnection active;
    private final Handler main = new Handler(Looper.getMainLooper());

    void cancel() {
        cancelled = true;
        HttpURLConnection c = active;
        if (c != null) {
            try { c.disconnect(); } catch (Exception ignored) {}
        }
    }

    private static String chatEndpoint(String baseUrl) {
        String b = baseUrl.trim();
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        if (b.endsWith("/chat/completions")) return b;
        return b + "/chat/completions";
    }

    private HttpURLConnection openPost(Context ctx, String endpoint, String apiKey, String jsonBody) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(120000);
        conn.setDoOutput(true);
        conn.setUseCaches(false);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setRequestProperty("Accept", "text/event-stream");
        if (apiKey != null && apiKey.trim().length() > 0) {
            conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
        }
        active = conn;
        byte[] body = jsonBody.getBytes(StandardCharsets.UTF_8);
        conn.setFixedLengthStreamingMode(body.length);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(body);
        }
        return conn;
    }

    private static String readStream(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        return out.toString("UTF-8");
    }

    private static String friendlyHttpError(int code, String body) {
        String hint;
        switch (code) {
            case 401: hint = "API Key 无效或未填写"; break;
            case 402: hint = "账户额度不足或未充值"; break;
            case 403: hint = "无权访问该模型（检查模型权限）"; break;
            case 404: hint = "接口地址或模型名不存在"; break;
            case 429: hint = "请求太频繁或触发限流"; break;
            case 500: case 502: case 503: hint = "服务商服务器暂时异常"; break;
            default: hint = "HTTP " + code;
        }
        String snippet = body == null ? "" : body.replace("\n", " ");
        if (snippet.length() > 180) snippet = snippet.substring(0, 180);
        return hint + (snippet.length() > 0 ? "：" + snippet : "");
    }

    void chat(final Context ctx, final String baseUrl, final String apiKey, final String model,
              final JSONArray messages, final StreamCallback cb) {
        cancelled = false;
        new Thread(() -> {
            try {
                AiConfig cfg = new AiConfig(ctx);
                if (apiKey.trim().isEmpty()) {
                    throw new Exception("还没填写 API Key（点「设置 → AI 大脑」填入并保存）");
                }
                JSONObject payload = new JSONObject();
                payload.put("model", model);
                payload.put("messages", messages);
                payload.put("temperature", 0.85);
                payload.put("max_tokens", baseUrl.contains("meta.ai") ? 1200 : 600);
                if (baseUrl.contains("meta.ai")) payload.put("reasoning_effort", "low");
                payload.put("stream", true);

                HttpURLConnection conn = openPost(ctx, chatEndpoint(baseUrl), apiKey, payload.toString());
                int code = conn.getResponseCode();
                if (code != 200) {
                    String errBody = "";
                    try { InputStream es = conn.getErrorStream(); if (es != null) errBody = readStream(es); } catch (Exception ignored) {}
                    throw new Exception(friendlyHttpError(code, errBody));
                }
                String ctype = conn.getContentType();
                StringBuilder full = new StringBuilder();
                if (ctype != null && ctype.toLowerCase().contains("application/json")) {
                    String raw = readStream(conn.getInputStream());
                    JSONObject root = new JSONObject(raw);
                    JSONArray choices = root.optJSONArray("choices");
                    String text = "";
                    if (choices != null && choices.length() > 0) {
                        JSONObject msg = choices.optJSONObject(0) != null ? choices.optJSONObject(0).optJSONObject("message") : null;
                        if (msg != null && !msg.isNull("content")) text = msg.optString("content", "");
                    }
                    if (text.isEmpty() && root.has("error")) {
                        throw new Exception(root.optJSONObject("error") != null ? root.optJSONObject("error").optString("message") : root.optString("error"));
                    }
                    full.append(text);
                    final String finalText = text;
                    main.post(() -> { if (!cancelled) cb.onToken(finalText, full.toString()); });
                } else {
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while (!cancelled && (line = reader.readLine()) != null) {
                            line = line.trim();
                            if (!line.startsWith("data:")) continue;
                            String data = line.substring(5).trim();
                            if (data.equals("[DONE]")) break;
                            JSONObject ev = new JSONObject(data);
                            JSONArray choices = ev.optJSONArray("choices");
                            if (choices == null || choices.length() == 0) continue;
                            JSONObject c0 = choices.optJSONObject(0);
                            if (c0 == null) continue;
                            JSONObject delta = c0.optJSONObject("delta");
                            if (delta == null) delta = c0.optJSONObject("message");
                            String piece = "";
                            if (delta != null && delta.has("content") && !delta.isNull("content")) {
                                piece = delta.optString("content", "");
                            }
                            if (piece.length() > 0) {
                                full.append(piece);
                                final String f = piece, s = full.toString();
                                main.post(() -> { if (!cancelled) cb.onToken(f, s); });
                            }
                        }
                    }
                }
                conn.disconnect();
                final String result = full.toString();
                main.post(() -> { if (!cancelled) cb.onDone(result); });
            } catch (Exception e) {
                connDisconnectQuietly();
                if (!cancelled) {
                    String msg = e.getMessage();
                    if (msg == null || msg.isEmpty()) msg = e.getClass().getSimpleName();
                    final String err = msg;
                    main.post(() -> cb.onError(err));
                }
            }
        }, "GypLlmStream").start();
    }

    private void connDisconnectQuietly() {
        HttpURLConnection c = active;
        if (c != null) try { c.disconnect(); } catch (Exception ignored) {}
    }

    /** Non-stream minimal request that checks base URL + key + model + quota all at once. */
    void ping(final Context ctx, final String baseUrl, final String apiKey, final String model, final PingCallback cb) {
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                JSONArray arr = new JSONArray();
                JSONObject m = new JSONObject();
                m.put("role", "user");
                m.put("content", "连通测试，只回复：在线");
                arr.put(m);
                JSONObject payload = new JSONObject();
                payload.put("model", model);
                payload.put("messages", arr);
                payload.put("max_tokens", baseUrl.contains("meta.ai") ? 150 : 32);
                if (baseUrl.contains("meta.ai")) payload.put("reasoning_effort", "low");
                payload.put("stream", false);
                conn = openPost(ctx, chatEndpoint(baseUrl), apiKey, payload.toString());
                int code = conn.getResponseCode();
                if (code != 200) {
                    String errBody = "";
                    try { InputStream es = conn.getErrorStream(); if (es != null) errBody = readStream(es); } catch (Exception ignored) {}
                    throw new Exception(friendlyHttpError(code, errBody));
                }
                String raw = readStream(conn.getInputStream());
                JSONObject root = new JSONObject(raw);
                JSONArray choices = root.optJSONArray("choices");
                String text = "";
                if (choices != null && choices.length() > 0 && choices.optJSONObject(0) != null) {
                    JSONObject msg = choices.optJSONObject(0).optJSONObject("message");
                    if (msg != null) text = msg.optString("content", "");
                }
                final String reply = text.length() > 0 ? text.trim() : "已连通（返回内容为空）";
                main.post(() -> cb.onResult(true, "连接成功！模型回复：" + reply));
            } catch (Exception e) {
                final String err = e.getMessage() != null ? e.getMessage() : e.toString();
                main.post(() -> cb.onResult(false, err));
            } finally {
                if (conn != null) try { conn.disconnect(); } catch (Exception ignored) {}
            }
        }, "GypLlmPing").start();
    }
}
