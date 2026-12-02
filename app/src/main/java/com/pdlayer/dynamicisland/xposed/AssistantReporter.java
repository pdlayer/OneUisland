package com.pdlayer.dynamicisland.xposed;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class AssistantReporter {
    static final String ACTION = "com.pdlayer.dynamicisland.CLAUDE";
    static String app = "claude";
    static final String WORKING = "working";
    static final String QUESTION = "question";
    static final String PERMISSION = "permission";
    static final String DONE = "done";
    static final String IDLE = "idle";
    private static final int MAX_STAGES = 3;
    private static final long SEND_MS = 300;

    private static final List<String> stages = new ArrayList<>();
    private static final List<String> kinds = new ArrayList<>();
    private static final java.util.Set<String> tasks = new java.util.LinkedHashSet<>();
    private static String state = IDLE;
    private static String question;
    private static String sentState = IDLE;
    private static boolean posted;
    private static long sentAt;
    private static Handler handler;

    private AssistantReporter() {
    }

    static synchronized void working() {
        if (!WORKING.equals(state)) question = null;
        state = WORKING;
        schedule();
    }

    static synchronized void stage(String kind, String text) {
        if (text == null) return;
        String t = text.replace('\n', ' ').trim();
        if (t.isEmpty()) return;
        if (t.length() > 90) t = t.substring(0, 89).trim() + "…";
        if (!stages.isEmpty() && stages.get(stages.size() - 1).equals(t)) return;
        stages.add(t);
        kinds.add(kind);
        while (stages.size() > MAX_STAGES) {
            stages.remove(0);
            kinds.remove(0);
        }
        if (!QUESTION.equals(state) && !PERMISSION.equals(state)) state = WORKING;
        schedule();
    }

    static synchronized void ask(String text, boolean permission) {
        if (text == null || text.trim().isEmpty()) return;
        question = text.trim();
        state = permission ? PERMISSION : QUESTION;
        schedule();
    }

    static synchronized void pendingQuestion(String text) {
        if (text != null && !text.trim().isEmpty()) question = text.trim();
    }

    /**
     * Stream watchdog (ChatGPT): every chunk of the response stream calls this. If the stream goes quiet
     * while still "working", the answer is treated as finished: 8 s once the answer text is streaming
     * (tokens arrive continuously), 60 s while the model is only thinking or using tools. Covers streams
     * whose end marker is missed (stopped generation, app sent to background, changed protocol).
     */
    static synchronized void streamActivity(boolean answering) {
        if (handler == null) handler = new Handler(Looper.getMainLooper());
        handler.removeCallbacks(streamIdle);
        handler.postDelayed(streamIdle, answering ? 8_000 : 60_000);
    }

    private static final Runnable streamIdle = () -> {
        synchronized (AssistantReporter.class) {
            if (WORKING.equals(state)) finished(true);
        }
    };

    static synchronized void finished(boolean ok) {
        if (handler != null) handler.removeCallbacks(streamIdle);
        if (question != null && !PERMISSION.equals(state)) state = QUESTION;
        else if (!PERMISSION.equals(state)) state = ok ? DONE : IDLE;
        schedule();
    }

    static synchronized void taskStarted(String id) {
        if (id == null || !tasks.add(id)) return;
        schedule();
    }

    static synchronized void taskEnded(String id) {
        if (id == null || !tasks.remove(id)) return;
        schedule();
    }

    static String label(String en, String ru) {
        return "ru".equals(Locale.getDefault().getLanguage()) ? ru : en;
    }

    private static boolean foregroundWatch;

    /**
     * Runs in the assistant app's process: when the user opens the app (any of its activities resumes)
     * after the answer is done, the island card is cleared; the answer is now on screen anyway.
     */
    private static void watchForeground() {
        if (foregroundWatch) return;
        try {
            android.app.Application application = (android.app.Application) Class.forName("android.app.ActivityThread")
                    .getMethod("currentApplication").invoke(null);
            if (application == null) return;
            foregroundWatch = true;
            XLog.i("assistant " + app + ": watching activity resumes");
            application.registerActivityLifecycleCallbacks(new android.app.Application.ActivityLifecycleCallbacks() {
                @Override
                public void onActivityResumed(android.app.Activity a) {
                    synchronized (AssistantReporter.class) {
                        XLog.i("assistant " + app + ": activity resumed, state=" + state);
                        if (!DONE.equals(state)) return;
                        state = IDLE;
                        stages.clear();
                        kinds.clear();
                        question = null;
                        schedule();
                    }
                }

                @Override public void onActivityCreated(android.app.Activity a, android.os.Bundle b) { }
                @Override public void onActivityStarted(android.app.Activity a) { }
                @Override public void onActivityPaused(android.app.Activity a) { }
                @Override public void onActivityStopped(android.app.Activity a) { }
                @Override public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) { }
                @Override public void onActivityDestroyed(android.app.Activity a) { }
            });
        } catch (Throwable t) {
            XLog.e("assistant foreground watch", t);
        }
    }

    private static void schedule() {
        if (handler == null) handler = new Handler(Looper.getMainLooper());
        watchForeground();
        if (posted) return;
        posted = true;
        long wait = Math.max(0, SEND_MS - (SystemClock.uptimeMillis() - sentAt));
        handler.postDelayed(AssistantReporter::send, wait);
    }

    private static final Runnable heartbeat = AssistantReporter::schedule;

    private static void send() {
        String out;
        String[] list;
        String[] kindList;
        String q;
        int running;
        synchronized (AssistantReporter.class) {
            running = tasks.size();
            posted = false;
            sentAt = SystemClock.uptimeMillis();
            out = state;
            if (DONE.equals(out) && !WORKING.equals(sentState) && !DONE.equals(sentState)) out = IDLE;
            if (!out.equals(sentState)) XLog.i("assistant " + app + ": send " + sentState + " -> " + out);
            sentState = out;
            list = stages.toArray(new String[0]);
            kindList = kinds.toArray(new String[0]);
            q = question;
            handler.removeCallbacks(heartbeat);
            if (!IDLE.equals(state) && !DONE.equals(state) || !tasks.isEmpty()) handler.postDelayed(heartbeat, 20_000);
        }
        try {
            Context ctx = (Context) Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
            if (ctx == null) return;
            Intent i = new Intent(ACTION).setPackage("com.android.systemui");
            i.putExtra("state", out);
            i.putExtra("app", app);
            i.putExtra("stages", list);
            i.putExtra("kinds", kindList);
            if (q != null) i.putExtra("question", q);
            i.putExtra("tasks", running);
            ctx.sendBroadcast(i);
        } catch (Throwable t) {
            XLog.e("claude send", t);
        }
    }
}
