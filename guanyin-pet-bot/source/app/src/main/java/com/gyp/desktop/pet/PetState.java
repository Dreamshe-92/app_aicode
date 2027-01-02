package com.gyp.desktop.pet;

import android.content.Context;
import android.content.SharedPreferences;

final class PetState {
    static final String PREFS = "pet_prefs";
    static final int MODE_GUARD = 0;
    static final int MODE_ROAM = 1;
    static final int MODE_SLEEP = 2;

    final SharedPreferences sp;
    private final Context appContext;

    PetState(Context context) {
        sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        appContext = context.getApplicationContext();
        tick();
    }

    synchronized void tick() {
        long now = System.currentTimeMillis();
        long last = sp.getLong("last_tick", now);
        float mins = Math.max(0f, Math.min(240f, (now - last) / 60000f));
        if (mins > 0.01f) {
            int mode = getMode();
            int energy = getInt("energy", 92);
            int fullness = getInt("fullness", 86);
            energy = clamp(Math.round(energy + mins * (mode == MODE_SLEEP ? 2.2f : 0.45f)), 0, 100);
            fullness = clamp(Math.round(fullness - mins * 0.12f), 0, 100);
            sp.edit().putInt("energy", energy).putInt("fullness", fullness).putLong("last_tick", now).apply();
        }
    }

    private int getInt(String key, int fallback) {
        return sp.getInt(key, fallback);
    }

    static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    int getAffection() { tick(); return getInt("affection", 12); }
    int getFullness() { tick(); return getInt("fullness", 86); }
    int getEnergy() { tick(); return getInt("energy", 92); }
    int getSkin() { return getInt("skin", 0); }
    // Sprite packs: -1 = legacy Guanyin illustration, 0 = Boba, 1 = Pixel Panda, 2 = imported pack, 3 = Guanyin frame pack.
    int getSpritePack() { return getInt("sprite_pack", 0); }
    void setSpritePack(int pack) { sp.edit().putInt("sprite_pack", pack).apply(); }

    boolean hasImportedSprite() {
        return new java.io.File(appContext.getFilesDir(), "imported-sprite.webp").isFile();
    }

    String packDisplayName(int pack) {
        if (pack == 0) return "Boba 水獭";
        if (pack == 1) return "Pixel Panda 熊猫";
        if (pack == 3) return "关银屏 · 墨金 A";
        if (pack == 4) return "关银屏 · 英气 B";
        if (pack == 5) return "关银屏 · 经典 Q";
        if (pack == 9) return "关银屏 · Live2D 骨骼版";
        if (pack == 10) return "关银屏 · 3D 立体版";
        if (pack == 11) return "关羽赤兔 · 骨骼精模";
        if (pack == 12) return "关羽赤兔 · 3D 立体";
        if (pack == 13) return "郭嘉 · 骨骼精模";
        if (pack == 14) return "郭嘉 · 3D 立体";
        if (pack == 15) return "王异 · 骨骼精模";
        if (pack == 16) return "王异 · 3D 立体";
        if (pack == -1) return "旧立绘模式";
        String custom = sp.getString("sprite_pack_name", "导入宠物");
        return custom == null ? "导入宠物" : custom;
    }

    static int nextModelModeId(int cur) { return cur == 9 ? 10 : (cur == 10 ? 3 : 9); }

    static int nextSpritePackId(int cur, boolean hasImport) {
        switch (cur) {
            case 0: return 1;
            case 1: return 3;
            case 3: return 4;
            case 4: return 5;
            case 5: return hasImport ? 2 : 9;
            case 9: return 10;
            case 10: return 11;
            case 11: return 12;
            case 12: return 13;
            case 13: return 14;
            case 14: return 15;
            case 15: return 16;
            case 16: return 0;
            case 2: return 9;
            default: return 0;
        }
    }
    int getSizeDp() { return clamp(getInt("size_dp", 240), 160, 380); }
    int getSizeScalePct() { return clamp(getInt("size_scale_pct", 100), 55, 175); }
    void setSizeScalePct(int v) { sp.edit().putInt("size_scale_pct", clamp(v, 55, 175)).apply(); }

    /** Adaptive pet box dp from logical screen size (dp) and user's relative scale (100 = default). */
    static int adaptiveBoxDp(float swDp, float shDp, int scalePct) {
        float minSide = Math.min(swDp, shDp);
        boolean tablet = minSide >= 600f;
        boolean landscape = swDp > shDp;
        float raw;
        if (tablet && landscape) raw = shDp * 0.265f;
        else if (tablet) raw = shDp * 0.205f;
        else if (landscape) raw = shDp * 0.38f;
        else raw = shDp * 0.215f;
        float scaled = raw * (scalePct / 100f);
        int lo = tablet ? 120 : 85;
        int hi = tablet ? 360 : 270;
        return clamp(Math.round(scaled), lo, hi);
    }
    int getAlphaPct() { return clamp(getInt("alpha_pct", 100), 40, 100); }
    int getMode() { return clamp(getInt("mode", MODE_GUARD), 0, 2); }
    int getReminderMin() { return getInt("reminder_min", 45); }
    boolean getTouchLock() { return sp.getBoolean("touch_lock", false); }

    int addAffection(int delta) {
        int next = clamp(getAffection() + delta, 0, 9999);
        sp.edit().putInt("affection", next).apply();
        return next;
    }

    boolean feed() {
        tick();
        int full = clamp(getFullness() + 14, 0, 100);
        sp.edit().putInt("fullness", full).putInt("energy", clamp(getEnergy() + 4, 0, 100)).apply();
        addAffection(2);
        return true;
    }

    boolean train() {
        tick();
        if (getEnergy() < 15) return false;
        sp.edit().putInt("energy", getEnergy() - 12).apply();
        addAffection(4);
        return true;
    }

    void setMode(int mode) { sp.edit().putInt("mode", mode).apply(); }
    void setSkin(int skin) { sp.edit().putInt("skin", ((skin % 3) + 3) % 3).apply(); }
    void setSizeDp(int v) { sp.edit().putInt("size_dp", clamp(v, 160, 380)).apply(); }

    int adaptivePetDp(int screenWpx, int screenHpx, float density) {
        float swDp = screenWpx / Math.max(0.5f, density);
        float shDp = screenHpx / Math.max(0.5f, density);
        return adaptiveBoxDp(swDp, shDp, getSizeScalePct());
    }
    void setAlphaPct(int v) { sp.edit().putInt("alpha_pct", clamp(v, 40, 100)).apply(); }
    void setReminderMin(int v) { sp.edit().putInt("reminder_min", v).putLong("next_reminder_at", System.currentTimeMillis() + Math.max(1, v) * 60000L).apply(); }
    void setTouchLock(boolean v) { sp.edit().putBoolean("touch_lock", v).apply(); }

    int getLevel() { return 1 + getAffection() / 30; }

    String getTitle() {
        int lv = getLevel();
        if (lv >= 12) return "莫逆之交";
        if (lv >= 8) return "心有灵犀";
        if (lv >= 5) return "巾帼挚友";
        if (lv >= 3) return "并肩校尉";
        return "初识关妹";
    }

    String moodLine() {
        if (getFullness() < 25) return "肚中空空……有桂花糕吗？";
        if (getEnergy() < 20) return "有点乏了，让关妹歇一会儿吧。";
        return "状态正好，随时听候调遣！";
    }
}
