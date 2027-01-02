package com.gyp.desktop.pet;

import android.content.Context;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Speech synthesis: local Android/Huawei HiAI TTS + OpenAI-compatible cloud TTS, with mouth envelope. */
final class TtsEngine {
    interface SpeakListener {
        void onSpeakState(boolean speaking, String status);
    }

    private static TtsEngine sInstance;

    static synchronized TtsEngine get(Context ctx) {
        if (sInstance == null) sInstance = new TtsEngine(ctx.getApplicationContext());
        return sInstance;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AiConfig cfg;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private boolean pendingLocalSpeak = false;
    private String pendingText = "";
    private MediaPlayer player;
    private volatile boolean speaking = false;
    private volatile long speakStartMs = 0L;
    private float smoothLevel = 0f;
    private SpeakListener listener;
    private int speakSeq = 0;

    private TtsEngine(Context app) {
        this.app = app;
        this.cfg = new AiConfig(app);
        initLocalTts();
    }

    private boolean triedFallbackEngine = false;

    private void initLocalTts() {
        initLocalTtsWith(null);
    }

    private void initLocalTtsWith(final String engine) {
        try {
            TextToSpeech.OnInitListener initListener = status -> {
                Log.i("GypTts", "onInit status=" + status + " engine=" + (engine == null ? "default" : engine));
                if (status == TextToSpeech.SUCCESS && tts != null) {
                    int r = tts.setLanguage(Locale.CHINA);
                    ttsReady = (r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED);
                    Log.i("GypTts", "langResult=" + r + " ready=" + ttsReady);
                    if (pendingLocalSpeak && ttsReady) {
                        pendingLocalSpeak = false;
                        speakLocalNow(pendingText);
                    }
                } else if (!triedFallbackEngine) {
                    triedFallbackEngine = true;
                    try { tts.shutdown(); } catch (Exception ignored) {}
                    tts = null;
                    main.postDelayed(() -> initLocalTtsWith("com.huawei.hiai"), 200);
                }
            };
            if (engine == null) tts = new TextToSpeech(app, initListener);
            else tts = new TextToSpeech(app, initListener, engine);
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String utteranceId) {
                    Log.i("GypTts", "utterance start " + utteranceId);
                    main.post(() -> setSpeaking(true, "关银屏说话中…"));
                }
                @Override public void onDone(String utteranceId) {
                    Log.i("GypTts", "utterance done " + utteranceId);
                    main.post(() -> setSpeaking(false, "空闲"));
                }
                @Override public void onError(String utteranceId) {
                    Log.w("GypTts", "utterance error " + utteranceId);
                    main.post(() -> setSpeaking(false, "语音播放失败（可改用云端 TTS）"));
                }
            });
        } catch (Exception e) {
            Log.w("GypTts", "init exception", e);
            ttsReady = false;
        }
    }

    void setListener(SpeakListener l) { listener = l; }

    private void setSpeaking(boolean on, String status) {
        speaking = on;
        if (on) speakStartMs = android.os.SystemClock.elapsedRealtime();
        else smoothLevel = 0f;
        if (listener != null) listener.onSpeakState(on, status);
    }

    boolean isSpeaking() { return speaking; }

    private static String cleanForSpeech(String text) {
        if (text == null) return "";
        String s = text
                .replaceAll("(?i)\\[\\s*(动作|action|记忆|memory)\\s*[:：][^\\]]*\\]", " ")
                .replace("**", "").replace("*", "").replace("#", "")
                .replace("`", "").replace("「」", "")
                .replaceAll("https?://\\S+", "")
                .replaceAll("\\s+", " ").trim();
        return s;
    }

    void speak(String rawText) {
        String text = cleanForSpeech(rawText);
        if (text.isEmpty()) return;
        stop();
        cfg.sp.getString("ai_tts_mode", "local"); // touch prefs
        if (new AiConfig(app).isCloudTts()) speakCloud(text);
        else speakLocal(text);
    }

    private void speakLocal(String text) {
        if (tts == null || !ttsReady) {
            pendingLocalSpeak = true;
            pendingText = text;
            setSpeaking(true, "正在初始化本地语音…");
            return;
        }
        speakLocalNow(text);
    }

    private void speakLocalNow(String text) {
        try {
            tts.setPitch(new AiConfig(app).getTtsPitch());
            tts.setSpeechRate(new AiConfig(app).getTtsRate());
            Bundle params = new Bundle();
            params.putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "gyp_" + (++speakSeq));
            int r = tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, "gyp_" + speakSeq);
            if (r != TextToSpeech.SUCCESS) {
                setSpeaking(false, "本地 TTS 不可用，可在设置切换云端语音");
            } else {
                setSpeaking(true, "关银屏说话中…");
            }
        } catch (Exception e) {
            setSpeaking(false, "本地语音调用失败：" + e.getMessage());
        }
    }

    private void speakCloud(String text) {
        AiConfig c = new AiConfig(app);
        final String base = c.getTtsBaseUrl();
        final String model = c.getTtsModel();
        final String voice = c.getTtsVoice();
        final String key = c.getTtsApiKey();
        final float speed = c.getTtsRate();
        if (key.trim().isEmpty()) {
            setSpeaking(false, "云端 TTS 未填 API Key（或勾选复用大脑 Key）");
            return;
        }
        setSpeaking(true, "正在生成语音…");
        new Thread(() -> {
            try {
                String b = base.trim();
                while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
                if (!b.endsWith("/audio/speech")) b = b + "/audio/speech";
                HttpURLConnection conn = (HttpURLConnection) new URL(b).openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(20000);
                conn.setReadTimeout(60000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setRequestProperty("Authorization", "Bearer " + key.trim());
                JSONObject body = new JSONObject();
                body.put("model", model);
                body.put("voice", voice);
                body.put("input", text);
                body.put("speed", speed);
                byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = conn.getOutputStream()) { os.write(payload); }
                int code = conn.getResponseCode();
                if (code != 200) throw new Exception("云端 TTS HTTP " + code);
                File outFile = new File(app.getCacheDir(), "gyp_tts_cache.mp3");
                try (InputStream in = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(outFile)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) != -1) fos.write(buf, 0, n);
                }
                conn.disconnect();
                main.post(() -> playCloudFile(outFile));
            } catch (Exception e) {
                main.post(() -> setSpeaking(false, "云端语音失败：" + e.getMessage()));
            }
        }, "GypCloudTts").start();
    }

    private void playCloudFile(File f) {
        try {
            MediaPlayer mp = new MediaPlayer();
            player = mp;
            mp.setDataSource(f.getAbsolutePath());
            mp.setOnPreparedListener(MediaPlayer::start);
            mp.setOnCompletionListener(m -> { releasePlayer(m); setSpeaking(false, "空闲"); });
            mp.setOnErrorListener((m, what, extra) -> { releasePlayer(m); setSpeaking(false, "音频播放失败"); return true; });
            mp.prepareAsync();
        } catch (Exception e) {
            setSpeaking(false, "音频准备失败：" + e.getMessage());
        }
    }

    private void releasePlayer(MediaPlayer m) {
        try { m.release(); } catch (Exception ignored) {}
        if (player == m) player = null;
    }

    void stop() {
        pendingLocalSpeak = false;
        try { if (tts != null) tts.stop(); } catch (Exception ignored) {}
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) {}
            releasePlayer(player);
        }
        setSpeaking(false, "空闲");
    }

    /** Organic syllable-like envelope in 0..1 while speaking; decays to 0 when silent. */
    float currentMouthLevel() {
        if (!speaking) {
            smoothLevel += (0f - smoothLevel) * 0.3f;
            return smoothLevel < 0.02f ? 0f : smoothLevel;
        }
        float t = (android.os.SystemClock.elapsedRealtime() - speakStartMs) / 1000f;
        double w = 2.0 * Math.PI;
        float s1 = (float) Math.sin(w * 5.2 * t);
        float s2 = (float) Math.sin(w * 9.7 * t + 1.1);
        float s3 = (float) Math.sin(w * 2.3 * t + 0.4);
        float raw = (float) (0.48 + 0.26 * s1 * (0.6 + 0.4 * Math.abs(s3)) + 0.18 * s2 + 0.08 * s3);
        raw = Math.max(0.06f, Math.min(1.0f, raw));
        smoothLevel += (raw - smoothLevel) * 0.42f;
        return smoothLevel;
    }

    void shutdown() {
        stop();
        if (tts != null) { try { tts.shutdown(); } catch (Exception ignored) {} tts = null; }
    }
}
