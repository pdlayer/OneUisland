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
 * the glass never samples itself. Frames are captured at 1/10 resolution, about 30 times a second, only
 * while cards are being drawn (request() keeps it alive; it stops 300 ms after the last request).
 * Hidden framework API, called by reflection: on any failure it turns itself off and the plain blur is used.
 * Frames stay in memory only and are never saved.
 */
final class Backdrop {
    // 1/10 resolution: the glass is blurred anyway, and capturing is far cheaper than at 1/2
    static final float SCALE = 0.1f;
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

    // ---- capture: the hidden API moved between releases, so it is discovered at runtime ----

    private interface Capturer {
        Bitmap capture(SurfaceControl own, int displayId) throws Exception;
    }

    private Capturer capturer;
    private static final String[] CAPTURE_CLASSES = {
            "android.window.ScreenCaptureInternal", "android.window.ScreenCapture", "android.view.SurfaceControl"};

    private Bitmap capture() throws Exception {
        SurfaceControl own = ownLayer();
        int displayId = view.getDisplay() != null ? view.getDisplay().getDisplayId() : 0;
        if (capturer == null) capturer = resolve(own, displayId);
        return capturer.capture(own, displayId);
    }

    /** Tries every known shape of the API once, keeps the first one that returns a frame. */
    private Capturer resolve(SurfaceControl own, int displayId) throws Exception {
        StringBuilder why = new StringBuilder();
        java.util.List<Capturer> candidates = new java.util.ArrayList<>();
        java.util.List<String> names = new java.util.ArrayList<>();
        // 1. IWindowManager.captureDisplay(int, <Args>, <Listener>): types taken from the method itself, so it
        //    works whether the args class is CaptureArgs, DisplayCaptureArgs or lives in ScreenCaptureInternal.
        Object wm = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null);
        for (Method m : wm.getClass().getMethods()) {
            Class<?>[] pt = m.getParameterTypes();
            if (m.getName().equals("captureDisplay") && pt.length == 3 && pt[0] == int.class) {
                names.add("IWindowManager.captureDisplay(" + pt[1].getName() + ", " + pt[2].getName() + ")");
                candidates.add((o, id) -> {
                    Object args = buildArgs(pt[1], o, null);
                    Object listener = syncListener(pt[2]);
                    m.invoke(wm, id, args, listener);
                    return toBitmap(invokeNoArg(listener, "getBuffer"));
                });
            }
        }
        // 2. static captureDisplay(<DisplayCaptureArgs>) on ScreenCaptureInternal / ScreenCapture / SurfaceControl,
        //    with the physical display token.
        for (String cn : CAPTURE_CLASSES) {
            Class<?> c;
            try {
                c = Class.forName(cn);
            } catch (ClassNotFoundException e) {
                why.append(cn).append(": absent; ");
                continue;
            }
            for (Method m : c.getMethods()) {
                if (!m.getName().equals("captureDisplay") || m.getParameterTypes().length != 1
                        || !java.lang.reflect.Modifier.isStatic(m.getModifiers())) continue;
                Class<?> at = m.getParameterTypes()[0];
                names.add(cn + ".captureDisplay(" + at.getName() + ")");
                candidates.add((o, id) -> toBitmap(m.invoke(null, buildArgs(at, o, displayToken()))));
            }
            for (Class<?> nested : c.getDeclaredClasses()) why.append(nested.getName()).append(' ');
            why.append("; ");
        }
        for (int i = 0; i < candidates.size(); i++) {
            try {
                Bitmap bmp = candidates.get(i).capture(own, displayId);
                if (bmp != null) {
                    XLog.i("liquid glass: using " + names.get(i));
                    return candidates.get(i);
                }
                why.append(names.get(i)).append(": no frame; ");
            } catch (Throwable t) {
                Throwable root = t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null ? t.getCause() : t;
                why.append(names.get(i)).append(": ").append(root).append("; ");
            }
        }
        throw new IllegalStateException("no working capture API. " + why);
    }

    /** Finds the args' Builder (nested in the args class or its parents), sets scale and exclusion, builds. */
    private static Object buildArgs(Class<?> argsCls, SurfaceControl own, Object token) throws Exception {
        Class<?> builderCls = null;
        for (Class<?> c = argsCls; c != null && builderCls == null; c = c.getSuperclass()) {
            for (Class<?> n : c.getDeclaredClasses()) {
                if (n.getSimpleName().equals("Builder")) {
                    builderCls = n;
                    break;
                }
            }
        }
        if (builderCls == null) throw new NoSuchMethodException(argsCls.getName() + ".Builder");
        Object b = null;
        for (java.lang.reflect.Constructor<?> k : builderCls.getConstructors()) {
            Class<?>[] kp = k.getParameterTypes();
            if (kp.length == 0) {
                b = k.newInstance();
                break;
            }
            if (kp.length == 1 && kp[0] == android.os.IBinder.class) b = k.newInstance(token);
        }
        if (b == null) throw new NoSuchMethodException(builderCls.getName() + " constructor");
        for (Method m : builderCls.getMethods()) {
            Class<?>[] mp = m.getParameterTypes();
            if (m.getName().equals("setFrameScale") && mp.length == 1 && mp[0] == float.class) m.invoke(b, SCALE);
            if (m.getName().equals("setExcludeLayers") && mp.length == 1 && mp[0].isArray()) {
                Object arr = Array.newInstance(mp[0].getComponentType(), 1);
                Array.set(arr, 0, own);
                m.invoke(b, arr);
            }
        }
        return builderCls.getMethod("build").invoke(b);
    }

    /** A synchronous listener from the static factory next to the listener type (createSyncCaptureListener). */
    private static Object syncListener(Class<?> listenerCls) throws Exception {
        java.util.List<Class<?>> owners = new java.util.ArrayList<>();
        if (listenerCls.getEnclosingClass() != null) owners.add(listenerCls.getEnclosingClass());
        for (String cn : CAPTURE_CLASSES) {
            try {
                owners.add(Class.forName(cn));
            } catch (ClassNotFoundException ignored) {
                // not on this release
            }
        }
        for (Class<?> o : owners) {
            for (Method m : o.getMethods()) {
                if (java.lang.reflect.Modifier.isStatic(m.getModifiers()) && m.getParameterTypes().length == 0
                        && listenerCls.isAssignableFrom(m.getReturnType())) {
                    return m.invoke(null);
                }
            }
        }
        throw new NoSuchMethodException("sync listener for " + listenerCls.getName());
    }

    /** Physical display token: SurfaceControl API on older releases, DisplayControl on newer ones. */
    private static Object displayToken() throws Exception {
        try {
            Object t = SurfaceControl.class.getMethod("getInternalDisplayToken").invoke(null);
            if (t != null) return t;
        } catch (NoSuchMethodException ignored) {
            // removed in newer releases
        }
        for (String cn : new String[] {"android.view.SurfaceControl", "com.android.server.display.DisplayControl"}) {
            try {
                Class<?> c = Class.forName(cn);
                long[] ids = (long[]) c.getMethod("getPhysicalDisplayIds").invoke(null);
                if (ids != null && ids.length > 0) {
                    Object t = c.getMethod("getPhysicalDisplayToken", long.class).invoke(null, ids[0]);
                    if (t != null) return t;
                }
            } catch (ClassNotFoundException | NoSuchMethodException ignored) {
                // try the next owner
            }
        }
        throw new NoSuchMethodException("display token");
    }

    private static Object invokeNoArg(Object target, String name) throws Exception {
        return target.getClass().getMethod(name).invoke(target);
    }

    /** ScreenshotHardwareBuffer (whatever its class) -> hardware Bitmap. */
    private static Bitmap toBitmap(Object shot) throws Exception {
        if (shot == null) return null;
        HardwareBuffer hb = null;
        ColorSpace cs = null;
        for (Method m : shot.getClass().getMethods()) {
            if (m.getParameterTypes().length != 0) continue;
            if (m.getReturnType() == HardwareBuffer.class && hb == null) hb = (HardwareBuffer) m.invoke(shot);
            else if (m.getReturnType() == ColorSpace.class && cs == null) cs = (ColorSpace) m.invoke(shot);
        }
        if (hb == null) return null;
        Bitmap bmp = Bitmap.wrapHardwareBuffer(hb, cs != null ? cs : ColorSpace.get(ColorSpace.Named.SRGB));
        hb.close(); // the bitmap keeps its own reference
        return bmp;
    }
}
