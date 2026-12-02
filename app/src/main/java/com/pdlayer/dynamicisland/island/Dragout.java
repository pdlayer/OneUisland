package com.pdlayer.dynamicisland.island;

import android.app.PendingIntent;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.Patterns;
import android.view.View;

import com.pdlayer.dynamicisland.xposed.XLog;

import java.util.regex.Matcher;

/**
 * Drag a card out of the island into another app (long press on an expanded card).
 * Payload, in order: an explicit share URI, the album cover / picture as a JPEG file, a content URI the
 * item points to (file, screenshot, download); plus text: a link found in the item, its share text
 * (e.g. a track link), or its title and subtitle.
 */
final class Dragout {
    private Dragout() {
    }

    static boolean start(View v, IslandItem item) {
        CharSequence label = item.appName != null ? item.appName : "OneUisland";
        CharSequence text = text(item);
        View.DragShadowBuilder shadow = new Shadow(v, item);
        Uri uri = item.shareUri;
        if (uri == null) uri = imageUri(v, item.art);
        if (uri == null) uri = intentUri(item.contentIntent);
        if (uri != null) {
            try {
                ClipData clip = ClipData.newUri(v.getContext().getContentResolver(), label, uri);
                if (text != null) clip.addItem(new ClipData.Item(text));
                if (v.startDragAndDrop(clip, shadow, item.key,
                        View.DRAG_FLAG_GLOBAL | View.DRAG_FLAG_GLOBAL_URI_READ)) return true;
            } catch (Throwable t) {
                XLog.e("drag with uri failed, falling back to text", t);
            }
        }
        if (text == null) {
            XLog.i("drag: nothing to share for " + item.key);
            return false;
        }
        try {
            return v.startDragAndDrop(ClipData.newPlainText(label, text), shadow, item.key, View.DRAG_FLAG_GLOBAL);
        } catch (Throwable t) {
            XLog.e("drag failed", t);
            return false;
        }
    }

