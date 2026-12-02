package com.pdlayer.dynamicisland.island;

import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.hardware.HardwareBuffer;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.view.SurfaceControl;
import android.view.View;

import com.pdlayer.dynamicisland.xposed.XLog;

import java.lang.reflect.Array;
import java.lang.reflect.Method;

/**
 * What is on screen under the island, for the Liquid Glass shader.
 * SystemUI may capture the display (it does so for screenshots); the island's own window is excluded, so
 * the glass never samples itself. Frames are captured at half resolution, about 30 times a second, only
 * while cards are being drawn (request() keeps it alive; it stops 300 ms after the last request).
 * Hidden framework API, called by reflection: on any failure it turns itself off and the plain blur is used.
 * Frames stay in memory only and are never saved.
 */
final class Backdrop {
    static final float SCALE = 0.5f;
    private static final long FRAME_MS = 33;
    private static final long IDLE_MS = 300;

    private final View view;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Handler io;
    private volatile long lastRequest;
    private volatile boolean running;
    private volatile boolean failed;
    private boolean logged;
    private final int[] loc = new int[2];
    private volatile int originX;
    private volatile int originY;
    private Bitmap frame;
    private int frameX;
    private int frameY;
    private final Runnable loop = this::captureLoop;

    Backdrop(View view) {
        this.view = view;
    }

    /** Main thread, every frame cards are drawn. */
    void request() {
        if (failed) return;
        lastRequest = SystemClock.uptimeMillis();
        view.getLocationOnScreen(loc);
        originX = loc[0];
        originY = loc[1];
        if (!running) {
            running = true;
            if (io == null) {
                HandlerThread t = new HandlerThread("IslandBackdrop");
                t.start();
                io = new Handler(t.getLooper());
            }
            io.post(loop);
        }
    }

    boolean failed() {
        return failed;
    }

    /** Latest frame (main thread), or null. */
    Bitmap frame() {
        return frame;
    }

    /** Screen position of the view when the current frame was captured. */
    int frameX() {
        return frameX;
    }

    int frameY() {
        return frameY;
    }

    private void captureLoop() {
        if (SystemClock.uptimeMillis() - lastRequest > IDLE_MS) {
            running = false;
            main.post(this::release);
            return;
        }
        long t0 = SystemClock.uptimeMillis();
        final int ox = originX, oy = originY;
        Bitmap bmp;
        try {
            bmp = capture();
        } catch (Throwable t) {
            failed = true;
            running = false;
            XLog.e("liquid glass: screen capture unavailable, using blur", t);
            main.post(this::release);
            return;
        }
        long took = SystemClock.uptimeMillis() - t0;
        if (!logged && bmp != null) {
            logged = true;
            XLog.i("liquid glass: capture ok " + bmp.getWidth() + "x" + bmp.getHeight() + " in " + took + " ms");
        }
        if (bmp != null) {
            main.post(() -> {
                Bitmap old = frame;
                frame = bmp;
                frameX = ox;
                frameY = oy;
                view.postInvalidateOnAnimation();
                // the render thread may still draw the previous frame; recycle it a little later
                if (old != null) main.postDelayed(old::recycle, 100);
            });
        }
        io.postDelayed(loop, Math.max(1, FRAME_MS - took));
    }

    private void release() {
        if (running) return;
        Bitmap old = frame;
        frame = null;
        if (old != null) main.postDelayed(old::recycle, 100);
    }

    private SurfaceControl ownLayer() throws Exception {
        Object vri = View.class.getMethod("getViewRootImpl").invoke(view);
        if (vri == null) throw new IllegalStateException("no ViewRootImpl");
        Object sc = vri.getClass().getMethod("getSurfaceControl").invoke(vri);
        if (!(sc instanceof SurfaceControl) || !((SurfaceControl) sc).isValid()) throw new IllegalStateException("no SurfaceControl");
        return (SurfaceControl) sc;
    }

    /** IWindowManager.captureDisplay(displayId, CaptureArgs, ScreenCaptureListener) with our window excluded. */
    private Bitmap capture() throws Exception {
        Class<?> sc = Class.forName("android.window.ScreenCapture");
        Class<?> builderCls = Class.forName("android.window.ScreenCapture$CaptureArgs$Builder");
        Object b = builderCls.getConstructor().newInstance();
        builderCls.getMethod("setFrameScale", float.class).invoke(b, SCALE);
        Object exclude = Array.newInstance(SurfaceControl.class, 1);
        Array.set(exclude, 0, ownLayer());
        builderCls.getMethod("setExcludeLayers", exclude.getClass()).invoke(b, exclude);
        Object args = builderCls.getMethod("build").invoke(b);
        Object listener = sc.getMethod("createSyncCaptureListener").invoke(null);
        Object wm = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null);
        Method cap = null;
        for (Method m : wm.getClass().getMethods()) {
            if (m.getName().equals("captureDisplay") && m.getParameterTypes().length == 3) {
                cap = m;
                break;
            }
        }
        if (cap == null) throw new NoSuchMethodException("IWindowManager.captureDisplay");
        int displayId = view.getDisplay() != null ? view.getDisplay().getDisplayId() : 0;
        cap.invoke(wm, displayId, args, listener);
        Object shot = listener.getClass().getMethod("getBuffer").invoke(listener);
        if (shot == null) return null;
        HardwareBuffer hb = (HardwareBuffer) shot.getClass().getMethod("getHardwareBuffer").invoke(shot);
        ColorSpace cs = (ColorSpace) shot.getClass().getMethod("getColorSpace").invoke(shot);
        if (hb == null) return null;
        Bitmap bmp = Bitmap.wrapHardwareBuffer(hb, cs != null ? cs : ColorSpace.get(ColorSpace.Named.SRGB));
        hb.close(); // the bitmap keeps its own reference
        return bmp;
    }
}
