package com.gyp.desktop.pet;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.util.Log;

import com.live2d.sdk.cubism.framework.CubismFramework;
import com.live2d.sdk.cubism.framework.CubismModelSettingJson;
import com.live2d.sdk.cubism.framework.ICubismModelSetting;
import com.live2d.sdk.cubism.framework.effect.CubismEyeBlink;
import com.live2d.sdk.cubism.framework.id.CubismId;
import com.live2d.sdk.cubism.framework.math.CubismMatrix44;
import com.live2d.sdk.cubism.framework.model.CubismModel;
import com.live2d.sdk.cubism.framework.model.CubismUserModel;
import com.live2d.sdk.cubism.framework.motion.ACubismMotion;
import com.live2d.sdk.cubism.framework.rendering.android.CubismOffscreenManagerAndroid;
import com.live2d.sdk.cubism.framework.rendering.android.CubismRendererAndroid;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Minimal native Live2D model wrapper built directly on Live2D's R6 Java framework. */
final class Live2DCharacterModel extends CubismUserModel {
    private static final String TAG = "GypLive2DModel";

    private ICubismModelSetting ms;
    private String assetDir;
    private AssetManager am;
    private CubismEyeBlink blinkFx;
    private final Map<String, List<ACubismMotion>> groups = new HashMap<>();
    private final List<Integer> glTextures = new ArrayList<>();
    private final List<CubismId> emptyIds = new ArrayList<>();
    private CubismId mouthId;

    private int idxAngleX = -1, idxAngleY = -1, idxAngleZ = -1, idxBreath = -1, idxMouth = -1, idxEyeBallX = -1, idxEyeBallY = -1;
    private long lastTimeMs = 0L;
    private float angleXCur = 0f, angleYCur = 0f, angleZCur = 0f;
    private float targetLookX = 0f, targetLookY = 0f;
    private String lastMotionGroup = "";

    boolean load(AssetManager manager, String dir, int viewW, int viewH) throws Exception {
        am = manager;
        assetDir = dir;
        String model3Name = null;
        String[] files = am.list(assetDir);
        if (files != null) {
            for (String f : files) if (f.endsWith(".model3.json")) { model3Name = f; break; }
        }
        if (model3Name == null) throw new Exception("assets 中没有 .model3.json: " + assetDir);

        ms = new CubismModelSettingJson(readAsset(am, assetDir + "/" + model3Name));
        String mocPath = assetDir + "/" + ms.getModelFileName();
        byte[] mocBytes = readAsset(am, mocPath);
        loadModel(mocBytes, true);
        if (model == null) throw new Exception("Cubism model 加载失败");

        setupRenderer(CubismRendererAndroid.create(Math.max(1, viewW), Math.max(1, viewH)));
        setupTextures(ms);

        for (int i = 0; i < ms.getLipSyncParameterCount(); i++) {
            if (ms.getLipSyncParameterId(i) != null) {
                if (i == 0) mouthId = ms.getLipSyncParameterId(i);
            }
        }
        if (mouthId == null) mouthId = CubismFramework.getIdManager().getId("ParamMouthOpenY");

        blinkFx = CubismEyeBlink.create(ms);

        String physName = ms.getPhysicsFileName();
        if (physName != null && physName.length() > 0) {
            loadPhysics(readAsset(am, assetDir + "/" + physName));
        }

        for (int g = 0; g < ms.getMotionGroupCount(); g++) {
            String groupName = ms.getMotionGroupName(g);
            List<ACubismMotion> list = new ArrayList<>();
            for (int i = 0; i < ms.getMotionCount(groupName); i++) {
                String fileName = ms.getMotionFileName(groupName, i);
                if (fileName == null || fileName.isEmpty()) continue;
                try {
                    ACubismMotion m = loadMotion(readAsset(am, assetDir + "/" + fileName));
                    if (m == null) continue;
                    float fi = ms.getMotionFadeInTimeValue(groupName, i);
                    float fo = ms.getMotionFadeOutTimeValue(groupName, i);
                    if (fi != -1.0f) m.setFadeInTime(fi);
                    if (fo != -1.0f) m.setFadeOutTime(fo);
                    list.add(m);
                } catch (Exception ex) {
                    Log.w(TAG, "motion load skip " + fileName + ": " + ex.getMessage());
                }
            }
            if (!list.isEmpty()) groups.put(groupName, list);
        }

        CubismModel m = model;
        idxAngleX = m.getParameterIndex(CubismFramework.getIdManager().getId("ParamAngleX"));
        idxAngleY = m.getParameterIndex(CubismFramework.getIdManager().getId("ParamAngleY"));
        idxAngleZ = m.getParameterIndex(CubismFramework.getIdManager().getId("ParamAngleZ"));
        idxBreath = m.getParameterIndex(CubismFramework.getIdManager().getId("ParamBreath"));
        idxEyeBallX = m.getParameterIndex(CubismFramework.getIdManager().getId("ParamEyeBallX"));
        idxEyeBallY = m.getParameterIndex(CubismFramework.getIdManager().getId("ParamEyeBallY"));
        idxMouth = m.getParameterIndex(mouthId);

        // Apply model3.json Layout if present, then start idle motion.
        Map<String, Float> layout = new HashMap<>();
        if (ms.getLayoutMap(layout)) modelMatrix.setupFromLayout(layout);
        lastTimeMs = android.os.SystemClock.elapsedRealtime();
        isInitialized = true;
        isUpdated = false;
        startGroupLoop("Idle");
        Log.i(TAG, "Live2D loaded: " + model3Name + " params=" + m.getParameterCount() + " groups=" + groups.keySet());
        return true;
    }

