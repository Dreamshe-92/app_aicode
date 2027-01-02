package com.gyp.desktop.pet;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class PetService extends Service {
    public static volatile boolean isRunning = false;
    static final String ACTION_START = "com.gyp.desktop.pet.START";
    static final String ACTION_STOP = "com.gyp.desktop.pet.STOP";
    static final String ACTION_REFRESH = "com.gyp.desktop.pet.REFRESH";
    static final String ACTION_TOGGLE_LOCK = "com.gyp.desktop.pet.TOGGLE_LOCK";
    static final String ACTION_TOGGLE_COLLAPSE = "com.gyp.desktop.pet.TOGGLE_COLLAPSE";
    static final String ACTION_TEST_REMINDER = "com.gyp.desktop.pet.TEST_REMINDER";
    private static final String CHANNEL_ID = "guanyinping_pet_channel";
    private static final int NOTIF_ID = 10072;

    private WindowManager wm;
    private FrameLayout overlayRoot;
    private Live2DGLView live2dView;
    private Pet3DGLView pet3dView;
    private int loaded3dPackId = -1;
    private int last3DL = -1, last3DT = -1, last3DSize = -1;
    private BonePetView boneView;
    private int loadedBonePackId = -1;
    private int lastBoL = -1, lastBoT = -1, lastBoSize = -1;
    private static PetService sInstance;
    private int lastL2L = -1, lastL2T = -1, lastL2Size = -1;

    public interface AiBridge {
        void onAiBubble(String text, long ms);
        void onAiThinking();
        void onAiAction(String type);
    }

    public static AiBridge getAiBridge() {
        PetService inst = sInstance;
        return inst != null ? inst.aiBridge : null;
    }

    private final AiBridge aiBridge = new AiBridge() {
        @Override public void onAiBubble(String text, long ms) {
            handler.post(() -> { if (petView != null) petView.showBubble(text, ms); });
        }
        @Override public void onAiThinking() {
            handler.post(() -> { if (petView != null) petView.showBubble("唔……让本小姐想一想！", 9000); });
        }
        @Override public void onAiAction(String type) {
            handler.post(() -> {
                if (petView == null) return;
                petView.triggerEffect(type == null ? "wave" : type);
                if (live2dView != null) live2dView.playAction(type == null ? "wave" : type);
                if (pet3dView != null) pet3dView.playAction(type == null ? "wave" : type);
            });
        }
    };

    void openExternalActivity(Class<?> cls) {
        try {
            Intent i = new Intent(this, cls);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "打开页面失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    boolean live2dActive() {
        return state != null && state.getSpritePack() == 9;
    }

    void toggleLive2DMode() {
        state.setSpritePack(PetState.nextModelModeId(state.getSpritePack()));
        applySettings();
    }

    static boolean is3dPackId(int p) {
        return p == 10 || p == 12 || p == 14 || p == 16;
    }

    static boolean isHero2dPackId(int p) {
        return p == 11 || p == 13 || p == 15;
    }

    boolean boneRigActive() {
        return state != null && isHero2dPackId(state.getSpritePack());
    }

    static String boneRigAssetDir(int p) {
        if (p == 13) return "bonerig/guojia";
        if (p == 15) return "bonerig/wangyi";
        return "bonerig/guanyu";
    }

    static int hero2dDrawableRes(int p) {
        if (p == 11) return R.drawable.hero_guanyu_red_2d;
        if (p == 13) return R.drawable.hero_guojia_2d;
        return R.drawable.hero_wangyi_2d;
    }

    static String model3dAssetPath(int p) {
        if (p == 12) return "model3d/guanyu_red.glb";
        if (p == 14) return "model3d/guojia.glb";
        if (p == 16) return "model3d/wangyi.glb";
        return "model3d/guanyin3d.glb";
    }

    static float model3dBaseYaw(int p) {
        return -90f;
    }

    boolean model3dActive() {
        return state != null && is3dPackId(state.getSpritePack());
    }

    void sync3DView() {
        if (overlayRoot == null) return;
        int curPack = state.getSpritePack();
        boolean want = model3dActive() && !collapsed;
        if (pet3dView != null && (!want || loaded3dPackId != curPack)) {
            final Pet3DGLView v = pet3dView;
            pet3dView = null;
            loaded3dPackId = -1;
            overlayRoot.removeView(v);
            v.releaseSafely();
            last3DL = -1; last3DT = -1; last3DSize = -1;
        }
        if (want && pet3dView == null) {
            final int targetPack = curPack;
            pet3dView = new Pet3DGLView(this, model3dAssetPath(targetPack), model3dBaseYaw(targetPack), new Pet3DGLView.Callback() {
                @Override public float onGetMouthLevel() { return TtsEngine.get(PetService.this).currentMouthLevel(); }
                @Override public void on3DReady() {
                    handler.post(() -> { if (petView != null) petView.showBubble(state.packDisplayName(targetPack) + "登场！点我做动作～", 4200); });
                }
                @Override public void on3DFailed(String error) {
                    handler.post(() -> {
                        Toast.makeText(PetService.this, "3D 加载失败，已切回序列帧：" + error, Toast.LENGTH_LONG).show();
                        state.setSpritePack(3);
                        applySettings();
                    });
                }
            });
            loaded3dPackId = targetPack;
            overlayRoot.addView(pet3dView, 0, new FrameLayout.LayoutParams(dp(180), dp(180), Gravity.TOP | Gravity.LEFT));
        }
        sync3DRect();
    }

    void sync3DRect() {
        if (pet3dView == null || petView == null) return;
        int size = petBoxPx();
        int petBottom = petView.getHeight() - dp(3);
        if (petBottom <= 0) petBottom = size + dp(62);
        int l = Math.round(petView.getWidth() / 2f - size / 2f);
        int t = petBottom - size;
        if (l == last3DL && t == last3DT && size == last3DSize) return;
        last3DL = l; last3DT = t; last3DSize = size;
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.LEFT);
        flp.leftMargin = l;
        flp.topMargin = t;
        pet3dView.setLayoutParams(flp);
    }

    void syncLive2DView() {
        if (overlayRoot == null) return;
        boolean want = live2dActive() && !collapsed;
        if (!want && live2dView != null) {
            final Live2DGLView v = live2dView;
            live2dView = null;
            overlayRoot.removeView(v);
            v.releaseSafely();
            lastL2L = -1; lastL2T = -1; lastL2Size = -1;
        } else if (want && live2dView == null) {
            live2dView = new Live2DGLView(this, new Live2DGLView.Callback() {
                @Override public float onGetMouthLevel() { return TtsEngine.get(PetService.this).currentMouthLevel(); }
                @Override public void onLive2DReady() {
                    handler.post(() -> { if (petView != null) petView.showBubble("Live2D 关银屏登场！会呼吸眨眼，说话嘴也会动～", 4500); });
                }
                @Override public void onLive2DFailed(String error) {
                    handler.post(() -> {
                        Toast.makeText(PetService.this, "Live2D 加载失败，已切回序列帧：" + error, Toast.LENGTH_LONG).show();
                        state.setSpritePack(3);
                        applySettings();
                    });
                }
            });
            overlayRoot.addView(live2dView, 0, new FrameLayout.LayoutParams(dp(180), dp(180), Gravity.TOP | Gravity.LEFT));
        }
        syncLive2DRect();
    }

    void syncLive2DRect() {
        if (live2dView == null || petView == null) return;
        int size = petBoxPx();
        int petBottom = petView.getHeight() - dp(3);
        if (petBottom <= 0) petBottom = size + dp(62);
        int l = Math.round(petView.getWidth() / 2f - size / 2f);
        int t = petBottom - size;
        if (l == lastL2L && t == lastL2T && size == lastL2Size) return;
        lastL2L = l; lastL2T = t; lastL2Size = size;
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.LEFT);
        flp.leftMargin = l;
        flp.topMargin = t;
        live2dView.setLayoutParams(flp);
    }

    void syncBoneView() {
        if (overlayRoot == null || state == null) return;
        int curPack = state.getSpritePack();
        boolean want = boneRigActive() && !collapsed;
        if (boneView != null && (!want || loadedBonePackId != curPack)) {
            final BonePetView v = boneView;
            boneView = null;
            loadedBonePackId = -1;
            overlayRoot.removeView(v);
            v.releaseSafely();
            lastBoL = -1; lastBoT = -1; lastBoSize = -1;
        }
        if (want && boneView == null) {
            final int targetPack = curPack;
            try {
                boneView = new BonePetView(this, boneRigAssetDir(targetPack), new BonePetView.Callback() {
                    @Override public float onGetMouthLevel() {
                        return TtsEngine.get(PetService.this).currentMouthLevel();
                    }
                    @Override public void onBoneReady() {
                        handler.post(() -> {
                            if (petView != null && state.getSpritePack() == targetPack) {
                                petView.showBubble(state.packDisplayName(targetPack) + "：关节独立驱动，点我试试！", 3600);
                            }
                        });
                    }
                    @Override public void onBoneFailed(final String error) {
                        handler.post(() -> {
                            Toast.makeText(PetService.this, "骨骼模型加载失败，已切回 3D：" + error, Toast.LENGTH_LONG).show();
                            state.setSpritePack(targetPack + 1);
                            applySettings();
                        });
                    }
                });
                loadedBonePackId = targetPack;
                overlayRoot.addView(boneView, 0, new FrameLayout.LayoutParams(dp(180), dp(180), Gravity.TOP | Gravity.LEFT));
            } catch (Exception e) {
                boneView = null;
                loadedBonePackId = -1;
                android.util.Log.e("PetService", "create bone view failed", e);
            }
        }
        syncBoneRect();
    }

    void syncBoneRect() {
        if (boneView == null || petView == null) return;
        int size = petBoxPx();
        int petBottom = petView.getHeight() - dp(3);
        if (petBottom <= 0) petBottom = size + dp(62);
        int l = Math.round(petView.getWidth() / 2f - size / 2f);
        int t = petBottom - size;
        if (l == lastBoL && t == lastBoT && size == lastBoSize) return;
        lastBoL = l; lastBoT = t; lastBoSize = size;
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.LEFT);
        flp.leftMargin = l;
        flp.topMargin = t;
        boneView.setLayoutParams(flp);
    }

    private WindowManager.LayoutParams lp;
    private WindowManager.LayoutParams hitLp;
    private View hitView;
    private PetView petView;
    private PetState state;
    private Bitmap greenBmp, redBmp, cardBmp;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean collapsed = false;
    private boolean menuOpen = false;
    private boolean touchLocked = false;
    private boolean roamingDirRight = false;
    private float roamDirection = 1f;
    private long lastFrameMs = 0;
    private long nextAmbientPetalMs = 0;
    private long nextReminderAt = 0;
    private int lastReminderMinutes = -1;
    private final Random random = new Random();

    private final BroadcastReceiver settingsReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (action == null) return;
            if (ACTION_REFRESH.equals(action)) {
                applySettings();
            } else if (ACTION_TOGGLE_LOCK.equals(action)) {
                toggleTouchLock();
            } else if (ACTION_TOGGLE_COLLAPSE.equals(action)) {
                toggleCollapse();
            } else if (ACTION_TEST_REMINDER.equals(action)) {
                triggerReminder(true);
            }
        }
    };

    private final Runnable reminderLoop = new Runnable() {
        @Override public void run() {
            if (petView == null) return;
            long now = System.currentTimeMillis();
            int minutes = state.getReminderMin();
            if (minutes != lastReminderMinutes || nextReminderAt == 0) {
                lastReminderMinutes = minutes;
                nextReminderAt = minutes > 0 ? now + minutes * 60000L : Long.MAX_VALUE;
            }
            if (nextReminderAt == 0) {
                nextReminderAt = minutes > 0 ? now + minutes * 60000L : Long.MAX_VALUE;
            }
            if (minutes > 0 && now >= nextReminderAt) {
                triggerReminder(false);
            }
            handler.postDelayed(this, 30000L);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        isRunning = true;
        sInstance = this;
        state = new PetState(this);
        try { AiController.get(this); } catch (Exception ignored) {}
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        greenBmp = BitmapFactory.decodeResource(getResources(), R.drawable.pet_green);
        redBmp = BitmapFactory.decodeResource(getResources(), R.drawable.pet_red);
        cardBmp = BitmapFactory.decodeResource(getResources(), R.drawable.official_card);
        createChannel();
        ensureForeground();
        int rm = state.getReminderMin();
        nextReminderAt = rm > 0 ? System.currentTimeMillis() + rm * 60000L : Long.MAX_VALUE;
        handler.postDelayed(reminderLoop, 30000L);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        ensureForeground();
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!android.provider.Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先开启“显示在其他应用上层”权限", Toast.LENGTH_LONG).show();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (petView == null) {
            addOverlay();
        } else {
            if (ACTION_TOGGLE_LOCK.equals(action)) toggleTouchLock();
            else if (ACTION_TOGGLE_COLLAPSE.equals(action)) toggleCollapse();
            else if (ACTION_TEST_REMINDER.equals(action)) triggerReminder(true);
            else applySettings();
        }
        return START_STICKY;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "关银屏悬浮桌宠", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("用于保持桌宠悬浮窗在后台运行，可随时收回或解锁");
            ch.setShowBadge(false);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.createNotificationChannel(ch);
        }
    }

    private PendingIntent servicePi(String action, int req) {
        Intent i = new Intent(this, PetService.class).setAction(action).setPackage(getPackageName());
        int fl = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) fl |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(this, req, i, fl);
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        int fl = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) fl |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, fl);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL_ID) : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_notify)
            .setContentTitle("关银屏桌宠 · " + (touchLocked ? "已锁定防误触" : "正在守护桌面"))
            .setContentText("默契 Lv." + state.getLevel() + " · 点按可收回或锁定桌宠")
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE);
        b.addAction(0, collapsed ? "展开桌宠" : "贴边收纳", servicePi(ACTION_TOGGLE_COLLAPSE, 1));
        b.addAction(0, touchLocked ? "解锁拖动" : "锁定位置", servicePi(ACTION_TOGGLE_LOCK, 2));
        b.addAction(0, "收回桌宠", servicePi(ACTION_STOP, 3));
        return b.build();
    }

    private void ensureForeground() {
        Notification n = buildNotification();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private void refreshNotification() { ensureForeground(); }

    private void addOverlay() {
        overlayRoot = new FrameLayout(this);
        overlayRoot.setBackgroundColor(Color.TRANSPARENT);
        petView = new PetView(this);
        petView.setBackgroundColor(Color.TRANSPARENT);
        overlayRoot.addView(petView, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        touchLocked = state.getTouchLock();
        int type = Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE;
        lp = new WindowManager.LayoutParams(type, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        updateSizeOnly();
        updateTouchFlag();
        int[] bounds = screenSize();
        if (state.sp.getInt("pos_x", -1) >= 0) {
            lp.x = state.sp.getInt("pos_x", bounds[0] / 2);
            lp.y = state.sp.getInt("pos_y", bounds[1] - lp.height - dp(80));
        } else {
            lp.x = bounds[0] - lp.width - dp(18);
            lp.y = bounds[1] - lp.height - dp(110);
        }
        clampPosition();
        try {
            syncLive2DView();
            sync3DView(); syncBoneView();
            wm.addView(overlayRoot, lp);
            // Separate compact touch window (like dsh-pet-mobile): only this invisible window receives touches.
            hitLp = new WindowManager.LayoutParams(type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
            hitLp.gravity = Gravity.TOP | Gravity.LEFT;
            hitLp.format = PixelFormat.TRANSLUCENT;
            hitView = new View(this) {
                @Override public boolean onTouchEvent(MotionEvent e) {
                    return petView != null && petView.handleTouch(e);
                }
            };
            hitView.setBackgroundColor(Color.TRANSPARENT);
            syncHitWindow(true);
            wm.addView(hitView, hitLp);
            petView.showBubble("三小姐在此，听候差遣！", 4200);
            petView.startLoop();
            IntentFilter f = new IntentFilter();
            f.addAction(ACTION_REFRESH);
            f.addAction(ACTION_TOGGLE_LOCK);
            f.addAction(ACTION_TOGGLE_COLLAPSE);
            f.addAction(ACTION_TEST_REMINDER);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(settingsReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(settingsReceiver, f);
            }
        } catch (Exception e) {
            Toast.makeText(this, "悬浮窗创建失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
            stopSelf();
        }
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private boolean spriteMode() { return state.getSpritePack() >= 0; }

    private String importedSpritePath() {
        return new File(getFilesDir(), "imported-sprite.webp").getAbsolutePath();
    }

    private String spritePackName(int pack) {
        return state.packDisplayName(pack);
    }

    private int nextSpritePack() {
        return PetState.nextSpritePackId(state.getSpritePack(), new File(importedSpritePath()).isFile());
    }

    private int[] screenSize() {
        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        return new int[]{dm.widthPixels, dm.heightPixels};
    }

    private void clampPosition() {
        int[] s = screenSize();
        int minY = dp(24);
        lp.x = Math.max(0, Math.min(Math.max(0, s[0] - lp.width), lp.x));
        lp.y = Math.max(minY, Math.min(Math.max(minY, s[1] - lp.height - dp(16)), lp.y));
    }

    private boolean bubbleVisibleNow() {
        return petView != null && petView.hasVisibleBubble();
    }

    private float currentPetBoxDp() {
        int[] s = screenSize();
        float density = getResources().getDisplayMetrics().density;
        return state != null ? state.adaptivePetDp(s[0], s[1], density) : 200f;
    }

    private int petBoxPx() {
        return Math.round(currentPetBoxDp() * getResources().getDisplayMetrics().density);
    }

    private void updateSizeOnly() {
        int p = petBoxPx();
        if (collapsed) {
            lp.width = dp(70);
            lp.height = dp(70);
        } else if (menuOpen) {
            lp.width = Math.max(p, dp(300));
            lp.height = p + dp(294);
        } else if (bubbleVisibleNow()) {
            // Bubble card keeps a readable minimum width; character itself stays at adaptive p.
            lp.width = Math.max(p, dp(210));
            lp.height = p + dp(65);
        } else {
            // Tight square window around the character so transparent areas never cover desktop icons.
            lp.width = p;
            lp.height = p + dp(3);
        }
        if (lp.width == 0) lp.width = p;
        if (lp.height == 0) lp.height = p + dp(68);
    }

    private void updateTouchFlag() {
        // The picture window never takes touches; all touch input lives on the compact hitView window.
        lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
    }

    void syncHitWindow(boolean force) {
        if (petView == null || hitLp == null || lp == null) return;
        android.graphics.Rect local = petView.computeHitBoundsLocal();
        int nx = lp.x + local.left;
        int ny = lp.y + local.top;
        int nw = Math.max(1, local.width());
        int nh = Math.max(1, local.height());
        if (menuOpen && !collapsed) {
            // Keep the menu card and the pet body in one continuous touchable area.
            int mx1 = lp.x + dp(2), mx2 = lp.x + lp.width - dp(2);
            int my1 = lp.y, my2 = lp.y + dp(226);
            nx = Math.min(nx, mx1);
            ny = Math.min(ny, my1);
            nw = Math.max(nx + nw, mx2) - nx;
            nh = Math.max(ny + nh, my2) - ny;
        } else if (bubbleVisibleNow() && !collapsed) {
            int bx1 = lp.x + dp(3), bx2 = lp.x + lp.width - dp(3), by1 = lp.y + dp(2), by2 = lp.y + dp(62);
            int rgt = Math.max(nx + nw, bx2);
            nx = Math.min(nx, bx1);
            ny = Math.min(ny, by1);
            nw = rgt - nx;
            nh = Math.max(ny + nh, by2) - ny;
        }
        int nflags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        if (touchLocked) nflags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        boolean changed = force || nx != hitLp.x || ny != hitLp.y || nw != hitLp.width || nh != hitLp.height || nflags != hitLp.flags;
        if (!changed) return;
        hitLp.x = nx; hitLp.y = ny; hitLp.width = nw; hitLp.height = nh;
        hitLp.flags = nflags;
        if (hitView != null) {
            try { wm.updateViewLayout(hitView, hitLp); } catch (Exception ignored) {}
        }
    }

    private void movePictureWindow() {
        try { wm.updateViewLayout(overlayRoot, lp); } catch (Exception ignored) {}
        syncHitWindow(false);
    }

    private void applyWindowMetrics(boolean resize) {
        if (petView == null || lp == null) return;
        if (resize) {
            int oldBottom = lp.y + lp.height;
            int oldCenterX = lp.x + lp.width / 2;
            updateSizeOnly();
            updateTouchFlag();
            lp.x = oldCenterX - lp.width / 2;
            lp.y = oldBottom - lp.height;
        }
        clampPosition();
        try { wm.updateViewLayout(overlayRoot, lp); } catch (Exception ignored) {}
        syncLive2DView();
        sync3DView(); syncBoneView();
        state.sp.edit().putInt("pos_x", lp.x).putInt("pos_y", lp.y).apply();
        petView.invalidate();
        syncHitWindow(true);
    }

    private long lastConfigCheckMs = 0L;
    private int lastScrW = 0, lastScrH = 0;
    private float lastDensity = 0f;

    @Override public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (petView != null && lp != null) {
            int[] sc = screenSize();
            applyConfigWindow(sc);
        }
    }

    private void applyConfigWindow(int[] sc) {
        lastScrW = sc[0]; lastScrH = sc[1];
        lastDensity = getResources().getDisplayMetrics().density;
        applyWindowMetrics(true);
    }

    private void checkScreenChange() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastConfigCheckMs < 500L) return;
        lastConfigCheckMs = now;
        int[] sc = screenSize();
        float d = getResources().getDisplayMetrics().density;
        if (sc[0] != lastScrW || sc[1] != lastScrH || Math.abs(d - lastDensity) > 0.01f) {
            lastScrW = sc[0]; lastScrH = sc[1]; lastDensity = d;
            if (petView != null && lp != null && lp.width > 0) applyWindowMetrics(true);
        }
    }

    private void applySettings() {
        if (petView == null) return;
        touchLocked = state.getTouchLock();
        applyWindowMetrics(true);
        petView.loadSkin();
        refreshNotification();
    }

    void setMenuOpen(boolean open) {
        if (collapsed) return;
        if (open && petView != null) petView.cancelPhysics();
        menuOpen = open;
        applyWindowMetrics(true);
    }

    void toggleCollapse() {
        if (petView == null) return;
        collapsed = !collapsed;
        menuOpen = false;
        applyWindowMetrics(true);
        petView.showBubble(collapsed ? "" : "又见面啦，主公！", 2800);
        refreshNotification();
    }

    void toggleTouchLock() {
        touchLocked = !touchLocked;
        state.setTouchLock(touchLocked);
        applyWindowMetrics(false);
        if (!touchLocked) petView.showBubble("已解锁，拖动我可以换位置哦。", 3200);
        refreshNotification();
        Toast.makeText(this, touchLocked ? "桌宠已锁定防误触，可在通知栏解锁" : "桌宠已解锁", Toast.LENGTH_SHORT).show();
    }

    void requestRoamStep(long dtMs) {
        if (state.getMode() != PetState.MODE_ROAM || collapsed || menuOpen || petView.dragging || petView.physicsActive || touchLocked) return;
        int[] s = screenSize();
        float speed = dp(34) * (dtMs / 1000f);
        int nextX = Math.round(lp.x + roamDirection * speed);
        if (nextX <= 0) { nextX = 0; roamDirection = 1; }
        if (nextX + lp.width >= s[0]) { nextX = s[0] - lp.width; roamDirection = -1; }
        lp.x = nextX;
        movePictureWindow();
    }

    void doFeed() {
        long now = System.currentTimeMillis();
        long last = state.sp.getLong("last_feed_at", 0);
        if (now - last < 2500) {
            petView.showBubble("桂花糕还没咽下去呢，慢慢来～", 2600);
            return;
        }
        state.sp.edit().putLong("last_feed_at", now).apply();
        state.feed();
        petView.triggerEffect("feed");
        petView.showBubble("唔，桂花糕香甜软糯！好感度+2、饱食+14", 3600);
        updateServiceStats();
    }

    void doTrain() {
        if (state.getMode() == PetState.MODE_SLEEP) state.setMode(PetState.MODE_GUARD);
        if (!state.train()) {
            petView.triggerEffect("pat");
            petView.showBubble("体力不足啦……先让关妹小憩片刻吧。", 3400);
            return;
        }
        petView.triggerEffect("attack");
        petView.showBubble(randomPick(new String[]{
            "巾帼战阵，破敌先锋！",
            "长枪所指，势不可挡！",
            "演武一合——这一枪可有锋芒？",
            "赤胆巾帼，何惧千军！"
        }), 3400);
        updateServiceStats();
    }

    void doCycleSkin() {
        if (spriteMode()) {
            int next = nextSpritePack();
            state.setSpritePack(next);
            petView.loadSkin();
            petView.triggerEffect("pat");
            petView.showBubble("序列帧角色换成「" + spritePackName(next) + "」", 3200);
            updateServiceStats();
            return;
        }
        int next = (state.getSkin() + 1) % 3;
        state.setSkin(next);
        petView.loadSkin();
        petView.triggerEffect("pat");
        String name = next == 0 ? "竹青Q版" : (next == 1 ? "丹枫Q版" : "官方经典原画");
        petView.showBubble("换上「" + name + "」形态啦！", 3200);
    }

    void doToggleSleep() {
        int mode = state.getMode() == PetState.MODE_SLEEP ? PetState.MODE_GUARD : PetState.MODE_SLEEP;
        state.setMode(mode);
        petView.triggerEffect(mode == PetState.MODE_GUARD ? "pat" : "sleep");
        petView.showBubble(mode == PetState.MODE_SLEEP ? "小憩片刻，莫要惊扰……" : "休整完毕，精神百倍！", 3200);
        updateServiceStats();
    }

    // Alias holder to avoid typo-prone constant lookup in compact call sites.
    private static final class Pet { static final int GUARD = PetState.MODE_GUARD; }

    private void updateServiceStats() {
        refreshNotification();
        state.sp.edit().putInt("pos_x", lp.x).putInt("pos_y", lp.y).apply();
        Intent b = new Intent("com.gyp.desktop.pet.STATE_CHANGED").setPackage(getPackageName());
        sendBroadcast(b);
    }

    private String randomPick(String[] arr) { return arr[random.nextInt(arr.length)]; }

    private void triggerReminder(boolean test) {
        int rm = state.getReminderMin();
        nextReminderAt = rm > 0 ? System.currentTimeMillis() + rm * 60000L : Long.MAX_VALUE;
        if (collapsed) {
            collapsed = false;
            applyWindowMetrics(true);
        }
        petView.triggerEffect("heart");
        petView.showBubble(test ? "喝水提醒测试成功！久坐之后记得起身活动一下。" : "主公，已经坐了好一会儿啦！喝口水、活动一下筋骨吧。", 7000);
        vibrate(new long[]{0, 180, 120, 180});
    }

    private void vibrate(long[] pattern) {
        Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        if (v == null || !v.hasVibrator()) return;
        try {
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(pattern, -1));
            else v.vibrate(pattern, -1);
        } catch (Exception ignored) {}
    }

    @Override public void onDestroy() {
        isRunning = false;
        sInstance = null;
        if (live2dView != null) {
            try { live2dView.releaseSafely(); } catch (Exception ignored) {}
            live2dView = null;
        }
        if (pet3dView != null) {
            try { pet3dView.releaseSafely(); } catch (Exception ignored) {}
            pet3dView = null;
        }
        if (boneView != null) {
            try { boneView.releaseSafely(); } catch (Exception ignored) {}
            boneView = null;
        }
        handler.removeCallbacksAndMessages(null);
        if (hitView != null) {
            try { wm.removeView(hitView); } catch (Exception ignored) {}
            hitView = null;
        }
        if (petView != null) {
            petView.stopLoop();
            try { wm.removeView(overlayRoot != null ? overlayRoot : petView); } catch (Exception ignored) {}
            petView = null;
        }
        try { unregisterReceiver(settingsReceiver); } catch (Exception ignored) {}
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private static final class Particle {
        float x, y, vx, vy, size, age, life;
        int color;
        int kind;
    }

    private final class PetView extends View {
        final int COL_INK = Color.rgb(24, 40, 33);
        final int COL_JADE = Color.rgb(45, 106, 79);
        final int COL_PAPER = Color.rgb(247, 246, 239);
        final int COL_RED = Color.rgb(201, 44, 72);

        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint textP = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF rect = new RectF();
        final Path path = new Path();
        final Matrix matrix = new Matrix();
        final List<Particle> particles = new ArrayList<>();
        final Random rnd = new Random();

        Bitmap currentBmp;
        SpritePet sprite;
        boolean squareSkin = true;
        String bubble = "三小姐在此，听候差遣！";
        long bubbleUntil = 0;
        long effectStart = 0;
        String effectType = "";
        float facing = 1f;
        long lastTapMs = 0;
        boolean dragging = false;
        boolean longPressTriggered = false;
        float downRawX, downRawY, downLpX, downLpY;
        boolean physicsActive = false;
        float physVx = 0f, physVy = 0f;
        long physicsStartMs = 0L, lastPhysStepMs = 0L;
        float sq = 0f, sqVel = 0f, tiltCur = 0f;
        float velX = 0f, velY = 0f, lastMoveRawX = 0f, lastMoveRawY = 0f;
        long lastMoveTimeMs = 0L;
        String lastAmbientAnim = "";
        final Rect hitBoxTmp = new Rect();
        final Rect[] legacyBoxCache = new Rect[3];
        long nextIdleActionMs = SystemClock.elapsedRealtime() + 9000L;
        int tapActionIndex = 0;
        final String[] tapActions = {"pat", "wave", "nod", "jump", "dance", "spin", "shake", "bow", "celebrate", "stretch", "attack"};
        int touchSlop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        final Runnable longPressTask = () -> {
            if (!dragging && !touchLocked) {
                longPressTriggered = true;
                setMenuOpen(!menuOpen);
                showBubble(menuOpen ? "动作都在这里，点下面的按钮就行。" : bubble, 2600);
                vibrate(new long[]{0, 35});
            }
        };
        final Runnable singleTapTask = () -> handlePetTap();

        final Runnable frameTask = new Runnable() {
            @Override public void run() {
                long now = SystemClock.elapsedRealtime();
                long dt = lastFrameMs == 0 ? 33 : Math.min(80, now - lastFrameMs);
                lastFrameMs = now;
                float dtSec = dt / 1000f;
                float acc = -210f * sq - 13f * sqVel;
                sqVel += acc * dtSec;
                sq += sqVel * dtSec;
                sq = Math.max(-0.30f, Math.min(0.30f, sq));
                float targetTilt = physicsActive ? Math.max(-13f, Math.min(13f, -physVx / (dp(190)))) : 0f;
                tiltCur += (targetTilt - tiltCur) * Math.min(1f, dtSec * 12f);
                stepParticles(dtSec);
                checkScreenChange();
                PetService.this.syncLive2DRect();
                PetService.this.sync3DRect(); PetService.this.syncBoneRect();
                boolean exp = menuOpen || hasVisibleBubble();
                if (exp != lastWindowExpanded) {
                    lastWindowExpanded = exp;
                    applyWindowMetrics(true);
                }
                if (sprite != null) sprite.tick(now, baseSpriteAnimation());
                if (sprite == null && now >= nextAmbientPetalMs && !collapsed && state.getMode() != PetState.MODE_SLEEP) {
                    nextAmbientPetalMs = now + 2100 + rnd.nextInt(2200);
                    spawnAmbientLeaf();
                }
                if (!collapsed && !menuOpen && !dragging && !physicsActive && state.getMode() == PetState.MODE_GUARD
                        && now >= nextIdleActionMs) {
                    nextIdleActionMs = now + 8500L + rnd.nextInt(10500);
                    if (sprite != null) {
                        if (now >= sprite.holdUntil) triggerAmbientSprite(now);
                    } else if (!isEffectActive(now)) {
                        String[] idleActions = {"wave", "nod", "stretch", "pat", "shake", "bow"};
                        triggerEffect(idleActions[rnd.nextInt(idleActions.length)]);
                    }
                }
                if (physicsActive) stepPhysics();
                else if (state.getMode() == PetState.MODE_ROAM) requestRoamStep(dt);
                if (now - lastHitSyncMs > 110L) {
                    lastHitSyncMs = now;
                    syncHitWindow(false);
                }
                invalidate();
                postDelayed(this, 33L);
            }
        };

        PetView(Context c) {
            super(c);
            textP.setColor(COL_INK);
            textP.setTextSize(dp(14));
            textP.setTypeface(Typeface.create("sans", Typeface.NORMAL));
            setLayerType(View.LAYER_TYPE_NONE, null);
            loadSkin();
        }

        void loadSkin() {
            int pack = state.getSpritePack();
            sprite = null;
            if (pack == 9 || is3dPackId(pack)) {
                currentBmp = redBmp;
                squareSkin = true;
                PetService.this.syncLive2DView();
                PetService.this.sync3DView(); syncBoneView();
                syncHitWindow(true);
                invalidate();
                return;
            }
            if (isHero2dPackId(pack)) {
                currentBmp = BitmapFactory.decodeResource(getResources(), hero2dDrawableRes(pack));
                squareSkin = true;
                legacyBox = currentBmp != null ? computeBitmapAlphaBox(currentBmp) : null;
                PetService.this.syncLive2DView();
                PetService.this.sync3DView(); syncBoneView();
                syncHitWindow(true);
                invalidate();
                return;
            }
            if (pack >= 0) {
                Bitmap bmp = null;
                if (pack == 0) bmp = BitmapFactory.decodeResource(getResources(), R.drawable.codex_boba);
                else if (pack == 1) bmp = BitmapFactory.decodeResource(getResources(), R.drawable.codex_panda);
                else if (pack == 3) bmp = BitmapFactory.decodeResource(getResources(), R.drawable.codex_guanyin_a);
                else if (pack == 4) bmp = BitmapFactory.decodeResource(getResources(), R.drawable.codex_guanyin_b);
                else if (pack == 5) bmp = BitmapFactory.decodeResource(getResources(), R.drawable.codex_guanyin);
                else bmp = BitmapFactory.decodeFile(importedSpritePath());
                if (bmp != null && bmp.getWidth() == 1536 && (bmp.getHeight() == 1872 || bmp.getHeight() == 2288)) {
                    sprite = new SpritePet(bmp);
                    sprite.play("waving", SystemClock.elapsedRealtime(), 1100L);
                } else {
                    state.setSpritePack(0);
                    loadSkin();
                    return;
                }
            }
            int skin = state.getSkin();
            currentBmp = skin == 1 ? redBmp : (skin == 2 ? cardBmp : greenBmp);
            squareSkin = skin != 2;
            if (sprite == null) {
                if (legacyBoxCache[skin] == null) legacyBoxCache[skin] = computeBitmapAlphaBox(currentBmp);
                legacyBox = legacyBoxCache[skin];
            }
            PetService.this.syncLive2DView();
                PetService.this.sync3DView(); syncBoneView();
            syncHitWindow(true);
            invalidate();
        }

        Rect legacyBox = null;

        private Rect computeBitmapAlphaBox(Bitmap bmp) {
            if (bmp == null) return null;
            int w = bmp.getWidth(), h = bmp.getHeight();
            int[] px = new int[w * h];
            bmp.getPixels(px, 0, w, 0, 0, w, h);
            int minX = w, minY = h, maxX = -1, maxY = -1;
            for (int y = 0; y < h; y++) {
                int line = y * w;
                for (int x = 0; x < w; x++) {
                    if (((px[line + x] >>> 24) & 0xff) > 32) {
                        if (x < minX) minX = x;
                        if (x > maxX) maxX = x;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                }
            }
            return maxX > minX ? new Rect(minX, minY, maxX + 1, maxY + 1) : new Rect(0, 0, w, h);
        }

        private float petAreaBottom() {
            return getHeight() - dp(3);
        }

        private final Rect hitResultTmp = new Rect();
        private final Rect frameBoxTmp = new Rect();

        android.graphics.Rect computeHitBoundsLocal() {
            float menuH = menuOpen ? dp(226) : 0f;
            float bubbleTop = menuOpen ? menuH + dp(4) : dp(2);
            float bubbleH = dp(58);
            float petTop = bubbleTop + bubbleH + dp(2);
            float petBottom = petAreaBottom();
            float petSize = petBoxPx();
            float centerX = getWidth() / 2f;
            float pad = dp(8);
            if (collapsed) {
                hitResultTmp.set(0, 0, getWidth(), getHeight());
                return hitResultTmp;
            }
            if (live2dActive() || model3dActive() || boneRigActive()) {
                float l = centerX - petSize * 0.44f, r = centerX + petSize * 0.44f;
                float t = petBottom - petSize * 0.92f, b = petBottom - dp(2);
                int il = Math.max(0, Math.round(l)), it = Math.max(0, Math.round(t));
                hitResultTmp.set(il, it, Math.min(getWidth(), Math.round(r)), Math.min(getHeight(), Math.round(b)));
                return hitResultTmp;
            }
            if (sprite != null) {
                float spriteH = petSize * 0.94f;
                float spriteW = spriteH * (SpritePet.CELL_W / (float) SpritePet.CELL_H);
                float dstL = centerX - spriteW / 2f, dstT = petBottom - spriteH;
                sprite.currentFrameBox(frameBoxTmp, SystemClock.elapsedRealtime());
                float l = dstL + frameBoxTmp.left / (float) SpritePet.CELL_W * spriteW - pad;
                float r = dstL + frameBoxTmp.right / (float) SpritePet.CELL_W * spriteW + pad;
                float t = dstT + frameBoxTmp.top / (float) SpritePet.CELL_H * spriteH - pad;
                float b = dstT + frameBoxTmp.bottom / (float) SpritePet.CELL_H * spriteH + pad;
                int il = Math.max(0, Math.round(l)), it = Math.max(0, Math.round(t));
                int ir = Math.min(getWidth(), Math.round(r)), ib = Math.min(getHeight(), Math.round(b));
                hitResultTmp.set(il, it, Math.max(il + 1, ir), Math.max(it + 1, ib));
                return hitResultTmp;
            }
            if (currentBmp != null && legacyBox != null) {
                float drawH = petSize;
                float drawW = squareSkin ? drawH : drawH * 0.69f;
                float left = centerX - drawW / 2f, top = petBottom - drawH;
                float bw = currentBmp.getWidth(), bh = currentBmp.getHeight();
                float l = left + legacyBox.left / bw * drawW - pad;
                float r = left + legacyBox.right / bw * drawW + pad;
                float t = top + legacyBox.top / bh * drawH - pad;
                float b = top + legacyBox.bottom / bh * drawH + pad;
                int il = Math.max(0, Math.round(l)), it = Math.max(0, Math.round(t));
                int ir = Math.min(getWidth(), Math.round(r)), ib = Math.min(getHeight(), Math.round(b));
                hitResultTmp.set(il, it, Math.max(il + 1, ir), Math.max(it + 1, ib));
                return hitResultTmp;
            }
            hitResultTmp.set(0, 0, getWidth(), getHeight());
            return hitResultTmp;
        }

        private boolean inPetHitRect(float x, float y) {
            android.graphics.Rect r = computeHitBoundsLocal();
            return x >= r.left && x <= r.right && y >= r.top && y <= r.bottom;
        }

        void cancelPhysics() {
            physicsActive = false;
            physVx = physVy = 0f;
        }

        private void startThrow(float vx, float vy) {
            float maxS = dp(1350);
            float len = (float) Math.hypot(vx, vy);
            if (len < 1f) return;
            float capped = len / (float) Math.sqrt(1.0 + (len * len) / (maxS * maxS));
            physVx = vx / len * capped;
            physVy = vy / len * capped;
            physicsActive = true;
            physicsStartMs = lastPhysStepMs = SystemClock.elapsedRealtime();
            sq = Math.min(0.22f, 0.11f + capped / maxS * 0.11f);
            sqVel = 0f;
            if (sprite != null) sprite.play("jumping", SystemClock.elapsedRealtime(), 950L);
            if (rnd.nextInt(100) < 30) {
                showBubble(new String[]{"哇——飞起来啦！", "看我这招御风！", "慢点，要晕啦～", "接得住我吗？！"}[rnd.nextInt(4)], 2400);
            }
        }

        long lastHitSyncMs = 0L;

        private void stepPhysics() {
            long now = SystemClock.elapsedRealtime();
            float dtSec = Math.min(0.05f, Math.max(0.005f, (now - lastPhysStepMs) / 1000f));
            lastPhysStepMs = now;
            if (now - physicsStartMs > 6000L) {
                physicsActive = false;
                physVx = physVy = 0f;
                tiltCur = 0f;
                state.sp.edit().putInt("pos_x", lp.x).putInt("pos_y", lp.y).apply();
                return;
            }
            int[] s = screenSize();
            float minX = 0f, maxX = Math.max(0f, s[0] - lp.width);
            float minY = dp(24), maxY = Math.max(minY, s[1] - lp.height - dp(16));

            physVy += dp(1250) * dtSec;
            physVx *= (1f - 0.22f * dtSec);
            float nx = lp.x + physVx * dtSec;
            float ny = lp.y + physVy * dtSec;

            boolean hitWall = false;
            if (nx < minX) { nx = minX; physVx = -physVx * 0.58f; hitWall = true; }
            else if (nx > maxX) { nx = maxX; physVx = -physVx * 0.58f; hitWall = true; }
            if (hitWall && Math.abs(physVx) > dp(260)) {
                sq = Math.min(0.20f, Math.abs(physVx) / dp(8500f));
                sqVel = 0f;
            }

            boolean onFloor = false;
            if (ny >= maxY) {
                float impactVy = physVy;
                ny = maxY;
                physVy = -impactVy * 0.48f;
                physVx *= 0.74f;
                if (impactVy > dp(280)) {
                    float amt = Math.min(0.27f, impactVy / dp(6800f));
                    sq = -amt;
                    sqVel = 0f;
                    if (impactVy > dp(560)) spawnDust(impactVy / dp(1500f));
                    if (sprite != null && impactVy > dp(1100) && now - physicsStartMs > 650L) {
                        sprite.play(impactVy > dp(2100) ? "failed" : "jumping", now, 650L);
                    }
                }
                if (Math.abs(physVy) < dp(95)) {
                    physVy = 0f;
                    onFloor = true;
                    physVx *= (1f - Math.min(1f, 5f * dtSec));
                }
            }
            if (ny < minY) { ny = minY; physVy = Math.abs(physVy) * 0.5f; }

            lp.x = Math.round(nx);
            lp.y = Math.round(ny);
            if (onFloor && Math.abs(physVx) < dp(40)) {
                physicsActive = false;
                physVx = physVy = 0f;
                tiltCur = 0f;
                state.sp.edit().putInt("pos_x", lp.x).putInt("pos_y", lp.y).apply();
            }
            movePictureWindow();
        }

        private void spawnDust(float strength) {
            int count = Math.min(18, 7 + (int) (strength * 7f));
            float cx = getWidth() / 2f, baseY = getHeight() - dp(8);
            for (int i = 0; i < count; i++) {
                Particle pt = new Particle();
                float dir = i % 2 == 0 ? 1f : -1f;
                pt.x = cx + (rnd.nextFloat() - 0.5f) * dp(70);
                pt.y = baseY - rnd.nextFloat() * dp(10);
                pt.vx = dir * (dp(40) + rnd.nextFloat() * dp(95)) * Math.min(1.4f, 0.6f + strength * 0.5f);
                pt.vy = -(dp(25) + rnd.nextFloat() * dp(55));
                pt.size = dp(3) + rnd.nextFloat() * dp(4);
                pt.life = 0.38f + rnd.nextFloat() * 0.24f;
                pt.age = 0f;
                pt.kind = 0;
                pt.color = i % 3 == 0 ? Color.rgb(213, 196, 162) : Color.rgb(196, 190, 178);
                particles.add(pt);
            }
            if (particles.size() > 130) particles.subList(0, particles.size() - 130).clear();
        }

        private void triggerAmbientSprite(long now) {
            String[] pool = sprite.hasLookRows()
                ? new String[]{"waving", "jumping", "review", "running", "failed", "look-spin"}
                : new String[]{"waving", "jumping", "review", "running", "failed"};
            String anim = pool[rnd.nextInt(pool.length)];
            for (int i = 0; i < 4 && anim.equals(lastAmbientAnim); i++) anim = pool[rnd.nextInt(pool.length)];
            lastAmbientAnim = anim;
            if (rnd.nextInt(100) < 18) {
                // Pure spring stretch ("伸懒腰") on top of the current pose.
                sq = 0.15f;
                sqVel = 0f;
                if (rnd.nextInt(100) < 35) showBubble("伸个懒腰，筋骨舒展开啦。", 2400);
                return;
            }
            long hold = Math.min(1650L, SpritePet.effectHoldMs(anim));
            sprite.play(anim, now, hold);
            if (rnd.nextInt(100) < 22) {
                showBubble(new String[]{
                    "主公，我就活动一下～", "偷偷看一眼你在忙什么。", "长枪擦亮了，随时待命！",
                    "嘿嘿，今天也要加油呀！", "坐久了，起来伸伸腰。"
                }[rnd.nextInt(5)], 2500);
            }
        }

        String baseSpriteAnimation() {
            if (state.getMode() == PetState.MODE_ROAM) return roamDirection >= 0 ? "running-right" : "running-left";
            if (state.getMode() == PetState.MODE_SLEEP) return "waiting";
            return "idle";
        }

        void triggerSprite(String anim, String text, long textMs) {
            if (sprite == null) return;
            if ("look-spin".equals(anim) && !sprite.hasLookRows()) anim = "jumping";
            sprite.play(anim, SystemClock.elapsedRealtime(), SpritePet.effectHoldMs(anim));
            if (text != null && text.length() > 0) showBubble(text, textMs);
            invalidate();
        }

        void triggerSpriteLegacyEffect(String type) {
            String anim = SpritePet.effectToAnim(type);
            triggerSprite(anim, null, 0);
        }

        void startLoop() {
            lastFrameMs = 0;
            nextIdleActionMs = SystemClock.elapsedRealtime() + 7000L;
            removeCallbacks(frameTask);
            post(frameTask);
        }
        void stopLoop() { removeCallbacks(frameTask); removeCallbacks(longPressTask); removeCallbacks(singleTapTask); }

        void drawSpriteMouth(Canvas canvas, RectF dst, long now) {
            int pack = state.getSpritePack();
            if (pack != 3 && pack != 4 && pack != 5) return;
            if (!"idle".equals(sprite.current) && !"waiting".equals(sprite.current)) return;
            float level = TtsEngine.get(PetService.this).currentMouthLevel();
            if (level < 0.05f) return;
            float cx = pack == 3 ? 89f : (pack == 4 ? 101f : 91f);
            float cy = pack == 3 ? 76f : (pack == 4 ? 74f : 91f);
            float u = dst.width() / (float) SpritePet.CELL_W;
            float mx = dst.left + cx * u, my = dst.top + cy * u;
            int alpha = Math.round(255f * state.getAlphaPct() / 100f);
            Paint mp = new Paint(Paint.ANTI_ALIAS_FLAG);
            mp.setColor(Color.argb(alpha, 90, 36, 48));
            float openH = (1.2f + 2.4f * level) * u;
            canvas.drawOval(mx - 3.0f * u, my - openH * 0.7f, mx + 3.0f * u, my + openH, mp);
            mp.setColor(Color.argb(alpha, 62, 20, 30));
            canvas.drawOval(mx - 2.3f * u, my - openH * 0.5f, mx + 2.3f * u, my + openH * 0.85f, mp);
            if (level > 0.25f) {
                mp.setColor(Color.argb(alpha, 214, 110, 122));
                canvas.drawOval(mx - 1.3f * u, my + openH * 0.25f, mx + 1.3f * u, my + openH * 0.8f, mp);
            }
        }

        void showBubble(String s, long ms) {
            bubble = s;
            bubbleUntil = SystemClock.elapsedRealtime() + ms;
            if (!menuOpen && !collapsed) applyWindowMetrics(true);
            invalidate();
        }

        boolean hasVisibleBubble() {
            return bubble != null && bubble.length() > 0 && SystemClock.elapsedRealtime() < bubbleUntil;
        }

        boolean lastWindowExpanded = false;

        long effectDuration(String type) {
            if ("dance".equals(type)) return 3400L;
            if ("celebrate".equals(type)) return 2600L;
            if ("wave".equals(type) || "spin".equals(type) || "stretch".equals(type)) return 2000L;
            if ("jump".equals(type)) return 1800L;
            if ("nod".equals(type) || "shake".equals(type) || "bow".equals(type)) return 1500L;
            if ("attack".equals(type)) return 1200L;
            return 1000L;
        }

        boolean isEffectActive(long now) {
            long ep = now - effectStart;
            return effectType != null && effectType.length() > 0 && ep >= 0 && ep < effectDuration(effectType);
        }

        String actionLine(String type) {
            if ("wave".equals(type)) return "你好呀，主公！今天也要旗开得胜～";
            if ("nod".equals(type)) return "点头应下！交给三小姐吧。";
            if ("jump".equals(type)) return "看我纵身一跃——怎么样？";
            if ("dance".equals(type)) return "战阵起舞，也是关家的气势！";
            if ("spin".equals(type)) return "长枪轮转，看招！";
            if ("shake".equals(type)) return "不是不是，这个可不兴干呀。";
            if ("bow".equals(type)) return "承让啦！关银屏有礼了。";
            if ("celebrate".equals(type)) return "演武全胜！一起庆祝一下吧！";
            if ("stretch".equals(type)) return "伸个懒腰，筋骨都舒展开了。";
            if ("attack".equals(type)) return "巾帼战阵，破敌先锋！";
            return "嘿嘿，别挠痒痒，我可要反击啦！";
        }

        private void playAction(String type) {
            if (state.getMode() == PetState.MODE_SLEEP) state.setMode(PetState.MODE_GUARD);
            triggerEffect(type);
            showBubble(actionLine(type), 3200);
        }

        void triggerEffect(String type) {
            if (sprite != null) {
                triggerSpriteLegacyEffect(type);
                return;
            }
            effectType = type;
            effectStart = SystemClock.elapsedRealtime();
            if (live2dView != null) live2dView.playAction(type);
            if (pet3dView != null) pet3dView.playAction(type);
            if (boneView != null) boneView.playAction(type);
            boolean confetti = "celebrate".equals(type) || "dance".equals(type) || "spin".equals(type);
            boolean hearts = "pat".equals(type) || "wave".equals(type);
            int count = "celebrate".equals(type) ? 42 : (confetti || "attack".equals(type) ? 28 : 16);
            for (int i = 0; i < count; i++) {
                Particle pt = new Particle();
                pt.x = getWidth() * (0.35f + rnd.nextFloat() * 0.3f);
                pt.y = getHeight() * (0.48f + rnd.nextFloat() * 0.25f);
                double a = rnd.nextDouble() * Math.PI * 2;
                float sp = dp(50) + rnd.nextFloat() * dp(130);
                pt.vx = (float) Math.cos(a) * sp;
                pt.vy = (float) Math.sin(a) * sp - dp(35);
                pt.size = dp(4) + rnd.nextFloat() * dp(5);
                pt.life = 0.8f + rnd.nextFloat() * 0.9f;
                pt.color = confetti ? new int[]{Color.rgb(219, 64, 98), Color.rgb(235, 172, 55), COL_JADE}[i % 3]
                    : ("feed".equals(type) ? (i % 2 == 0 ? Color.rgb(235, 172, 55) : COL_RED)
                    : ("attack".equals(type) ? (i % 2 == 0 ? COL_RED : COL_JADE) : Color.rgb(219, 64, 98)));
                pt.kind = confetti ? 3 : (hearts ? 1 : 0);
                particles.add(pt);
            }
            if (particles.size() > 110) particles.subList(0, particles.size() - 110).clear();
            invalidate();
        }

        private void spawnAmbientLeaf() {
            Particle pt = new Particle();
            pt.x = rnd.nextFloat() * getWidth();
            pt.y = dp(70) + rnd.nextFloat() * dp(40);
            pt.vx = dp(12) + rnd.nextFloat() * dp(18);
            pt.vy = dp(22) + rnd.nextFloat() * dp(20);
            pt.size = dp(3) + rnd.nextFloat() * dp(3);
            pt.life = 3.2f;
            pt.color = state.getSkin() == 1 ? Color.rgb(205, 64, 78) : Color.rgb(77, 145, 102);
            pt.kind = 2;
            particles.add(pt);
        }

        private void stepParticles(float dt) {
            for (int i = particles.size() - 1; i >= 0; i--) {
                Particle pt = particles.get(i);
                pt.age += dt;
                pt.x += pt.vx * dt;
                pt.y += pt.vy * dt;
                if (pt.kind != 2) pt.vy += dp(120) * dt;
                if (pt.age >= pt.life) particles.remove(i);
            }
        }

        private void handlePetTap() {
            sqVel += 2.3f;
            nextIdleActionMs = SystemClock.elapsedRealtime() + 12000L;
            if (sprite != null) {
                if (state.getMode() == PetState.MODE_SLEEP) {
                    showBubble("唔……再睡五分钟，就五分钟嘛。", 2600);
                    triggerEffect("sleep");
                    return;
                }
                state.addAffection(1);
                String[] anims = {"waving", "jumping", "review", "running", "failed", "look-spin"};
                String anim = anims[tapActionIndex++ % anims.length];
                if ("look-spin".equals(anim) && !sprite.hasLookRows()) anim = "jumping";
                String line = "waving".equals(anim) ? "你好呀，在跟你打招呼呢！" :
                    ("jumping".equals(anim) ? "嘿，跳起来啦！" :
                    ("review".equals(anim) ? "让我认真看一看。" :
                    ("running".equals(anim) ? "忙碌模式启动，手脚快起来！" :
                    ("failed".equals(anim) ? "呜，刚刚那一下没弄好……" : "十六方向，转一圈给你看！"))));
                triggerSprite(anim, line, 3200);
                updateServiceStats();
                return;
            }
            if (state.getMode() == PetState.MODE_SLEEP) {
                showBubble("唔……再睡五分钟，就五分钟嘛。", 2600);
                triggerEffect("sleep");
                return;
            }
            int lvBefore = state.getLevel();
            state.addAffection(1);
            String action = tapActions[tapActionIndex++ % tapActions.length];
            triggerEffect(action);
            showBubble(actionLine(action), 3400);
            if (state.getLevel() > lvBefore) showBubble("太棒了！默契升至 Lv." + state.getLevel() + "「" + state.getTitle() + "」！", 4200);
            updateServiceStats();
        }

        private void handleMenuCell(int cell) {
            nextIdleActionMs = SystemClock.elapsedRealtime() + 12000L;
            if (sprite != null) {
                switch (cell) {
                    case 0: doFeed(); break;
                    case 1: doTrain(); break;
                    case 2: doCycleSkin(); break;
                    case 3: triggerSprite("waving", "挥挥小手，你好呀！", 3000); break;
                    case 4: triggerSprite("jumping", "跳跃！接住这一波～", 3000); break;
                    case 5: triggerSprite("running", "认真工作中，手脚忙起来！", 3000); break;
                    case 6: triggerSprite("review", "让我仔细审阅一下。", 3000); break;
                    case 7: triggerSprite("failed", "呜，动作演砸了……", 3000); break;
                    case 8: triggerSprite("waiting", "主公，我在等你下一步指示。", 3000); break;
                    case 9:
                        if (sprite.hasLookRows()) triggerSprite("look-spin", "十六个方向，看看周围！", 3000);
                        else triggerSprite("jumping", "活力满满，再跳一次！", 3000);
                        break;
                    case 10: doToggleSleep(); break;
                    case 11: stopSelf(); break;
                    case 12: setMenuOpen(false); openExternalActivity(ChatActivity.class); break;
                    case 13: setMenuOpen(false); openExternalActivity(AiSettingsActivity.class); break;
                    case 14: setMenuOpen(false); toggleLive2DMode(); break;
                    default: break;
                }
                return;
            }
            switch (cell) {
                case 0: doFeed(); break;
                case 1: doTrain(); break;
                case 2: doCycleSkin(); break;
                case 3: playAction("dance"); break;
                case 4: playAction("spin"); break;
                case 5: playAction("jump"); break;
                case 6: playAction("wave"); break;
                case 7: playAction("nod"); break;
                case 8: playAction("bow"); break;
                case 9: menuOpen = false; toggleCollapse(); break;
                case 10: doToggleSleep(); break;
                case 11: stopSelf(); break;
                case 12: setMenuOpen(false); openExternalActivity(ChatActivity.class); break;
                case 13: setMenuOpen(false); openExternalActivity(AiSettingsActivity.class); break;
                case 14: setMenuOpen(false); toggleLive2DMode(); break;
                default: break;
            }
        }

        boolean gestureActive = false;

        boolean handleTouch(MotionEvent e) {
            if (touchLocked) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    gestureActive = false;
                    float x = e.getRawX() - lp.x, y = e.getRawY() - lp.y;
                    boolean inMenu = menuOpen && y < dp(226);
                    boolean inPet = collapsed || inPetHitRect(x, y);
                    // Touches reaching hitView are already inside the compact touch window; accept down for body/menu.
                    downRawX = e.getRawX(); downRawY = e.getRawY();
                    downLpX = lp.x; downLpY = lp.y;
                    dragging = false;
                    longPressTriggered = false;
                    velX = velY = 0f;
                    lastMoveTimeMs = 0L;
                    gestureActive = true;
                    cancelPhysics();
                    if (inMenu || inPet) handler.postDelayed(longPressTask, 480L);
                    return true;
                }
                case MotionEvent.ACTION_MOVE: {
                    if (!gestureActive || longPressTriggered) return gestureActive;
                    float dx = e.getRawX() - downRawX;
                    float dy = e.getRawY() - downRawY;
                    if (!dragging && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                        if (menuOpen) return true; // Never fling the window while tapping menu cells.
                        dragging = true;
                        handler.removeCallbacks(longPressTask);
                        removeCallbacks(singleTapTask);
                        lastMoveRawX = e.getRawX(); lastMoveRawY = e.getRawY();
                        lastMoveTimeMs = SystemClock.uptimeMillis();
                        velX = velY = 0f;
                        sq = 0.07f;
                        sqVel = 0f;
                    }
                    if (dragging) {
                        long mNow = SystemClock.uptimeMillis();
                        long mDt = mNow - lastMoveTimeMs;
                        if (mDt >= 5L) {
                            float nvx = (e.getRawX() - lastMoveRawX) * 1000f / mDt;
                            float nvy = (e.getRawY() - lastMoveRawY) * 1000f / mDt;
                            velX = velX * 0.38f + nvx * 0.62f;
                            velY = velY * 0.38f + nvy * 0.62f;
                            lastMoveRawX = e.getRawX(); lastMoveRawY = e.getRawY();
                            lastMoveTimeMs = mNow;
                        }
                        lp.x = Math.round(downLpX + dx);
                        lp.y = Math.round(downLpY + dy);
                        clampPosition();
                        movePictureWindow();
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    if (!gestureActive) return false;
                    gestureActive = false;
                    handler.removeCallbacks(longPressTask);
                    if (dragging) {
                        dragging = false;
                        if (SystemClock.uptimeMillis() - lastMoveTimeMs > 90L) {
                            velX *= 0.12f; velY *= 0.12f;
                        }
                        state.sp.edit().putInt("pos_x", lp.x).putInt("pos_y", lp.y).apply();
                        if ((float) Math.hypot(velX, velY) > dp(150)) startThrow(velX, velY);
                        else { sq = -0.07f; sqVel = 0f; }
                        nextIdleActionMs = SystemClock.elapsedRealtime() + 11000L + rnd.nextInt(8000);
                        return true;
                    }
                    if (longPressTriggered) {
                        longPressTriggered = false;
                        return true;
                    }
                    float x = e.getRawX() - lp.x, y = e.getRawY() - lp.y;
                    long now = SystemClock.elapsedRealtime();
                    if (collapsed) {
                        toggleCollapse();
                    } else if (!menuOpen && y >= dp(2) && y <= dp(63) && hasVisibleBubble()) {
                        openExternalActivity(ChatActivity.class);
                    } else if (menuOpen && y < dp(226)) {
                        if (x >= getWidth() - dp(32) && y < dp(30)) {
                            setMenuOpen(false);
                        } else if (y >= dp(26) && x >= dp(6) && x <= getWidth() - dp(36)) {
                            float gridW = (getWidth() - dp(38)) / 3f;
                            int col = Math.min(2, Math.max(0, (int) ((x - dp(6)) / gridW)));
                            int row = Math.min(4, Math.max(0, (int) ((y - dp(26)) / dp(39))));
                            handleMenuCell(row * 3 + col);
                        }
                    } else if (now - lastTapMs < 300) {
                        lastTapMs = 0;
                        removeCallbacks(singleTapTask);
                        toggleCollapse();
                    } else {
                        lastTapMs = now;
                        removeCallbacks(singleTapTask);
                        postDelayed(singleTapTask, 260L);
                        if (menuOpen) setMenuOpen(false);
                    }
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    gestureActive = false;
                    dragging = false;
                    longPressTriggered = false;
                    cancelPhysics();
                    handler.removeCallbacks(longPressTask);
                    return true;
                default: return gestureActive;
            }
        }

        private List<String> wrapText(String s, float maxW, Paint paint) {
            List<String> lines = new ArrayList<>();
            String cur = "";
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (paint.measureText(cur + c) <= maxW || cur.length() == 0) cur += c;
                else { lines.add(cur); cur = String.valueOf(c); if (lines.size() == 2) break; }
            }
            if (lines.size() < 2 && cur.length() > 0) {
                int lastIdx = s.lastIndexOf(cur);
                if (lastIdx + cur.length() < s.length()) cur = cur.substring(0, Math.max(1, cur.length() - 1)) + "…";
                lines.add(cur);
            }
            if (lines.isEmpty()) lines.add("");
            return lines;
        }

        private void drawHeart(Canvas c, float cx, float cy, float size, int color) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(color);
            c.drawCircle(cx - size * 0.28f, cy - size * 0.15f, size * 0.3f, p);
            c.drawCircle(cx + size * 0.28f, cy - size * 0.15f, size * 0.3f, p);
            path.reset();
            path.moveTo(cx - size * 0.57f, cy - size * 0.05f);
            path.lineTo(cx, cy + size * 0.55f);
            path.lineTo(cx + size * 0.57f, cy - size * 0.05f);
            path.close();
            c.drawPath(path, p);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            // Clear the entire overlay surface so the Activity theme never paints a card behind the character.
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
            long now = SystemClock.elapsedRealtime();
            p.setStyle(Paint.Style.FILL);

            if (collapsed) {
                float r = getWidth() / 2f - dp(4);
                float cx = getWidth() / 2f, cy = getHeight() / 2f;
                p.setColor(Color.argb(55, 20, 35, 28));
                canvas.drawCircle(cx + dp(1), cy + dp(3), r + dp(1), p);
                p.setColor(COL_INK);
                canvas.drawCircle(cx, cy, r, p);
                p.setColor(Color.rgb(176, 198, 179));
                canvas.drawCircle(cx, cy, r - dp(3), p);
                canvas.save();
                path.reset();
                path.addCircle(cx, cy, r - dp(5), Path.Direction.CW);
                canvas.clipPath(path);
                RectF dst = new RectF(cx - r, cy - r * 0.8f, cx + r, cy + r * 1.2f);
                if (sprite != null) {
                    sprite.draw(canvas, dst, 100, now);
                } else {
                    Rect src = new Rect(currentBmp.getWidth() / 5, 20, currentBmp.getWidth() * 4 / 5, currentBmp.getHeight() / 2);
                    canvas.drawBitmap(currentBmp, src, dst, p);
                }
                canvas.restore();
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(2));
                p.setColor(Color.rgb(183, 143, 74));
                canvas.drawCircle(cx, cy, r - dp(2), p);
                p.setStyle(Paint.Style.FILL);
                return;
            }

            float menuH = menuOpen ? dp(226) : 0f;
            float bubbleTop = menuOpen ? menuH + dp(4) : dp(2);
            float bubbleH = dp(58);
            float petTop = bubbleTop + bubbleH + dp(2);
            float petBottom = getHeight() - dp(3);
            float petSize = petBoxPx();

            if (menuOpen) {
                rect.set(dp(2), 0, getWidth() - dp(2), menuH);
                p.setColor(COL_PAPER);
                p.setStyle(Paint.Style.FILL);
                canvas.drawRoundRect(rect, dp(16), dp(16), p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(1.2f));
                p.setColor(Color.rgb(45, 68, 56));
                canvas.drawRoundRect(rect, dp(16), dp(16), p);
                p.setStyle(Paint.Style.FILL);

                textP.setTextSize(dp(11));
                textP.setTypeface(Typeface.create("sans", Typeface.BOLD));
                textP.setColor(Color.rgb(120, 42, 55));
                textP.setTextAlign(Paint.Align.LEFT);
                canvas.drawText((sprite != null ? "序列帧宠物 · " : "关银屏 · ") + "快捷行动 (Lv." + state.getLevel() + " 默契" + state.getAffection() + ")", dp(12), dp(17), textP);
                textP.setTextSize(dp(13));
                textP.setColor(COL_INK);
                textP.setTextAlign(Paint.Align.CENTER);
                canvas.drawText("×", getWidth() - dp(20), dp(19), textP);

                String[] labels = sprite != null
                    ? new String[]{"投喂", "演武", "换装", "挥手", "跳跃", "工作", "审阅", "失败", "等待", sprite.hasLookRows() ? "转圈" : "活力", state.getMode() == PetState.MODE_SLEEP ? "唤醒" : "小憩", "收回", "聊天", "AI设置", state.getSpritePack() == 9 ? "换3D" : (state.getSpritePack() == 10 ? "换序列帧" : ((is3dPackId(state.getSpritePack()) || isHero2dPackId(state.getSpritePack())) ? "回三小姐" : "Live2D"))}
                    : new String[]{"投喂", "演武", "换装", "跳舞", "转圈", "跳跃", "挥手", "点头", "鞠躬", "贴边", state.getMode() == PetState.MODE_SLEEP ? "唤醒" : "小憩", "收回", "聊天", "AI设置", state.getSpritePack() == 9 ? "换3D" : (state.getSpritePack() == 10 ? "换序列帧" : ((is3dPackId(state.getSpritePack()) || isHero2dPackId(state.getSpritePack())) ? "回三小姐" : "Live2D"))};
                float gridLeft = dp(6), gridW = (getWidth() - dp(38)) / 3f;
                for (int i = 0; i < 15; i++) {
                    float left = gridLeft + (i % 3) * gridW;
                    float top = dp(26) + (i / 3) * dp(39);
                    float w = gridW - dp(5), h = dp(35);
                    rect.set(left, top, left + w, top + h);
                    p.setColor(i == 11 ? Color.rgb(251, 231, 234) : (i >= 12 ? Color.rgb(214, 233, 220) : (i >= 3 && i <= 8 ? Color.rgb(226, 239, 229) : Color.rgb(235, 238, 230))));
                    canvas.drawRoundRect(rect, dp(10), dp(10), p);
                    textP.setColor(i == 11 ? Color.rgb(158, 28, 48) : (i >= 12 ? COL_JADE : COL_INK));
                    textP.setTextSize(dp(13));
                    canvas.drawText(labels[i], left + w / 2f, top + dp(23), textP);
                }
            }

            if (bubbleUntil > now && bubble != null && bubble.length() > 0) {
                rect.set(dp(3), bubbleTop, getWidth() - dp(3), bubbleTop + bubbleH);
                p.setColor(Color.argb(246, 247, 246, 239));
                canvas.drawRoundRect(rect, dp(14), dp(14), p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(1.1f));
                p.setColor(Color.argb(210, 45, 74, 60));
                canvas.drawRoundRect(rect, dp(14), dp(14), p);
                p.setStyle(Paint.Style.FILL);
                // Small tail
                path.reset();
                float tailX = getWidth() * 0.58f;
                path.moveTo(tailX - dp(7), bubbleTop + bubbleH - dp(1));
                path.lineTo(tailX + dp(5), bubbleTop + bubbleH + dp(7));
                path.lineTo(tailX + dp(10), bubbleTop + bubbleH - dp(1));
                path.close();
                p.setColor(COL_PAPER);
                canvas.drawPath(path, p);
                textP.setTextSize(dp(13));
                textP.setColor(COL_INK);
                textP.setTypeface(Typeface.create("sans", Typeface.NORMAL));
                textP.setTextAlign(Paint.Align.LEFT);
                List<String> lines = wrapText(bubble, getWidth() - dp(24), textP);
                float startY = bubbleTop + (lines.size() == 1 ? dp(35) : dp(24));
                for (int i = 0; i < lines.size() && i < 2; i++) {
                    canvas.drawText(lines.get(i), dp(13), startY + i * dp(19), textP);
                }
            }

            // Ground shadow (shrinks slightly when thrown high above the floor)
            float centerX = getWidth() / 2f;
            float lift = physicsActive ? Math.max(0f, (screenSize()[1] - lp.height - dp(16)) - lp.y) : 0f;
            float shScale = 1f / (1f + lift / (petSize * 1.6f));
            p.setColor(Color.argb(Math.round(42 * shScale), 20, 38, 29));
            rect.set(centerX - petSize * 0.28f * shScale, petBottom - dp(11), centerX + petSize * 0.28f * shScale, petBottom - dp(1));
            canvas.drawOval(rect, p);

            if (sprite != null) {
                sprite.tick(now, baseSpriteAnimation());
                float spriteH = petSize * 0.94f;
                float spriteW = spriteH * (SpritePet.CELL_W / (float) SpritePet.CELL_H);
                RectF spriteDst = new RectF(centerX - spriteW / 2f, petBottom - spriteH, centerX + spriteW / 2f, petBottom);
                float sqY = 1f + sq, sqX = 1f - sq * 0.85f;
                canvas.save();
                if (Math.abs(tiltCur) > 0.05f) canvas.rotate(tiltCur, centerX, petBottom - spriteH * 0.5f);
                canvas.scale(sqX, sqY, centerX, petBottom);
                sprite.draw(canvas, spriteDst, state.getAlphaPct(), now);
                drawSpriteMouth(canvas, spriteDst, now);
                canvas.restore();
                textP.setTextAlign(Paint.Align.LEFT);
                return;
            }

            if (live2dActive() || model3dActive() || boneRigActive()) {
                textP.setTextAlign(Paint.Align.LEFT);
                return;
            }

            float breathe = (float) Math.sin(now / (state.getMode() == PetState.MODE_SLEEP ? 1500.0 : 780.0));
            float sx = (1f + breathe * 0.022f) * (1f - sq * 0.85f), sy = (1f - breathe * 0.022f) * (1f + sq);
            float bob = -Math.abs(breathe) * dp(4);
            float rot = 0f;
            float px = 0f, py = bob;

            long ep = now - effectStart;
            boolean effectActive = isEffectActive(now);
            if (effectActive) {
                float t = ep / (float) effectDuration(effectType);
                float pi2 = (float) (Math.PI * 2);
                if ("attack".equals(effectType)) {
                    px = (float) Math.sin(t * Math.PI * 4) * dp(24);
                    py -= (float) Math.sin(t * Math.PI) * dp(28);
                    rot = (float) Math.sin(t * Math.PI * 6) * 18f * (1f - t * 0.5f);
                    sx *= 1f + 0.08f * (float) Math.sin(t * Math.PI);
                } else if ("feed".equals(effectType)) {
                    float sq = (float) Math.sin(t * Math.PI * 6) * (1f - t);
                    sx *= 1f + 0.10f * sq;
                    sy *= 1f - 0.10f * sq;
                    py -= Math.abs(sq) * dp(12);
                } else if ("dance".equals(effectType)) {
                    float w = (float) Math.sin(t * Math.PI * 6);
                    px = w * dp(24);
                    py -= Math.abs(w) * dp(22);
                    rot = w * 12f;
                    sx *= 1f + w * 0.06f;
                    sy *= 1f - w * 0.04f;
                } else if ("spin".equals(effectType)) {
                    sx *= (float) Math.cos(t * Math.PI * 4);
                    py -= (float) Math.sin(t * Math.PI) * dp(32);
                } else if ("jump".equals(effectType)) {
                    float hop = (float) Math.abs(Math.sin(t * Math.PI * 3));
                    py -= hop * dp(64);
                    sy *= 0.94f + hop * 0.06f;
                    sx *= 1.06f - hop * 0.06f;
                } else if ("wave".equals(effectType)) {
                    float w = (float) Math.sin(t * Math.PI * 10);
                    rot = w * 8f * (1f - t * 0.3f);
                    px = w * dp(9);
                    py -= Math.abs((float) Math.sin(t * pi2 * 2)) * dp(10);
                } else if ("nod".equals(effectType)) {
                    float k = (float) Math.abs(Math.sin(t * Math.PI * 4));
                    sy *= 1f - 0.11f * k;
                    sx *= 1f + 0.07f * k;
                    py += k * dp(5);
                } else if ("shake".equals(effectType)) {
                    float k = (float) Math.sin(t * Math.PI * 16);
                    px = k * dp(17) * (1f - t * 0.5f);
                    rot = k * 9f * (1f - t);
                } else if ("bow".equals(effectType)) {
                    float k = (float) Math.abs(Math.sin(t * Math.PI * 2));
                    rot = -18f * k;
                    py += k * dp(8);
                    sy *= 1f - 0.05f * k;
                } else if ("celebrate".equals(effectType)) {
                    float hop = (float) Math.abs(Math.sin(t * Math.PI * 6));
                    py -= hop * dp(48);
                    rot = (float) Math.sin(t * Math.PI * 12) * 10f * (1f - t);
                    sx *= 1f + hop * 0.06f;
                    sy *= 1f + hop * 0.04f;
                } else if ("stretch".equals(effectType)) {
                    float k = (float) Math.sin(t * Math.PI);
                    sy *= 1f + 0.11f * k;
                    sx *= 1f - 0.07f * k;
                    py -= k * dp(8);
                } else {
                    rot = (float) Math.sin(t * Math.PI * 4) * 6f * (1f - t);
                    py -= (float) Math.sin(t * Math.PI) * dp(16);
                }
            } else if (state.getMode() == PetState.MODE_ROAM) {
                float walk = (float) Math.sin(now / 115f);
                py -= Math.abs(walk) * dp(11);
                rot = walk * 5f;
                sx *= 1f + walk * 0.025f;
            }

            float drawH = petSize;
            float drawW = squareSkin ? drawH : drawH * 0.69f;
            float left = centerX - drawW / 2f;
            float top = petBottom - drawH;
            rect.set(left, top, left + drawW, top + drawH);

            canvas.save();
            canvas.scale(sx, sy, centerX, petBottom);
            canvas.rotate(rot, centerX, petBottom);
            float drawFacing = (!effectActive && state.getMode() == PetState.MODE_ROAM) ? (roamDirection >= 0 ? 1f : -1f) : facing;
            canvas.scale(drawFacing, 1f, centerX, petBottom);
            canvas.translate(px, py);
            int alpha = Math.round(255f * state.getAlphaPct() / 100f);
            p.setAlpha(alpha);
            canvas.drawBitmap(currentBmp, null, rect, p);
            p.setAlpha(255);
            canvas.restore();

            if ("attack".equals(effectType) && effectActive) {
                float t = (ep % 600L) / 600f;
                int a = (int) (235 * (1f - t));
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeWidth(dp(10 * (1f - t) + 2));
                p.setColor(Color.argb(a, 219, 51, 86));
                RectF arcR = new RectF(centerX - petSize * 0.62f, top + drawH * 0.12f, centerX + petSize * 0.62f, petBottom + dp(10));
                canvas.drawArc(arcR, -170f + t * 150f, 105f, false, p);
                p.setStrokeWidth(dp(3));
                p.setColor(Color.argb(a, 245, 224, 170));
                canvas.drawArc(arcR, -168f + t * 150f, 100f, false, p);
                p.setStrokeCap(Paint.Cap.BUTT);
                p.setStyle(Paint.Style.FILL);
            }

            if ("wave".equals(effectType) && effectActive) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(2.2f));
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setColor(Color.argb(175, 45, 106, 79));
                for (int i = 0; i < 3; i++) {
                    float off = ((now / 18f) + i * 22) % 66;
                    RectF waveR = new RectF(centerX + petSize * 0.27f + off * 0.25f, top + dp(36) + i * dp(9),
                        centerX + petSize * 0.52f + off * 0.25f, top + dp(82) + i * dp(9));
                    canvas.drawArc(waveR, -55f, 80f, false, p);
                }
                p.setStrokeCap(Paint.Cap.BUTT);
                p.setStyle(Paint.Style.FILL);
            }

            if (("dance".equals(effectType) || "spin".equals(effectType)) && effectActive) {
                textP.setTextAlign(Paint.Align.CENTER);
                textP.setTypeface(Typeface.create("serif", Typeface.BOLD));
                textP.setColor(Color.argb(205, 181, 43, 60));
                textP.setTextSize(dp(18));
                for (int i = 0; i < 3; i++) {
                    float angle = now / 260f + i * 2.1f;
                    float nx = centerX + (float) Math.cos(angle) * petSize * 0.42f;
                    float ny = top + drawH * 0.35f + (float) Math.sin(angle * 1.3) * dp(22) + i * dp(12);
                    canvas.drawText(i % 2 == 0 ? "♪" : "♫", nx, ny, textP);
                }
            }

            if (state.getMode() == PetState.MODE_SLEEP && !collapsed) {
                textP.setTextAlign(Paint.Align.CENTER);
                textP.setTypeface(Typeface.create("serif", Typeface.BOLD));
                textP.setColor(Color.argb(200, 45, 106, 79));
                for (int i = 0; i < 3; i++) {
                    float off = (now / 35f + i * 40) % dp(48);
                    textP.setTextSize(dp(12 + i * 4));
                    canvas.drawText("Z", centerX + dp(34) + off * 0.35f, top + dp(40) - off, textP);
                }
            }

            for (Particle pt : particles) {
                float alphaF = Math.max(0f, 1f - pt.age / pt.life);
                p.setColor(pt.color);
                p.setAlpha((int) (255 * alphaF));
                if (pt.kind == 1) drawHeart(canvas, pt.x, pt.y, pt.size * 1.6f, pt.color);
                else if (pt.kind == 3) {
                    canvas.save();
                    canvas.rotate((pt.age * 220f) % 360f, pt.x, pt.y);
                    rect.set(pt.x - pt.size, pt.y - pt.size * 0.45f, pt.x + pt.size, pt.y + pt.size * 0.45f);
                    canvas.drawRect(rect, p);
                    canvas.restore();
                } else {
                    canvas.save();
                    canvas.rotate((pt.age * 120f) % 360f, pt.x, pt.y);
                    rect.set(pt.x - pt.size, pt.y - pt.size * 0.55f, pt.x + pt.size, pt.y + pt.size * 0.55f);
                    canvas.drawOval(rect, p);
                    canvas.restore();
                }
            }
            p.setAlpha(255);
            textP.setTextAlign(Paint.Align.LEFT);
        }
    }
}
