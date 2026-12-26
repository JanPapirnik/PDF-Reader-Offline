package cz.pdfctecka;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore.Downloads;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** PDF uložená ve veřejné složce Download/PDF Čtečka (anglicky PDF Reader) (bez nutnosti oprávnění). */
final class Library {
    static final class Item {
        final Uri uri; final String name; final long size; final long modified;
        Item(Uri uri, String name, long size, long modified) {
            this.uri = uri; this.name = name; this.size = size; this.modified = modified;
        }
    }

    private Library() {}

    static List<Item> list(Context c) {
        List<Item> out = new ArrayList<>();
        String[] cols = {Downloads._ID, Downloads.DISPLAY_NAME, Downloads.SIZE, Downloads.DATE_MODIFIED};
        try (Cursor q = c.getContentResolver().query(Downloads.EXTERNAL_CONTENT_URI, cols,
                Downloads.MIME_TYPE + "=? AND " + Downloads.OWNER_PACKAGE_NAME + "=?",
                new String[]{"application/pdf", c.getPackageName()},
                Downloads.DATE_MODIFIED + " DESC")) {
            while (q != null && q.moveToNext()) {
                out.add(new Item(ContentUris.withAppendedId(Downloads.EXTERNAL_CONTENT_URI, q.getLong(0)),
                        q.getString(1), q.getLong(2), q.getLong(3) * 1000));
            }
        }
        return out;
    }

    static void save(Context c, File src, String name) throws IOException {
        ContentResolver r = c.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(Downloads.DISPLAY_NAME, name.toLowerCase(java.util.Locale.ROOT).endsWith(".pdf") ? name : name + ".pdf");
        v.put(Downloads.MIME_TYPE, "application/pdf");
        v.put(Downloads.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/" + c.getString(R.string.folder));
        v.put(Downloads.IS_PENDING, 1);
        Uri uri = r.insert(Downloads.EXTERNAL_CONTENT_URI, v);
        if (uri == null) throw new IOException("MediaStore");
        try {
            try (InputStream in = new FileInputStream(src); OutputStream out = r.openOutputStream(uri)) {
                if (out == null) throw new IOException("MediaStore");
                android.os.FileUtils.copy(in, out);
            }
            v.clear();
            v.put(Downloads.IS_PENDING, 0);
            r.update(uri, v, null, null);
        } catch (IOException | RuntimeException e) {
            r.delete(uri, null, null);
            throw e;
        }
    }
}
