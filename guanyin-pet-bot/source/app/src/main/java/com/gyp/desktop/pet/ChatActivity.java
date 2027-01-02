package com.gyp.desktop.pet;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** Clean native chat window (no WebView): text + push-to-talk voice + history + TTS controls. */
public class ChatActivity extends Activity {
    private static final int REQ_MIC = 71;
    private static final int JADE = Color.rgb(45, 106, 79);
    private static final int INK = Color.rgb(24, 40, 33);
    private static final int BG = Color.rgb(236, 241, 234);
    private static final int PAPER = Color.rgb(250, 249, 244);
    private static final int RED = Color.rgb(172, 38, 62);

    private AiController ai;
    private AiConfig cfg;
    private AsrClient asr = new AsrClient();
    private TextView statusTv, autoReadBtn;
    private LinearLayout messagesBox;
    private ScrollView chatScroll;
    private EditText inputEt;
    private Button sendBtn, micBtn;
    private TextView streamingView;
    private boolean showHistory = true;

    private final AiController.UiListener aiListener = new AiController.UiListener() {
        @Override public void onStream(String cleanPartial, boolean done) {
            runOnUiThread(() -> {
                showHistory = false;
                appendMessageBubble("assistant", cleanPartial, true);
                scrollBottom();
            });
        }
        @Override public void onStatus(String status) {
            runOnUiThread(() -> { statusTv.setText(status + "  ·  记忆 " + ai.db.countMemories() + " 条"); refreshSendBtn(); });
        }
        @Override public void onError(String error) {
            runOnUiThread(() -> {
                statusTv.setText("出错：" + error);
                Toast.makeText(ChatActivity.this, error, Toast.LENGTH_LONG).show();
                refreshMessages();
                refreshSendBtn();
            });
        }
        @Override public void onHistoryChanged() {
            runOnUiThread(() -> { refreshMessages(); refreshSendBtn(); statusTv.setText((ai.isBusy() ? "关银屏思考中…" : "空闲") + "  ·  记忆 " + ai.db.countMemories() + " 条"); });
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(BG));
        ai = AiController.get(this);
        cfg = new AiConfig(this);
        buildUi();
        refreshMessages();
    }

    @Override protected void onResume() {
        super.onResume();
        ai.addListener(aiListener);
        TtsEngine.get(this).setListener(new TtsEngine.SpeakListener() {
            @Override public void onSpeakState(boolean speaking, String status) {
                runOnUiThread(() -> statusTv.setText((speaking ? "🔊 " : "") + status + "  ·  记忆 " + ai.db.countMemories() + " 条"));
            }
        });
        refreshSendBtn();
        refreshMessages();
    }