    /** System share sheet with the same payload as drag (for apps like Telegram that ignore drops). */
    static boolean share(View v, IslandItem item) {
        CharSequence text = text(item);
        Uri uri = item.shareUri;
        if (uri == null) uri = imageUri(v, item.art);
        if (uri == null && text == null) return false;
        Intent send = new Intent(Intent.ACTION_SEND);
        if (uri != null) {
            String type = null;
            try {
                type = v.getContext().getContentResolver().getType(uri);
            } catch (Throwable ignored) {
                // type is optional; fall back below
            }
            send.setType(type != null ? type : "image/*");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.setClipData(ClipData.newRawUri(null, uri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } else {
            send.setType("text/plain");
        }
        if (text != null) send.putExtra(Intent.EXTRA_TEXT, text.toString());
        Intent chooser = Intent.createChooser(send, null);
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            v.getContext().startActivity(chooser);
            return true;
        } catch (Throwable t) {
            XLog.e("share failed", t);
            return false;
        }
    }

    static CharSequence text(IslandItem item) {
        if (item.shareText != null && item.shareText.length() > 0) return item.shareText;
        for (CharSequence s : new CharSequence[] {item.title, item.subtitle, item.detail}) {
            if (s == null) continue;
            Matcher m = Patterns.WEB_URL.matcher(s);
            if (m.find()) return m.group();
        }
        StringBuilder sb = new StringBuilder();
        if (item.title != null && item.title.length() > 0) sb.append(item.title);
        if (item.subtitle != null && item.subtitle.length() > 0) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(item.subtitle);
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /**
     * Album cover / card picture as a JPEG served by the module's DragProvider, so the drop target
     * receives a real image file. SystemUI cannot share a Bitmap across apps by itself.
     */
    private static Uri imageUri(View v, Bitmap art) {
        if (art == null || art.isRecycled()) return null;
        try {
            Bitmap b = art.getConfig() == Bitmap.Config.HARDWARE ? art.copy(Bitmap.Config.ARGB_8888, false) : art;
            int max = Math.max(b.getWidth(), b.getHeight());
            if (max > 1024) {
                float k = 1024f / max;
                Bitmap scaled = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * k), Math.round(b.getHeight() * k), true);
                if (b != art) b.recycle();
                b = scaled;
            }
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.JPEG, 90, out);
            if (b != art) b.recycle();
            android.os.Bundle in = new android.os.Bundle();
            in.putByteArray(com.pdlayer.dynamicisland.DragProvider.EXTRA_DATA, out.toByteArray());
            android.os.Bundle res = v.getContext().getContentResolver().call(
                    Uri.parse("content://" + com.pdlayer.dynamicisland.DragProvider.AUTHORITY),
                    com.pdlayer.dynamicisland.DragProvider.METHOD_PUT, null, in);
            String s = res == null ? null : res.getString(com.pdlayer.dynamicisland.DragProvider.EXTRA_URI);
            return s == null ? null : Uri.parse(s);
        } catch (Throwable t) {
            XLog.e("drag image failed", t);
            return null;
        }
    }

    /** Data URI of the item's content intent (SystemUI may read it; the hidden getter is guarded). */
    private static Uri intentUri(PendingIntent pi) {
        if (pi == null) return null;
        try {
            Object o = PendingIntent.class.getMethod("getIntent").invoke(pi);
            if (!(o instanceof Intent)) return null;
            Uri data = ((Intent) o).getData();
            if (data == null) return null;
            String scheme = data.getScheme();
            return "content".equals(scheme) ? data : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Compact pill with the item's art or icon and its title, like the collapsed island. */
    static final class Shadow extends View.DragShadowBuilder {
        private final IslandItem item;
        private final float d;
        private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint img = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final String title;
        private final int w;
        private final int h;

        Shadow(View v, IslandItem item) {
            super(v);
            this.item = item;
            d = v.getResources().getDisplayMetrics().density;
            text.setColor(0xFFFFFFFF);
            text.setTypeface(Fonts.of(600));
            text.setTextSize(15f * d);
            bg.setColor(0xF21C1D21);
            CharSequence t = item.title != null ? item.title : item.appName != null ? item.appName : "";
            title = TextUtils.ellipsize(t, text, 180f * d, TextUtils.TruncateAt.END).toString();
            h = Math.round(56f * d);
            w = Math.round(8f * d + 40f * d + 10f * d + text.measureText(title) + 18f * d);
        }

        @Override
        public void onProvideShadowMetrics(Point size, Point touch) {
            size.set(w, h);
            touch.set(w / 2, h / 2);
        }

        @Override
        public void onDrawShadow(Canvas c) {
            RectF r = new RectF(0, 0, w, h);
            c.drawRoundRect(r, h / 2f, h / 2f, bg);
            float s = 40f * d;
            float left = 8f * d;
            float top = (h - s) / 2f;
            RectF ir = new RectF(left, top, left + s, top + s);
            Bitmap art = item.art;
            Drawable icon = item.cardIcon != null ? item.cardIcon : item.icon;
            if (art != null && !art.isRecycled()) {
                Path clip = new Path();
                clip.addRoundRect(ir, s / 2f, s / 2f, Path.Direction.CW);
                int save = c.save();
                c.clipPath(clip);
                c.drawBitmap(art, null, ir, img);
                c.restoreToCount(save);
            } else if (icon != null) {
                Rect old = icon.copyBounds();
                icon.setBounds(Math.round(ir.left), Math.round(ir.top), Math.round(ir.right), Math.round(ir.bottom));
                icon.draw(c);
                icon.setBounds(old);
            }
            Paint.FontMetrics fm = text.getFontMetrics();
            c.drawText(title, left + s + 10f * d, h / 2f - (fm.ascent + fm.descent) / 2f, text);
        }
    }
}
