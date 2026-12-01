package com.feurstagram.extension;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Private test-only provider. The only two paths are bounded synthetic fixture files. */
public final class SmokeDocumentProvider extends ContentProvider {
    static final String AUTHORITY = "com.dvircab.social.smoke.documents";
    static final AtomicInteger reads = new AtomicInteger(), writes = new AtomicInteger();
    static volatile CountDownLatch writeGate, writeEntered;
    static Uri uri(boolean output) { return Uri.parse("content://" + AUTHORITY + (output ? "/output" : "/input")); }
    static File file(android.content.Context context, boolean output) {
        File directory = new File(context.getFilesDir(), "document-fixtures");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IllegalStateException("No fixture directory");
        return new File(directory, output ? "output.json" : "input.json");
    }
    private File resolve(Uri uri) throws FileNotFoundException {
        if (uri == null || !"content".equals(uri.getScheme()) || !AUTHORITY.equals(uri.getAuthority())
                || uri.getQuery() != null || uri.getFragment() != null
                || !("/input".equals(uri.getPath()) || "/output".equals(uri.getPath())))
            throw new FileNotFoundException("Unknown synthetic document");
        return file(getContext(), "/output".equals(uri.getPath()));
    }
    @Override public boolean onCreate() { return true; }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File target = resolve(uri);
        if ("r".equals(mode) && "/input".equals(uri.getPath())) {
            reads.incrementAndGet();
            return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY);
        }
        if ("wt".equals(mode) && "/output".equals(uri.getPath())) {
            writes.incrementAndGet();
            CountDownLatch gate = writeGate, entered = writeEntered;
            if (gate != null) {
                if (entered != null) entered.countDown();
                long deadline = android.os.SystemClock.uptimeMillis() + 15000L;
                while (gate.getCount() != 0 && android.os.SystemClock.uptimeMillis() < deadline) {
                    // Deliberately ignore interruption as a slow provider may do.
                    // The finite fixture deadline prevents a failed test from hanging.
                    try { gate.await(100, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
                }
                if (gate.getCount() != 0) throw new FileNotFoundException("Synthetic delayed provider timed out");
            }
            return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_WRITE_ONLY
                    | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE);
        }
        throw new FileNotFoundException("Unsupported synthetic document mode");
    }
    @Override public String getType(Uri uri) { return "application/json"; }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        try {
            File target = resolve(uri);
            MatrixCursor result = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
            result.addRow(new Object[]{target.getName(), target.length()});
            return result;
        } catch (FileNotFoundException error) { return null; }
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { throw new UnsupportedOperationException(); }
}
