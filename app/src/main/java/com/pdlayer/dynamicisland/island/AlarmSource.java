package com.pdlayer.dynamicisland.island;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;

import com.pdlayer.dynamicisland.xposed.XLog;

import java.util.List;

/**
 * Alarm in the island:
 *  - countdown to the next alarm (AlarmManager.getNextAlarmClock) during the last 15 minutes;
 *  - the ringing alarm (or finished timer) from the clock app's full-screen alarm notification,
 *    with that notification's own buttons (snooze / dismiss) in the card.
 */
final class AlarmSource {
    static final long LEAD_MS = 15 * 60_000L;
    private static final int ACCENT = 0xFFFF9F0A;

    private final Context ctx;
    private final Runnable onChange;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::changed;
    private AlarmManager.AlarmClockInfo next;
    private StatusBarNotification ringing;
    private IslandItem ringingItem;

    AlarmSource(Context ctx, Runnable onChange) {
        this.ctx = ctx;
        this.onChange = onChange;
    }

    void start() {
        try {
            ctx.registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    readNext();
                    onChange.run();
                }
            }, new IntentFilter(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED), Context.RECEIVER_NOT_EXPORTED);
        } catch (Throwable t) {
            XLog.e("alarm receiver failed", t);
        }
        readNext();
    }

    private void readNext() {
        try {
            AlarmManager am = ctx.getSystemService(AlarmManager.class);
            next = am == null ? null : am.getNextAlarmClock();
        } catch (Throwable t) {
            next = null;
            XLog.e("next alarm read failed", t);
        }
        schedule();
    }

    /** Wake up when the countdown should appear, and again when the alarm time has passed. */
    private void schedule() {
        main.removeCallbacks(tick);
        if (next == null) return;
        long now = System.currentTimeMillis();
        long trigger = next.getTriggerTime();
        long delay = now < trigger - LEAD_MS ? trigger - LEAD_MS - now : trigger - now + 1000;
        if (delay > 0 && delay < 2 * 24 * 3600_000L) main.postDelayed(tick, delay);
    }

    private void changed() {
        schedule();
        onChange.run();
    }

    /** Main thread. Finds the clock app's ringing alarm (category alarm + full-screen intent). */
    void onNotifications(List<StatusBarNotification> all) {
        StatusBarNotification found = null;
        for (StatusBarNotification sbn : all) {
            Notification n = sbn.getNotification();
            if (n != null && Notification.CATEGORY_ALARM.equals(n.category) && n.fullScreenIntent != null) {
                found = sbn;
                break;
            }
        }
        boolean changed = found == null ? ringing != null
                : ringing == null || !found.getKey().equals(ringing.getKey()) || found.getPostTime() != ringing.getPostTime();
        ringing = found;
        if (changed) {
            ringingItem = null;
            onChange.run();
        }
    }

    void collect(List<IslandItem> out) {
        if (!IslandSettings.alarm()) return;
        if (ringing != null) {
            if (ringingItem == null) ringingItem = ringingItem(ringing);
            if (ringingItem != null) out.add(ringingItem);
            return;
        }
        if (next == null) return;
        long now = System.currentTimeMillis();
        long trigger = next.getTriggerTime();
        if (now < trigger - LEAD_MS || now >= trigger) return;
        out.add(countdownItem(trigger, next.getShowIntent()));
    }

    private IslandItem countdownItem(long trigger, PendingIntent show) {
        IslandItem it = new IslandItem("alarm:next");
        it.kind = IslandItem.Kind.TIMER;
        String pkg = show != null ? show.getCreatorPackage() : null;
        it.packageName = pkg != null ? pkg : ctx.getPackageName();
        Drawable icon = appIcon(pkg);
        if (icon != null) {
            it.icon = icon;
            it.cardIcon = icon;
            it.appIcon = icon;
            it.iconIsImage = true;
        }
        it.accent = ACCENT;
        it.trailing = IslandItem.Trailing.CHRONOMETER;
        it.chronoCountDown = true;
        it.chronoBase = trigger; // IslandView counts chronometers against System.currentTimeMillis()
        it.trailingColor = ACCENT;
        it.title = "Будильник";
        it.subtitle = "в " + android.text.format.DateFormat.getTimeFormat(ctx).format(new java.util.Date(trigger));
        it.contentIntent = show;
        it.postTime = trigger;
        return it;
    }

    private IslandItem ringingItem(StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        IslandItem it = new IslandItem("alarm:ringing:" + sbn.getKey());
        it.kind = IslandItem.Kind.ALARM;
        it.packageName = sbn.getPackageName();
        it.userId = sbn.getUserId();
        it.postTime = sbn.getPostTime();
        Drawable icon = appIcon(sbn.getPackageName());
        if (icon != null) {
            it.icon = icon;
            it.cardIcon = icon;
            it.appIcon = icon;
            it.iconIsImage = true;
        }
        it.accent = ACCENT;
        it.pulsingDot = true;
        CharSequence title = n.extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text = n.extras.getCharSequence(Notification.EXTRA_TEXT);
        it.title = title != null && title.length() > 0 ? title : "Будильник";
        it.subtitle = text;
        it.trailing = IslandItem.Trailing.TEXT;
        it.trailingText = android.text.format.DateFormat.getTimeFormat(ctx).format(new java.util.Date());
        it.trailingColor = ACCENT;
        it.contentIntent = n.fullScreenIntent != null ? n.fullScreenIntent : n.contentIntent;
        if (n.actions != null) {
            for (Notification.Action a : n.actions) {
                if (a == null || a.actionIntent == null) continue;
                Drawable ai = null;
                try {
                    if (a.getIcon() != null) ai = a.getIcon().loadDrawable(ctx);
                } catch (Throwable ignored) {
                    // icon from another package may fail to load; the button falls back to its title
                }
                it.actions.add(new IslandItem.Action(a.title, ai, a.actionIntent, null, false));
                if (it.actions.size() == 3) break;
            }
        }
        return it;
    }

    private Drawable appIcon(String pkg) {
        if (pkg == null) return null;
        try {
            return ctx.getPackageManager().getApplicationIcon(pkg);
        } catch (Throwable t) {
            return null;
        }
    }
}
