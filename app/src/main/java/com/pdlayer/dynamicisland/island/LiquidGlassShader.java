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
 * Liquid Glass over the captured backdrop (AGSL, Android 13+). The lens follows the approach of
 * QWEA0/Liquid-Glass-Android (MIT), checked offline against Apple reference shots:
 *  - the inside stays flat and only blurred (backdrop at 0.15 resolution read through a 9-tap tent);
 *  - all the bending is packed into the outermost pixels: inverse-power falloff (1 + 4t)^-2 over an 18dp
 *    bevel, sampling inward up to 60dp (0.7 of the short side on small shapes), so the rim shows a
 *    compressed mirror of the content further in, like iOS; per-channel offsets give colour fringes;
 *  - vibrancy saturation (more for dull pixels, highlights protected) and adaptive tint per pixel: white
 *    14% over dark content, black 22% over bright content;
 *  - specular: a hairline 1px inside the edge with two symmetric angular lobes (facing^4.5 toward and
 *    away from the light, top-left), plus a soft inward glow on the lit side; no constant outline.
 */
final class LiquidGlassShader {
    private static final String SRC =
            "uniform shader backdrop;\n"
            + "uniform float4 rect;\n"
            + "uniform float radius;\n"
            + "uniform float2 origin;\n"
            + "uniform float scale;\n"
            + "uniform float2 capSize;\n"
            + "uniform float bevel;\n"
            + "uniform float refr;\n"
            + "uniform float dens;\n"
            + "uniform float alpha;\n"
            + "float sdf(float2 p, float2 b, float r) {\n"
            + "  float2 q = abs(p) - b + r;\n"
            + "  return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;\n"
            + "}\n"
            + "float3 raw(float2 v) {\n"
            + "  float2 s = clamp((v + origin) * scale, float2(0.5), capSize - 0.5);\n"
            + "  return float3(backdrop.eval(s).rgb);\n"
            + "}\n"
            + "float3 bg(float2 v) {\n"
            + "  float st = 1.0 / scale;\n"
            + "  float3 c = raw(v) * 4.0;\n"
            + "  c += (raw(v + float2(st, 0.0)) + raw(v - float2(st, 0.0)) + raw(v + float2(0.0, st)) + raw(v - float2(0.0, st))) * 2.0;\n"
            + "  c += raw(v + float2(st, st) * 0.7071) + raw(v - float2(st, st) * 0.7071)\n"
            + "     + raw(v + float2(st, -st) * 0.7071) + raw(v + float2(-st, st) * 0.7071);\n"
            + "  return c / 16.0;\n"
            + "}\n"
            + "half4 main(float2 fc) {\n"
            + "  float2 c = (rect.xy + rect.zw) * 0.5;\n"
            + "  float2 hb = (rect.zw - rect.xy) * 0.5;\n"
            + "  float r = min(radius, min(hb.x, hb.y));\n"
            + "  float2 p = fc - c;\n"
            + "  float d = sdf(p, hb, r);\n"
            + "  float k = dens / 2.75;\n"
            + "  if (d > 0.5) {\n"
            + "    float sh = clamp(1.0 - d / (12.0 * dens), 0.0, 1.0);\n"
            + "    return half4(0.0, 0.0, 0.0, half(0.10 * sh * sh * alpha));\n"
            + "  }\n"
            + "  float cov = clamp(0.5 - d / (1.5 * k), 0.0, 1.0);\n"
            + "  float2 n = float2(sdf(p + float2(1.0, 0.0), hb, r) - sdf(p - float2(1.0, 0.0), hb, r),\n"
            + "                    sdf(p + float2(0.0, 1.0), hb, r) - sdf(p - float2(0.0, 1.0), hb, r));\n"
            + "  float nl = length(n);\n"
            + "  n = nl > 0.0001 ? n / nl : float2(0.0, -1.0);\n"
            + "  float minDim = 2.0 * min(hb.x, hb.y);\n"
            + "  float bv = max(min(bevel, minDim * 0.35), 1.0);\n"
            + "  float rf = min(refr, 0.7 * minDim);\n"
            + "  float t = clamp(-d / bv, 0.0, 1.0);\n"
            + "  float gB = 0.04;\n"
            + "  float slope = (pow(1.0 + 4.0 * t, -2.0) - gB) / (1.0 - gB);\n"
            + "  float2 off = -n * slope * rf;\n"
            + "  float3 col = float3(bg(fc + off * (1.0 - 0.10 * slope)).r,\n"
            + "                      bg(fc + off).g,\n"
            + "                      bg(fc + off * (1.0 + 0.10 * slope)).b);\n"
            + "  float lum = dot(col, float3(0.2126, 0.7152, 0.0722));\n"
            + "  float satNow = max(col.r, max(col.g, col.b)) - min(col.r, min(col.g, col.b));\n"
            + "  float room = 1.0 - smoothstep(0.2, 0.85, satNow);\n"
            + "  float hl = 1.0 - smoothstep(0.75, 0.98, lum);\n"
            + "  float amount = 1.0 + 0.4 * mix(0.3, 1.0, room * hl);\n"
            + "  col = clamp(mix(float3(lum), col, amount), 0.0, 1.0);\n"
            + "  float lumT = dot(col, float3(0.2126, 0.7152, 0.0722));\n"
            + "  float e = smoothstep(0.35, 0.75, lumT);\n"
            + "  col = mix(col, float3(1.0 - e), 0.14 + 0.08 * e);\n"
            + "  float facing = dot(n, float2(-0.6, -0.8));\n"
            + "  float lobeF = pow(max(facing, 0.0), 4.5);\n"
            + "  float lobeB = pow(max(-facing, 0.0), 4.5);\n"
            + "  float dd = -d / k;\n"
            + "  float bandW = clamp(bv / k * 0.3, 2.0, 6.0);\n"
            + "  float glowIn = clamp((dd - 1.0) / 2.0, 0.0, 1.0);\n"
            + "  float glow = glowIn * pow(clamp(1.0 - (dd - 3.0) / bandW, 0.0, 1.0), 1.5) * cov;\n"
            + "  float hair = clamp(1.0 - abs(1.0 - dd) / 2.0, 0.0, 1.0) * cov;\n"
            + "  col += float3(hair * 0.70 * (lobeF + lobeB) + glow * 0.10 * lobeF);\n"
            + "  col = clamp(col, 0.0, 1.0);\n"
            + "  float a = cov * alpha;\n"
            + "  return half4(half3(col * a), half(a));\n"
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
            // A bitmap read from AGSL is sampled nearest-neighbour unless asked otherwise: the low-res
            // capture then shows up as visible blocks. Linear filtering makes it a smooth blur.
            input.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
        }
        while (shaders.size() <= index) shaders.add(new RuntimeShader(SRC));
        RuntimeShader s = shaders.get(index);
        s.setInputShader("backdrop", input);
        s.setFloatUniform("rect", rect.left, rect.top, rect.right, rect.bottom);
        s.setFloatUniform("radius", radius);
        s.setFloatUniform("origin", viewX, viewY);
        s.setFloatUniform("scale", Backdrop.SCALE);
        s.setFloatUniform("capSize", frame.getWidth(), frame.getHeight());
        s.setFloatUniform("bevel", 18f * density);
        s.setFloatUniform("refr", 60f * density);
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
