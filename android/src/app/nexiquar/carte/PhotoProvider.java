package app.nexiquar.carte;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Provider minimale per la foto scattata con la fotocamera di sistema
 * (OCR locale): serve solo il file ocr.jpg nella cache privata dell'app,
 * con permesso temporaneo concesso all'app fotocamera. La foto non finisce
 * nella galleria pubblica e viene cancellata dopo la lettura.
 */
public class PhotoProvider extends ContentProvider {
    static final String AUTHORITY = "app.nexiquar.carte.photos";

    static File ocrFile(android.content.Context ctx) {
        return new File(ctx.getCacheDir(), "ocr.jpg");
    }

    static Uri ocrUri() {
        return Uri.parse("content://" + AUTHORITY + "/ocr.jpg");
    }

    @Override
    public boolean onCreate() { return true; }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        File f = ocrFile(getContext());
        int m = mode.contains("w")
                ? ParcelFileDescriptor.MODE_WRITE_ONLY
                        | ParcelFileDescriptor.MODE_CREATE
                        | ParcelFileDescriptor.MODE_TRUNCATE
                : ParcelFileDescriptor.MODE_READ_ONLY;
        return ParcelFileDescriptor.open(f, m);
    }

    @Override
    public String getType(Uri uri) { return "image/jpeg"; }

    @Override
    public Cursor query(Uri uri, String[] p, String s, String[] a, String o) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) { return null; }

    @Override
    public int delete(Uri uri, String s, String[] a) { return 0; }

    @Override
    public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
