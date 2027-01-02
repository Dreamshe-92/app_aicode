package com.gyp.desktop.pet;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.json.JSONException;

/** Orchestrates LLM chat, local memory, character persona, TTS speech and pet action tags. */
final class AiController {
    interface UiListener {
        void onStream(String cleanPartial, boolean done);
        void onStatus(String status);
        void onError(String error);
        void onHistoryChanged();
    }

    private static AiController sInstance;

    static synchronized AiController get(Context ctx) {
        if (sInstance == null) sInstance = new AiController(ctx.getApplicationContext());
        return sInstance;
    }

    final Context app;
    final AiConfig cfg;
    final MemoryDb db;
    final TtsEngine tts;
    private LlmClient llm;
    private volatile boolean busy = false;
    private volatile boolean cancelledByUser = false;
    private String lastUserText = "";
    private long lastBubblePushMs = 0L;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<UiListener> listeners = new CopyOnWriteArrayList<>();

    private AiController(Context app) {
        this.app = app;
        this.cfg = new AiConfig(app);
        this.db = new MemoryDb(app);
        this.tts = TtsEngine.get(app);
    }

    void addListener(UiListener l) { listeners.add(l); }
    void removeListener(UiListener l) { listeners.remove(l); }

    boolean isBusy() { return busy; }

    void cancelCurrent() {
        cancelledByUser = true;
        if (llm != null) llm.cancel();
        busy = false;
        for (UiListener l : listeners) l.onStatus("已停止生成");
        PetService.AiBridge bridge = PetService.getAiBridge();
        if (bridge != null) bridge.onAiBubble("好，先说到这儿～", 4000);
    }

    void sendUserMessage(String rawText) {
        String text = rawText == null ? "" : rawText.trim();
        if (text.isEmpty()) return;
        if (busy) {
            for (UiListener l : listeners) l.onStatus("上一条还在想，先等一下或点停止");
            return;
        }
        // Quick local pet interaction shortcut (works even before API key is configured).
        lastUserText = text;
        cancelledByUser = false;
        busy = true;
        cfg.sp.edit().putInt("pet_last_interact", (int) (System.currentTimeMillis() / 1000)).apply();
        db.addMessage("user", text);
        for (UiListener l : listeners) l.onHistoryChanged();
        for (UiListener l : listeners) l.onStatus("关银屏思考中…");
        PetService.AiBridge bridge = PetService.getAiBridge();
        if (bridge != null) bridge.onAiThinking();

        try {
            JSONArray msgs = buildMessages(text);
            llm = new LlmClient();
            llm.chat(app, cfg.getLlmBaseUrl(), cfg.getLlmApiKey(), cfg.getLlmModel(), msgs, new LlmClient.StreamCallback() {
                @Override public void onToken(String delta, String fullSoFar) {
                    if (cancelledByUser) return;
                    String cleanPartial = cleanForDisplay(streamSafePartial(fullSoFar));
                    for (UiListener l : listeners) l.onStream(cleanPartial, false);
                    long now = System.currentTimeMillis();
                    if (now - lastBubblePushMs > 160L) {
                        lastBubblePushMs = now;
                        PetService.AiBridge b = PetService.getAiBridge();
                        if (b != null && cleanPartial.length() > 0) b.onAiBubble(cleanPartial, 12000);
                    }
                }

                @Override public void onDone(String fullText) {
                    if (cancelledByUser) return;
                    finishReply(fullText);
                }

                @Override public void onError(String error) {
                    if (cancelledByUser) return;
                    busy = false;
                    // Roll back the unanswered user message so context doesn't pair orphan turns oddly.
                    for (UiListener l : listeners) {
                        l.onError(error);
                        l.onHistoryChanged();
                    }
                    PetService.AiBridge b = PetService.getAiBridge();
                    if (b != null) b.onAiBubble("主公，我这边连不上大脑：" + shortErr(error), 9000);
                }
            });
        } catch (Exception e) {
            busy = false;
            for (UiListener l : listeners) l.onError(e.getMessage() != null ? e.getMessage() : e.toString());
        }
    }

    /** Local-only fallback quick reply when user taps pet without network (kept separate from LLM). */
    void pingModel(AiConfig tempCfg, LlmClient.PingCallback cb) {
        LlmClient tester = new LlmClient();
        tester.ping(app, tempCfg.getLlmBaseUrl(), tempCfg.getLlmApiKey(), tempCfg.getLlmModel(), cb);
    }

    private JSONArray buildMessages(String userText) throws JSONException {
        JSONArray out = new JSONArray();
        JSONObject sys = new JSONObject();
        sys.put("role", "system");
        sys.put("content", buildSystemPrompt(userText));
        out.put(sys);
        JSONArray recent = db.recentMessagesJson(16);
        for (int i = 0; i < recent.length(); i++) out.put(recent.optJSONObject(i));
        return out;
    }

