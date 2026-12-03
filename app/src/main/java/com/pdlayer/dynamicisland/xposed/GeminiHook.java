package com.pdlayer.dynamicisland.xposed;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.WeakHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * Gemini card. Gemini runs inside the Google app (process ":search", activity ...robin.main.MainActivity) and
 * talks to robinfrontend-pa.googleapis.com over gRPC on Cronet bidirectional streams. One answer is one
 * call of the server method assistant.mobile.robin.RobinService/ProcessQuery: it streams for the whole
 * answer and ends when the answer is complete, also while Gemini is in the background.
 *
 * The response body is not read. Only the start and the end of ProcessQuery are tracked:
 * started -> "working", succeeded -> "done", failed / cancelled (Stop pressed) -> card removed.
 * Callbacks are found by hooking the constructors of the public Cronet callback base classes, so no obfuscated
 * class of the Google app is used; the match is by the server method name.
 */
final class GeminiHook {
    static final String PACKAGE = "com.google.android.googlequicksearchbox";
    private static final String QUERY = "RobinService/ProcessQuery";
    private static final String[] METHODS = {
            "onResponseStarted", "onReadCompleted", "onSucceeded", "onFailed", "onCanceled",
            "onResponseHeadersReceived", "onResponseTrailersReceived"};

    private static final Set<Class<?>> SEEN = Collections.synchronizedSet(new HashSet<>());
    private static final Set<Class<?>> DECLARED = Collections.synchronizedSet(new HashSet<>());
    /** Streams of ProcessQuery calls that are still running (weak: a lost stream cannot pin the card). */
    private static final Set<Object> ACTIVE = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private GeminiHook() {
    }

    static void install(ClassLoader cl) {
        AssistantReporter.app = "gemini";
        int n = hookBase(cl, "org.chromium.net.BidirectionalStream$Callback")
                + hookBase(cl, "org.chromium.net.UrlRequest$Callback");
        XLog.i("gemini hooks: " + n);
    }

    private static int hookBase(ClassLoader cl, String name) {
        Class<?> base;
        try {
            base = Class.forName(name, false, cl);
        } catch (Throwable t) {
            XLog.i("gemini: no " + name);
            return 0;
        }
        Set<?> set = XposedBridge.hookAllConstructors(base, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                try {
                    hookClass(p.thisObject.getClass(), base);
                } catch (Throwable t) {
                    XLog.e("gemini callback class", t);
                }
            }
        });
        return set == null ? 0 : set.size();
    }

    private static void hookClass(Class<?> c, Class<?> base) {
        if (!SEEN.add(c)) return;
        for (Class<?> k = c; k != null && k != base && k != Object.class; k = k.getSuperclass()) {
            if (!DECLARED.add(k)) continue;
            for (Method m : k.getDeclaredMethods()) {
                if (Modifier.isAbstract(m.getModifiers()) || !in(m.getName())) continue;
                XposedBridge.hookMethod(m, CALLBACK);
            }
        }
    }

    private static final XC_MethodHook CALLBACK = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam p) {
            try {
                Object[] a = p.args;
                if (a == null || a.length == 0 || a[0] == null) return;
                on(p.method.getName(), a[0], a.length > 1 ? a[1] : null);
            } catch (Throwable ignored) {
            }
        }
    };

    private static void on(String name, Object stream, Object info) {
        boolean end = "onSucceeded".equals(name) || "onFailed".equals(name) || "onCanceled".equals(name);
        if (end) {
            if (!ACTIVE.remove(stream)) return;
            boolean ok = "onSucceeded".equals(name);
            XLog.i("gemini: answer " + (ok ? "done" : name.substring(2).toLowerCase()) + ", still running=" + ACTIVE.size());
            if (ACTIVE.isEmpty()) AssistantReporter.finished(ok);
            return;
        }
        if (ACTIVE.contains(stream) || info == null || !isQuery(info)) return;
        boolean first = ACTIVE.isEmpty();
        ACTIVE.add(stream);
        if (first) {
            XLog.i("gemini: answer started");
            AssistantReporter.working();
        }
    }

    private static boolean isQuery(Object info) {
        try {
            Object u = info.getClass().getMethod("getUrl").invoke(info);
            if (u == null) return false;
            String s = u.toString();
            int q = s.indexOf('?');
            if (q >= 0) s = s.substring(0, q);
            return s.endsWith(QUERY);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean in(String s) {
        for (String x : METHODS) if (x.equals(s)) return true;
        return false;
    }
}
