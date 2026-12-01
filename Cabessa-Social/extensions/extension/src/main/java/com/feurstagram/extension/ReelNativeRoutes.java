package com.feurstagram.extension;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import java.util.UUID;

/**
 * Two purpose-specific native sheets over the paused isolated player. A native
 * FragmentActivity hosts the real Direct recipient picker / report reasons.
 * The selected Reel and session stay in memory; an opaque one-use nonce is the
 * only Cabessa routing extra. There is no URL/viewer fallback or automatic send.
 */
public final class ReelNativeRoutes {
    public static final int DIRECT=ReelRoutePermit.DIRECT, REPORT=ReelRoutePermit.REPORT;
    private static final String HOST="com.instagram.urlhandlers.sharesheet.ShareSheetUrlHandlerActivity";
    private static final String EXTRA="com.dvircab.social.ISOLATED_REEL_ROUTE";
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static Route active;
    private static boolean registered;

    private ReelNativeRoutes() {}
    private static final class Route {
        final String nonce=UUID.randomUUID().toString();
        final ReelRoutePermit permit;
        final WeakReference<Activity> player,origin;
        final String mediaId;
        WeakReference<Activity> host=new WeakReference<>(null);
        boolean playerPaused;
        Route(Activity player,Activity origin,ReelRoutePermit permit,String mediaId) {
            this.player=new WeakReference<>(player); this.origin=new WeakReference<>(origin);
            this.permit=permit; this.mediaId=mediaId;
        }
    }

    /** Availability means an inspected route can be attempted; it is not an account action result. */
    public static boolean available(Activity origin,Object session,Object media,String selectedId,int route) {
        try {
            if (!ReelRouteNative.ready() || !Activities.isUsable(origin)
                    || FollowingNative.session(origin)!=session || !Block.isReelMedia(media)) return false;
            String owner=FollowingNative.owner(session);
            String mediaId=SharedReelLoader.nativeMediaId(media);
            String canonical=FeedPostKey.of(mediaId,NativePostInfo.authorId(media));
            if (ReelRoutePermit.create(route,session,media,owner,selectedId,canonical,System.nanoTime())==null) return false;
            if (route==DIRECT) {
                Object cached=ReelRouteNative.cachedMedia(session,mediaId);
                return cached!=null && Block.isReelMedia(cached)
                        && canonical.equals(FeedPostKey.of(SharedReelLoader.nativeMediaId(cached),NativePostInfo.authorId(cached)));
            }
            return route==REPORT;
        } catch (RuntimeException|LinkageError ignored) { return false; }
    }

    /** True means Android accepted the sheet launch, never that a message/report was sent. */
    public static boolean launch(Activity player,Activity origin,Object session,Object media,
                                 String selectedId,int route) {
        if (Looper.myLooper()!=Looper.getMainLooper() || active!=null || !Activities.hasWindow(player)
                || !player.hasWindowFocus() || !available(origin,session,media,selectedId,route)) return false;
        try {
            String mediaId=SharedReelLoader.nativeMediaId(media);
            ReelRoutePermit permit=ReelRoutePermit.create(route,session,media,FollowingNative.owner(session),
                    selectedId,FeedPostKey.of(mediaId,NativePostInfo.authorId(media)),System.nanoTime());
            Bundle sessionArgs=ReelRouteNative.sessionBundle(session);
            if (permit==null || sessionArgs==null) return false;
            Route candidate=new Route(player,origin,permit,mediaId);
            Intent intent=new Intent().setClassName(player.getPackageName(),HOST);
            intent.putExtras(sessionArgs);
            intent.putExtra(EXTRA,candidate.nonce);
            register(player.getApplication());
            active=candidate;
            player.startActivity(intent);
            MAIN.postDelayed(()->{
                if (active==candidate && !candidate.permit.active()) close(candidate,true);
            },8000L);
            return true;
        } catch (RuntimeException|LinkageError ignored) {
            if (active!=null && active.player.get()==player) close(active,true);
            return false;
        }
    }

    /** Native onCreate passes no saved fragments for a one-shot Cabessa intent. */
    public static Bundle prepareHost(Activity activity,Bundle saved) {
        return hasMarker(activity)?null:saved;
    }

