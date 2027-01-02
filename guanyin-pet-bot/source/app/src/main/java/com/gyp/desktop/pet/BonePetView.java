package com.gyp.desktop.pet;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PixelFormat;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.GLUtils;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.json.JSONArray;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

final class BonePetView extends GLSurfaceView {
    private static final String TAG = "GypBonePet";
    private static final Random RNG = new Random();

    interface Callback {
        float onGetMouthLevel();
        void onBoneReady();
        void onBoneFailed(String error);
    }

    private static final class Bone {
        String id;
        String parentId = null;
        int index = 0, parentIdx = -1;
        float px, py, ix, iy, iw, ih;
        int draw, texId = -1;
        String role = "";
        boolean hasSpring;
        float springK = 20f, springC = 5f, springGain = 0.5f;
        float springAng = 0f, springVel = 0f, prevParentDeg = 0f;
    }

    private static final class Clip {
        float dur;
        boolean loop;
        int n;
        float[] ts, mouth, blink;
        float[][] val;

        static Clip parse(JSONObject o, Map<String, Integer> ids, int bc) throws Exception {
            Clip c = new Clip();
            c.dur = (float) o.optDouble("dur", 2.0);
            c.loop = o.optBoolean("loop", false);
            JSONArray keys = o.getJSONArray("keys");
            c.n = keys.length();
            c.ts = new float[c.n];
            c.mouth = new float[c.n];
            c.blink = new float[c.n];
            c.val = new float[c.n][bc * 4];
            for (int k = 0; k < c.n; k++) {
                JSONObject key = keys.getJSONObject(k);
                c.ts[k] = (float) key.optDouble("t", 0.0);
                c.mouth[k] = (float) key.optDouble("mouth", 0.0);
                c.blink[k] = (float) key.optDouble("blink", 0.0);
                for (int b = 0; b < bc; b++) c.val[k][b * 4 + 3] = 1f;
                JSONObject po = key.optJSONObject("pose");
                if (po == null) continue;
                Iterator<String> it = po.keys();
                while (it.hasNext()) {
                    String bid = it.next();
                    Integer idx = ids.get(bid);
                    if (idx == null) continue;
                    JSONArray arr = po.optJSONArray(bid);
                    if (arr == null) continue;
                    int base = idx * 4;
                    float[] row = c.val[k];
                    if (arr.length() > 0) row[base] = (float) arr.optDouble(0, 0.0);
                    if (arr.length() > 1) row[base + 1] = (float) arr.optDouble(1, 0.0);
                    if (arr.length() > 2) row[base + 2] = (float) arr.optDouble(2, 0.0);
                    if (arr.length() > 3) row[base + 3] = (float) arr.optDouble(3, 1.0);
                }
            }
            return c;
        }
    }

    private final Callback cb;
    private final String assetDir;
    private final List<Bone> bones = new ArrayList<>();
    private final Map<String, Integer> boneIds = new HashMap<>();
    private final Map<String, Clip> clips = new HashMap<>();
    private final Map<String, String[]> alias = new HashMap<>();
    private Bone[] drawOrder;

    private int program = -1, aPos, aUV, uTex;
    private volatile boolean ready = false, released = false;
    private Clip curClip, prevClip;
    private long curStartMs, prevStartMs, lastFrameMs, nextBlinkMs, blinkStartMs = -1L;
    private float[] poseA, poseB, poseCur, fkA, fkPos, worldDeg;
    private final float[] quadVerts = new float[16];
    private FloatBuffer quadBuf;
    private float canvasW = 1f, canvasH = 1f, drawScale = 0.001f;

    private static final String VERT_SRC =
            "attribute vec2 aPos;\n" +
            "attribute vec2 aUV;\n" +
            "varying vec2 vUV;\n" +
            "void main() {\n" +
            "    gl_Position = vec4(aPos, 0.0, 1.0);\n" +
            "    vUV = aUV;\n" +
            "}\n";

    private static final String FRAG_SRC =
            "precision mediump float;\n" +
            "varying vec2 vUV;\n" +
            "uniform sampler2D uTex;\n" +
            "void main() {\n" +
            "    gl_FragColor = texture2D(uTex, vUV);\n" +
            "}\n";

