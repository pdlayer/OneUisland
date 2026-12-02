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
 * Liquid Glass over the captured backdrop (AGSL, Android 13+):
 *  - lensing: inside a band along the edge the background is sampled from further in, so it bends and is
 *    magnified towards the rim, strongest right at the edge (squared falloff);
 *  - light dispersion: red, green and blue bend by slightly different amounts at the edge;
 *  - light blur only towards the centre, the edge stays sharp;
 *  - a dimming layer keeps white text readable (Apple suggests 35% under clear glass over bright content);
 *  - specular rim lit from the top-left, a weaker exit highlight bottom-right, and a soft inner Fresnel glow.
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
            + "uniform float dim;\n"
            + "uniform float alpha;\n"
            + "float sdf(float2 p, float2 b, float r) {\n"
            + "  float2 q = abs(p) - b + r;\n"
            + "  return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;\n"
            + "}\n"
            + "half4 bg(float2 v) {\n"
            + "  float2 s = clamp((v + origin) * scale, float2(0.5), capSize - 0.5);\n"
            + "  return backdrop.eval(s);\n"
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
            + "  float t = clamp(-d / band, 0.0, 1.0);\n"
            + "  float bend = (1.0 - t) * (1.0 - t);\n"
            + "  float2 off = -n * bend * depth;\n"
            + "  half3 col;\n"
            + "  col.r = bg(fc + off * 1.10).r;\n"
            + "  col.g = bg(fc + off).g;\n"
            + "  col.b = bg(fc + off * 0.90).b;\n"
            + "  float bl = blurPx * t;\n"
            + "  float2 q = fc + off;\n"
            + "  half3 soft = (bg(q + float2(bl, 0.0)).rgb + bg(q - float2(bl, 0.0)).rgb\n"
            + "              + bg(q + float2(0.0, bl)).rgb + bg(q - float2(0.0, bl)).rgb) * 0.25;\n"
            + "  col = mix(col, soft, 0.65 * t);\n"
            + "  col = col * half(1.0 - dim);\n"
            + "  float rim = 1.0 - clamp(-d / 1.6, 0.0, 1.0);\n"
            + "  float lit = max(dot(n, float2(-0.55, -0.835)), 0.0);\n"
            + "  float exitL = max(dot(n, float2(0.55, 0.835)), 0.0);\n"
            + "  col += half3(rim * (0.6 * lit * lit + 0.28 * exitL * exitL * exitL));\n"
            + "  col += half3(0.09 * bend * (1.0 - t));\n"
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
        s.setFloatUniform("band", 24f * density);
        s.setFloatUniform("depth", 14f * density);
        s.setFloatUniform("blurPx", 3f * density);
        s.setFloatUniform("dim", 0.2f);
        s.setFloatUniform("alpha", alpha);
        paint.setShader(s);
        c.drawRoundRect(rect, radius, radius, paint);
        paint.setShader(null);
    }
}
