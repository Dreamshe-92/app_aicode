package com.gyp.desktop.pet;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

public class PreviewStage extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path path = new Path();
    private Bitmap[] skins;
    private int skin = 0;
    private int mode = 0;
    private int alphaPct = 100;
    private long effectStart = -1;
    private String effect = "pat";
    private String bubble = "点我一下，看看三小姐的反应。";
    private final String[] tapLines = {
        "嘿嘿，别挠痒痒，我可要反击啦！",
        "巾帼战阵，随时听候调遣！",
        "虎女安嫁犬子，我的志向可不止闺阁。",
        "主公今日辛苦啦，关妹替你守着屏幕。"
    };
    private int lineIdx = 0;

    public PreviewStage(Context c) { super(c); init(); }
    public PreviewStage(Context c, AttributeSet a) { super(c, a); init(); }

    private void init() {
        skins = new Bitmap[3];
        skins[0] = BitmapFactory.decodeResource(getResources(), R.drawable.pet_green);
        skins[1] = BitmapFactory.decodeResource(getResources(), R.drawable.pet_red);
        skins[2] = BitmapFactory.decodeResource(getResources(), R.drawable.official_card);
        setClickable(true);
        setOnClickListener(v -> {
            bubble = tapLines[(lineIdx++) % tapLines.length];
            effect("pat");
        });
        setContentDescription("关银屏立绘预览，点按可互动");
    }

    void updateConfig(int skin, int mode, int alphaPct) {
        this.skin = Math.max(0, Math.min(2, skin));
        this.mode = mode;
        this.alphaPct = alphaPct;
        invalidate();
    }

    void effect(String type) {
        effect = type;
        effectStart = SystemClock.elapsedRealtime();
        bubble = "attack".equals(type) ? "巾帼战阵——破！" : "嘿嘿，手感不错吧？";
        invalidate();
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void heart(Canvas c, float x, float y, float s) {
        p.setColor(Color.rgb(219, 51, 86));
        c.drawCircle(x - s * 0.28f, y - s * 0.12f, s * 0.3f, p);
        c.drawCircle(x + s * 0.28f, y - s * 0.12f, s * 0.3f, p);
        path.reset();
        path.moveTo(x - s * 0.55f, y);
        path.lineTo(x, y + s * 0.58f);
        path.lineTo(x + s * 0.55f, y);
        path.close();
        c.drawPath(path, p);
    }

    private final Runnable loop = new Runnable() {
        @Override public void run() { invalidate(); postDelayed(this, 40); }
    };

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); removeCallbacks(loop); post(loop); }
    @Override protected void onDetachedFromWindow() { removeCallbacks(loop); super.onDetachedFromWindow(); }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        float w = getWidth(), h = getHeight();
        long now = SystemClock.elapsedRealtime();

        // Dark ink-sage stage with subtle grid lines and round moon seal
        r.set(0, 0, w, h);
        p.setShader(new LinearGradient(0, 0, 0, h, Color.rgb(24, 42, 33), Color.rgb(39, 68, 53), Shader.TileMode.CLAMP));
        c.drawRoundRect(r, dp(22), dp(22), p);
        p.setShader(null);
        p.setStrokeWidth(1f);
        p.setColor(Color.argb(20, 176, 198, 179));
        for (float gx = dp(24); gx < w; gx += dp(36)) c.drawLine(gx, 0, gx, h, p);
        for (float gy = dp(24); gy < h; gy += dp(36)) c.drawLine(0, gy, w, gy, p);

        p.setColor(Color.argb(42, 176, 198, 179));
        c.drawCircle(w * 0.5f, h * 0.49f, dp(118), p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp(1.5f));
        p.setColor(Color.argb(90, 198, 168, 102));
        c.drawCircle(w * 0.5f, h * 0.49f, dp(128), p);
        p.setStyle(Paint.Style.FILL);

        tp.setTypeface(Typeface.create("serif", Typeface.BOLD));
        tp.setTextSize(dp(74));
        tp.setColor(Color.argb(18, 240, 238, 224));
        tp.setTextAlign(Paint.Align.CENTER);
        c.drawText("巾帼", w * 0.5f, h * 0.64f, tp);

        // Top meta badge
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTextSize(dp(11));
        tp.setTypeface(Typeface.create("sans", Typeface.BOLD));
        p.setColor(Color.argb(46, 247, 248, 242));
        r.set(dp(16), dp(14), dp(170), dp(40));
        c.drawRoundRect(r, dp(13), dp(13), p);
        tp.setColor(Color.rgb(222, 235, 224));
        String skinTag = skin == 0 ? "竹青 Q 版 · LIVE" : (skin == 1 ? "丹枫 Q 版 · LIVE" : "官方原画 · LIVE");
        c.drawText(skinTag, dp(26), dp(31), tp);

        // Bubble card
        p.setColor(Color.rgb(247, 246, 239));
        r.set(dp(14), dp(50), Math.min(w - dp(14), dp(280)), dp(96));
        c.drawRoundRect(r, dp(13), dp(13), p);
        tp.setColor(Color.rgb(24, 40, 33));
        tp.setTextSize(dp(12));
        tp.setTypeface(Typeface.create("sans", Typeface.NORMAL));
        c.drawText(bubble, dp(26), dp(78), tp);

        float bounce = (float) Math.sin(now / (mode == 2 ? 1400.0 : 720.0));
        float sx = 1f + bounce * 0.025f, sy = 1f - bounce * 0.025f;
        float py = -Math.abs(bounce) * dp(4);
        float rot = 0f;
        long ep = now - effectStart;
        if (ep >= 0 && ep < 750) {
            float t = ep / 750f;
            py -= (float) Math.sin(t * Math.PI) * dp(22);
            rot = (float) Math.sin(t * Math.PI * 4) * (effect.equals("attack") ? 12f : 6f) * (1 - t);
        }

        float bottom = h - dp(26);
        float size = dp(skin == 2 ? 238 : 254);
        float dw = skin == 2 ? size * 0.69f : size;
        float dh = size;
        float cx = w * 0.5f;
        p.setColor(Color.argb(70, 5, 16, 10));
        r.set(cx - dw * 0.3f, bottom - dp(10), cx + dw * 0.3f, bottom + dp(2));
        c.drawOval(r, p);

        c.save();
        c.translate(cx, bottom);
        c.scale(sx, sy);
        c.rotate(rot);
        r.set(-dw / 2f, -dh, dw / 2f, 0);
        p.setAlpha((int) (alphaPct * 2.55f));
        c.drawBitmap(skins[skin], null, r, p);
        p.setAlpha(255);
        c.restore();

        if (ep >= 0 && ep < 750) {
            float t = ep / 750f;
            if (effect.equals("attack")) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(9 * (1 - t) + 2));
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setColor(Color.argb((int) (230 * (1 - t)), 219, 51, 86));
                r.set(cx - dp(120), bottom - dp(210), cx + dp(120), bottom - dp(10));
                c.drawArc(r, -170 + t * 130, 110, false, p);
                p.setStyle(Paint.Style.FILL);
            } else {
                for (int i = 0; i < 7; i++) {
                    float a = (float) (i / 7.0 * Math.PI * 2);
                    float dist = dp(50 + t * 80);
                    heart(c, cx + (float) Math.cos(a) * dist, bottom - dp(125) + (float) Math.sin(a) * dist, dp(10 * (1 - t)));
                }
            }
        }

        tp.setTextAlign(Paint.Align.RIGHT);
        tp.setTextSize(dp(11));
        tp.setColor(Color.rgb(194, 213, 199));
        c.drawText("点按互动 · 长按菜单 · 双击收纳", w - dp(16), h - dp(12), tp);
        tp.setTextAlign(Paint.Align.LEFT);
    }
}
