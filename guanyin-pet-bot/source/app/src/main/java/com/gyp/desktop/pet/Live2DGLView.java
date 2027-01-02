package com.gyp.desktop.pet;

import android.content.Context;
import android.graphics.PixelFormat;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.os.SystemClock;
import android.util.Log;

import com.live2d.sdk.cubism.framework.CubismFramework;
import com.live2d.sdk.cubism.framework.ICubismLoadFileFunction;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Transparent-background native Live2D OpenGL ES 2.0 view hosted inside PetService overlay. */
final class Live2DGLView extends GLSurfaceView {
    private static final String TAG = "GypLive2DView";
    private static volatile boolean frameworkReady = false;

    interface Callback {
        float onGetMouthLevel();
        void onLive2DReady();
        void onLive2DFailed(String error);
    }

    private final Callback cb;
    private Live2DCharacterModel model;
    private int surfW = 1, surfH = 1;
    private volatile boolean ready = false;

    Live2DGLView(Context context, Callback cb) {
        super(context);
        this.cb = cb;
        setEGLContextClientVersion(2);
        setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        getHolder().setFormat(PixelFormat.TRANSLUCENT);
        setZOrderOnTop(true);
        setPreserveEGLContextOnPause(false);
        setRenderer(new Renderer() {
            @Override public void onSurfaceCreated(GL10 gl, EGLConfig config) {
                GLES20.glClearColor(0f, 0f, 0f, 0f);
                try {
                    ensureFramework(context.getApplicationContext());
                    if (model == null) {
                        model = new Live2DCharacterModel();
                        model.load(getContext().getAssets(), "live2d/guanyin", surfW, surfH);
                        model.resize(surfW, surfH);
                    }
                    ready = true;
                    post(() -> Live2DGLView.this.cb.onLive2DReady());
                } catch (Throwable t) {
                    Log.e(TAG, "Live2D init failed", t);
                    ready = false;
                    final String msg = t.getMessage() != null ? t.getMessage() : t.toString();
                    post(() -> Live2DGLView.this.cb.onLive2DFailed(msg));
                }
            }

            @Override public void onSurfaceChanged(GL10 gl, int width, int height) {
                surfW = Math.max(1, width);
                surfH = Math.max(1, height);
                GLES20.glViewport(0, 0, surfW, surfH);
                if (model != null) model.resize(surfW, surfH);
            }

            @Override public void onDrawFrame(GL10 gl) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
                GLES20.glClearColor(0f, 0f, 0f, 0f);
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
                if (model != null && ready) {
                    float mouth = cb.onGetMouthLevel();
                    boolean talking = mouth > 0.015f;
                    model.updateAndDraw(surfW, surfH, mouth, talking, SystemClock.elapsedRealtime());
                }
            }
        });
        setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
    }

    private static synchronized void ensureFramework(Context app) throws Exception {
        if (frameworkReady && CubismFramework.isInitialized()) return;
        CubismFramework.Option opt = new CubismFramework.Option();
        opt.loggingLevel = com.live2d.sdk.cubism.framework.CubismFrameworkConfig.LogLevel.WARNING;
        opt.logFunction = message -> Log.d(TAG, message);
        opt.loadFileFunction = new ICubismLoadFileFunction() {
            @Override public byte[] load(String path) {
                try (java.io.InputStream in = app.getAssets().open(path)) {
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                    return out.toByteArray();
                } catch (Exception e) {
                    Log.w(TAG, "asset load miss: " + path);
                    return new byte[0];
                }
            }
        };
        CubismFramework.cleanUp();
        CubismFramework.startUp(opt);
        CubismFramework.initialize();
        frameworkReady = true;
        Log.i(TAG, "CubismFramework started & initialized");
    }

    void playAction(final String action) {
        queueEvent(() -> { if (model != null) model.triggerAction(action); });
    }

    void setLook(final float xDeg, final float yDeg) {
        queueEvent(() -> { if (model != null) model.setLookOffset(xDeg, yDeg); });
    }

    void releaseSafely() {
        ready = false;
        try {
            queueEvent(() -> {
                if (model != null) { model.releaseModel(); model = null; }
            });
        } catch (Exception ignored) {}
        try { onPause(); } catch (Exception ignored) {}
    }
}