    BonePetView(Context context, String assetDir, Callback cb) {
        super(context);
        this.cb = cb;
        this.assetDir = assetDir;
        initAlias();
        loadRigJson(context.getAssets());
        setEGLContextClientVersion(2);
        setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        getHolder().setFormat(PixelFormat.TRANSLUCENT);
        setZOrderOnTop(true);
        setPreserveEGLContextOnPause(false);
        final BonePetView self = this;
        setRenderer(new Renderer() {
            @Override public void onSurfaceCreated(GL10 gl, EGLConfig config) {
                GLES20.glClearColor(0f, 0f, 0f, 0f);
                self.releaseGlResources();
                program = buildProgram();
                if (program == -1) {
                    fail("3D shader compile failed");
                    return;
                }
                aPos = GLES20.glGetAttribLocation(program, "aPos");
                aUV = GLES20.glGetAttribLocation(program, "aUV");
                uTex = GLES20.glGetUniformLocation(program, "uTex");
                quadBuf = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
                loadTextures(context.getAssets());
                ready = true;
                if (cb != null) cb.onBoneReady();
            }

            @Override public void onSurfaceChanged(GL10 gl, int width, int height) {
                GLES20.glViewport(0, 0, Math.max(1, width), Math.max(1, height));
            }

            @Override public void onDrawFrame(GL10 gl) {
                GLES20.glClearColor(0f, 0f, 0f, 0f);
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
                if (ready && !released && program != -1) drawRig();
            }
        });
        setRenderMode(RENDERMODE_CONTINUOUSLY);
    }

    private void fail(String msg) {
        ready = false;
        Log.e(TAG, msg);
        if (cb != null) cb.onBoneFailed(msg);
    }

    private void initAlias() {
        alias.put("pat", new String[]{"bow", "nod", "wave"});
        alias.put("stretch", new String[]{"dance", "wave"});
        alias.put("celebrate", new String[]{"jump", "dance"});
        alias.put("spin", new String[]{"dance", "wave"});
        alias.put("bow", new String[]{"bow", "nod"});
        alias.put("attack", new String[]{"slash", "toast", "wave"});
        alias.put("work", new String[]{"gallop", "walk", "idle"});
        alias.put("run", new String[]{"gallop", "jump", "wave"});
        alias.put("cheer", new String[]{"jump", "dance"});
    }

    private void loadRigJson(AssetManager am) {
        try {
            InputStream in = am.open(assetDir + "/rig.json");
            BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            br.close();
            JSONObject root = new JSONObject(sb.toString());
            JSONArray cv = root.getJSONArray("canvas");
            canvasW = (float) cv.getDouble(0);
            canvasH = (float) cv.getDouble(1);
            drawScale = 1.92f / Math.max(canvasW, canvasH);
            JSONArray bs = root.getJSONArray("bones");
            for (int i = 0; i < bs.length(); i++) {
                Bone b = parseBone(bs.getJSONObject(i));
                b.index = i;
                bones.add(b);
                boneIds.put(b.id, i);
            }
            for (int i = 0; i < bones.size(); i++) {
                Bone b = bones.get(i);
                if (b.parentId != null) {
                    Integer pi = boneIds.get(b.parentId);
                    if (pi != null) b.parentIdx = pi;
                }
            }
            List<Bone> sorted = new ArrayList<>(bones);
            Collections.sort(sorted, new Comparator<Bone>() {
                @Override public int compare(Bone a, Bone b) { return a.draw - b.draw; }
            });
            drawOrder = sorted.toArray(new Bone[0]);
            JSONObject an = root.getJSONObject("animations");
            Iterator<String> it = an.keys();
            while (it.hasNext()) {
                String k = it.next();
                clips.put(k, Clip.parse(an.getJSONObject(k), boneIds, bones.size()));
            }
            curClip = clips.get("idle");
            if (curClip == null) curClip = clips.values().iterator().next();
            curStartMs = lastFrameMs = SystemClock.elapsedRealtime();
            nextBlinkMs = curStartMs + 2200L;
            int n4 = bones.size() * 4;
            poseA = new float[n4];
            poseB = new float[n4];
            poseCur = new float[n4];
            fkA = new float[n4];
            fkPos = new float[bones.size() * 2];
            worldDeg = new float[bones.size()];
        } catch (Exception e) {
            Log.e(TAG, "rig.json parse error", e);
            throw new RuntimeException(e);
        }
    }

