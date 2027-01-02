package com.gyp.desktop.pet;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int JADE = Color.rgb(45, 106, 79);
    private static final int INK = Color.rgb(24, 40, 33);
    private static final int LIGHT = Color.rgb(219, 228, 218);
    private static final int SELECTED_RED = Color.rgb(166, 40, 62);

    private PetState state;
    private PreviewStage preview;
    private TextView permStatus, sizeValue, alphaValue, archiveStats;
    private Button primaryBtn, engineModeBtn, spritePackBtn;
    private static final int REQ_IMPORT_SPRITE = 31;
    private LinearLayout[] skinBoxes;
    private Button[] modeBtns, rmBtns;
    private boolean awaitingPermission = false;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable syncSettingsTask = this::sendOverlayRefresh;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // The shared app window background is transparent for the Service overlay; keep the settings UI opaque.
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.rgb(233, 239, 232)));
        state = new PetState(this);
        if (Build.VERSION.SDK_INT >= 26) getWindow().getDecorView().setSystemUiVisibility(android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        getWindow().setStatusBarColor(Color.rgb(233, 239, 232));
        getWindow().setNavigationBarColor(Color.rgb(233, 239, 232));
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (archiveStats != null) archiveStats.setText("当前默契 Lv." + state.getLevel() + "「" + state.getTitle() + "」  ·  好感 " + state.getAffection() + " · 饱食 " + state.getFullness() + " · 体力 " + state.getEnergy());
                ui.postDelayed(this, 3000L);
            }
        }, 3000L);
        setContentView(R.layout.activity_main);
        bindViews();
        bindActions();
        refreshAll();
    }

    @Override protected void onResume() {
        super.onResume();
        boolean granted = Settings.canDrawOverlays(this);
        if (awaitingPermission && granted) {
            awaitingPermission = false;
            startPetService();
            toast("悬浮权限已开启，关银屏已登场！");
        }
        refreshAll();
    }

    private void bindViews() {
        permStatus = findViewById(R.id.perm_status);
        preview = findViewById(R.id.preview_stage);
        sizeValue = findViewById(R.id.size_value);
        alphaValue = findViewById(R.id.alpha_value);
        archiveStats = findViewById(R.id.archive_stats);
        primaryBtn = findViewById(R.id.primary_btn);
        engineModeBtn = findViewById(R.id.engine_mode_btn);
        spritePackBtn = findViewById(R.id.sprite_pack_btn);
        skinBoxes = new LinearLayout[]{findViewById(R.id.skin_0), findViewById(R.id.skin_1), findViewById(R.id.skin_2)};
        modeBtns = new Button[]{findViewById(R.id.mode_0), findViewById(R.id.mode_1), findViewById(R.id.mode_2)};
        rmBtns = new Button[]{findViewById(R.id.rm_0), findViewById(R.id.rm_1), findViewById(R.id.rm_2), findViewById(R.id.rm_3)};
    }

    private void bindActions() {
        primaryBtn.setOnClickListener(v -> onPrimarySummon());
        engineModeBtn.setOnClickListener(v -> {
            state.setSpritePack(state.getSpritePack() >= 0 ? -1 : 0);
            refreshAll();
            sendOverlayRefresh();
            toast(state.getSpritePack() >= 0 ? "已切换到 Codex 序列帧引擎" : "已切回关银屏立绘模式");
        });
        spritePackBtn.setOnClickListener(v -> {
            int next = PetState.nextSpritePackId(state.getSpritePack(), state.hasImportedSprite());
            state.setSpritePack(next);
            refreshAll();
            sendOverlayRefresh();
        });
        findViewById(R.id.import_sprite_btn).setOnClickListener(v -> {
            try {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/zip");
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                startActivityForResult(intent, REQ_IMPORT_SPRITE);
            } catch (Exception e) {
                toast("无法打开文件选择器：" + e.getMessage());
            }
        });
        findViewById(R.id.stop_btn).setOnClickListener(v -> {
            if (PetService.isRunning) startService(new Intent(this, PetService.class).setAction(PetService.ACTION_STOP));
            ui.postDelayed(this::refreshAll, 400);
            toast("已收回悬浮桌宠");
        });
        findViewById(R.id.hero_gy_btn).setOnClickListener(v -> { int c = state.getSpritePack(); selectHeroPack(c == 11 ? 12 : (c == 12 ? 11 : 11)); });
        findViewById(R.id.hero_gj_btn).setOnClickListener(v -> { int c = state.getSpritePack(); selectHeroPack(c == 13 ? 14 : (c == 14 ? 13 : 13)); });
        findViewById(R.id.hero_wy_btn).setOnClickListener(v -> { int c = state.getSpritePack(); selectHeroPack(c == 15 ? 16 : (c == 16 ? 15 : 15)); });
        findViewById(R.id.hero_form_btn).setOnClickListener(v -> {
            int c = state.getSpritePack();
            int n = (c == 11 || c == 12) ? (c == 11 ? 12 : 11) : (c == 13 || c == 14) ? (c == 13 ? 14 : 13) : (c == 15 || c == 16) ? (c == 15 ? 16 : 15) : 12;
            selectHeroPack(n);
        });
        findViewById(R.id.hero_home_btn).setOnClickListener(v -> selectHeroPack(9));
        findViewById(R.id.ai_chat_btn).setOnClickListener(v -> startActivity(new Intent(this, ChatActivity.class)));
        findViewById(R.id.ai_settings_btn).setOnClickListener(v -> startActivity(new Intent(this, AiSettingsActivity.class)));
        findViewById(R.id.l2d_mode_btn).setOnClickListener(v -> {
            state.setSpritePack(PetState.nextModelModeId(state.getSpritePack()));
            refreshAll();
            sendOverlayRefresh();
            int pk = state.getSpritePack();
            toast(pk == 9 ? "已切换到 Live2D 骨骼关银屏" : (pk == 10 ? "已切换到 3D 立体关银屏（立体旋转、点触动作）" : "已切回序列帧关银屏"));
        });
        findViewById(R.id.ai_test_tts_btn).setOnClickListener(v -> {
            TtsEngine.get(this).speak("主公，关银屏在此！枪缨所指，便是方向！");
            toast("正在调用本地语音朗读…");
        });
        findViewById(R.id.test_btn).setOnClickListener(v -> {
            if (!PetService.isRunning) toast("请先召唤关银屏到桌面，再测试提醒");
            else { sendService(PetService.ACTION_TEST_REMINDER); toast("提醒已触发，请查看桌面气泡"); }
        });
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            skinBoxes[i].setOnClickListener(v -> {
                state.setSkin(idx);
                refreshSkins();
                preview.updateConfig(state.getSkin(), state.getMode(), state.getAlphaPct());
                preview.effect("pat");
                sendOverlayRefresh();
            });
        }

        SeekBar sizeSeek = findViewById(R.id.size_seek);
        sizeSeek.setMax(120);
        sizeSeek.setProgress(state.getSizeScalePct() - 55);
        sizeSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                state.setSizeScalePct(progress + 55);
                sizeValue.setText(sizeLabelText());
                if (fromUser) scheduleSync();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) { sendOverlayRefresh(); }
        });
        android.view.View sizeReset = findViewById(R.id.size_reset_btn);
        if (sizeReset != null) sizeReset.setOnClickListener(v -> {
            state.setSizeScalePct(100);
            sizeSeek.setProgress(45);
            sizeValue.setText(sizeLabelText());
            sendOverlayRefresh();
        });

        SeekBar alphaSeek = findViewById(R.id.alpha_seek);
        alphaSeek.setMax(60);
        alphaSeek.setProgress(state.getAlphaPct() - 40);
        alphaSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                state.setAlphaPct(progress + 40);
                alphaValue.setText("立绘不透明度 · 当前 " + state.getAlphaPct() + "%");
                preview.updateConfig(state.getSkin(), state.getMode(), state.getAlphaPct());
                if (fromUser) scheduleSync();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) { sendOverlayRefresh(); }
        });

        for (int i = 0; i < 3; i++) {
            final int m = i;
            modeBtns[i].setOnClickListener(v -> {
                state.setMode(m);
                refreshModes();
                preview.updateConfig(state.getSkin(), state.getMode(), state.getAlphaPct());
                preview.effect("pat");
                sendOverlayRefresh();
            });
        }
        int[] mins = {0, 30, 45, 60};
        for (int i = 0; i < 4; i++) {
            final int min = mins[i];
            rmBtns[i].setOnClickListener(v -> {
                state.setReminderMin(min);
                refreshReminders();
                toast(min == 0 ? "已关闭定时提醒" : "已开启每 " + min + " 分钟喝水提醒");
            });
        }

        findViewById(R.id.source_btn).setOnClickListener(v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://stzb.163.com/herolist/100072.html"))); }
            catch (ActivityNotFoundException e) { toast("未找到可用浏览器"); }
        });
        findViewById(R.id.help_btn).setOnClickListener(v -> new AlertDialog.Builder(this)
            .setTitle("操作与故障排查")
            .setMessage("【桌面手势】\n· 序列帧模式下：角色按真实多帧图集播放，状态菜单可播放挥手、跳跃、工作、审阅、失败、等待与十六方向转圈\n· 立绘模式下：轻点人物轮换摸头、挥手、点头、跳跃、跳舞、转圈、摇头、鞠躬、欢呼、伸懒腰、演武等动作\n· 单指拖动：移动位置\n· 长按人物：展开 15 格菜单（前 12 格动作养成 + 聊天 / AI设置 / Live2D切换），轻点桌面气泡可直接打开聊天\n· 双击人物：收成边缘小头像，再点小头像即可展开\n\n【找不到桌宠了？】\n下拉通知栏，找到“关银屏桌宠 · 正在守护桌面”的通知，可直接点「展开桌宠」「解锁拖动」或「收回桌宠」。\n\n【锁屏或后台后消失】\n通常是系统限制了后台运行。请按本页第 03 步允许后台活动，并回到本 App 再点一次召唤。")
            .setPositiveButton("知道了", null)
            .show());
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_IMPORT_SPRITE || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        try {
            importSpriteZip(data.getData());
        } catch (Exception e) {
            toast("导入失败：" + e.getMessage());
        }
    }

    private byte[] readAll(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n, total = 0;
        while ((n = in.read(buf)) != -1) {
            total += n;
            if (total > maxBytes) throw new IOException("宠物包文件过大");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private byte[] zipEntry(Map<String, byte[]> entries, String wanted) {
        if (wanted == null) return null;
        if (entries.containsKey(wanted)) return entries.get(wanted);
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            String name = e.getKey().replace('\\', '/');
            if (name.endsWith("/" + wanted)) return e.getValue();
        }
        return null;
    }

    private void importSpriteZip(Uri uri) throws Exception {
        Map<String, byte[]> entries = new HashMap<>();
        try (InputStream raw = getContentResolver().openInputStream(uri);
             ZipInputStream zip = new ZipInputStream(raw)) {
            ZipEntry entry;
            int count = 0;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                if (++count > 40) throw new IOException("ZIP 内文件数量异常");
                if (!entry.getName().endsWith("pet.json") && !entry.getName().endsWith(".webp") && !entry.getName().endsWith(".png")) continue;
                entries.put(entry.getName(), readAll(zip, 32 * 1024 * 1024));
            }
        }
        byte[] manifestBytes = zipEntry(entries, "pet.json");
        if (manifestBytes == null) throw new IOException("ZIP 中没有 pet.json");
        JSONObject json = new JSONObject(new String(manifestBytes, StandardCharsets.UTF_8));
        String spritePath = json.optString("spritesheetPath", "spritesheet.webp");
        byte[] spriteBytes = zipEntry(entries, spritePath);
        if (spriteBytes == null) spriteBytes = zipEntry(entries, "spritesheet.webp");
        if (spriteBytes == null) throw new IOException("找不到 spritesheet 图集");
        Bitmap check = BitmapFactory.decodeByteArray(spriteBytes, 0, spriteBytes.length);
        if (check == null || check.getWidth() != 1536 || (check.getHeight() != 1872 && check.getHeight() != 2288)) {
            throw new IOException("图集尺寸必须是 1536×1872（V1）或 1536×2288（V2）");
        }
        check.recycle();
        File dest = new File(getFilesDir(), "imported-sprite.webp");
        try (FileOutputStream out = new FileOutputStream(dest)) {
            out.write(spriteBytes);
            out.getFD().sync();
        }
        String name = json.optString("displayName", "导入宠物");
        state.sp.edit().putString("sprite_pack_name", name).apply();
        state.setSpritePack(2);
        refreshAll();
        if (!PetService.isRunning && Settings.canDrawOverlays(this)) startPetService();
        else sendOverlayRefresh();
        toast("已导入并切换到「" + name + "」序列帧");
    }

    private void onPrimarySummon() {
        if (Settings.canDrawOverlays(this)) {
            startPetService();
        } else {
            awaitingPermission = true;
            new AlertDialog.Builder(this)
                .setTitle("第一步：允许悬浮在其他应用上层")
                .setMessage("接下来会跳到系统权限页，请在列表中找到「关银屏桌宠」，打开「允许显示在其他应用上层」。返回本 App 后会自动召唤她到桌面。")
                .setPositiveButton("去开启权限", (d, which) -> openOverlaySettings())
                .setNegativeButton("暂不", (d, which) -> awaitingPermission = false)
                .show();
        }
    }

    private void openOverlaySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
        } catch (ActivityNotFoundException e) {
            try { startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)); }
            catch (Exception ex) { toast("请在系统设置中手动开启「显示在其他应用上层」"); }
        }
    }

    private void selectHeroPack(int pack) {
        state.setSpritePack(pack);
        refreshAll();
        if (android.provider.Settings.canDrawOverlays(this)) {
            if (!PetService.isRunning) startPetService();
            else sendOverlayRefresh();
        }
    }

    private void startPetService() {
        Intent i = new Intent(this, PetService.class).setAction(PetService.ACTION_START).setPackage(getPackageName());
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
            ui.postDelayed(this::refreshAll, 700);
        } catch (Exception e) {
            toast("启动失败：" + e.getMessage());
        }
    }

    private void sendService(String action) {
        Intent i = new Intent(this, PetService.class).setAction(action).setPackage(getPackageName());
        try { startService(i); } catch (Exception ignored) {}
    }

    private void sendOverlayRefresh() { if (PetService.isRunning) sendService(PetService.ACTION_REFRESH); }
    private void scheduleSync() { ui.removeCallbacks(syncSettingsTask); ui.postDelayed(syncSettingsTask, 100L); }

    private GradientDrawable shape(int color, float radius, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        if (strokeColor != 0) g.setStroke(dp(1.5f), strokeColor);
        return g;
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private String sizeLabelText() {
        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        android.view.WindowManager wm = (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm != null) wm.getDefaultDisplay().getRealMetrics(dm);
        int boxDp = state.adaptivePetDp(dm.widthPixels, dm.heightPixels, dm.density);
        float minSideDp = Math.min(dm.widthPixels, dm.heightPixels) / dm.density;
        String kind = minSideDp >= 600f ? (dm.widthPixels > dm.heightPixels ? "平板横屏" : "平板竖屏")
                                        : (dm.widthPixels > dm.heightPixels ? "手机横屏" : "手机竖屏");
        return "尺寸 · 自适应微调 " + state.getSizeScalePct() + "%（当前" + kind + "，角色框约 " + boxDp + " dp）";
    }

    private void refreshAll() {
        boolean granted = Settings.canDrawOverlays(this);
        permStatus.setText(granted
            ? (PetService.isRunning ? "● 悬浮权限已就绪 · 关银屏正在守护桌面（可从通知栏快速收回）" : "● 悬浮权限已就绪 · 点击下方按钮即可召唤到桌面")
            : "○ 尚未开启悬浮窗权限 · 点击召唤按钮按提示授权即可");
        permStatus.setBackground(shape(granted ? Color.rgb(214, 233, 220) : Color.rgb(248, 230, 233), 12, granted ? 0 : Color.rgb(233, 174, 184)));
        boolean sprite = state.getSpritePack() >= 0;
        engineModeBtn.setText(sprite ? "当前：序列帧（切回立绘）" : "当前：立绘（切到序列帧）");
        String packName = state.packDisplayName(state.getSpritePack());
        spritePackBtn.setText("角色：" + packName + "（切换）");
        spritePackBtn.setEnabled(sprite);
        primaryBtn.setText(granted ? (PetService.isRunning ? "刷新并更新桌面悬浮窗" : "召唤关银屏到桌面") : "开启悬浮权限并召唤");
        primaryBtn.setBackground(shape(JADE, 16, 0));
        sizeValue.setText(sizeLabelText());
        alphaValue.setText("立绘不透明度 · 当前 " + state.getAlphaPct() + "%");
        android.widget.Button l2dBtn = findViewById(R.id.l2d_mode_btn);
        if (l2dBtn != null) l2dBtn.setText(state.getSpritePack() == 9 ? "当前：Live2D 骨骼形象（点击切到 3D 立体版）" : (PetService.is3dPackId(state.getSpritePack()) ? "当前：3D 立体形象（点击切换）" : "当前：序列帧/立绘形象（点击切到 Live2D）"));
        android.widget.Button fbtn = findViewById(R.id.hero_form_btn);
        if (fbtn != null) {
            int pk = state.getSpritePack();
            String form = (pk == 11 || pk == 13 || pk == 15) ? "骨骼精模" : ((pk == 12 || pk == 14 || pk == 16) ? "3D 立体" : "非武将小队");
            fbtn.setText("当前形态：" + form + "（点击切换 骨骼 ↔ 3D）");
        }
        preview.updateConfig(state.getSkin(), state.getMode(), state.getSkin() >= 0 ? state.getAlphaPct() : 100);
        refreshSkins();
        refreshModes();
        refreshReminders();
        archiveStats.setText("当前默契 Lv." + state.getLevel() + "「" + state.getTitle() + "」  ·  好感 " + state.getAffection() + " · 饱食 " + state.getFullness() + " · 体力 " + state.getEnergy());
    }

    private void refreshSkins() {
        int cur = state.getSkin();
        for (int i = 0; i < skinBoxes.length; i++) {
            skinBoxes[i].setBackground(shape(i == cur ? Color.rgb(231, 242, 233) : Color.rgb(247, 248, 242), 16, i == cur ? SELECTED_RED : Color.rgb(207, 218, 209)));
        }
    }

    private void refreshModes() {
        int cur = state.getMode();
        for (int i = 0; i < modeBtns.length; i++) {
            boolean on = i == cur;
            modeBtns[i].setBackground(shape(on ? JADE : LIGHT, 13, 0));
            modeBtns[i].setTextColor(on ? Color.WHITE : INK);
        }
    }

    private void refreshReminders() {
        int[] mins = {0, 30, 45, 60};
        for (int i = 0; i < rmBtns.length; i++) {
            boolean on = mins[i] == state.getReminderMin();
            rmBtns[i].setBackground(shape(on ? JADE : LIGHT, 13, 0));
            rmBtns[i].setTextColor(on ? Color.WHITE : INK);
        }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
