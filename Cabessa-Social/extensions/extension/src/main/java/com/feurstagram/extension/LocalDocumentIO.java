package com.feurstagram.extension;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.OperationCanceledException;
import android.os.ParcelFileDescriptor;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;

/**
 * Bounded, explicit SAF document I/O. It never remembers URI grants or caches
 * plaintext on disk. A provider may ignore cancellation, so there is one global
 * worker slot with no queue; a stuck provider cannot multiply workers.
 */
final class LocalDocumentIO {
    private static final long TIMEOUT_MS = 30000L;
    private static final Object SLOT = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Job active;
    private LocalDocumentIO() {}

    interface Callback {
        /** Main thread, exactly once. Writes return null data even on success. */
        void complete(byte[] data, boolean success);
    }

    static Job read(Context context, Uri uri, Callback callback) {
        return start(context, uri, null, false, callback);
    }

    static Job write(Context context, Uri uri, byte[] data, Callback callback) {
        return start(context, uri, data, true, callback);
    }

    private static Job start(Context context, Uri uri, byte[] data, boolean writing, Callback callback) {
        Job job = new Job(callback);
        if (context == null || !contentUri(uri)
                || (writing && (data == null || data.length > ContentPreferencesBackup.MAX_BYTES))) {
            job.reject();
            return job;
        }
        final ContentResolver resolver;
        try {
            Context app = context.getApplicationContext();
            resolver = (app == null ? context : app).getContentResolver();
            if (resolver == null) { job.reject(); return job; }
        } catch (RuntimeException error) {
            job.reject();
            return job;
        }
        synchronized (SLOT) {
            if (active != null) { job.reject(); return job; }
            active = job;
        }
        // No clone/allocation for rejected busy jobs. The worker exclusively owns
        // this bounded copy, so caller changes cannot alter an approved export.
        final byte[] owned = writing ? data.clone() : null;
        try {
            job.worker = new Thread(() -> job.run(resolver, uri, owned, writing), "CabessaLocalDocument");
            job.worker.setDaemon(true);
            MAIN.postDelayed(job.timeout, TIMEOUT_MS);
            job.worker.start();
        } catch (RuntimeException error) {
            if (owned != null) Arrays.fill(owned, (byte) 0);
            job.reject();
            job.releaseIfDone();
        }
        return job;
    }

    private static boolean contentUri(Uri uri) {
        try {
            return uri != null && "content".equals(uri.getScheme())
                    && uri.getAuthority() != null && !uri.getAuthority().isEmpty()
                    && uri.getFragment() == null && uri.toString().length() <= 8192;
        } catch (RuntimeException ignored) { return false; }
    }

    static final class Job {
        private Callback callback;
        private final CancellationSignal signal = new CancellationSignal();
        private final Runnable timeout = this::cancel;
        private volatile boolean cancelled;
        private Thread worker;
        private ParcelFileDescriptor descriptor;
        private boolean workerFinished, cleanupRunning, scheduled, delivered, resultSuccess;
        private byte[] result;

        private Job(Callback callback) { this.callback = callback; }

        /**
         * Non-blocking even if the provider's cancellation listener/close stalls.
         * Failure is delivered promptly; the global slot remains held until both
         * the real worker and cancellation cleanup have actually returned.
         */
        void cancel() {
            boolean cleanup;
            Thread target;
            synchronized (this) {
                if (cancelled || delivered) return;
                cancelled = true;
                target = worker;
                cleanup = !workerFinished && target != null;
                cleanupRunning = cleanup;
            }
            if (target != null) target.interrupt();
            complete(null, false);
            if (!cleanup) { releaseIfDone(); return; }
            Thread closer = new Thread(() -> {
                try {
                    ParcelFileDescriptor current;
                    synchronized (Job.this) { current = descriptor; }
                    if (current != null) try { current.close(); } catch (IOException | RuntimeException ignored) {}
                    // CancellationSignal invokes a remote/provider listener
                    // synchronously. Never execute it on Android's main thread.
                    try { signal.cancel(); } catch (RuntimeException ignored) {}
                } finally {
                    synchronized (Job.this) { cleanupRunning = false; }
                    releaseIfDone();
                }
            }, "CabessaDocumentCancel");
            closer.setDaemon(true);
            try { closer.start(); }
            catch (RuntimeException error) {
                synchronized (this) { cleanupRunning = false; }
                releaseIfDone();
            }
        }

        private void reject() {
            synchronized (this) { workerFinished = true; }
            complete(null, false);
        }

        private void run(ContentResolver resolver, Uri uri, byte[] data, boolean writing) {
            byte[] read = null;
            boolean success = false;
            ParcelFileDescriptor opened = null;
            try {
                checkCancelled();
                opened = resolver.openFileDescriptor(uri, writing ? "wt" : "r", signal);
                if (opened == null) throw new IOException("Document unavailable");
                synchronized (this) { descriptor = opened; }
                checkCancelled();
                if (writing) {
                    try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(opened)) {
                        for (int offset = 0; offset < data.length; offset += 8192) {
                            checkCancelled();
                            out.write(data, offset, Math.min(8192, data.length - offset));
                        }
                        checkCancelled();
                        out.flush();
                    }
                } else {
                    try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(opened)) {
                        read = boundedRead(in);
                    }
                }
                // AutoClose stream closure must also succeed. A failed close,
                // failed flush or cancellation is never reported as a saved file.
                checkCancelled();
                success = true;
            } catch (IOException | RuntimeException error) {
                // Provider exceptions can contain URI paths or personal data.
                // The caller receives only failure, never a logged raw message.
            } finally {
                if (opened != null) try { opened.close(); }
                catch (IOException | RuntimeException error) { success = false; }
                if (data != null) Arrays.fill(data, (byte) 0);
                synchronized (this) { descriptor = null; workerFinished = true; }
                releaseIfDone();
                complete(success ? read : null, success);
            }
        }

        private byte[] boundedRead(InputStream in) throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
            byte[] buffer = new byte[8192];
            while (true) {
                checkCancelled();
                // One byte beyond the limit establishes overflow, including an
                // endless pipe; a full-sized document still needs observed EOF.
                int length = Math.min(buffer.length, ContentPreferencesBackup.MAX_BYTES - out.size() + 1);
                int count = in.read(buffer, 0, length);
                if (count < 0) return out.toByteArray();
                if (count == 0) {
                    int next = in.read();
                    if (next < 0) return out.toByteArray();
                    buffer[0] = (byte) next;
                    count = 1;
                }
                if (out.size() + count > ContentPreferencesBackup.MAX_BYTES)
                    throw new IOException("Document exceeds size limit");
                out.write(buffer, 0, count);
            }
        }

        private void checkCancelled() {
            if (cancelled) throw new OperationCanceledException();
        }

        private void complete(byte[] data, boolean success) {
            synchronized (this) {
                if (delivered) return;
                result = cancelled ? null : data;
                resultSuccess = !cancelled && success;
                if (scheduled) return;
                scheduled = true;
            }
            MAIN.post(() -> {
                Callback target;
                byte[] ready;
                boolean ok;
                synchronized (Job.this) {
                    if (delivered) return;
                    delivered = true;
                    target = callback;
                    callback = null;
                    ready = cancelled ? null : result;
                    ok = !cancelled && resultSuccess;
                    result = null;
                }
                MAIN.removeCallbacks(timeout);
                if (target != null) target.complete(ready, ok);
            });
        }

        private void releaseIfDone() {
            synchronized (this) { if (!workerFinished || cleanupRunning) return; }
            synchronized (SLOT) { if (active == this) active = null; }
        }
    }
}
