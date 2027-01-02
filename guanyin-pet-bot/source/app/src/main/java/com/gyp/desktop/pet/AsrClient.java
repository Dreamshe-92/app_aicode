package com.gyp.desktop.pet;

import android.content.Context;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Push-to-talk recorder (m4a/AAC) + OpenAI-compatible /audio/transcriptions multipart upload. */
final class AsrClient {
    interface AsrCallback {
        void onResult(boolean ok, String textOrError);
    }

    private MediaRecorder recorder;
    private File currentFile;
    private final Handler main = new Handler(Looper.getMainLooper());
    private long startedAt = 0L;

    boolean isRecording() { return recorder != null; }

    void startRecording(Context ctx) throws Exception {
        stopDiscard();
        File f = new File(ctx.getCacheDir(), "gyp_voice_" + System.currentTimeMillis() + ".m4a");
        MediaRecorder mr = new MediaRecorder();
        try {
            mr.setAudioSource(MediaRecorder.AudioSource.MIC);
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            mr.setAudioChannels(1);
            mr.setAudioEncodingBitRate(96000);
            mr.setOutputFile(f.getAbsolutePath());
            mr.prepare();
            mr.start();
            recorder = mr;
            currentFile = f;
            startedAt = System.currentTimeMillis();
        } catch (Exception e) {
            try { mr.release(); } catch (Exception ignored) {}
            try { if (f.exists()) f.delete(); } catch (Exception ignored) {}
            throw e;
        }
    }

    /** Stop recording and upload in background. Callback on main thread. */
    void stopAndTranscribe(Context ctx, AsrCallback cb) {
        MediaRecorder mr = recorder;
        recorder = null;
        File f = currentFile;
        currentFile = null;
        if (mr != null) {
            try { mr.stop(); } catch (Exception e) {
                try { mr.release(); } catch (Exception ignored) {}
                if (f != null) f.delete();
                main.post(() -> cb.onResult(false, "说话时间太短，按住说完再松手"));
                return;
            }
            try { mr.release(); } catch (Exception ignored) {}
        }
        if (f == null || !f.isFile() || f.length() < 200) {
            if (f != null) f.delete();
            main.post(() -> cb.onResult(false, "没有录到有效声音"));
            return;
        }
        if (System.currentTimeMillis() - startedAt < 500) {
            f.delete();
            main.post(() -> cb.onResult(false, "说话时间太短，按住说完再松手"));
            return;
        }

        AiConfig cfg = new AiConfig(ctx);
        final String base = cfg.getAsrBaseUrl();
        final String model = cfg.getAsrModel();
        final String key = cfg.getAsrApiKey();
        if (key.trim().isEmpty()) {
            f.delete();
            main.post(() -> cb.onResult(false, "未配置语音识别 API Key（或勾选复用大脑 Key）"));
            return;
        }
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                String b = base.trim();
                while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
                if (!b.endsWith("/audio/transcriptions")) b = b + "/audio/transcriptions";
                String boundary = "GypBoundary" + System.currentTimeMillis();
                conn = (HttpURLConnection) new URL(b).openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(20000);
                conn.setReadTimeout(90000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Authorization", "Bearer " + key.trim());
                conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);

                ByteArrayOutputStream pre = new ByteArrayOutputStream();
                pre.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\n" + model + "\r\n").getBytes(StandardCharsets.UTF_8));
                pre.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"language\"\r\n\r\nzh\r\n").getBytes(StandardCharsets.UTF_8));
                pre.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"speech.m4a\"\r\nContent-Type: audio/mp4\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                byte[] head = pre.toByteArray();
                byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
                byte[] audio = readFile(f);
                conn.setFixedLengthStreamingMode(head.length + audio.length + tail.length);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(head);
                    os.write(audio);
                    os.write(tail);
                }
                int code = conn.getResponseCode();
                ByteArrayOutputStream resp = new ByteArrayOutputStream();
                InputStream in = code == 200 ? conn.getInputStream() : conn.getErrorStream();
                if (in != null) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) != -1) resp.write(buf, 0, n);
                }
                String body = resp.toString("UTF-8");
                if (code != 200) throw new Exception("HTTP " + code + "：" + body.substring(0, Math.min(160, body.length())));
                JSONObject obj = new JSONObject(body);
                String text = obj.optString("text", "").trim();
                main.post(() -> cb.onResult(!text.isEmpty(), text.isEmpty() ? "没识别出文字，再试一次" : text));
            } catch (Exception e) {
                final String err = e.getMessage() != null ? e.getMessage() : e.toString();
                main.post(() -> cb.onResult(false, "语音识别失败：" + err));
            } finally {
                if (conn != null) try { conn.disconnect(); } catch (Exception ignored) {}
                try { f.delete(); } catch (Exception ignored) {}
            }
        }, "GypAsrUpload").start();
    }

    void stopDiscard() {
        if (recorder != null) {
            try { recorder.stop(); } catch (Exception ignored) {}
            try { recorder.release(); } catch (Exception ignored) {}
            recorder = null;
        }
        if (currentFile != null) {
            try { if (currentFile.exists()) currentFile.delete(); } catch (Exception ignored) {}
            currentFile = null;
        }
    }

    private static byte[] readFile(File f) throws Exception {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }
}
