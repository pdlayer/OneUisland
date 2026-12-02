package com.pdlayer.dynamicisland.island;

import android.app.PendingIntent;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.database.ContentObserver;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Size;

import com.pdlayer.dynamicisland.xposed.XLog;

import java.util.List;

/**
 * Fresh screenshots in the island: watches MediaStore for a new image in a "Screenshots" folder
 * (DCIM/Screenshots on One UI), shows its thumbnail for a few seconds. Tap opens it, long press drags
 * the screenshot file into another app (the item carries its MediaStore URI and the thumbnail).
 */
final class ScreenshotSource {
    private static final long SHOW_MS = 8000;
    private static final long FRESH_S = 20;
    private static final long DEBOUNCE_MS = 400;

    private final Context ctx;
    private final Runnable onChange;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Handler io;
    private final Runnable check = this::check;
    private final Runnable expire = this::expire;
    private long lastId = -1;
    private IslandItem current;
    private boolean disabled;

    ScreenshotSource(Context ctx, Runnable onChange) {
        this.ctx = ctx;
        this.onChange = onChange;
    }

    void start() {
        HandlerThread t = new HandlerThread("IslandScreenshots");
        t.start();
        io = new Handler(t.getLooper());
        try {
            ctx.getContentResolver().registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true,
                    new ContentObserver(io) {
                        @Override
                        public void onChange(boolean selfChange, Uri uri) {
                            if (disabled || !IslandSettings.screenshots()) return;
                            io.removeCallbacks(check);
                            io.postDelayed(check, DEBOUNCE_MS);
                        }
                    });
        } catch (Throwable e) {
            XLog.e("screenshot observer failed", e);
        }
    }

    /** Worker thread: newest non-pending image in a Screenshots folder added in the last 20 s. */
    private void check() {
        ContentResolver cr = ctx.getContentResolver();
        Bundle args = new Bundle();
        args.putString(ContentResolver.QUERY_ARG_SQL_SELECTION,
                MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ? AND " + MediaStore.MediaColumns.DATE_ADDED + " >= ?");
        args.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                new String[] {"%Screenshots%", String.valueOf(System.currentTimeMillis() / 1000 - FRESH_S)});
        args.putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, new String[] {MediaStore.MediaColumns.DATE_ADDED});
        args.putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, ContentResolver.QUERY_SORT_DIRECTION_DESCENDING);
        args.putInt(ContentResolver.QUERY_ARG_LIMIT, 1);
        long id = -1;
        try (Cursor c = cr.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                new String[] {MediaStore.MediaColumns._ID}, args, null)) {
            if (c != null && c.moveToFirst()) id = c.getLong(0);
        } catch (SecurityException e) {
            disabled = true;
            XLog.e("no access to MediaStore images, screenshots in the island are off", e);
            return;
        } catch (Throwable e) {
            XLog.e("screenshot query failed", e);
            return;
        }
        if (id < 0 || id == lastId) return;
        lastId = id;
        Uri uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
        Bitmap thumb;
        try {
            thumb = cr.loadThumbnail(uri, new Size(480, 480), null);
        } catch (Throwable e) {
            XLog.e("screenshot thumbnail failed", e);
            return;
        }
        final long shotId = id;
        main.post(() -> show(shotId, uri, thumb));
    }

    private void show(long id, Uri uri, Bitmap thumb) {
        IslandItem it = new IslandItem("screenshot:" + id);
        it.kind = IslandItem.Kind.LIVE;
        it.packageName = ctx.getPackageName();
        BitmapDrawable d = new BitmapDrawable(ctx.getResources(), thumb);
        it.icon = d;
        it.iconIsImage = true;
        it.cardImage = d;
        it.cardImageIsImage = true;
        it.art = thumb;
        it.title = "Скриншот";
        it.subtitle = "Зажми, чтобы перетащить";
        it.shareUri = uri;
        it.postTime = System.currentTimeMillis();
        try {
            Intent view = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "image/*")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            it.contentIntent = PendingIntent.getActivity(ctx, (int) id, view,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        } catch (Throwable e) {
            XLog.e("screenshot intent failed", e);
        }
        current = it;
        main.removeCallbacks(expire);
        main.postDelayed(expire, SHOW_MS);
        onChange.run();
    }

    private void expire() {
        if (current == null) return;
        current = null;
        onChange.run();
    }

    void collect(List<IslandItem> out) {
        if (current != null && IslandSettings.screenshots()) out.add(current);
    }
}
