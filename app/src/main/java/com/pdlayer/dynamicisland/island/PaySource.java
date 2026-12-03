package com.pdlayer.dynamicisland.island;

import android.app.Notification;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.StatusBarNotification;

import com.pdlayer.dynamicisland.xposed.XLog;

import java.util.List;
import java.util.Locale;

/**
 * Card payment in the island: contactless tap (signal from the NFC service hook) -> waiting for the bank
 * -> the bank push / SMS parsed into amount, merchant, card and balance.
 * Without a tap, a purchase notification from a bank app is shown too.
 */
final class PaySource {
    static final int TAP = 1;
    static final int WAIT = 2;
    static final int DONE = 3;
    static final int ACCENT = 0xFF34C759;
    private static final long TAP_MAX_MS = 20_000;
    private static final long WAIT_MS = 45_000;
    private static final long DONE_MS = 9_000;
    private static final long TAP_WINDOW_MS = 90_000;
    private static final String[] BANKISH = {"bank", "kaspi", "halyk", "jusan", "freedom", "sber", "tinkoff", "tbank",
            "alfa", "vtb", "bcc", "forte", "homecredit", "raiffeisen", "otp", "eubank", "wallet", "spay", "pay"};
    private static final String[] SMS = {"messaging", "mms", "sms"};
    /** Bank apps matched by exact package name (checked before the BANKISH substrings). */
    private static final java.util.Set<String> KNOWN_BANKS = new java.util.HashSet<>(java.util.Arrays.asList(
            // Russia
            "ru.sberbankmobile",                      // СберБанк Онлайн
            "com.idamob.tinkoff.android",             // Т-Банк
            "ru.vtb24.mobilebanking.android",         // ВТБ Онлайн
            "ru.alfabank.mobile.android",             // Альфа-Банк
            "ru.gazprombank.android.mobilebank.app",  // Газпромбанк
            "ru.raiffeisennews",                      // Райффайзен Банк
            "ru.sovcomcard.halva.v1",                 // Совкомбанк (Халва)
            "ru.ozon.fintech.finance",                // Ozon Банк
            // Kazakhstan
            "kz.kaspi.mobile",                        // Kaspi.kz
            "kz.kkb.homebank",                        // Halyk
            "kz.forte.bank",                          // ForteApp
            "kz.bankffin.app",                        // Freedom Banker
            "kz.bcc.starbanking",                     // ЦентрКредит
            "kz.berekebank.mobile.app"));             // Bereke Bank

    private final Context ctx;
    private final Runnable onChange;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable timeout = this::onTimeout;
    private int state;
    private long tapAt;
    private long stateUntil;
    private long lastSeenPost = System.currentTimeMillis();
    private PayParser.Charge charge;
    private String chargePkg;
    private CharSequence chargeApp;
    private Drawable chargeIcon;
    private String key = "pay";
    private IslandItem item;

    PaySource(Context ctx, Runnable onChange) {
        this.ctx = ctx;
        this.onChange = onChange;
    }

