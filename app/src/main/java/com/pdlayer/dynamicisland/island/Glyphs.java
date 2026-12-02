package com.pdlayer.dynamicisland.island;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

final class Glyphs {
    static final int PLAY = 1;
    static final int PAUSE = 2;
    static final int PREV = 3;
    static final int NEXT = 4;
    static final int BOLT = 5;
    static final int STOP = 6;
    static final int MIC = 7;
    static final int MIC_OFF = 8;
    static final int HANGUP = 9;
    static final int SPEAKER = 10;
    static final int ACCEPT = 11;
    static final int SHARE = 12;

    private static final Path PATH = new Path();
    private static final RectF R = new RectF();

    private Glyphs() {
    }

    static void draw(Canvas c, int glyph, float cx, float cy, float size, Paint paint) {
        float h = size / 2f;
        Path p = PATH;
        p.reset();
        switch (glyph) {
            case PLAY: {
                float w = size * 0.78f;
                float left = cx - w * 0.38f;
                p.moveTo(left, cy - h * 0.82f);
                p.lineTo(left + w * 0.86f, cy);
                p.lineTo(left, cy + h * 0.82f);
                p.close();
                roundJoin(paint, size);
                c.drawPath(p, paint);
                break;
            }
            case PAUSE: {
                float bw = size * 0.22f;
                float gap = size * 0.18f;
                float r = bw * 0.35f;
                R.set(cx - gap / 2f - bw, cy - h * 0.8f, cx - gap / 2f, cy + h * 0.8f);
                c.drawRoundRect(R, r, r, paint);
                R.set(cx + gap / 2f, cy - h * 0.8f, cx + gap / 2f + bw, cy + h * 0.8f);
                c.drawRoundRect(R, r, r, paint);
                break;
            }
            case PREV:
            case NEXT: {
                float dir = glyph == NEXT ? 1f : -1f;
                float tw = size * 0.52f;
                float th = h * 0.72f;
                float barW = size * 0.11f;
                float tip = cx + dir * (tw / 2f);
                float base = cx - dir * (tw / 2f);
                p.moveTo(base, cy - th);
                p.lineTo(tip, cy);
                p.lineTo(base, cy + th);
                p.close();
                roundJoin(paint, size);
                c.drawPath(p, paint);
                paint.setStyle(Paint.Style.FILL);
                float bx = tip + dir * barW * 0.9f;
                R.set(Math.min(bx, bx + dir * barW), cy - th, Math.max(bx, bx + dir * barW), cy + th);
                c.drawRoundRect(R, barW / 2f, barW / 2f, paint);
                break;
            }
            case BOLT: {
                float s = size;
                float x0 = cx - s * 0.5f;
                float y0 = cy - s * 0.5f;
                p.moveTo(x0 + s * 0.58f, y0 + s * 0.04f);
                p.lineTo(x0 + s * 0.20f, y0 + s * 0.56f);
                p.lineTo(x0 + s * 0.47f, y0 + s * 0.56f);
                p.lineTo(x0 + s * 0.40f, y0 + s * 0.96f);
                p.lineTo(x0 + s * 0.80f, y0 + s * 0.42f);
                p.lineTo(x0 + s * 0.53f, y0 + s * 0.42f);
                p.close();
                roundJoin(paint, size);
                c.drawPath(p, paint);
                break;
            }
            case STOP: {
                float half = size * 0.36f;
                R.set(cx - half, cy - half, cx + half, cy + half);
                c.drawRoundRect(R, size * 0.12f, size * 0.12f, paint);
                break;
            }
            case MIC:
            case MIC_OFF: {
                float s = size;
                float stroke = s * 0.085f;
                R.set(cx - s * 0.16f, cy - s * 0.46f, cx + s * 0.16f, cy + s * 0.12f);
                c.drawRoundRect(R, s * 0.16f, s * 0.16f, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(stroke);
                paint.setStrokeCap(Paint.Cap.ROUND);
                R.set(cx - s * 0.30f, cy - s * 0.24f, cx + s * 0.30f, cy + s * 0.27f);
                c.drawArc(R, 0f, 180f, false, paint);
                c.drawLine(cx, cy + s * 0.27f, cx, cy + s * 0.42f, paint);
                c.drawLine(cx - s * 0.15f, cy + s * 0.44f, cx + s * 0.15f, cy + s * 0.44f, paint);
                if (glyph == MIC_OFF) c.drawLine(cx - s * 0.40f, cy - s * 0.44f, cx + s * 0.40f, cy + s * 0.44f, paint);
                paint.setStrokeCap(Paint.Cap.BUTT);
                break;
            }
            case HANGUP:
            case ACCEPT: {
                int save = c.save();
                if (glyph == HANGUP) c.rotate(135f, cx, cy);
                float k = size / 24f;
                float ox = cx - 12f * k;
                float oy = cy - 12f * k;
                p.moveTo(ox + 6.62f * k, oy + 10.79f * k);
                p.cubicTo(ox + 8.06f * k, oy + 13.62f * k, ox + 10.38f * k, oy + 15.93f * k, ox + 13.21f * k, oy + 17.38f * k);
                p.lineTo(ox + 15.41f * k, oy + 15.18f * k);
                p.cubicTo(ox + 15.68f * k, oy + 14.91f * k, ox + 16.08f * k, oy + 14.82f * k, ox + 16.43f * k, oy + 14.94f * k);
                p.cubicTo(ox + 17.55f * k, oy + 15.31f * k, ox + 18.76f * k, oy + 15.51f * k, ox + 20.00f * k, oy + 15.51f * k);
                p.cubicTo(ox + 20.55f * k, oy + 15.51f * k, ox + 21.00f * k, oy + 15.96f * k, ox + 21.00f * k, oy + 16.51f * k);
                p.lineTo(ox + 21.00f * k, oy + 20.00f * k);
                p.cubicTo(ox + 21.00f * k, oy + 20.55f * k, ox + 20.55f * k, oy + 21.00f * k, ox + 20.00f * k, oy + 21.00f * k);
                p.cubicTo(ox + 10.61f * k, oy + 21.00f * k, ox + 3.00f * k, oy + 13.39f * k, ox + 3.00f * k, oy + 4.00f * k);
                p.cubicTo(ox + 3.00f * k, oy + 3.45f * k, ox + 3.45f * k, oy + 3.00f * k, ox + 4.00f * k, oy + 3.00f * k);
                p.lineTo(ox + 7.50f * k, oy + 3.00f * k);
                p.cubicTo(ox + 8.05f * k, oy + 3.00f * k, ox + 8.50f * k, oy + 3.45f * k, ox + 8.50f * k, oy + 4.00f * k);
                p.cubicTo(ox + 8.50f * k, oy + 5.25f * k, ox + 8.70f * k, oy + 6.45f * k, ox + 9.07f * k, oy + 7.57f * k);
                p.cubicTo(ox + 9.18f * k, oy + 7.92f * k, ox + 9.10f * k, oy + 8.31f * k, ox + 8.82f * k, oy + 8.59f * k);
                p.close();
                paint.setStyle(Paint.Style.FILL);
                c.drawPath(p, paint);
                c.restoreToCount(save);
                break;
            }
            case SPEAKER: {
                float s = size;
                float l = cx - s * 0.42f;
                p.moveTo(l, cy - s * 0.13f);
                p.lineTo(l + s * 0.17f, cy - s * 0.13f);
                p.lineTo(l + s * 0.40f, cy - s * 0.36f);
                p.lineTo(l + s * 0.40f, cy + s * 0.36f);
                p.lineTo(l + s * 0.17f, cy + s * 0.13f);
                p.lineTo(l, cy + s * 0.13f);
                p.close();
                roundJoin(paint, size);
                c.drawPath(p, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(s * 0.085f);
                paint.setStrokeCap(Paint.Cap.ROUND);
                float wx = l + s * 0.40f;
                R.set(wx - s * 0.20f, cy - s * 0.20f, wx + s * 0.20f, cy + s * 0.20f);
                c.drawArc(R, -50f, 100f, false, paint);
                R.set(wx - s * 0.40f, cy - s * 0.40f, wx + s * 0.40f, cy + s * 0.40f);
                c.drawArc(R, -50f, 100f, false, paint);
                paint.setStrokeCap(Paint.Cap.BUTT);
                break;
            }
            default:
                break;
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setStrokeWidth(0f);
    }

    /** Android share glyph: three dots joined by two lines. */
    static void drawShare(Canvas c, float cx, float cy, float size, Paint paint) {
        float r = size * 0.13f;
        float ax = cx + size * 0.26f, ay = cy - size * 0.30f;
        float bx = cx - size * 0.26f, by = cy;
        float dx = cx + size * 0.26f, dy = cy + size * 0.30f;
        Paint.Style style = paint.getStyle();
        float sw = paint.getStrokeWidth();
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(size * 0.08f);
        c.drawLine(bx, by, ax, ay, paint);
        c.drawLine(bx, by, dx, dy, paint);
        paint.setStyle(Paint.Style.FILL);
        c.drawCircle(ax, ay, r, paint);
        c.drawCircle(bx, by, r, paint);
        c.drawCircle(dx, dy, r, paint);
        paint.setStyle(style);
        paint.setStrokeWidth(sw);
    }

    /**
     * Play <-> Pause morph. t = 0 is the play triangle, t = 1 the two pause bars. The triangle is split
     * into two halves, and each half morphs point by point into one bar, so the glyph never pops.
     */
    static void drawPlayPause(Canvas c, float cx, float cy, float size, float t, Paint paint) {
        if (t <= 0.001f) {
            draw(c, PLAY, cx, cy, size, paint);
            return;
        }
        if (t >= 0.999f) {
            draw(c, PAUSE, cx, cy, size, paint);
            return;
        }
        float h = size / 2f;
        float w = size * 0.78f;
        float left = cx - w * 0.38f;
        float top = cy - h * 0.82f;
        float bot = cy + h * 0.82f;
        float tip = left + w * 0.86f;
        float mid = (left + tip) / 2f;
        float topMid = (top + cy) / 2f;
        float botMid = (bot + cy) / 2f;
        float bw = size * 0.22f;
        float gap = size * 0.18f;
        float pt = cy - h * 0.8f;
        float pb = cy + h * 0.8f;
        float l0 = cx - gap / 2f - bw, l1 = cx - gap / 2f, r0 = cx + gap / 2f, r1 = cx + gap / 2f + bw;
        Path p = PATH;
        p.reset();
        quad(p, t,
                left, top, l0, pt,
                mid, topMid, l1, pt,
                mid, botMid, l1, pb,
                left, bot, l0, pb);
        quad(p, t,
                mid, topMid, r0, pt,
                tip, cy, r1, pt,
                tip, cy, r1, pb,
                mid, botMid, r0, pb);
        roundJoin(paint, size);
        c.drawPath(p, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private static void quad(Path p, float t,
                             float ax, float ay, float bx, float by,
                             float cx1, float cy1, float dx, float dy,
                             float ex, float ey, float fx, float fy,
                             float gx, float gy, float hx, float hy) {
        p.moveTo(ax + (bx - ax) * t, ay + (by - ay) * t);
        p.lineTo(cx1 + (dx - cx1) * t, cy1 + (dy - cy1) * t);
        p.lineTo(ex + (fx - ex) * t, ey + (fy - ey) * t);
        p.lineTo(gx + (hx - gx) * t, gy + (hy - gy) * t);
        p.close();
    }

    private static void roundJoin(Paint paint, float size) {
        paint.setStyle(Paint.Style.FILL_AND_STROKE);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(size * 0.06f);
    }
}
