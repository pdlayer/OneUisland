package com.pdlayer.dynamicisland.xposed;

import android.app.BroadcastOptions;
import android.content.Context;
import android.content.Intent;

/**
 * Runs in the NFC service (com.android.nfc). When a contactless reader activates card emulation
 * (a wallet paying over HCE, or an off-host secure element AID), tells SystemUI so the island can
 * show the payment and wait for the bank notification. Only a start/end signal is sent, no APDU data.
 */
final class NfcPayHook {
    static final String PACKAGE = "com.android.nfc";
    static final String ACTION = "com.pdlayer.dynamicisland.NFC_PAY";
    private static final String HCE = "com.android.nfc.cardemulation.HostEmulationManager";
    private static long lastStart;

    private NfcPayHook() {
    }

    static void install(ClassLoader cl) {
        int n = Refl.hookAll(cl, HCE, "onHostEmulationActivated", SafeHook.after("nfc hce on", p -> send("start")));
        n += Refl.hookAll(cl, HCE, "onOffHostAidSelected", SafeHook.after("nfc offhost", p -> send("start")));
        n += Refl.hookAll(cl, HCE, "onHostEmulationDeactivated", SafeHook.after("nfc hce off", p -> send("end")));
        XLog.i("nfc pay hooks: " + n);
    }

    private static void send(String state) {
        long now = android.os.SystemClock.uptimeMillis();
        if ("start".equals(state)) {
            if (now - lastStart < 1500) return; // one tap fires several activations
            lastStart = now;
        }
        try {
            Context ctx = (Context) Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
            if (ctx == null) return;
            Intent i = new Intent(ACTION).setPackage("com.android.systemui").putExtra("state", state);
            BroadcastOptions o = BroadcastOptions.makeBasic();
            o.setShareIdentityEnabled(true);
            ctx.sendBroadcast(i, null, o.toBundle());
        } catch (Throwable t) {
            XLog.e("nfc pay broadcast failed", t);
        }
    }
}
