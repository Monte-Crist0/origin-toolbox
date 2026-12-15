package io.github.montecrist0.toolbox;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.Locale;

/** Hands a saved video or file to the app that opens it (no AndroidX FileProvider here). */
public class FilesProvider extends ContentProvider {
    static Uri uri(Context c, File f) {
        return new Uri.Builder().scheme("content").authority(c.getPackageName() + ".files")
                .appendPath("f").appendQueryParameter("p", f.getPath()).build();
    }

    private File file(Uri uri) throws FileNotFoundException {
        String p = uri.getQueryParameter("p");
        if (p == null) throw new FileNotFoundException();
        try {
            File f = new File(p).getCanonicalFile();
            String own = new File(getContext().getFilesDir(), "media").getCanonicalPath() + "/";
            String shared = Environment.getExternalStorageDirectory().getCanonicalPath() + "/";
            if (f.getPath().startsWith(own) || f.getPath().startsWith(shared)) return f;
        } catch (Exception ignored) {
        }
        throw new FileNotFoundException();
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        String p = uri.getQueryParameter("p");
        if (p == null || !p.contains(".")) return "application/octet-stream";
        String t = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                p.substring(p.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
        return t != null ? t : "application/octet-stream";
    }

    @Override
    public Cursor query(Uri uri, String[] proj, String sel, String[] args, String sort) {
        try {
            File f = file(uri);
            MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
            c.addRow(new Object[]{f.getName(), f.length()});
            return c;
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    @Override public boolean onCreate() { return true; }
    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
