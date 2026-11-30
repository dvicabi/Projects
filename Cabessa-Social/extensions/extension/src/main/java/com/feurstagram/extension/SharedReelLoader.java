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
    private final WeakReference<Activity> origin;
    private final String mediaId;
    private final String ownerId;
    private Object session;
    private final String module;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Object request;
    private boolean finished;
    private boolean registered;

    private SharedReelLoader(Activity activity,Activity origin,String ownerId,String mediaId,String module) {
        this.activity = new WeakReference<>(activity);
        this.origin = new WeakReference<>(origin);
        this.ownerId = ownerId;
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
        final Activity origin = Activities.unwrap(context);
        final String owner = owner(session);
        String resolved = mediaId;
        if (resolved == null && shortcode != null) {
            String validCode=ReelDetails.code(shortcode);
            if(validCode!=null)try { resolved = nativeIdFromCode(validCode); } catch (RuntimeException|LinkageError ignored) {}
        }
        final String selected = resolved;
        if (Looper.myLooper() == Looper.getMainLooper()) openSelected(origin, session, owner, selected);
        else MAIN.post(() -> openSelected(origin, session, owner, selected));
    }

    /** Only the explicit native CLIPS sticker click calls this. Match the original
     * null-only fallback; never interpret a story ID or malformed value as a shortcode. */
    public static void openFromStory(Context context, Object session, String primaryId, String fallbackId) {
        open(context, session, primaryId != null ? primaryId : fallbackId, null);
    }

    private static void openSelected(Activity origin,Object session,String owner,String mediaId) {
        if(!Activities.hasWindow(origin)||!origin.hasWindowFocus()||!SingleReelHandoff.owns(origin,session,owner))return;
        SharedReelLoader previous = active.get();
        if (previous != null) previous.finish(false, null);
        // The opaque screen pauses the source immediately, including the lookup
        // interval. Its handoff keeps the session only in private process memory.
        SingleReelPlayer.resolve(origin, session, mediaId);
    }

    /** Called by the isolated foreground Activity after its source-stop barrier. */
    static void loadInPlayer(Activity owner, Object session, String mediaId) {
        SharedReelLoader previous = active.get();
        if (previous != null) previous.finish(false, null);
        Activity source=owner instanceof SingleReelActivity?((SingleReelActivity)owner).socialOrigin():null;
        String account=owner(session);
        if (!Activities.hasWindow(owner) || !(owner instanceof SingleReelActivity)
                ||!((SingleReelActivity)owner).socialForeground()||!SingleReelHandoff.owns(source,session,account)) {
            SingleReelPlayer.unavailable(owner);
            return;
        }
        WeakReference<Activity> sourceRef=new WeakReference<>(source);
        String module = SharedReelRequestGate.authorize(mediaId,()->SingleReelHandoff.owns(sourceRef.get(),session,account));
        if (module == null) {
            SingleReelPlayer.unavailable(owner);
            return;
        }
        SharedReelLoader loader = new SharedReelLoader(owner,source,account,mediaId,module);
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
        } catch (RuntimeException|LinkageError ignored) {
            loader.finish(true, null);
        }
    }

    private static String owner(Object session){
        try{return FeedMuteRules.id(FollowingNative.owner(session));}
        catch(RuntimeException|LinkageError ignored){return null;}
    }

    private boolean current(){
        Activity viewer=activity.get(),source=origin.get();
        return !finished&&SharedReelRequestGate.active(module)&&viewer instanceof SingleReelActivity&&Activities.hasWindow(viewer)
                &&((SingleReelActivity)viewer).socialForeground()&&((SingleReelActivity)viewer).socialOrigin()==source
                &&SingleReelHandoff.owns(source,session,ownerId);
    }

    void success(Object response) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post(() -> success(response));
            return;
        }
        if (finished) return;
        if(!current()){finish(true,null);return;}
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
        } catch (RuntimeException|LinkageError ignored) { selected = null; }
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
        boolean current=presentResult&&current();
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
        boolean opened=false;
        if(current&&media!=null)try{opened=SingleReelPlayer.openSelected(owner,selectedSession,media,mediaId);}
        catch(RuntimeException|LinkageError ignored){}
        if(!opened)SingleReelPlayer.unavailable(owner);
    }

    private static void cancelSafely(Object request) {
        try { nativeCancel(request); } catch (RuntimeException|LinkageError ignored) {}
    }

    @Override public void onActivityPaused(Activity a) { if (a == activity.get()) finish(false, null); }
    @Override public void onActivityStopped(Activity a) { if (a == activity.get()) finish(false, null); }
    @Override public void onActivityDestroyed(Activity a) { if (a == activity.get()) finish(false, null); }
    @Override public void onActivityCreated(Activity a, Bundle state) {}
    @Override public void onActivityStarted(Activity a) {}
    @Override public void onActivityResumed(Activity a) {}
    @Override public void onActivitySaveInstanceState(Activity a, Bundle state) {}
}
