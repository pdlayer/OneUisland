package com.pdlayer.dynamicisland;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Serves images dragged out of the island (album covers) to the app they are dropped into.
 * Only SystemUI may put a file; each file gets an unguessable random name and only the latest one is kept.
 * The provider is exported so SystemUI can grant the drop target read access to the URI.
 */
public final class DragProvider extends ContentProvider {
    public static final String AUTHORITY = "com.pdlayer.dynamicisland.drag";
    public static final String METHOD_PUT = "put";
    public static final String EXTRA_DATA = "data";
    public static final String EXTRA_URI = "uri";
    private static final String SYSTEMUI = "com.android.systemui";
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final Pattern NAME = Pattern.compile("[0-9a-f]{32}\\.jpg");

    @Override
    public boolean onCreate() {
        return true;
    }

    private File dir() {
        File d = new File(getContext().getCacheDir(), "drag");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (!METHOD_PUT.equals(method)) return null;
        String[] pkgs = getContext().getPackageManager().getPackagesForUid(Binder.getCallingUid());
        boolean systemUi = false;
        if (pkgs != null) for (String p : pkgs) systemUi |= SYSTEMUI.equals(p);
        if (!systemUi) throw new SecurityException("only SystemUI can put drag files");
        byte[] data = extras == null ? null : extras.getByteArray(EXTRA_DATA);
        if (data == null || data.length == 0 || data.length > MAX_BYTES) return null;
        File d = dir();
        File[] old = d.listFiles();
        if (old != null) for (File f : old) f.delete();
        String name = UUID.randomUUID().toString().replace("-", "") + ".jpg";
        try (FileOutputStream out = new FileOutputStream(new File(d, name))) {
            out.write(data);
        } catch (Exception e) {
            return null;
        }
        Bundle result = new Bundle();
        result.putString(EXTRA_URI, "content://" + AUTHORITY + "/" + name);
        return result;
    }

    private File file(Uri uri) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        if (name == null || !NAME.matcher(name).matches()) throw new FileNotFoundException(String.valueOf(uri));
        File f = new File(dir(), name);
        if (!f.isFile()) throw new FileNotFoundException(String.valueOf(uri));
        return f;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode != null && !"r".equals(mode)) throw new FileNotFoundException("read only");
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return "image/jpeg";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File f;
        try {
            f = file(uri);
        } catch (FileNotFoundException e) {
            return null;
        }
        String[] cols = projection != null ? projection : new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor c = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = "cover.jpg";
            else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f.length();
        }
        c.addRow(row);
        return c;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