    /** Called immediately after the existing host's BaseFragmentActivity.onCreate. */
    public static boolean created(Activity activity) {
        if (!hasMarker(activity)) return false;
        Route route=active;
        try {
            if (!HOST.equals(activity.getClass().getName()) || route==null
                    || !route.nonce.equals(activity.getIntent().getStringExtra(EXTRA))
                    || !identity(route) || FollowingNative.session(activity)!=route.permit.session
                    || !available(route.origin.get(),route.permit.session,route.permit.media,
                        route.permit.selected,route.permit.route)
                    || !route.permit.consume(route.permit.session,route.permit.media,
                        FollowingNative.owner(route.permit.session),canonical(route),System.nanoTime())) {
                // Reject a matching pending claim immediately; a duplicate
                // claimant must not close the already-present legitimate host.
                if (route!=null && route.host.get()==null
                        && route.nonce.equals(activity.getIntent().getStringExtra(EXTRA))) close(route,false);
                activity.finish(); return true;
            }
            route.host=new WeakReference<>(activity);
            // An opaque backdrop hides the paused player. Playback safety relies
            // on the player's explicit pause and its opaque source-Story barrier,
            // not on an assumption about this native host's window theme.
            activity.getWindow().setBackgroundDrawableResource(android.R.color.black);
            boolean opened;
            if (route.permit.route==DIRECT) {
                opened=ReelRouteNative.showDirect(activity,route.permit.session,route.permit.media,route.mediaId);
            } else {
                String primary=route.permit.canonical.substring(0,route.permit.canonical.indexOf('_'));
                opened=ReelRouteNative.showReport(activity,route.permit.session,primary);
            }
            if (!opened) fail(route,activity);
        } catch (RuntimeException|LinkageError ignored) { fail(route,activity); }
        return true;
    }

    /** Only the owned Direct picker loses the external/Story action row. */
    public static boolean directOnly(Context context) {
        Route route=owned(context);
        return route!=null && route.permit.route==DIRECT;
    }

    /** All central native Clips viewers, including cached previews, fail closed for this host. */
    public static boolean blocksReelViewer(Context context) {
        Route route=owned(context);
        if (route==null) return false;
        Activity host=route.host.get();
        if (Activities.isUsable(host)) Toast.makeText(host,SingleReelPlayer.text(host,
                "לצפייה בסרטון חזור לנגן.","Return to the player to watch this Reel."),Toast.LENGTH_SHORT).show();
        return true;
    }

    /** Rotation/destruction cancels the route. Native sending/reporting is never replayed. */
    public static void closeFor(Activity player) {
        Route route=active;
        if (route!=null && route.player.get()==player) close(route,true);
    }

    private static Route owned(Context context) {
        Route route=active;
        Activity owner=Activities.unwrap(context); // Never infer ownership from the last resumed app screen.
        if (route==null || owner==null || route.host.get()!=owner || !route.permit.active()) return null;
        // Even a just-invalidated owned screen must not escape into a Reel viewer.
        if (!identity(route)) close(route,true);
        return route;
    }

    private static boolean hasMarker(Activity activity) {
        try { return activity!=null && activity.getIntent()!=null && activity.getIntent().hasExtra(EXTRA); }
        catch (RuntimeException ignored) { return false; }
    }

    private static String canonical(Route route) {
        return FeedPostKey.of(SharedReelLoader.nativeMediaId(route.permit.media),NativePostInfo.authorId(route.permit.media));
    }

    private static boolean identity(Route route) {
        try {
            return route!=null && Activities.isUsable(route.player.get()) && Activities.isUsable(route.origin.get())
                    && route.permit.identity(FollowingNative.session(route.origin.get()),route.permit.media,
                        FollowingNative.owner(route.permit.session),canonical(route));
        } catch (RuntimeException|LinkageError ignored) { return false; }
    }

    private static void fail(Route route,Activity host) {
        if (Activities.isUsable(host)) Toast.makeText(host,SingleReelPlayer.text(host,
                "לא ניתן לפתוח את האפשרות כרגע. נסה שוב מהנגן.",
                "This option could not be opened. Try again from the player."),Toast.LENGTH_LONG).show();
        if (route!=null) close(route,true);
        host.finish();
    }

    private static void close(Route route,boolean finish) {
        if (active==route) active=null;
        route.permit.close();
        Activity host=route.host.get();
        route.host.clear();
        if (finish && Activities.isUsable(host)) host.finish();
    }

    private static void register(Application application) {
        if (registered) return;
        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity activity,Bundle state) {}
            @Override public void onActivityStarted(Activity activity) {}
            @Override public void onActivityResumed(Activity activity) {
                Route route=active;
                if (route==null) return;
                if (activity==route.host.get()) {
                    boolean valid=false;
                    try { valid=identity(route) && FollowingNative.session(activity)==route.permit.session; }
                    catch (RuntimeException|LinkageError ignored) {}
                    if (!valid) close(route,true);
                } else if (activity==route.player.get() && (route.playerPaused || route.permit.active())) {
                    // Returning before Android creates the native host also
                    // cancels its one-use launch. A late host cannot reopen a
                    // sheet after Back, or cancel a newer explicit attempt.
                    close(route,true);
                }
            }
            @Override public void onActivityPaused(Activity activity) {
                Route route=active;
                if (route!=null && activity==route.player.get()) route.playerPaused=true;
            }
            @Override public void onActivityStopped(Activity activity) {}
            @Override public void onActivitySaveInstanceState(Activity activity,Bundle state) {}
            @Override public void onActivityDestroyed(Activity activity) {
                Route route=active;
                if (route==null) return;
                if (activity==route.host.get()) close(route,false);
                else if (activity==route.player.get() || activity==route.origin.get()) close(route,true);
            }
        });
        registered=true;
    }
}