    void start() {
        try {
            ctx.registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    String from = getSentFromPackage();
                    if (TEST_ACTION.equals(i.getAction())) {
                        // test button in the module's settings; only the module itself may trigger it
                        if (MODULE.equals(from)) runTest(i.getStringExtra("title"), i.getStringExtra("text"));
                        return;
                    }
                    if (!"com.android.nfc".equals(from)) return; // only the NFC service
                    if ("start".equals(i.getStringExtra("state"))) onTap();
                    else onTapEnd();
                }
            }, filter(), Context.RECEIVER_EXPORTED);
        } catch (Throwable t) {
            XLog.e("pay receiver failed", t);
        }
    }

    static final String TEST_ACTION = "com.pdlayer.dynamicisland.PAY_TEST";
    private static final String MODULE = "com.pdlayer.dynamicisland";
    static final String TEST_TITLE = "Kaspi Gold";
    static final String TEST_TEXT = "Покупка 2 500 ₸ в MAGNUM CASH&CARRY. Доступно 120 340,50 ₸";

    private static IntentFilter filter() {
        IntentFilter f = new IntentFilter("com.pdlayer.dynamicisland.NFC_PAY");
        f.addAction(TEST_ACTION);
        return f;
    }

    /**
     * Full flow without a terminal: tap (2.5 s) -> waiting for the bank (2 s) -> the given (or sample)
     * notification text run through the same parser as real bank pushes.
     */
    private void runTest(String title, String text) {
        if (text == null || text.trim().isEmpty()) {
            title = TEST_TITLE;
            text = TEST_TEXT;
        }
        final String t = title, x = text;
        main.removeCallbacks(testEnd);
        main.removeCallbacks(testCharge);
        testTitle = t;
        testText = x;
        tapAt = 0;
        onTap();
        main.postDelayed(testEnd, 2500);
        main.postDelayed(testCharge, 4500);
    }

    private String testTitle;
    private String testText;
    private final Runnable testEnd = this::onTapEnd;
    private final Runnable testCharge = this::finishTest;

    private void finishTest() {
        if (state != TAP && state != WAIT) return;
        PayParser.Charge c = PayParser.parse(testTitle, testText);
        if (c == null) {
            c = new PayParser.Charge();
            c.amount = "?";
            c.currency = "";
            c.merchant = "Текст не распознан";
        }
        charge = c;
        chargePkg = ctx.getPackageName();
        chargeIcon = null;
        chargeApp = testTitle != null && !testTitle.isEmpty() ? testTitle : "Тестовая оплата";
        setState(DONE, System.currentTimeMillis() + DONE_MS);
    }

    private void onTap() {
        if (!IslandSettings.payments()) return;
        long now = System.currentTimeMillis();
        if (state == DONE && now - tapAt < 3000) return;
        tapAt = now;
        key = "pay:" + now;
        setState(TAP, now + TAP_MAX_MS);
    }

    private void onTapEnd() {
        if (state == TAP) setState(WAIT, System.currentTimeMillis() + WAIT_MS);
    }

    private void onTimeout() {
        if (state == TAP) setState(WAIT, System.currentTimeMillis() + WAIT_MS);
        else setState(0, 0);
    }

    private long stateAt;

    private void setState(int s, long until) {
        state = s;
        stateAt = System.currentTimeMillis();
        stateUntil = until;
        item = null;
        main.removeCallbacks(timeout);
        if (until > 0) main.postDelayed(timeout, Math.max(0, until - System.currentTimeMillis()));
        onChange.run();
    }

    void onNotifications(List<StatusBarNotification> all) {
        if (!IslandSettings.payments()) return;
        long now = System.currentTimeMillis();
        long newest = lastSeenPost;
        boolean waiting = (state == TAP || state == WAIT) && now - tapAt < TAP_WINDOW_MS;
        for (StatusBarNotification sbn : all) {
            long post = sbn.getPostTime();
            if (post <= lastSeenPost || post < now - 120_000) continue;
            newest = Math.max(newest, post);
            String pkg = sbn.getPackageName();
            if (pkg == null || pkg.equals("com.android.systemui") || pkg.equals(ctx.getPackageName())) continue;
            Notification n = sbn.getNotification();
            if (n == null || n.extras == null) continue;
            CharSequence title = n.extras.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence text = n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
            if (text == null) text = n.extras.getCharSequence(Notification.EXTRA_TEXT);
            PayParser.Charge c = PayParser.parse(title, text);
            if (c == null) continue;
            boolean bank = KNOWN_BANKS.contains(pkg) || has(pkg, BANKISH);
            boolean ok = waiting ? (c.keyword || bank || has(pkg, SMS)) : (bank && c.keyword);
            if (!ok) continue;
            charge = c;
            chargePkg = pkg;
            try {
                chargeIcon = ctx.getPackageManager().getApplicationIcon(pkg);
                chargeApp = ctx.getPackageManager().getApplicationLabel(ctx.getPackageManager().getApplicationInfo(pkg, 0));
            } catch (Throwable t) {
                chargeIcon = null;
                chargeApp = null;
            }
            if (!waiting) key = "pay:" + post;
            lastSeenPost = newest;
            setState(DONE, now + DONE_MS);
            return;
        }
        lastSeenPost = newest;
    }

    private static boolean has(String pkg, String[] tokens) {
        String p = pkg.toLowerCase(Locale.ROOT);
        for (String t : tokens) if (p.contains(t)) return true;
        return false;
    }

    void collect(List<IslandItem> out) {
        if (state == 0 || !IslandSettings.payments()) return;
        if (item == null) item = build();
        out.add(item);
    }

    private IslandItem build() {
        // One key for the whole payment: the pill and the card morph in place between states.
        IslandItem it = new IslandItem(key);
        it.kind = IslandItem.Kind.PAYMENT;
        it.payState = state;
        it.payAt = stateAt;
        it.accent = ACCENT;
        it.postTime = tapAt > 0 ? tapAt : System.currentTimeMillis();
        it.trailing = IslandItem.Trailing.TEXT;
        if (state == DONE && charge != null) {
            it.pay = charge;
            it.packageName = chargePkg;
            it.appName = chargeApp;
            if (chargeIcon != null) {
                it.icon = chargeIcon;
                it.cardIcon = chargeIcon;
                it.appIcon = chargeIcon;
                it.iconIsImage = true;
            } else {
                it.icon = new ContactlessDrawable();
            }
            it.title = charge.merchant != null ? charge.merchant : chargeApp != null ? chargeApp : "Оплата";
            it.subtitle = charge.amountText();
            it.trailingText = charge.amountText();
            it.trailingColor = 0xFFFFFFFF;
        } else {
            it.packageName = ctx.getPackageName();
            it.icon = new ContactlessDrawable();
            it.title = state == TAP ? "Оплата" : "Оплачено";
            it.subtitle = state == TAP ? "Держите телефон у терминала" : "Ждём уведомление банка";
            it.trailingText = state == TAP ? "Оплата" : "\u2022\u2022\u2022";
            it.trailingColor = ACCENT;
        }
        return it;
    }

    /** Contactless symbol: three arcs, drawn white so it reads on the black pill. */
    static final class ContactlessDrawable extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        ContactlessDrawable() {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(0xFFFFFFFF);
        }

        @Override
        public void draw(Canvas c) {
            float s = Math.min(getBounds().width(), getBounds().height());
            float cx = getBounds().exactCenterX() - s * 0.26f;
            float cy = getBounds().exactCenterY();
            p.setStrokeWidth(s * 0.1f);
            for (int k = 1; k <= 3; k++) {
                float rad = s * 0.2f * k;
                r.set(cx - rad, cy - rad, cx + rad, cy + rad);
                c.drawArc(r, -50f, 100f, false, p);
            }
        }

        @Override
        public void setAlpha(int alpha) {
            p.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter cf) {
            p.setColorFilter(cf);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
