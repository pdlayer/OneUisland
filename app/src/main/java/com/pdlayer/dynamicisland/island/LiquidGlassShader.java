package com.pdlayer.dynamicisland.island;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.graphics.Shader;

import java.util.ArrayList;

/**
 * Liquid Glass over the captured backdrop (AGSL, Android 13+), matched against Apple reference shots by
 * rendering the same maths offline:
 *  - the thick edge magnifies what is under it: in a band along the rim (30dp, less on small shapes) the
 *    background is sampled from further in, offset up to 0.42 of the band so the mapping never folds;
 *  - blur grows toward the edge (4dp in the middle, 9dp at the rim), 13 taps; slight colour dispersion;
 *  - milky light tint (12% white) and saturation 1.25: the glass adds light; very bright backgrounds are
 *    toned down a little so white text stays readable;
 *  - a soft rim glow all around (strongest on top and bottom), coloured by what lies behind the edge, plus
 *    a crisp 1dp highlight line;
 *  - a soft shadow just outside the shape.
 */
final class LiquidGlassShader {
    private static final String SRC =
            "uniform shader backdrop;\n"
            + "uniform float4 rect;\n"
            + "uniform float radius;\n"
            + "uniform float2 origin;\n"
            + "uniform float scale;\n"
            + "uniform float2 capSize;\n"
            + "uniform float band;\n"
            + "uniform float dens;\n"
            + "uniform float alpha;\n"
            + "float sdf(float2 p, float2 b, float r) {\n"
            + "  float2 q = abs(p) - b + r;\n"
            + "  return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;\n"
            + "}\n"
            + "half3 bg(float2 v) {\n"
            + "  float2 s = clamp((v + origin) * scale, float2(0.5), capSize - 0.5);\n"
            + "  return backdrop.eval(s).rgb;\n"
            + "}\n"
            + "half4 main(float2 fc) {\n"
            + "  float2 c = (rect.xy + rect.zw) * 0.5;\n"
            + "  float2 hb = (rect.zw - rect.xy) * 0.5;\n"
            + "  float r = min(radius, min(hb.x, hb.y));\n"
            + "  float2 p = fc - c;\n"
            + "  float d = sdf(p, hb, r);\n"
            + "  if (d > 0.5) {\n"
            + "    float sh = clamp(1.0 - d / (12.0 * dens), 0.0, 1.0);\n"
            + "    float sa = 0.16 * sh * sh * alpha;\n"
            + "    return half4(0.0, 0.0, 0.0, half(sa));\n"
            + "  }\n"
            + "  float aa = clamp(0.5 - d, 0.0, 1.0);\n"
            + "  float2 n = float2(sdf(p + float2(1.0, 0.0), hb, r) - sdf(p - float2(1.0, 0.0), hb, r),\n"
            + "                    sdf(p + float2(0.0, 1.0), hb, r) - sdf(p - float2(0.0, 1.0), hb, r));\n"
            + "  n = n / max(length(n), 0.0001);\n"
            + "  float bw = min(band, min(hb.x, hb.y) * 0.95);\n"
            + "  float u = clamp(-d / bw, 0.0, 1.0);\n"
            + "  float prof = (1.0 - u) * (1.0 - u);\n"
            + "  float2 off = -n * prof * 0.42 * bw;\n"
            + "  float2 q = fc + off;\n"
            + "  float br = (4.0 + 5.0 * prof) * dens;\n"
            + "  half3 col = bg(q);\n"
            + "  for (int k = 0; k < 12; k++) {\n"
            + "    float ang = float(k) * 0.5235988;\n"
            + "    float rr = (k - (k / 2) * 2 == 1) ? br * 0.55 : br;\n"
            + "    col += bg(q + float2(cos(ang), sin(ang)) * rr);\n"
            + "  }\n"
            + "  col = col / 13.0;\n"
            + "  float m = prof * 0.25;\n"
            + "  col.r = mix(col.r, bg(fc + off * 1.25).r, half(m));\n"
            + "  col.b = mix(col.b, bg(fc + off * 0.75).b, half(m));\n"
            + "  half L = dot(col, half3(0.2126, 0.7152, 0.0722));\n"
            + "  col = L + (col - L) * 1.25;\n"
            + "  col = col * 0.88 + 0.12;\n"
            + "  half L2 = dot(col, half3(0.2126, 0.7152, 0.0722));\n"
            + "  if (L2 > 0.7) { col *= half(pow(0.7 / float(L2), 0.6)); }\n"
            + "  float dd = max(-d, 0.0);\n"
            + "  float glow = exp(-dd / (3.0 * dens));\n"
            + "  float vert = 0.55 + 0.45 * abs(n.y);\n"
            + "  half3 rimcol = bg(fc - n * 6.0 * dens) * 0.35 + 0.65;\n"
            + "  col = mix(col, rimcol, half(glow * 0.45 * vert));\n"
            + "  float edge = clamp(1.0 - dd / dens, 0.0, 1.0);\n"
            + "  col += half3(edge * 0.55 * (0.6 + 0.4 * max(-n.y, 0.0)));\n"
            + "  col = clamp(col, 0.0, 1.0);\n"
            + "  float a = aa * alpha;\n"
            + "  return half4(col * half(a), half(a));\n"
            + "}\n";

    private final ArrayList<RuntimeShader> shaders = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private Bitmap lastBitmap;
    private BitmapShader input;

    /** Draws the glass for card number {@code index}; rect and origin are in view / screen pixels. */
    void draw(Canvas c, int index, RectF rect, float radius, float alpha, Bitmap frame, int viewX, int viewY,
              float density) {
        if (frame != lastBitmap) {
            lastBitmap = frame;
            input = new BitmapShader(frame, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        }
        while (shaders.size() <= index) shaders.add(new RuntimeShader(SRC));
        RuntimeShader s = shaders.get(index);
        s.setInputShader("backdrop", input);
        s.setFloatUniform("rect", rect.left, rect.top, rect.right, rect.bottom);
        s.setFloatUniform("radius", radius);
        s.setFloatUniform("origin", viewX, viewY);
        s.setFloatUniform("scale", Backdrop.SCALE);
        s.setFloatUniform("capSize", frame.getWidth(), frame.getHeight());
        s.setFloatUniform("band", 30f * density);
        s.setFloatUniform("dens", density);
        s.setFloatUniform("alpha", alpha);
        paint.setShader(s);
        // drawn 14dp larger than the card: the shader paints the soft shadow outside the shape itself
        float pad = 14f * density;
        bounds.set(rect.left - pad, rect.top - pad, rect.right + pad, rect.bottom + pad);
        c.drawRoundRect(bounds, radius + pad, radius + pad, paint);
        paint.setShader(null);
    }
}