    @Override protected void onPause() {
        ai.removeListener(aiListener);
        if (asr.isRecording()) asr.stopDiscard();
        super.onPause();
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private GradientDrawable box(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private Button smallBtn(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(13);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setPadding(dp(10), dp(4), dp(10), dp(4));
        b.setBackground(box(JADE, 10));
        b.setOnClickListener(l);
        return b;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(10), dp(12), dp(10));

        // Header row
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("关银屏 · AI 对话");
        title.setTextSize(19);
        title.setTextColor(INK);
        title.getPaint().setFakeBoldText(true);
        header.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        autoReadBtn = new TextView(this);
        autoReadBtn.setTextSize(13);
        autoReadBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
        autoReadBtn.setOnClickListener(v -> {
            cfg.setTtsAutoRead(!cfg.getTtsAutoRead());
            refreshAutoReadBtn();
            toast(cfg.getTtsAutoRead() ? "已开启自动朗读" : "已关闭自动朗读（可点右上角重播）");
        });
        refreshAutoReadBtn();
        header.addView(autoReadBtn);

        header.addView(smallBtn("重播", v -> {
            List<String[]> rows = ai.db.listRecentRows(30);
            String lastA = "";
            for (String[] r : rows) if ("assistant".equals(r[1])) lastA = r[2];
            if (lastA.isEmpty()) toast("还没有关银屏的回复可以重播");
            else TtsEngine.get(this).speak(lastA);
        }));
        header.addView(space(6));
        header.addView(smallBtn("设置", v -> startActivity(new Intent(this, AiSettingsActivity.class))));
        header.addView(space(6));
        header.addView(smallBtn("关闭", v -> finish()));
        root.addView(header);

        // Status + tools row
        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setPadding(0, dp(6), 0, dp(4));
        statusTv = new TextView(this);
        statusTv.setTextSize(12);
        statusTv.setTextColor(Color.rgb(70, 95, 80));
        statusTv.setText("就绪  ·  模型 " + cfg.getLlmModel() + "  ·  记忆 " + ai.db.countMemories() + " 条");
        tools.addView(statusTv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button memBtn = smallBtn("记忆库", v -> showMemoryDialog());
        memBtn.setBackground(box(Color.rgb(86, 115, 95), 10));
        tools.addView(memBtn);
        tools.addView(space(6));
        Button clearBtn = smallBtn("清空", v -> new AlertDialog.Builder(this)
                .setTitle("清空聊天记录？")
                .setMessage("确定清空全部聊天记录和长期记忆吗？此操作不可恢复。")
                .setPositiveButton("清空", (d, w) -> { ai.db.clearAll(); refreshMessages(); toast("已清空聊天与记忆"); })
                .setNegativeButton("取消", null).show());
        clearBtn.setBackground(box(Color.rgb(145, 65, 78), 10));
        tools.addView(clearBtn);
        root.addView(tools);

        // Chat scroll area
        chatScroll = new ScrollView(this);
        chatScroll.setBackground(box(PAPER, 14));
        messagesBox = new LinearLayout(this);
        messagesBox.setOrientation(LinearLayout.VERTICAL);
        messagesBox.setPadding(dp(12), dp(12), dp(12), dp(12));
        chatScroll.addView(messagesBox);
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        spLp.setMargins(0, dp(4), 0, dp(8));
        root.addView(chatScroll, spLp);

        // Input row
        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputEt = new EditText(this);
        inputEt.setHint("和关银屏说点什么…");
        inputEt.setTextSize(15);
        inputEt.setMaxLines(3);
        inputEt.setBackground(box(Color.WHITE, 12));
        inputEt.setPadding(dp(12), dp(10), dp(12), dp(10));
        inputRow.addView(inputEt, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        inputRow.addView(space(8));
        sendBtn = smallBtn("发送", v -> onSendOrStop());
        sendBtn.setPadding(dp(18), dp(10), dp(18), dp(10));
        inputRow.addView(sendBtn);
        root.addView(inputRow);

        // Push to talk row
        LinearLayout micRow = new LinearLayout(this);
        micRow.setOrientation(LinearLayout.HORIZONTAL);
        micRow.setPadding(0, dp(8), 0, 0);
        micBtn = new Button(this);
        micBtn.setText("🎙 按住说话（松手自动识别发送）");
        micBtn.setTextSize(14);
        micBtn.setAllCaps(false);
        micBtn.setTextColor(Color.WHITE);
        micBtn.setBackground(box(Color.rgb(70, 95, 82), 14));
        micBtn.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
                        toast("请先允许麦克风权限，再按住说话");
                        return true;
                    }
                    try {
                        asr.startRecording(this);
                        micBtn.setText("● 正在录音…松开结束并发送");
                        micBtn.setBackground(box(RED, 14));
                        statusTv.setText("正在听你说话…");
                    } catch (Exception ex) {
                        toast("无法录音：" + ex.getMessage());
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (asr.isRecording()) {
                        micBtn.setText("正在识别语音…");
                        micBtn.setBackground(box(JADE, 14));
                        statusTv.setText("正在把语音转成文字…");
                        asr.stopAndTranscribe(this, (ok, textOrError) -> {
                            micBtn.setText("🎙 按住说话（松手自动识别发送）");
                            micBtn.setBackground(box(Color.rgb(70, 95, 82), 14));
                            if (ok) {
                                inputEt.setText(textOrError);
                                sendCurrentText();
                            } else {
                                statusTv.setText(textOrError);
                                toast(textOrError);
                            }
                        });
                    }
                    return true;
            }
            return false;
        });
        micRow.addView(micBtn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        root.addView(micRow);

        setContentView(root);
    }

    private View space(int dpv) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(dpv), 1));
        return v;
    }

    private void refreshAutoReadBtn() {
        boolean on = cfg.getTtsAutoRead();
        autoReadBtn.setText(on ? "🔊 朗读开" : "🔇 朗读关");
        autoReadBtn.setBackground(box(on ? Color.rgb(214, 233, 220) : Color.rgb(225, 228, 224), 10));
        autoReadBtn.setTextColor(on ? JADE : Color.GRAY);
    }

    private void refreshSendBtn() {
        if (sendBtn != null) {
            sendBtn.setText(ai.isBusy() ? "停止" : "发送");
            sendBtn.setBackground(box(ai.isBusy() ? RED : JADE, 10));
        }
    }

    private void onSendOrStop() {
        if (ai.isBusy()) ai.cancelCurrent();
        else sendCurrentText();
    }

    private void sendCurrentText() {
        String text = inputEt.getText().toString().trim();
        if (text.isEmpty()) return;
        if (cfg.getLlmApiKey().trim().isEmpty()) {
            toast("还没填模型 API Key，先带你去设置页填写（Key 只存在本机加密存储）");
            startActivity(new Intent(this, AiSettingsActivity.class));
            return;
        }
        inputEt.setText("");
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(inputEt.getWindowToken(), 0);
        showHistory = true;
        ai.sendUserMessage(text);
        refreshSendBtn();
    }

    private void refreshMessages() {
        if (messagesBox == null) return;
        showHistory = true;
        messagesBox.removeAllViews();
        List<String[]> rows = ai.db.listRecentRows(80);
        if (rows.isEmpty()) {
            addSystemHint("和关银屏打个招呼吧！她会记住你告诉她的喜好和约定。\n小提示：长按桌面人物弹出的菜单里也能打开「聊天」，点桌面气泡可直接对话。");
        }
        for (String[] r : rows) appendMessageBubble(r[1], r[2], false);
        scrollBottom();
    }

    private void addSystemHint(String s) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(13);
        tv.setTextColor(Color.rgb(95, 110, 100));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(8), dp(10), dp(8), dp(10));
        messagesBox.addView(tv);
    }

    private void appendMessageBubble(String role, String content, boolean streamingNow) {
        boolean isUser = "user".equals(role);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(isUser ? Gravity.END : Gravity.START);
        row.setPadding(0, dp(4), 0, dp(4));

        TextView tv = new TextView(this);
        tv.setText(content);
        tv.setTextSize(15);
        tv.setTextColor(isUser ? Color.WHITE : INK);
        tv.setPadding(dp(12), dp(9), dp(12), dp(9));
        tv.setMaxWidth(dp(300));
        tv.setBackground(box(isUser ? JADE : Color.rgb(240, 239, 230), 14));
        row.addView(tv);
        if (streamingNow && !isUser) streamingView = tv;
        messagesBox.addView(row);
        scrollBottom();
    }

    private void scrollBottom() {
        chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void showMemoryDialog() {
        List<String[]> items = ai.db.listMemories(100);
        if (items.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("关银屏的记忆库（0 条）")
                    .setMessage("还没有长期记忆。聊天时告诉主公你的喜好、生日、约定，她会自动记在心里。")
                    .setPositiveButton("知道了", null).show();
            return;
        }
        String[] labels = new String[items.size()];
        for (int i = 0; i < items.size(); i++) labels[i] = items.get(i)[1];
        new AlertDialog.Builder(this).setTitle("关银屏的记忆库（" + items.size() + " 条）")
                .setItems(labels, (d, which) -> new AlertDialog.Builder(this)
                        .setTitle("删除这条记忆？")
                        .setMessage(labels[which])
                        .setPositiveButton("删除", (dd, ww) -> { ai.db.deleteMemory(Long.parseLong(items.get(which)[0])); statusTv.setText("记忆 " + ai.db.countMemories() + " 条"); toast("已删除"); })
                        .setNegativeButton("取消", null).show())
                .setPositiveButton("关闭", null).show();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