    private void setupTextures(ICubismModelSetting setting) {
        for (int i = 0; i < setting.getTextureCount(); i++) {
            String texRel = setting.getTextureFileName(i);
            if (texRel == null || texRel.isEmpty()) continue;
            Bitmap bmp = null;
            try {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inPremultiplied = true;
                bmp = BitmapFactory.decodeStream(am.open(assetDir + "/" + texRel), null, opts);
                if (bmp == null) continue;
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
                int[] ids = new int[1];
                GLES20.glGenTextures(1, ids, 0);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0]);
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0);
                GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
                this.<CubismRendererAndroid>getRenderer().bindTexture(i, ids[0]);
                this.<CubismRendererAndroid>getRenderer().isPremultipliedAlpha(true);
                glTextures.add(ids[0]);
            } catch (Exception e) {
                Log.e(TAG, "texture bind error", e);
            } finally {
                if (bmp != null) bmp.recycle();
            }
        }
    }

    void resize(int w, int h) {
        if (isInitialized()) setRenderTargetSize(Math.max(1, w), Math.max(1, h));
    }

    void triggerAction(String action) {
        if (!isInitialized()) return;
        String group = null;
        if ("nod".equals(action)) group = "Nod";
        else if ("shake".equals(action) || "failed".equals(action)) group = "Shake";
        else if ("talk".equals(action)) group = "Talk";
        else if ("nod".equalsIgnoreCase(action)) group = "Nod";
        if (group != null && groups.containsKey(group)) {
            playGroupOnce(group, 4);
        } else {
            // Map other cute pet actions to parameter kick (smile / surprised expression or head bob).
            if ("jump".equals(action) || "wave".equals(action) || "celebrate".equals(action)) {
                playGroupOnce("Nod", 3);
            } else if ("bow".equals(action) || "stretch".equals(action)) {
                playGroupOnce("Nod", 3);
            } else if ("spin".equals(action) || "dance".equals(action)) {
                playGroupOnce("Shake", 3);
            }
        }
    }

    void playGroupOnce(String group, int priority) {
        List<ACubismMotion> list = groups.get(group);
        if (list == null || list.isEmpty()) return;
        ACubismMotion m = list.get((int) (Math.random() * list.size()));
        motionManager.startMotionPriority(m, priority);
        lastMotionGroup = group;
    }

    private void startGroupLoop(String group) {
        List<ACubismMotion> list = groups.get(group);
        if (list == null || list.isEmpty()) {
            if (!groups.isEmpty()) {
                String first = groups.keySet().iterator().next();
                list = groups.get(first);
            }
        }
        if (list != null && !list.isEmpty()) {
            ACubismMotion m = list.get((int) (Math.random() * list.size()));
            m.setLoop(true);
            motionManager.startMotionPriority(m, 1);
        }
    }

    void updateAndDraw(int viewW, int viewH, float mouthLevel, boolean talking, long nowMs) {
        if (!isInitialized() || model == null) return;
        float dt = lastTimeMs == 0 ? 0.033f : (nowMs - lastTimeMs) / 1000f;
        lastTimeMs = nowMs;
        dt = Math.max(0.005f, Math.min(0.1f, dt));
        float tSec = nowMs / 1000f;

        CubismOffscreenManagerAndroid.getInstance().beginFrameProcess();

        model.loadParameters();
        if (motionManager.isFinished()) {
            if (talking && groups.containsKey("Talk")) startGroupLoop("Talk");
            else startGroupLoop("Idle");
        }
        motionManager.updateMotion(model, dt);
        model.saveParameters();

        if (physics != null) physics.evaluate(model, dt);
        if (blinkFx != null) blinkFx.updateParameters(model, dt);

        // Breath parameter (0..1)
        if (idxBreath >= 0) {
            model.setParameterValue(idxBreath, (float) (0.5 + 0.5 * Math.sin(tSec * 1.75)), 0.8f);
        }

        // Smooth head sway + gentle eye gaze offset
        float targetX = (float) Math.sin(tSec * 0.62) * 6.0f + targetLookX;
        float targetY = (float) Math.sin(tSec * 0.47 + 1.1) * 4.0f + targetLookY;
        angleXCur += (targetX - angleXCur) * Math.min(1f, dt * 4f);
        angleYCur += (targetY - angleYCur) * Math.min(1f, dt * 4f);
        angleZCur = (float) Math.sin(tSec * 0.36) * 2.5f;
        model.addParameterValue(idxAngleX, angleXCur, 0.65f);
        model.addParameterValue(idxAngleY, angleYCur, 0.65f);
        model.addParameterValue(idxAngleZ, angleZCur, 0.65f);
        model.setParameterValue(idxEyeBallX, Math.max(-1f, Math.min(1f, targetLookX / 25f)), 0.5f);
        model.setParameterValue(idxEyeBallY, Math.max(-1f, Math.min(1f, -targetLookY / 25f)), 0.5f);

        // Live lip-sync on ParamMouthOpenY (standard Cubism lip-sync ID)
        float m = talking ? Math.max(0f, Math.min(1f, mouthLevel)) : 0f;
        model.setParameterValue(idxMouth, m, 1.0f);

        model.update();

        // Draw directly to transparent default framebuffer (matches sample RenderingTarget.NONE).
        CubismMatrix44 projection = CubismMatrix44.create();
        projection.loadIdentity();
        float w = Math.max(1, viewW), h = Math.max(1, viewH);
        float aspectRatio = w / h;
        float canvasRatio = model.getCanvasHeight() / model.getCanvasWidth();
        if (canvasRatio < h / w) {
            modelMatrix.setWidth(1.92f);
            projection.scale(1.0f, aspectRatio);
        } else {
            modelMatrix.setHeight(1.92f);
            projection.scale(1.0f / aspectRatio, 1.0f);
        }
        drawModel(projection);

        CubismOffscreenManagerAndroid.getInstance().endFrameProcess();
    }

    void setLookOffset(float xDeg, float yDeg) { targetLookX = xDeg; targetLookY = yDeg; }

    private void drawModel(CubismMatrix44 matrix) {
        CubismMatrix44.multiply(modelMatrix.getArray(), matrix.getArray(), matrix.getArray());
        this.<CubismRendererAndroid>getRenderer().setMvpMatrix(matrix);
        this.<CubismRendererAndroid>getRenderer().drawModel();
    }

    void releaseModel() {
        if (glTextures.size() > 0) {
            int[] arr = new int[glTextures.size()];
            for (int i = 0; i < arr.length; i++) arr[i] = glTextures.get(i);
            GLES20.glDeleteTextures(arr.length, arr, 0);
            glTextures.clear();
        }
        try { deleteRenderer(); } catch (Exception ignored) {}
        try { delete(); } catch (Exception ignored) {}
        isInitialized = false;
    }

    private static byte[] readAsset(AssetManager am, String path) throws Exception {
        try (InputStream in = am.open(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }
}