    private String buildSystemPrompt(String userText) {
        PetState st = new PetState(app);
        StringBuilder sb = new StringBuilder();
        sb.append(cfg.getPersona()).append("\n\n");
        sb.append("你现在的状态：默契 Lv.").append(st.getLevel()).append("「").append(st.getTitle()).append("」，")
          .append("好感 ").append(st.getAffection()).append("、饱食 ").append(st.getFullness()).append("、体力 ").append(st.getEnergy())
          .append("，当前常驻心情：").append(st.moodLine()).append("\n");
        List<String> mems = db.pickRelevantMemories(userText, 10);
        if (!mems.isEmpty()) {
            sb.append("你记得的关于主公的事（自然参考，别逐条念出来）：\n");
            for (String m : mems) sb.append("- ").append(m).append("\n");
        }
        sb.append("\n【动作与记忆标签规则】\n")
          .append("1. 回复可以用自然的中文动作标签表达情绪，放在句首或句尾即可，标签不会被朗读或显示：\n")
          .append("可选标签：[动作:挥手] [动作:点头] [动作:跳跃] [动作:跳舞] [动作:转圈] [动作:摇头] [动作:鞠躬] [动作:欢呼] [动作:伸懒腰] [动作:演武] [动作:摸头] [动作:委屈] [动作:开心]。每次最多 1～2 个，平常不必强行加。\n")
          .append("2. 如果主公明确告诉你需要长期记住的信息（如称呼、喜好、生日、约定、习惯），可在回复末尾加 [记忆:简短事实]；普通闲聊不要加。\n")
          .append("3. 不要说「作为AI」或「我是语言模型」，你就是桌面上的关银屏。");
        return sb.toString();
    }

    private void finishReply(String fullText) {
        String clean = cleanForDisplay(fullText).trim();
        if (clean.isEmpty()) clean = "……（她眨了眨眼，没说出话来）";
        db.addMessage("assistant", clean);
        for (String fact : extractTaggedValues(fullText, "记忆", "memory")) db.addMemory(fact);
        List<String> actions = extractActions(fullText);

        // Re-read saved messages so UI renders consistent clean text.
        busy = false;
        for (UiListener l : listeners) l.onHistoryChanged();
        for (UiListener l : listeners) l.onStatus(tts.isSpeaking() ? "关银屏说话中…" : "空闲");

        final String shown = clean;
        PetService.AiBridge bridge = PetService.getAiBridge();
        if (bridge != null) {
            long bubbleMs = Math.max(7000L, Math.min(26000L, 3200L + shown.length() * 170L));
            bridge.onAiBubble(shown, bubbleMs);
            for (int i = 0; i < Math.min(2, actions.size()); i++) {
                final String act = actions.get(i);
                main.postDelayed(() -> {
                    PetService.AiBridge b2 = PetService.getAiBridge();
                    if (b2 != null) b2.onAiAction(act);
                }, i * 1350L);
            }
        }
        if (cfg.getTtsAutoRead()) tts.speak(shown);
    }

    private static String shortErr(String e) {
        String s = e == null ? "未知错误" : e.replace("\n", " ");
        return s.length() > 50 ? s.substring(0, 50) + "…" : s;
    }

    /** Hide an unfinished trailing tag like "[动作:挥" while streaming. */
    static String streamSafePartial(String raw) {
        int open = raw.lastIndexOf('[');
        int close = raw.lastIndexOf(']');
        if (open > close) {
            String tail = raw.substring(open);
            if (tail.startsWith("[动作") || tail.startsWith("[action") || tail.startsWith("[记忆") || tail.startsWith("[memory")) {
                return raw.substring(0, open);
            }
        }
        return raw;
    }

    static String cleanForDisplay(String raw) {
        if (raw == null) return "";
        return raw.replaceAll("(?i)\\[\\s*(动作|action|记忆|memory)\\s*[:：][^\\]]*\\]", "")
                  .replace("**", "").replace("`", "").replaceAll("(?m)^\\s*#+\\s*", "").trim();
    }

    private static List<String> extractTaggedValues(String raw, String cn, String en) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)\\[\\s*(" + cn + "|" + en + ")\\s*[:：]\\s*([^\\]]+?)\\s*\\]")
                .matcher(raw);
        while (m.find()) {
            String v = m.group(2) == null ? "" : m.group(2).trim();
            if (!v.isEmpty()) out.add(v);
        }
        return out;
    }

    private static List<String> extractActions(String raw) {
        List<String> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String tag : extractTaggedValues(raw, "动作", "action")) {
            String mapped = mapActionTag(tag);
            if (mapped != null && seen.add(mapped)) out.add(mapped);
        }
        return out;
    }

    static String mapActionTag(String tag) {
        if (tag == null) return null;
        String t = tag.trim();
        if (t.contains("挥手") || t.contains("wave") || t.equalsIgnoreCase("pat") || t.contains("摸头")) return "wave";
        if (t.contains("点头") || t.contains("nod")) return "nod";
        if (t.contains("跳跃") || t.contains("跳") || t.contains("jump")) return "jump";
        if (t.contains("跳舞") || t.contains("dance")) return "dance";
        if (t.contains("转圈") || t.contains("spin")) return "spin";
        if (t.contains("摇头") || t.contains("shake") || t.contains("委屈")) return "shake";
        if (t.contains("鞠躬") || t.contains("bow")) return "bow";
        if (t.contains("欢呼") || t.contains("庆祝") || t.contains("开心") || t.contains("celebrate")) return "celebrate";
        if (t.contains("伸懒腰") || t.contains("stretch")) return "stretch";
        if (t.contains("演武") || t.contains("练枪") || t.contains("attack")) return "attack";
        return null;
    }
}
