package com.feurstagram.extension;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.lang.ref.WeakReference;

/** Entry point for exactly one selected Reel, never the native recommendation pager. */
public final class SingleReelPlayer {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static WeakReference<SingleReelActivity> active = new WeakReference<>(null);
    private static SingleReelHandoff launchPending;
    private static Runnable launchTimeout;

    private SingleReelPlayer() {}

    /** Replaced by the version-resolved patch with the selected media's MP4 URL. */
    public static String mediaVideoUrl(Object media) { return null; }

    /** A known Reel is consumed even when unavailable; failure never unlocks native Reels. */
    public static boolean open(Context context, Object media) {
        if (!Block.isReelMedia(media)) return false;
        Activity origin=Activities.unwrap(context);
        if(!Activities.hasWindow(origin))return true;
        try{
            Object session=FollowingNative.session(origin);
            String selected=FeedPostKey.of(SharedReelLoader.nativeMediaId(media),NativePostInfo.authorId(media));
            // A cached native object alone does not prove that the current account
            // can still access its URL. Resolve the explicitly selected ID again.
            SharedReelLoader.open(origin,session,selected,null);
        }catch(RuntimeException|LinkageError ignored){unavailable(origin);}
        return true;
    }

    /** Only the validated result of the explicitly selected native lookup binds social actions. */
    static boolean openSelected(Activity activity,Object session,Object media,String selectedId) {
        if(!(activity instanceof SingleReelActivity)||!Block.isReelMedia(media))return false;
        SingleReelActivity viewer=(SingleReelActivity)activity;
        String account=FeedMuteRules.id(FollowingNative.owner(session));
        String canonical=FeedPostKey.of(SharedReelLoader.nativeMediaId(media),NativePostInfo.authorId(media));
        if(!viewer.socialForeground()||!SingleReelHandoff.owns(viewer.socialOrigin(),session,account)
                ||!SharedReelRequestGate.sameMediaId(selectedId,canonical))return false;
        String source;
        try{source=SingleReelSource.authorizedCdnUrl(mediaVideoUrl(media));}
        catch(RuntimeException|LinkageError error){source=null;}
        if(source==null){viewer.presentSource(null);return true;}
        String author=null,code=null;
        try{author=ReelDetails.author(NativePostInfo.authorName(media));code=ReelDetails.code(NativePostInfo.shortcode(media));}
        catch(RuntimeException|LinkageError ignored){}
        ReelSocialController controller=ReelSocialController.create(session,media,selectedId);
        if(controller==null)return false;
        viewer.bindSocial(controller);
        viewer.presentSource(source,author,code);
        return true;
    }

    public static void unavailable(Context context) {
        if (Looper.myLooper() == Looper.getMainLooper()) present(context, null);
        else MAIN.post(() -> present(context, null));
    }

    private static void present(Context context,String source){present(context,source,null,null);}
    private static void present(Context context,String source,String author,String code){
        Activity activity=Activities.unwrap(context);
        if(activity instanceof SingleReelActivity)((SingleReelActivity)activity).presentSource(source,author,code);
        else launch(context,source,null,author,code);
    }

    /** Launch the opaque loading screen before any asynchronous media lookup. */
    static void resolve(Context context, Object session, String mediaId) {
        launch(context, null, new SingleReelHandoff.Selection(session, mediaId));
    }

    /**
     * A full opaque Activity is essential here. A fullscreen Dialog leaves the
     * underlying Story Activity RESUMED, so its video and timeline keep running.
     * Register the stop barrier before Android starts the new Activity.
     */
    static void launch(Context context, String source) {
        launch(context, source, null);
    }

    private static void launch(Context context,String source,SingleReelHandoff.Selection selection){
        launch(context,source,selection,null,null);
    }
    private static void launch(Context context,String source,SingleReelHandoff.Selection selection,String author,String code){
        Activity origin = Activities.unwrap(context);
        if (!Activities.hasWindow(origin) || !origin.hasWindowFocus() || launchPending != null) return;
        SingleReelHandoff handoff = SingleReelHandoff.begin(origin);
        if(!handoff.validIdentity()){handoff.close();return;}
        if (selection != null) handoff.setSelection(selection.session, selection.mediaId);
        Intent intent = new Intent(origin, SingleReelActivity.class);
        intent.putExtra(SingleReelActivity.EXTRA_SOURCE,source);
        intent.putExtra(SingleReelActivity.EXTRA_AUTHOR,ReelDetails.author(author));
        intent.putExtra(SingleReelActivity.EXTRA_CODE,ReelDetails.code(code));
        intent.putExtra(SingleReelActivity.EXTRA_HANDOFF, handoff.id);
        intent.putExtra(SingleReelActivity.EXTRA_LOOKUP, selection != null);
        launchPending = handoff;
        try {
            origin.startActivity(intent);
            // If Android never creates the target, release the session as well
            // as the launch flag, even if the source has already stopped.
            launchTimeout = () -> {
                if (launchPending != handoff) return;
                launchPending = null;
                handoff.close();
            };
            MAIN.postDelayed(launchTimeout, 5000L);
        } catch (RuntimeException ignored) {
            launchPending = null;
            handoff.close();
            Toast.makeText(origin, text(origin, "לא ניתן לפתוח את הסרטון כרגע. נסה שוב.",
                    "Can't open this video right now. Try again."), Toast.LENGTH_LONG).show();
        }
    }

    static void created(SingleReelActivity activity) {
        if (launchPending != null && launchPending.id == activity.getIntent().getLongExtra(SingleReelActivity.EXTRA_HANDOFF, -1)) {
            launchPending = null;
            if (launchTimeout != null) MAIN.removeCallbacks(launchTimeout);
            launchTimeout = null;
        }
        SingleReelActivity previous = active.get();
        if (previous != null && previous != activity) previous.finish();
        active = new WeakReference<>(activity);
    }

    static void destroyed(SingleReelActivity activity) {
        if (active.get() == activity) active.clear();
    }

    static String text(Context context, String he, String en) {
        String language = context.getResources().getConfiguration().getLocales().get(0).getLanguage();
        return "he".equals(language) || "iw".equals(language) ? he : en;
    }
}
