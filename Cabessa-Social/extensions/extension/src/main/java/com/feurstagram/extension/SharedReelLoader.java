package com.feurstagram.extension;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.lang.ref.WeakReference;
import java.util.List;

/**
 * Resolves exactly the Reel selected in a direct-message or Story reshare attachment through
 * Instagram's existing authenticated request path. The request capability is
 * revoked on every completion path; it never unlocks native Reel navigation.
 */
public final class SharedReelLoader implements Application.ActivityLifecycleCallbacks {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static WeakReference<SharedReelLoader> active = new WeakReference<>(null);
    private static final long LOAD_TIMEOUT_MS = 20000L;

    private final WeakReference<Activity> activity;
    private final String mediaId;
    private Object session;
    private final String module;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Object request;
    private boolean finished;
    private boolean registered;

    private SharedReelLoader(Activity activity, String mediaId, String module) {
        this.activity = new WeakReference<>(activity);
        this.mediaId = mediaId;
        this.module = module;
    }

    /** Version-resolved native bridges; the patch supplies their exact bodies. */
    public static Object nativeFetch(Object session, String jsonIds, String module, NativeReelCallback callback) { return null; }
    public static void nativeCancel(Object request) {}
    public static List<?> nativeResponseMedia(Object response) { return null; }
    public static String nativeMediaId(Object media) { return null; }
    public static String nativeIdFromCode(String shortcode) { return null; }

    /** A Reel attachment click is always consumed, including lookup failures. */
    public static void open(Context context, Object session, String mediaId, String shortcode) {
        String resolved = mediaId;
        if (resolved == null && shortcode != null) {
            try { resolved = nativeIdFromCode(shortcode); } catch (Throwable ignored) {}
        }
        final String selected = resolved;
        if (Looper.myLooper() == Looper.getMainLooper()) openSelected(context, session, selected);
        else MAIN.post(() -> openSelected(context, session, selected));
    }

    /** Only the explicit native CLIPS sticker click calls this. Match the original
     * null-only fallback; never interpret a story ID or malformed value as a shortcode. */
    public static void openFromStory(Context context, Object session, String primaryId, String fallbackId) {
        open(context, session, primaryId != null ? primaryId : fallbackId, null);
    }

    private static void openSelected(Context context, Object session, String mediaId) {
        SharedReelLoader previous = active.get();
        if (previous != null) previous.finish(false, null);
        // The opaque screen pauses the source immediately, including the lookup
        // interval. Its handoff keeps the session only in private process memory.
        SingleReelPlayer.resolve(context, session, mediaId);
    }

    /** Called by the isolated foreground Activity after its source-stop barrier. */
    static void loadInPlayer(Activity owner, Object session, String mediaId) {
        SharedReelLoader previous = active.get();
        if (previous != null) previous.finish(false, null);
        if (!Activities.hasWindow(owner) || session == null) {
            SingleReelPlayer.unavailable(owner);
            return;
        }
        String module = SharedReelRequestGate.authorize(mediaId);
        if (module == null) {
            SingleReelPlayer.unavailable(owner);
            return;
        }
        SharedReelLoader loader = new SharedReelLoader(owner, mediaId, module);
        loader.session=session;
        active = new WeakReference<>(loader);
        try {
            owner.getApplication().registerActivityLifecycleCallbacks(loader);
            loader.registered = true;
            loader.handler.postDelayed(() -> loader.finish(true, null), LOAD_TIMEOUT_MS);
            // authorize() only accepts decimal IDs with an optional decimal
            // owner suffix, so this JSON cannot contain an escape or quote.
            Object request = nativeFetch(session, "[\"" + mediaId + "\"]", module, new NativeReelCallback(loader));
            if (loader.finished) {
                // A callback may have completed synchronously during scheduling.
                if (request != null) cancelSafely(request);
            } else if (request == null) {
                loader.finish(true, null);
            } else {
                loader.request = request;
            }
        } catch (Throwable ignored) {
            loader.finish(true, null);
        }
    }

    void success(Object response) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post(() -> success(response));
            return;
        }
        if (finished) return;
        Object selected = null;
        try {
            List<?> media = nativeResponseMedia(response);
            if (media != null && media.size() <= 1000) {
                for (Object item : media) {
                    if (SharedReelRequestGate.sameMediaId(mediaId, nativeMediaId(item))) {
                        if (selected != null) { finish(true, null); return; }
                        selected = item;
                    }
                }
            }
        } catch (Throwable ignored) { selected = null; }
        finish(true, selected);
    }

    void failure(Object ignored) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post(() -> failure(null));
            return;
        }
        finish(true, null);
    }

    /** Explicit close/background cancellation; safe alongside lifecycle callbacks. */
    static void cancel(Activity owner) {
        SharedReelLoader loader = active.get();
        if (loader != null && loader.activity.get() == owner) loader.finish(false, null);
    }

    /** Must run on the UI thread. Later callbacks are ignored after this point. */
    private void finish(boolean presentResult, Object media) {
        if (finished) return;
        finished = true;
        handler.removeCallbacksAndMessages(null);
        SharedReelRequestGate.revoke(module);
        Object pending = request;
        request = null;
        if (pending != null) cancelSafely(pending);
        Activity owner = activity.get();
        if (registered && owner != null) owner.getApplication().unregisterActivityLifecycleCallbacks(this);
        registered = false;
        if (active.get() == this) active.clear();
        Object selectedSession=session;session=null;
        if (!presentResult || !Activities.hasWindow(owner)) return;
        if (media == null || !SingleReelPlayer.openSelected(owner,selectedSession,media,mediaId)) SingleReelPlayer.unavailable(owner);
    }

    private static void cancelSafely(Object request) {
        try { nativeCancel(request); } catch (Throwable ignored) {}
    }

    @Override public void onActivityPaused(Activity a) { if (a == activity.get()) finish(false, null); }
    @Override public void onActivityStopped(Activity a) { if (a == activity.get()) finish(false, null); }
    @Override public void onActivityDestroyed(Activity a) { if (a == activity.get()) finish(false, null); }
    @Override public void onActivityCreated(Activity a, Bundle state) {}
    @Override public void onActivityStarted(Activity a) {}
    @Override public void onActivityResumed(Activity a) {}
    @Override public void onActivitySaveInstanceState(Activity a, Bundle state) {}
}