    private Bone parseBone(JSONObject o) throws Exception {
        Bone b = new Bone();
        b.id = o.getString("id");
        b.parentId = o.isNull("parent") ? null : o.optString("parent", null);
        b.parentIdx = -1;
        b.px = (float) o.getDouble("px");
        b.py = (float) o.getDouble("py");
        b.ix = (float) o.optDouble("ix", 0.0);
        b.iy = (float) o.optDouble("iy", 0.0);
        b.iw = (float) o.optDouble("iw", 0.0);
        b.ih = (float) o.optDouble("ih", 0.0);
        b.draw = o.optInt("draw", 0);
        b.role = o.optString("role", "");
        JSONObject sp = o.optJSONObject("spring");
        if (sp != null) {
            b.hasSpring = true;
            b.springK = (float) sp.optDouble("k", 20.0);
            b.springC = (float) sp.optDouble("c", 5.0);
            b.springGain = (float) sp.optDouble("gain", 0.5);
        }
        return b;
    }

    private int buildProgram() {
        int vs = compileShader(GLES20.GL_VERTEX_SHADER, VERT_SRC);
        int fs = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAG_SRC);
        if (vs == 0 || fs == 0) return -1;
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, vs);
        GLES20.glAttachShader(p, fs);
        GLES20.glLinkProgram(p);
        int[] status = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, status, 0);
        GLES20.glDeleteShader(vs);
        GLES20.glDeleteShader(fs);
        if (status[0] == 0) {
            GLES20.glDeleteProgram(p);
            return -1;
        }
        return p;
    }

    private int compileShader(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] status = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, status, 0);
        if (status[0] == 0) {
            Log.e(TAG, "shader error: " + GLES20.glGetShaderInfoLog(s));
            GLES20.glDeleteShader(s);
            return 0;
        }
        return s;
    }

    private void loadTextures(AssetManager am) {
        for (Bone b : bones) {
            if (b.iw <= 0f || b.ih <= 0f) continue;
            try {
                InputStream in = am.open(assetDir + "/img/" + b.id + ".png");
                Bitmap bmp = BitmapFactory.decodeStream(in);
                in.close();
                if (bmp == null) continue;
                int[] tex = new int[1];
                GLES20.glGenTextures(1, tex, 0);
                b.texId = tex[0];
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, b.texId);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0);
                bmp.recycle();
            } catch (Exception e) {
                Log.e(TAG, "texture load failed for " + b.id, e);
            }
        }
    }

    private void releaseGlResources() {
        for (Bone b : bones) {
            if (b.texId > 0) {
                int[] t = new int[]{b.texId};
                GLES20.glDeleteTextures(1, t, 0);
                b.texId = -1;
            }
        }
        if (program != -1) {
            GLES20.glDeleteProgram(program);
            program = -1;
        }
    }

    void releaseSafely() {
        released = true;
        ready = false;
        try {
            queueEvent(new Runnable() {
                @Override public void run() {
                    releaseGlResources();
                }
            });
        } catch (Exception ignored) {}
        try { onPause(); } catch (Exception ignored) {}
    }

    void playAction(String type) {
        if (curClip == null) return;
        Clip next = resolveClip(type);
        if (next == null) return;
        prevClip = curClip;
        prevStartMs = curStartMs;
        curClip = next;
        curStartMs = SystemClock.elapsedRealtime();
    }

    private Clip resolveClip(String type) {
        String t = type == null ? "" : type.trim().toLowerCase();
        if (clips.containsKey(t)) return clips.get(t);
        String[] candidates = alias.get(t);
        if (candidates != null) {
            for (String c : candidates) {
                if (clips.containsKey(c)) return clips.get(c);
            }
        }
        String[] defaults = {"wave", "nod", "dance", "jump"};
        for (String d : defaults) {
            if (clips.containsKey(d)) return clips.get(d);
        }
        return curClip;
    }

    private final float[] mA = new float[2];
    private final float[] mB = new float[2];

    private static float lerp(float a, float b, float u) {
        return a + (b - a) * u;
    }

    private void evalClip(Clip c, long startMs, long now, float[] out, float[] mb) {
        if (c == null || c.n == 0) return;
        float t = (now - startMs) / 1000f;
        if (c.loop) {
            if (c.dur > 0.01f) t = t % c.dur;
        } else if (t > c.dur) {
            t = c.dur;
        }
        if (t < 0f) t = 0f;
        int k = c.n - 1;
        for (int i = 0; i < c.n; i++) {
            if (c.ts[i] <= t) k = i;
            else break;
        }
        if (k >= c.n - 1) {
            System.arraycopy(c.val[k], 0, out, 0, out.length);
            mb[0] = c.mouth[k];
            mb[1] = c.blink[k];
            return;
        }
        float span = Math.max(0.001f, c.ts[k + 1] - c.ts[k]);
        float u = (t - c.ts[k]) / span;
        u = u * u * (3f - 2f * u);
        float[] v0 = c.val[k];
        float[] v1 = c.val[k + 1];
        for (int i = 0; i < out.length; i++) out[i] = lerp(v0[i], v1[i], u);
        mb[0] = lerp(c.mouth[k], c.mouth[k + 1], u);
        mb[1] = lerp(c.blink[k], c.blink[k + 1], u);
    }

    private void samplePose(long now, float[] out, float[] mb) {
        if (!curClip.loop && (now - curStartMs) >= (long) (curClip.dur * 1000f)) {
            Clip idle = clips.get("idle");
            if (idle != null && idle != curClip) playAction("idle");
        }
        float alpha = prevClip != null ? Math.min(1f, (now - curStartMs) / 200f) : 1f;
        if (alpha >= 1f || prevClip == null) {
            evalClip(curClip, curStartMs, now, out, mb);
            return;
        }
        evalClip(prevClip, prevStartMs, now, poseA, mA);
        evalClip(curClip, curStartMs, now, poseB, mB);
        for (int i = 0; i < out.length; i++) out[i] = lerp(poseA[i], poseB[i], alpha);
        mb[0] = lerp(mA[0], mB[0], alpha);
        mb[1] = lerp(mA[1], mB[1], alpha);
    }

    private final float[] mCur = new float[2];

    private void computeFk(float dt) {
        int n = bones.size();
        for (int i = 0; i < n; i++) {
            Bone b = bones.get(i);
            float deg = poseCur[i * 4];
            float tx = poseCur[i * 4 + 1];
            float ty = poseCur[i * 4 + 2];
            float sy = poseCur[i * 4 + 3];
            if (b.hasSpring) {
                float pd = b.parentIdx >= 0 ? worldDeg[b.parentIdx] : 0f;
                float dp = pd - b.prevParentDeg;
                b.prevParentDeg = pd;
                if (dp > 25f) dp = 25f;
                if (dp < -25f) dp = -25f;
                float acc = -b.springK * b.springAng - b.springC * b.springVel - b.springGain * dp * 16f;
                b.springVel += acc * dt;
                b.springAng += b.springVel * dt;
                if (b.springAng > 22f) b.springAng = 22f;
                if (b.springAng < -22f) b.springAng = -22f;
                deg += b.springAng;
            }
            double rad = Math.toRadians(deg);
            float cs = (float) Math.cos(rad);
            float sn = (float) Math.sin(rad);
            float r00 = cs, r01 = -sn * sy, r10 = sn, r11 = cs * sy;
            float a00, a01, a10, a11, posX, posY;
            if (b.parentIdx < 0) {
                a00 = r00; a01 = r01; a10 = r10; a11 = r11;
                posX = b.px + tx; posY = b.py + ty;
            } else {
                int p = b.parentIdx;
                float p00 = fkA[p * 4], p01 = fkA[p * 4 + 1], p10 = fkA[p * 4 + 2], p11 = fkA[p * 4 + 3];
                a00 = p00 * r00 + p01 * r10;
                a01 = p00 * r01 + p01 * r11;
                a10 = p10 * r00 + p11 * r10;
                a11 = p10 * r01 + p11 * r11;
                Bone pb = bones.get(p);
                float ox = b.px - pb.px + tx;
                float oy = b.py - pb.py + ty;
                posX = fkPos[p * 2] + p00 * ox + p01 * oy;
                posY = fkPos[p * 2 + 1] + p10 * ox + p11 * oy;
            }
            fkA[i * 4] = a00; fkA[i * 4 + 1] = a01;
            fkA[i * 4 + 2] = a10; fkA[i * 4 + 3] = a11;
            fkPos[i * 2] = posX; fkPos[i * 2 + 1] = posY;
            worldDeg[i] = (float) Math.toDegrees(Math.atan2(a10, a00));
        }
    }

    private void drawRig() {
        long now = SystemClock.elapsedRealtime();
        float dt = Math.min(0.05f, Math.max(0.001f, (now - lastFrameMs) / 1000f));
        lastFrameMs = now;
        samplePose(now, poseCur, mCur);
        float blink = mCur[1];
        if (now >= nextBlinkMs) {
            blinkStartMs = now;
            nextBlinkMs = now + 2600L + RNG.nextInt(3000);
        }
        if (blinkStartMs >= 0L) {
            float bp = (now - blinkStartMs) / 170f;
            if (bp >= 1f) blinkStartMs = -1L;
            else blink = Math.max(blink, (float) Math.sin(bp * Math.PI));
        }
        float mouth = cb != null ? cb.onGetMouthLevel() : 0f;
        if (mCur[0] > mouth) mouth = mCur[0];
        if (mouth > 1f) mouth = 1f;
        for (int i = 0; i < bones.size(); i++) {
            String role = bones.get(i).role;
            if ("eye".equals(role)) {
                poseCur[i * 4 + 3] = Math.max(0.06f, poseCur[i * 4 + 3] * (1f - blink));
            } else if ("mouth_open".equals(role)) {
                float f = Math.max(0.2f, Math.min(1.3f, 0.2f + 1.05f * mouth));
                poseCur[i * 4 + 3] *= f;
            }
        }
        computeFk(dt);

        GLES20.glUseProgram(program);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glUniform1i(uTex, 0);

        for (Bone b : drawOrder) {
            if (b.texId < 0 || b.iw <= 0f || b.ih <= 0f) continue;
            if ("mouth_open".equals(b.role) && mouth < 0.08f) continue;
            if ("mouth_close".equals(b.role) && mouth >= 0.12f) continue;
            int bi = b.index;
            float a00 = fkA[bi * 4], a01 = fkA[bi * 4 + 1], a10 = fkA[bi * 4 + 2], a11 = fkA[bi * 4 + 3];
            float px = b.px, py = b.py;
            float posX = fkPos[bi * 2], posY = fkPos[bi * 2 + 1];
            float hc = posX - a00 * px - a01 * py;
            float hf = posY - a10 * px - a11 * py;
            for (int k = 0; k < 4; k++) {
                float u = (k >> 1);
                float v = (k & 1);
                float rx = b.ix + u * b.iw;
                float ry = b.iy + v * b.ih;
                float wx = a00 * rx + a01 * ry + hc;
                float wy = a10 * rx + a11 * ry + hf;
                float nx = (wx - canvasW * 0.5f) * drawScale;
                float ny = -0.97f + (canvasH - wy) * drawScale;
                int o = k * 4;
                quadVerts[o] = nx;
                quadVerts[o + 1] = ny;
                quadVerts[o + 2] = u;
                quadVerts[o + 3] = v;
            }
            quadBuf.clear();
            quadBuf.put(quadVerts);
            quadBuf.position(0);
            GLES20.glEnableVertexAttribArray(aPos);
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quadBuf);
            quadBuf.position(2);
            GLES20.glEnableVertexAttribArray(aUV);
            GLES20.glVertexAttribPointer(aUV, 2, GLES20.GL_FLOAT, false, 16, quadBuf);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, b.texId);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        }
        GLES20.glDisableVertexAttribArray(aPos);
        GLES20.glDisableVertexAttribArray(aUV);
    }
}
