package com.gyp.desktop.pet;

import android.content.Context;
import android.graphics.PixelFormat;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;
import android.os.SystemClock;
import android.util.Log;

import java.io.InputStream;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Transparent native OpenGL ES 2.0 3D character view (renders Tripo-generated GLB with procedural motion). */
final class Pet3DGLView extends GLSurfaceView {
    private static final String TAG = "Gyp3DView";

    interface Callback {
        float onGetMouthLevel();
        void on3DReady();
        void on3DFailed(String error);
    }

    private final Callback cb;
    private final String modelAssetPath;
    private final float baseYawDeg;
    private GlbModel model;
    private int program = -1;
    private int aPos, aNormal, aUV, uMvp, uModel, uTex, uHasTex, uColor;
    private int surfW = 1, surfH = 1;
    private volatile boolean ready = false;

    // Procedural action state (accessed on GL thread via queueEvent)
    private String actionType = "";
    private long actionStartMs = 0L;

    private static final String VERT_SRC =
            "attribute vec3 aPos;\n" +
            "attribute vec3 aNormal;\n" +
            "attribute vec2 aUV;\n" +
            "uniform mat4 uMvp;\n" +
            "uniform mat4 uModel;\n" +
            "varying vec3 vNormal;\n" +
            "varying vec2 vUV;\n" +
            "void main() {\n" +
            "    gl_Position = uMvp * vec4(aPos, 1.0);\n" +
            "    mat3 m3 = mat3(uModel[0].xyz, uModel[1].xyz, uModel[2].xyz);\n" +
            "    vNormal = normalize(m3 * aNormal);\n" +
            "    vUV = aUV;\n" +
            "}\n";

    private static final String FRAG_SRC =
            "precision mediump float;\n" +
            "varying vec3 vNormal;\n" +
            "varying vec2 vUV;\n" +
            "uniform sampler2D uTex;\n" +
            "uniform int uHasTex;\n" +
            "uniform vec4 uColor;\n" +
            "void main() {\n" +
            "    vec4 base = (uHasTex == 1) ? texture2D(uTex, vUV) : vec4(1.0);\n" +
            "    float a = base.a * uColor.a;\n" +
            "    if (a < 0.03) discard;\n" +
            "    vec3 n = normalize(vNormal);\n" +
            "    vec3 nf = gl_FrontFacing ? n : -n;\n" +
            "    vec3 l1 = normalize(vec3(-0.32, 0.85, 0.85));\n" +
            "    vec3 l2 = normalize(vec3(0.65, -0.1, 0.45));\n" +
            "    float diff = max(dot(nf, l1), 0.0);\n" +
            "    float fill = max(dot(nf, l2), 0.0);\n" +
            "    float shade = 0.70 + 0.30 * diff + 0.08 * fill;\n" +
            "    vec3 col = clamp(base.rgb * uColor.rgb * shade, 0.0, 1.0);\n" +
            "    gl_FragColor = vec4(col, a);\n" +
            "}\n";

