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
 * Liquid Glass over the captured backdrop (AGSL, Android 13+). Tuned by rendering the same maths offline:
 *  - lensing: in a band along the edge (28dp, less on small shapes) the background is sampled outward, so
 *    the rim gathers and bends what lies around the glass; the offset falls off squared and stays below half
 *    the band, so the mapping never folds back (no doubled images);
 *  - colour dispersion at the rim (red and blue bend by different amounts);
 *  - a light 9-tap blur, softer in the middle; saturation 1.4 and a small light lift, the glass adds light;
 *  - dimming only over bright content, so white text stays readable without darkening dark backgrounds;
 *  - bevel shading in the band and a crisp specular rim, strong top-left, weaker bottom-right.
 * One shader per card so uniforms of one card never leak into another's draw.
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
            + "uniform float depth;\n"
            + "uniform float blurPx;\n"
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
            + "  float aa = clamp(0.5 - d, 0.0, 1.0);\n"
            + "  if (aa <= 0.0) { return half4(0.0); }\n"
            + "  float2 n = float2(sdf(p + float2(1.0, 0.0), hb, r) - sdf(p - float2(1.0, 0.0), hb, r),\n"
            + "                    sdf(p + float2(0.0, 1.0), hb, r) - sdf(p - float2(0.0, 1.0), hb, r));\n"
            + "  n = n / max(length(n), 0.0001);\n"
            + "  float bw = min(band, min(hb.x, hb.y) * 0.9);\n"
            + "  float u = clamp(-d / bw, 0.0, 1.0);\n"
            + "  float prof = (1.0 - u) * (1.0 - u);\n"
            + "  float2 off = n * prof * depth * (bw / band);\n"
            + "  float2 q = fc + off;\n"
            + "  float br = blurPx * (0.5 + 0.5 * u);\n"
            + "  half3 col = bg(q);\n"
            + "  for (int k = 0; k < 8; k++) {\n"
            + "    float ang = float(k) * 0.7853982;\n"
            + "    col += bg(q + float2(cos(ang), sin(ang)) * br);\n"
            + "  }\n"
            + "  col = col / 9.0;\n"
            + "  float m = prof * 0.7;\n"
            + "  col.r = mix(col.r, bg(fc + off * 1.3).r, half(m));\n"
            + "  col.b = mix(col.b, bg(fc + off * 0.7).b, half(m));\n"
            + "  half L = dot(col, half3(0.2126, 0.7152, 0.0722));\n"
            + "  col = L + (col - L) * 1.4 + 0.05;\n"
            + "  half L2 = dot(col, half3(0.2126, 0.7152, 0.0722));\n"
            + "  if (L2 > 0.62) { col *= half(pow(0.62 / float(L2), 0.7)); }\n"
            + "  float facing = dot(n, float2(-0.6, -0.8));\n"
            + "  col += half3(prof * facing * 0.10);\n"
            + "  float edge = clamp(1.0 - (-d) / (1.3 * dens), 0.0, 1.0);\n"
            + "  float lit = max(facing, 0.0);\n"
            + "  float ex = max(-facing, 0.0);\n"
            + "  col += half3(edge * (0.9 * pow(lit, 1.5) + 0.5 * ex * ex + 0.15));\n"
            + "  col = clamp(col, 0.0, 1.0);\n"
            + "  float a = aa * alpha;\n"
            + "  return half4(col * half(a), half(a));\n"
            + "}\n";

    private final ArrayList<RuntimeShader> shaders = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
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
        s.setFloatUniform("band", 28f * density);
        s.setFloatUniform("depth", 0.45f * 28f * density);
        s.setFloatUniform("blurPx", 3f * density);
        s.setFloatUniform("dens", density);
        s.setFloatUniform("alpha", alpha);
        paint.setShader(s);
        c.drawRoundRect(rect, radius, radius, paint);
        paint.setShader(null);
    }
}
