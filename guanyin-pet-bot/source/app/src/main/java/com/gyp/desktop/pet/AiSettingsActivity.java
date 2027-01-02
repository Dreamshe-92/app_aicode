package com.gyp.desktop.pet;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** Programmatic native settings page for AI LLM, TTS, ASR, persona/cards and memory. */
public class AiSettingsActivity extends Activity {
    private static final int JADE = Color.rgb(45, 106, 79);
    private static final int INK = Color.rgb(24, 40, 33);
    private static final int BG = Color.rgb(233, 239, 232);
    private static final int RED = Color.rgb(166, 40, 62);

    private static final int REQ_IMPORT_CARD = 81;
    private static final int REQ_EXPORT_CARD = 82;

    private AiConfig cfg;
    private EditText etBase, etKey, etModel, etTtsBase, etTtsModel, etTtsVoice, etTtsKey,
            etAsrBase, etAsrModel, etAsrKey, etCharName, etPersona;
    private CheckBox cbTtsSameKey, cbAsrSameKey;
    private Button btnLocalTts, btnCloudTts, btnAutoTts;
    private TextView llmTestStatus, pitchLabel, rateLabel;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(BG));
        cfg = new AiConfig(this);
        buildUi();
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private GradientDrawable box(int color, float radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    private Button mkBtn(String text, int bg, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setTextColor(bg == Color.WHITE ? INK : Color.WHITE);
        b.setBackground(box(bg, 10, bg == Color.WHITE ? Color.rgb(205, 216, 207) : 0));
        b.setOnClickListener(l);
        return b;
    }

    private EditText mkEdit(String hint, String value, int inputType, int minLines) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value == null ? "" : value);
        e.setTextSize(14);
        e.setInputType(inputType);
        e.setMinLines(minLines);
        e.setBackground(box(Color.WHITE, 10, Color.rgb(205, 216, 207)));
        e.setPadding(dp(10), dp(8), dp(10), dp(8));
        return e;
    }

    private void addLabel(LinearLayout p, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTextColor(Color.rgb(60, 82, 68));
        tv.setPadding(0, dp(8), 0, dp(4));
        p.addView(tv);
    }

    private LinearLayout card(LinearLayout root, String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(box(Color.rgb(248, 249, 245), 16, Color.rgb(209, 220, 211)));
        c.setPadding(dp(14), dp(12), dp(14), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(12));
        root.addView(c, lp);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(16);
        t.setTextColor(INK);
        t.getPaint().setFakeBoldText(true);
        c.addView(t);
        return c;
    }

    private void addRowButtons(LinearLayout parent, Button... btns) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < btns.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.setMargins(dp(6), 0, 0, 0);
            row.addView(btns[i], lp);
        }
        parent.addView(row);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(12), dp(12), dp(16));

        // Top bar
        LinearLayout top = new LinearLayout(this);
        TextView title = new TextView(this);
        title.setText("AI 大脑 · 语音 · 人设设置");
        title.setTextSize(20);
        title.setTextColor(INK);
        title.getPaint().setFakeBoldText(true);
        top.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(mkBtn("打开聊天", JADE, v -> { saveAllFields(); startActivity(new Intent(this, ChatActivity.class)); }));
        top.addView(mkBtn("返回", Color.WHITE, v -> { saveAllFields(); finish(); }));
        root.addView(top);

        // 1. LLM
        LinearLayout c1 = card(root, "1. AI 大脑（支持 Grok / DeepSeek / Kimi 等 OpenAI 兼容接口）");
        addLabel(c1, "快捷服务商预设（点击填入地址和推荐模型，不影响已保存的 Key）：");
        addRowButtons(c1, mkBtn("Grok (xAI)", JADE, v -> applyLlmPreset(0, "已填 xAI Grok：Base URL + 模型。API Key 需在 xAI 开发者平台获取")),
                mkBtn("DeepSeek", JADE, v -> applyLlmPreset(1, "已填 DeepSeek 预设，国内直连便宜好用")));
        addRowButtons(c1, mkBtn("Kimi 月之暗面", JADE, v -> applyLlmPreset(2, "已填 Kimi 预设")),
                mkBtn("通义千问", JADE, v -> applyLlmPreset(3, "已填通义千问预设")));
        addRowButtons(c1, mkBtn("Meta Muse API", JADE, v -> applyLlmPreset(5, "已填 Meta Muse 开发者 API（muse-spark-1.3，已自动设低推理档提速）")),
                mkBtn("智谱 Coding Plan", JADE, v -> applyLlmPreset(6, "已填智谱 Coding Plan 专属端点（含 /coding），请使用套餐专用 API Key")));
        addRowButtons(c1, mkBtn("智谱免费 Flash", JADE, v -> applyLlmPreset(7, "已填智谱免费模型 glm-4.7-flash（标准免费档，用标准 API Key）")),
                mkBtn("Z.ai Coding Plan", JADE, v -> applyLlmPreset(8, "已填 Z.ai 国际站 Coding Plan 端点（Key 需与国际站账号一致）")));
        addRowButtons(c1, mkBtn("OpenRouter", JADE, v -> applyLlmPreset(4, "已填 OpenRouter 预设")),
                mkBtn("Muse 免费版说明", Color.WHITE, v -> new AlertDialog.Builder(this)
                        .setTitle("关于「Muse from Meta 免费版」")
                        .setMessage("免费版 Muse from Meta 个人智能体 App 没有对外开放的 API Key 接口，它的免费额度只能在官方 Muse App 内使用，第三方应用无法直接接入。\n\n可行替代：\n1. 点「Meta Muse API」：走官方开发者按量接口 api.meta.ai（新开发者账号通常送 $20 体验额度，国内网络需代理才能连通 api.meta.ai），模型可改 muse-spark-1.3 或更快的 muse-ember-1.1。\n2. 想完全免费：点「智谱免费 Flash」（glm-4.7-flash）或「OpenRouter」免费模型。\n3. 智谱 Coding Plan 必须用套餐页新建的专属 Key，不能用普通按量 Key。")
                        .setPositiveButton("知道了", null).show()));
        addLabel(c1, "Base URL（OpenAI 兼容地址，末尾带不带 / 都可以）");
        etBase = mkEdit("https://api.x.ai/v1", cfg.getLlmBaseUrl(), InputType.TYPE_CLASS_TEXT, 1);
        c1.addView(etBase);
        addLabel(c1, "API Key（只存在本机 Android Keystore 加密中，绝不上传第三方）");
        etKey = mkEdit("sk-...（留空则保留已保存密钥）", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, 1);
        c1.addView(etKey);
        keyStatusTv = new TextView(this);
        TextView keyHint = keyStatusTv;
        keyHint.setText(cfg.getLlmApiKey().isEmpty() ? "状态：尚未保存 API Key" : "状态：已保存密钥（••••••，输入新值才会覆盖）");
        keyHint.setTextSize(12); keyHint.setTextColor(Color.GRAY);
        c1.addView(keyHint);
        addLabel(c1, "模型 ID");
        etModel = mkEdit("模型名", cfg.getLlmModel(), InputType.TYPE_CLASS_TEXT, 1);
        c1.addView(etModel);
        llmTestStatus = new TextView(this);
        llmTestStatus.setTextSize(13);
        llmTestStatus.setPadding(0, dp(8), 0, dp(4));
        c1.addView(llmTestStatus);
        addRowButtons(c1, mkBtn("保存大脑配置", JADE, v -> { saveLlmFields(); toast("大脑配置已保存"); }),
                mkBtn("保存并测试连通", RED, v -> testLlm()));

        // 2. TTS
        LinearLayout c2 = card(root, "2. 嘴巴：语音朗读 TTS");
        addRowButtons(c2, btnLocalTts = mkBtn("", JADE, v -> { cfg.setCloudTts(false); refreshTtsModeBtns(); }),
                btnCloudTts = mkBtn("", JADE, v -> { cfg.setCloudTts(true); refreshTtsModeBtns(); }));
        refreshTtsModeBtns();
        btnAutoTts = mkBtn("", Color.WHITE, v -> { cfg.setTtsAutoRead(!cfg.getTtsAutoRead()); refreshAutoTtsBtn(); });
        addRowButtons(c2, btnAutoTts, mkBtn("试听当前语音", RED, v -> { saveTtsFields(); TtsEngine.get(this).speak("主公，关银屏在此！枪缨所指，便是方向！"); }));
        refreshAutoTtsBtn();
        addLabel(c2, "云端 TTS 参数（仅在选「云端 TTS」时生效）");
        etTtsBase = mkEdit("https://api.openai.com/v1", cfg.getTtsBaseUrl(), InputType.TYPE_CLASS_TEXT, 1);
        c2.addView(etTtsBase);
        etTtsModel = mkEdit("tts-1 / speech-02-hd 等", cfg.getTtsModel(), InputType.TYPE_CLASS_TEXT, 1);
        c2.addView(etTtsModel);
        etTtsVoice = mkEdit("音色名，如 alloy / 自定义音色", cfg.getTtsVoice(), InputType.TYPE_CLASS_TEXT, 1);
        c2.addView(etTtsVoice);
        cbTtsSameKey = new CheckBox(this);
        cbTtsSameKey.setText("云端 TTS 复用大脑的 API Key");
        cbTtsSameKey.setChecked(cfg.getTtsSameKey());
        c2.addView(cbTtsSameKey);
        etTtsKey = mkEdit("云端 TTS 独立 API Key（留空保留）", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, 1);
        c2.addView(etTtsKey);

        rateLabel = new TextView(this); c2.addView(rateLabel);
        SeekBar rateSeek = new SeekBar(this); rateSeek.setMax(90); rateSeek.setProgress(Math.round((cfg.getTtsRate() - 0.7f) * 100));
        rateSeek.setOnSeekBarChangeListener(simpleSeek(70f, p -> { rateLabel.setText("语速：" + String.format(java.util.Locale.CHINA, "%.2f", p) + "x"); cfg.setTtsRate(p); }));
        rateLabel.setText("语速：" + String.format(java.util.Locale.CHINA, "%.2f", cfg.getTtsRate()) + "x");
        c2.addView(rateSeek);

        pitchLabel = new TextView(this); c2.addView(pitchLabel);
        SeekBar pitchSeek = new SeekBar(this); pitchSeek.setMax(70); pitchSeek.setProgress(Math.round((cfg.getTtsPitch() - 0.8f) * 100));
        pitchSeek.setOnSeekBarChangeListener(simpleSeek(80f, p -> { pitchLabel.setText("音调：" + String.format(java.util.Locale.CHINA, "%.2f", p)); cfg.setTtsPitch(p); }));
        pitchLabel.setText("音调：" + String.format(java.util.Locale.CHINA, "%.2f", cfg.getTtsPitch()));
        c2.addView(pitchSeek);
        addRowButtons(c2, mkBtn("保存语音参数", JADE, v -> { saveTtsFields(); toast("语音参数已保存"); }));

        // 3. ASR
        LinearLayout c3 = card(root, "3. 耳朵：按住说话 → 语音转文字");
        TextView tip = new TextView(this);
        tip.setText("留空 Base URL 会自动复用大脑地址。注意：xAI Grok 大脑本身不提供 Whisper 接口；若你用 Grok 当大脑，识别可单独填硅基流动 https://api.siliconflow.cn/v1（模型 FunAudioLLM/SenseVoiceSmall）或 Groq https://api.groq.com/openai/v1（模型 whisper-large-v3-turbo）。填好后取消勾选「复用 Key」并填对应 Key。");
        tip.setTextSize(12); tip.setTextColor(Color.rgb(90, 105, 95)); tip.setPadding(0, dp(4), 0, dp(6));
        c3.addView(tip);
        etAsrBase = mkEdit("留空复用大脑 Base URL", cfg.sp.getString("ai_asr_base", ""), InputType.TYPE_CLASS_TEXT, 1);
        c3.addView(etAsrBase);
        etAsrModel = mkEdit("whisper-1", cfg.getAsrModel(), InputType.TYPE_CLASS_TEXT, 1);
        c3.addView(etAsrModel);
        cbAsrSameKey = new CheckBox(this);
        cbAsrSameKey.setText("语音识别复用大脑的 API Key");
        cbAsrSameKey.setChecked(cfg.getAsrSameKey());
        c3.addView(cbAsrSameKey);
        etAsrKey = mkEdit("语音识别独立 API Key（留空保留）", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, 1);
        c3.addView(etAsrKey);
        addRowButtons(c3, mkBtn("保存识别配置", JADE, v -> { saveAsrFields(); toast("语音识别配置已保存"); }));

        // 4. Persona / character card
        LinearLayout c4 = card(root, "4. 人设与角色卡（JSON 导入导出）");
        etCharName = mkEdit("角色名", cfg.getCharacterName(), InputType.TYPE_CLASS_TEXT, 1);
        c4.addView(etCharName);
        etPersona = mkEdit("角色人设 Prompt", cfg.getPersona(), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, 4);
        c4.addView(etPersona);
        addRowButtons(c4, mkBtn("保存人设", JADE, v -> { savePersonaFields(); toast("人设已保存"); }),
                mkBtn("恢复默认关银屏人设", Color.WHITE, v -> { cfg.setPersona(AiConfig.DEFAULT_PERSONA); etPersona.setText(AiConfig.DEFAULT_PERSONA); toast("已恢复默认人设"); }));
        addRowButtons(c4, mkBtn("导入角色卡 JSON", JADE, v -> {
                    try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/json").addCategory(Intent.CATEGORY_OPENABLE), REQ_IMPORT_CARD); }
                    catch (Exception e) { toast("无法打开文件选择器"); }
                }),
                mkBtn("导出角色卡 JSON", JADE, v -> {
                    savePersonaFields();
                    try { startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").putExtra(Intent.EXTRA_TITLE, cfg.getCharacterName() + "-角色卡.json").addCategory(Intent.CATEGORY_OPENABLE), REQ_EXPORT_CARD); }
                    catch (Exception e) { toast("无法打开文件保存器"); }
                }));

        // 5. Live2D / mode shortcut + memory clear
        LinearLayout c5 = card(root, "5. 形象引擎与数据");
        c5.addView(mkBtn("切换 序列帧 / Live2D / 3D 立体形象", JADE, v -> {
            int next = statePackToggleLive2d();
            toast("已切换角色显示模式（回到主界面刷新即可），当前：" + new PetState(this).packDisplayName(next));
            finish();
        }));
        addRowButtons(c5, mkBtn("打开角色设置主界面", Color.WHITE, v -> { saveAllFields(); startActivity(new Intent(this, MainActivity.class)); }),
                mkBtn("打开聊天", JADE, v -> { saveAllFields(); startActivity(new Intent(this, ChatActivity.class)); }));

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        setContentView(sv);
    }

    private int statePackToggleLive2d() {
        PetState st = new PetState(this);
        int cur = st.getSpritePack();
        st.setSpritePack(PetState.nextModelModeId(cur));
        if (PetService.isRunning) startService(new Intent(this, PetService.class).setAction(PetService.ACTION_REFRESH).setPackage(getPackageName()));
        return st.getSpritePack();
    }

    interface SeekFn { void onChange(float v); }
    private SeekBar.OnSeekBarChangeListener simpleSeek(float baseOffset, SeekFn fn) {
        return new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float v = (progress + baseOffset) / 100f;
                // distinguish rate vs pitch by caller progress range via tag
                fn.onChange(v);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        };
    }

    private void applyLlmPreset(int which, String msg) {
        saveLlmFields();
        cfg.applyPreset(which);
        etBase.setText(cfg.getLlmBaseUrl());
        etModel.setText(cfg.getLlmModel());
        toast(msg);
    }

    private void refreshTtsModeBtns() {
        boolean cloud = cfg.isCloudTts();
        btnLocalTts.setText(cloud ? "本地免费（华为 HiAI）" : "✓ 本地免费（当前）");
        btnCloudTts.setText(cloud ? "✓ 云端 TTS（当前）" : "云端 TTS（OpenAI 兼容）");
    }

    private void refreshAutoTtsBtn() { btnAutoTts.setText(cfg.getTtsAutoRead() ? "自动朗读：开（点击关）" : "自动朗读：关（点击开）"); }

    private TextView keyStatusTv;

    private void saveLlmFields() {
        cfg.setLlmBaseUrl(etBase.getText().toString());
        cfg.setLlmModel(etModel.getText().toString());
        String k = etKey.getText().toString().trim();
        if (!k.isEmpty()) { cfg.setLlmApiKey(k); etKey.setText(""); etKey.setHint("已更新密钥（留空保留）"); }
        if (keyStatusTv != null) keyStatusTv.setText(cfg.getLlmApiKey().isEmpty() ? "状态：尚未保存 API Key" : "状态：已保存密钥（••••••，输入新值才会覆盖）");
    }

    private void saveTtsFields() {
        cfg.setTtsBaseUrl(etTtsBase.getText().toString());
        cfg.setTtsModel(etTtsModel.getText().toString());
        cfg.setTtsVoice(etTtsVoice.getText().toString());
        cfg.setTtsSameKey(cbTtsSameKey.isChecked());
        String tk = etTtsKey.getText().toString().trim();
        if (!tk.isEmpty()) { cfg.setTtsApiKey(tk); etTtsKey.setText(""); }
    }

    private void saveAsrFields() {
        cfg.setAsrBaseUrl(etAsrBase.getText().toString());
        cfg.setAsrModel(etAsrModel.getText().toString());
        cfg.setAsrSameKey(cbAsrSameKey.isChecked());
        String ak = etAsrKey.getText().toString().trim();
        if (!ak.isEmpty()) { cfg.setAsrApiKey(ak); etAsrKey.setText(""); }
    }

    private void savePersonaFields() {
        cfg.setCharacterName(etCharName.getText().toString().trim().isEmpty() ? "关银屏" : etCharName.getText().toString());
        cfg.setPersona(etPersona.getText().toString());
    }

    private void saveAllFields() {
        saveLlmFields(); saveTtsFields(); saveAsrFields(); savePersonaFields();
    }

    private void testLlm() {
        saveLlmFields();
        String key = cfg.getLlmApiKey();
        if (key.trim().isEmpty()) { llmTestStatus.setText("请填写 API Key 后再测试"); return; }
        llmTestStatus.setText("正在连接 " + cfg.getLlmModel() + " …");
        LlmClient tester = new LlmClient();
        tester.ping(this, cfg.getLlmBaseUrl(), key, cfg.getLlmModel(), (ok, message) -> {
            llmTestStatus.setText((ok ? "✅ " : "❌ ") + message);
            llmTestStatus.setTextColor(ok ? JADE : RED);
        });
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_EXPORT_CARD) {
            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                JSONObject j = new JSONObject();
                j.put("spec", "gyp-character-card");
                j.put("version", 1);
                j.put("name", cfg.getCharacterName());
                j.put("persona", cfg.getPersona());
                j.put("ttsPitch", cfg.getTtsPitch());
                j.put("ttsRate", cfg.getTtsRate());
                os.write(j.toString(2).getBytes(StandardCharsets.UTF_8));
                toast("角色卡已导出");
            } catch (Exception e) { toast("导出失败：" + e.getMessage()); }
        } else if (requestCode == REQ_IMPORT_CARD) {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] b = new byte[8192]; int n;
                while ((n = in.read(b)) != -1) buf.write(b, 0, n);
                JSONObject j = new JSONObject(buf.toString("UTF-8"));
                cfg.setCharacterName(j.optString("name", "关银屏"));
                cfg.setPersona(j.optString("persona", AiConfig.DEFAULT_PERSONA));
                if (j.has("ttsPitch")) cfg.setTtsPitch((float) j.optDouble("ttsPitch", 1.15));
                if (j.has("ttsRate")) cfg.setTtsRate((float) j.optDouble("ttsRate", 1.05));
                etCharName.setText(cfg.getCharacterName());
                etPersona.setText(cfg.getPersona());
                toast("已导入角色卡「" + cfg.getCharacterName() + "」");
            } catch (Exception e) { toast("导入失败：" + e.getMessage()); }
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override protected void onPause() {
        saveAllFields();
        super.onPause();
    }
}
