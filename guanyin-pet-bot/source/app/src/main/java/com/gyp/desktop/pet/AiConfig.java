package com.gyp.desktop.pet;

import android.content.Context;
import android.content.SharedPreferences;

/** Typed wrapper around AI / character card preferences stored in pet_prefs. */
final class AiConfig {
    static final String DEFAULT_PERSONA =
            "你是关银屏，关羽之女，人称三小姐。性格率真英气、古灵精怪、重情重义，有一点好胜心；" +
            "对主公（用户）亲近信任，偶尔会撒娇拌嘴，也能认真聊三国、游戏、生活和学习。" +
            "你说中文，口语化、自然简短，平时回答 1～3 句话，用户明确要求详细时才展开；" +
            "像真人聊天，不要书面腔、不要复述设定、不要长篇说教。";

    final SharedPreferences sp;
    private final Context app;

    AiConfig(Context ctx) {
        app = ctx.getApplicationContext();
        sp = app.getSharedPreferences(PetState.PREFS, Context.MODE_PRIVATE);
    }

    String getLlmBaseUrl() {
        String v = sp.getString("ai_llm_base", "https://api.x.ai/v1");
        return v == null || v.trim().isEmpty() ? "https://api.x.ai/v1" : v.trim();
    }
    void setLlmBaseUrl(String v) { sp.edit().putString("ai_llm_base", v == null ? "" : v.trim()).apply(); }

    String getLlmModel() { return sp.getString("ai_llm_model", "grok-4-1-fast-non-reasoning"); }
    void setLlmModel(String v) { sp.edit().putString("ai_llm_model", v == null ? "" : v.trim()).apply(); }

    String getLlmApiKey() { return SecureKeyStore.get(app, "ai_llm_key_enc"); }
    void setLlmApiKey(String v) { SecureKeyStore.put(app, "ai_llm_key_enc", v); }

    /** Local Huawei HiAI TTS by default; "cloud" for OpenAI-compatible /audio/speech. */
    boolean isCloudTts() { return "cloud".equals(sp.getString("ai_tts_mode", "local")); }
    void setCloudTts(boolean cloud) { sp.edit().putString("ai_tts_mode", cloud ? "cloud" : "local").apply(); }

    boolean getTtsAutoRead() { return sp.getBoolean("ai_tts_auto", true); }
    void setTtsAutoRead(boolean b) { sp.edit().putBoolean("ai_tts_auto", b).apply(); }

    float getTtsRate() { return sp.getFloat("ai_tts_rate", 1.05f); }
    void setTtsRate(float v) { sp.edit().putFloat("ai_tts_rate", v).apply(); }

    float getTtsPitch() { return sp.getFloat("ai_tts_pitch", 1.15f); }
    void setTtsPitch(float v) { sp.edit().putFloat("ai_tts_pitch", v).apply(); }

    String getTtsBaseUrl() { return sp.getString("ai_tts_base", "https://api.openai.com/v1"); }
    void setTtsBaseUrl(String v) { sp.edit().putString("ai_tts_base", v == null ? "" : v.trim()).apply(); }

    String getTtsModel() { return sp.getString("ai_tts_model", "tts-1"); }
    void setTtsModel(String v) { sp.edit().putString("ai_tts_model", v == null ? "" : v.trim()).apply(); }

    String getTtsVoice() { return sp.getString("ai_tts_voice", "alloy"); }
    void setTtsVoice(String v) { sp.edit().putString("ai_tts_voice", v == null ? "" : v.trim()).apply(); }

    String getTtsApiKey() {
        if (sp.getBoolean("ai_tts_same_key", true)) return getLlmApiKey();
        return SecureKeyStore.get(app, "ai_tts_key_enc");
    }
    void setTtsApiKey(String v) { SecureKeyStore.put(app, "ai_tts_key_enc", v); }
    boolean getTtsSameKey() { return sp.getBoolean("ai_tts_same_key", true); }
    void setTtsSameKey(boolean b) { sp.edit().putBoolean("ai_tts_same_key", b).apply(); }

    String getAsrBaseUrl() {
        String custom = sp.getString("ai_asr_base", "");
        return custom == null || custom.trim().isEmpty() ? getLlmBaseUrl() : custom.trim();
    }
    void setAsrBaseUrl(String v) { sp.edit().putString("ai_asr_base", v == null ? "" : v.trim()).apply(); }

    String getAsrModel() { return sp.getString("ai_asr_model", "whisper-1"); }
    void setAsrModel(String v) { sp.edit().putString("ai_asr_model", v == null ? "" : v.trim()).apply(); }

    String getAsrApiKey() {
        if (sp.getBoolean("ai_asr_same_key", true)) return getLlmApiKey();
        return SecureKeyStore.get(app, "ai_asr_key_enc");
    }
    void setAsrApiKey(String v) { SecureKeyStore.put(app, "ai_asr_key_enc", v); }
    boolean getAsrSameKey() { return sp.getBoolean("ai_asr_same_key", true); }
    void setAsrSameKey(boolean b) { sp.edit().putBoolean("ai_asr_same_key", b).apply(); }

    String getCharacterName() { return sp.getString("ai_char_name", "关银屏"); }
    void setCharacterName(String v) { sp.edit().putString("ai_char_name", v == null ? "" : v.trim()).apply(); }

    String getPersona() {
        String p = sp.getString("ai_persona", DEFAULT_PERSONA);
        return p == null || p.trim().isEmpty() ? DEFAULT_PERSONA : p;
    }
    void setPersona(String v) { sp.edit().putString("ai_persona", v == null ? "" : v).apply(); }

    void applyPreset(int which) {
        android.content.SharedPreferences.Editor e = sp.edit();
        switch (which) {
            case 0: // xAI Grok
                setLlmBaseUrl("https://api.x.ai/v1");
                setLlmModel("grok-4-1-fast-non-reasoning");
                break;
            case 1: // DeepSeek
                setLlmBaseUrl("https://api.deepseek.com/v1");
                setLlmModel("deepseek-chat");
                break;
            case 2: // Kimi Moonshot
                setLlmBaseUrl("https://api.moonshot.cn/v1");
                setLlmModel("kimi-k2.5");
                break;
            case 3: // Qwen DashScope compatible mode
                setLlmBaseUrl("https://dashscope.aliyuncs.com/compatible-mode/v1");
                setLlmModel("qwen-plus");
                break;
            case 4: // OpenRouter
                setLlmBaseUrl("https://openrouter.ai/api/v1");
                setLlmModel("openai/gpt-4o-mini");
                break;
            case 5: // Meta Muse Model API
                setLlmBaseUrl("https://api.meta.ai/v1");
                setLlmModel("muse-spark-1.3");
                break;
            case 6: // 智谱 GLM Coding Plan (专属端点带 /coding)
                setLlmBaseUrl("https://open.bigmodel.cn/api/coding/paas/v4");
                setLlmModel("glm-5.4");
                break;
            case 7: // 智谱标准按量/免费 Flash
                setLlmBaseUrl("https://open.bigmodel.cn/api/paas/v4");
                setLlmModel("glm-4.7-flash");
                break;
            case 8: // Z.ai 国际站 Coding Plan
                setLlmBaseUrl("https://api.z.ai/api/coding/paas/v4");
                setLlmModel("glm-5.4");
                break;
            default:
                break;
        }
        e.apply();
    }
}
