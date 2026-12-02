package com.pdlayer.dynamicisland.island;

import android.animation.ValueAnimator;
import android.view.animation.PathInterpolator;

import com.pdlayer.dynamicisland.Settings;

/**
 * Motion tokens per island style and the system animation scale.
 *
 * Spring parameters are (response, dampingRatio). With this Spring model response equals Apple's
 * spring "duration" and bounce = 1 - dampingRatio.
 *  - One UI: Samsung's guide has no springs and its basic curve has no overshoot, so transitions are
 *    critically damped (bounce 0); overshoot stays only in micro interactions (press, pulse).
 *  - iOS: Apple recommends bounce 0..0.3 and calls more than ~0.4 too exaggerated for UI, so bounce <= 0.3.
 *  - MIUIX: no public HyperOS motion spec; bounce is capped at 0.35.
 */
final class Motion {
    private Motion() {
    }

    /** One UI Basic Path Interpolator (Samsung One UI design guide, Motion). */
    static final PathInterpolator ONEUI_BASIC = new PathInterpolator(0.22f, 0.25f, 0f, 1f);
    /** SESL SINE_OUT_80. */
    static final PathInterpolator SINE_OUT_80 = new PathInterpolator(0.17f, 0.17f, 0.2f, 1f);
    /** SESL SINE_IN_OUT_80. */
    static final PathInterpolator SINE_IN_OUT_80 = new PathInterpolator(0.33f, 0f, 0.2f, 1f);

    static final class Spec {
        final float response;
        final float damping;

        Spec(float response, float damping) {
            this.response = response;
            this.damping = damping;
        }
    }

    static final class Style {
        Spec pill;          // width / height of the pill
        Spec pulse;
        Spec offset;        // horizontal offset settle
        Spec split;         // pill <-> bubble bridge
        Spec offsetSettle;  // recentre after geometry change
        Spec pillHeight;    // height on mode changes
        Spec incomingWidth; // width when new compact content arrives
        Spec regrowWidth;
        Spec regrowHeight;
        Spec splitMerge;
        Spec bubblePop;
        Spec absorb;
        Spec stackX;
        Spec stackY;
        Spec cardDx;
        Spec cardOpenY;
        Spec cardOpenW;
        Spec cardOpenH;
    }

    private static final Style ONEUI = new Style();
    private static final Style IOS = new Style();
    private static final Style MIUIX = new Style();

    static {
        ONEUI.pill = new Spec(0.36f, 1f);
        ONEUI.pulse = new Spec(0.28f, 0.85f);
        ONEUI.offset = new Spec(0.32f, 1f);
        ONEUI.split = new Spec(0.36f, 1f);
        ONEUI.offsetSettle = new Spec(0.42f, 1f);
        ONEUI.pillHeight = new Spec(0.32f, 1f);
        ONEUI.incomingWidth = new Spec(0.40f, 1f);
        ONEUI.regrowWidth = new Spec(0.38f, 1f);
        ONEUI.regrowHeight = new Spec(0.34f, 1f);
        ONEUI.splitMerge = new Spec(0.42f, 1f);
        ONEUI.bubblePop = new Spec(0.34f, 1f);
        ONEUI.absorb = new Spec(0.32f, 1f);
        ONEUI.stackX = new Spec(0.42f, 1f);
        ONEUI.stackY = new Spec(0.46f, 1f);
        ONEUI.cardDx = new Spec(0.42f, 1f);
        ONEUI.cardOpenY = new Spec(0.40f, 1f);
        ONEUI.cardOpenW = new Spec(0.36f, 1f);
        ONEUI.cardOpenH = new Spec(0.40f, 1f);

        IOS.pill = new Spec(0.34f, 0.76f);
        IOS.pulse = new Spec(0.28f, 0.72f);
        IOS.offset = new Spec(0.32f, 0.78f);
        IOS.split = new Spec(0.38f, 0.72f);
        IOS.offsetSettle = new Spec(0.42f, 0.78f);
        IOS.pillHeight = new Spec(0.32f, 0.8f);
        IOS.incomingWidth = new Spec(0.45f, 0.72f);
        IOS.regrowWidth = new Spec(0.38f, 0.72f);
        IOS.regrowHeight = new Spec(0.34f, 0.75f);
        IOS.splitMerge = new Spec(0.46f, 0.72f);
        IOS.bubblePop = new Spec(0.34f, 0.72f);
        IOS.absorb = new Spec(0.32f, 0.7f);
        IOS.stackX = new Spec(0.42f, 0.72f);
        IOS.stackY = new Spec(0.46f, 0.72f);
        IOS.cardDx = new Spec(0.42f, 0.72f);
        IOS.cardOpenY = new Spec(0.46f, 0.74f);
        IOS.cardOpenW = new Spec(0.40f, 0.76f);
        IOS.cardOpenH = new Spec(0.48f, 0.78f);

        MIUIX.pill = new Spec(0.40f, 0.74f);
        MIUIX.pulse = new Spec(0.30f, 0.65f);
        MIUIX.offset = new Spec(0.35f, 0.70f);
        MIUIX.split = new Spec(0.42f, 0.65f);
        MIUIX.offsetSettle = new Spec(0.42f, 0.75f);
        MIUIX.pillHeight = new Spec(0.32f, 0.8f);
        MIUIX.incomingWidth = new Spec(0.45f, 0.65f);
        MIUIX.regrowWidth = new Spec(0.38f, 0.7f);
        MIUIX.regrowHeight = new Spec(0.34f, 0.75f);
        MIUIX.splitMerge = new Spec(0.46f, 0.65f);
        MIUIX.bubblePop = new Spec(0.34f, 0.65f);
        MIUIX.absorb = new Spec(0.32f, 0.65f);
        MIUIX.stackX = new Spec(0.42f, 0.65f);
        MIUIX.stackY = new Spec(0.46f, 0.65f);
        MIUIX.cardDx = new Spec(0.42f, 0.65f);
        MIUIX.cardOpenY = new Spec(0.46f, 0.74f);
        MIUIX.cardOpenW = new Spec(0.40f, 0.76f);
        MIUIX.cardOpenH = new Spec(0.48f, 0.78f);
    }

    private static volatile int style = Settings.STYLE_ONEUI9;

    static Style forStyle(int st) {
        style = st;
        if (st == Settings.STYLE_IOS) return IOS;
        if (st == Settings.STYLE_MIUIX) return MIUIX;
        return ONEUI;
    }

    static boolean oneUi() {
        int st = style;
        return st != Settings.STYLE_IOS && st != Settings.STYLE_MIUIX;
    }

    /** System animator duration scale ("Animation duration scale" / "Remove animations"); 0 means animations are off. */
    static float durationScale() {
        float s = ValueAnimator.getDurationScale();
        return s < 0f ? 1f : s;
    }

    static boolean reduced() {
        return durationScale() == 0f;
    }
}