    Pet3DGLView(Context context, String assetPath, float baseYaw, Callback cb) {
        super(context);
        this.cb = cb;
        this.modelAssetPath = assetPath;
        this.baseYawDeg = baseYaw;
        setEGLContextClientVersion(2);
        setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        getHolder().setFormat(PixelFormat.TRANSLUCENT);
        setZOrderOnTop(true);
        setPreserveEGLContextOnPause(false);
        setRenderer(new Renderer() {
            private final float[] modelM = new float[16];
            private final float[] viewM = new float[16];
            private final float[] projM = new float[16];
            private final float[] mvM = new float[16];
            private final float[] mvpM = new float[16];
            private long lastMs = 0L;

            @Override public void onSurfaceCreated(GL10 gl, EGLConfig config) {
                GLES20.glClearColor(0f, 0f, 0f, 0f);
                try {
                    if (program == -1) {
                        program = buildProgram(VERT_SRC, FRAG_SRC);
                        aPos = GLES20.glGetAttribLocation(program, "aPos");
                        aNormal = GLES20.glGetAttribLocation(program, "aNormal");
                        aUV = GLES20.glGetAttribLocation(program, "aUV");
                        uMvp = GLES20.glGetUniformLocation(program, "uMvp");
                        uModel = GLES20.glGetUniformLocation(program, "uModel");
                        uTex = GLES20.glGetUniformLocation(program, "uTex");
                        uHasTex = GLES20.glGetUniformLocation(program, "uHasTex");
                        uColor = GLES20.glGetUniformLocation(program, "uColor");
                    }
                    if (model == null) {
                        model = new GlbModel();
                        InputStream in = getContext().getAssets().open(modelAssetPath);
                        model.load(in);
                        in.close();
                        model.uploadTextures();
                    }
                    ready = true;
                    lastMs = 0L;
                    post(() -> Pet3DGLView.this.cb.on3DReady());
                    Log.i(TAG, "3D model ready, verts=" + model.totalVerts());
                } catch (Throwable t) {
                    Log.e(TAG, "3D init failed", t);
                    ready = false;
                    final String msg = t.getMessage() != null ? t.getMessage() : t.toString();
                    post(() -> Pet3DGLView.this.cb.on3DFailed(msg));
                }
            }

            @Override public void onSurfaceChanged(GL10 gl, int width, int height) {
                surfW = Math.max(1, width);
                surfH = Math.max(1, height);
                GLES20.glViewport(0, 0, surfW, surfH);
            }

            @Override public void onDrawFrame(GL10 gl) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
                GLES20.glClearColor(0f, 0f, 0f, 0f);
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
                if (model == null || !ready || program == -1) return;

                long now = SystemClock.elapsedRealtime();
                float tSec = now / 1000f;

                // Base idle 3D motion: gentle turntable sway + breath + bob
                float yaw = baseYawDeg + (float) Math.sin(tSec * 0.55) * 18f;
                float pitch = (float) Math.sin(tSec * 0.80 + 0.6) * 3.5f;
                float roll = (float) Math.sin(tSec * 0.65) * 2.5f;
                float dy = (float) Math.sin(tSec * 2.1) * 0.022f;
                float scale = 1f + (float) Math.sin(tSec * 2.6) * 0.012f;

                float mouth = 0f;
                try { mouth = cb.onGetMouthLevel(); } catch (Exception ignored) {}
                if (mouth > 0.02f) {
                    pitch += (float) Math.sin(now * 0.026) * 8f * mouth;
                    dy += mouth * 0.025f;
                }

                // Triggered action curves
                float ep = (now - actionStartMs) / 1000f;
                float t = -1f, dur = 0f;
                if (actionType.length() > 0 && ep >= 0f) {
                    if ("spin".equals(actionType) || "look-spin".equals(actionType)) dur = 0.95f;
                    else if ("jump".equals(actionType) || "jumping".equals(actionType) || "celebrate".equals(actionType)) dur = 0.85f;
                    else if ("dance".equals(actionType)) dur = 1.15f;
                    else if ("nod".equals(actionType) || "bow".equals(actionType) || "review".equals(actionType)) dur = 0.8f;
                    else if ("wave".equals(actionType) || "waving".equals(actionType) || "stretch".equals(actionType) || "pat".equals(actionType)) dur = 0.85f;
                    else if ("shake".equals(actionType) || "failed".equals(actionType)) dur = 0.8f;
                    else if ("attack".equals(actionType)) dur = 0.55f;
                    else dur = 0.7f;
                    if (ep <= dur) t = ep / dur;
                    else actionType = "";
                }
                if (t >= 0f) {
                    if ("spin".equals(actionType) || "look-spin".equals(actionType)) {
                        float ease = (float) (1 - Math.pow(1 - t, 3));
                        yaw += 360f * ease;
                    } else if ("jump".equals(actionType) || "jumping".equals(actionType) || "celebrate".equals(actionType)) {
                        dy += (float) Math.sin(t * Math.PI) * 0.30f;
                        scale *= 1f + (float) Math.sin(t * Math.PI * 2) * 0.06f;
                    } else if ("dance".equals(actionType)) {
                        dy += Math.abs((float) Math.sin(t * Math.PI * 3)) * 0.14f;
                        roll += (float) Math.sin(t * Math.PI * 6) * 10f;
                        yaw += (float) Math.sin(t * Math.PI * 4) * 25f;
                    } else if ("nod".equals(actionType) || "bow".equals(actionType) || "review".equals(actionType)) {
                        pitch += (float) Math.sin(t * Math.PI * 2) * 16f;
                    } else if ("shake".equals(actionType) || "failed".equals(actionType)) {
                        roll += (float) Math.sin(t * Math.PI * 12) * (1 - t) * 14f;
                        yaw += (float) Math.sin(t * Math.PI * 10) * (1 - t) * 20f;
                    } else if ("attack".equals(actionType)) {
                        pitch -= (float) Math.sin(t * Math.PI) * 16f;
                        dy += (float) Math.sin(t * Math.PI) * 0.14f;
                        scale += (float) Math.sin(t * Math.PI) * 0.06f;
                    } else {
                        roll += (float) Math.sin(t * Math.PI * 4) * 11f;
                        dy += Math.abs((float) Math.sin(t * Math.PI * 2)) * 0.05f;
                    }
                }

                Matrix.setIdentityM(modelM, 0);
                Matrix.translateM(modelM, 0, 0f, dy, 0f);
                Matrix.rotateM(modelM, 0, yaw, 0f, 1f, 0f);
                Matrix.rotateM(modelM, 0, pitch, 1f, 0f, 0f);
                Matrix.rotateM(modelM, 0, roll, 0f, 0f, 1f);
                Matrix.scaleM(modelM, 0, scale, scale, scale);

                Matrix.setLookAtM(viewM, 0, 0f, 0.04f, 3.05f, 0f, -0.02f, 0f, 0f, 1f, 0f);
                Matrix.perspectiveM(projM, 0, 36f, (float) surfW / (float) surfH, 0.3f, 20f);
                Matrix.multiplyMM(mvM, 0, projM, 0, viewM, 0);
                Matrix.multiplyMM(mvpM, 0, mvM, 0, modelM, 0);

                GLES20.glUseProgram(program);
                GLES20.glUniformMatrix4fv(uMvp, 1, false, mvpM, 0);
                GLES20.glUniformMatrix4fv(uModel, 1, false, modelM, 0);
                model.draw(aPos, aNormal, aUV, uTex, uHasTex, uColor);
                lastMs = now;
            }
        });
        setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
    }

    void playAction(final String type) {
        queueEvent(() -> {
            actionType = type == null ? "wave" : type;
            actionStartMs = SystemClock.elapsedRealtime();
        });
    }

    private static int buildProgram(String vert, String frag) throws Exception {
        int vs = compileShader(GLES20.GL_VERTEX_SHADER, vert);
        int fs = compileShader(GLES20.GL_FRAGMENT_SHADER, frag);
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, vs);
        GLES20.glAttachShader(p, fs);
        GLES20.glLinkProgram(p);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
        GLES20.glDeleteShader(vs);
        GLES20.glDeleteShader(fs);
        if (ok[0] == 0) {
            String log = GLES20.glGetProgramInfoLog(p);
            GLES20.glDeleteProgram(p);
            throw new Exception("3D shader link failed: " + log);
        }
        return p;
    }

    private static int compileShader(int type, String src) throws Exception {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) {
            String log = GLES20.glGetShaderInfoLog(s);
            GLES20.glDeleteShader(s);
            throw new Exception("3D shader compile failed: " + log);
        }
        return s;
    }

    void releaseSafely() {
        ready = false;
        try {
            queueEvent(() -> {
                if (model != null) { model.releaseGl(); model = null; }
                if (program != -1) { GLES20.glDeleteProgram(program); program = -1; }
            });
        } catch (Exception ignored) {}
        try { onPause(); } catch (Exception ignored) {}
    }
}
