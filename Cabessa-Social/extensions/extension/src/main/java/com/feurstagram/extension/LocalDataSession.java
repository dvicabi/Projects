package com.feurstagram.extension;

import android.app.Activity;
import android.app.Application;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import java.lang.ref.WeakReference;

/** One in-memory, single-use handoff. Account/session data never enters an Intent. */
final class LocalDataSession implements Application.ActivityLifecycleCallbacks {
    private static LocalDataSession active;
    private static long sequence;
    private final WeakReference<Activity> source;
    private final Application application;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Object session;
    final String owner;
    final long ticket;
    final Configuration appearance;
    private boolean claimed, closed;
    private Runnable expired;

    private LocalDataSession(Activity activity, Object session, String owner) {
        source = new WeakReference<>(activity);
        application = activity.getApplication();
        this.session = session;
        this.owner = owner;
        ticket = ++sequence;
        Configuration from = activity.getResources().getConfiguration();
        appearance = new Configuration();
        appearance.setLocales(from.getLocales());
        appearance.setLayoutDirection(from.getLocales().get(0));
        appearance.uiMode = (from.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | (CabessaUi.colors(activity).dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        appearance.fontScale = from.fontScale;
        application.registerActivityLifecycleCallbacks(this);
        main.postDelayed(() -> { if (!claimed) close(); }, 5000L);
    }

    static LocalDataSession begin(Activity activity, View anchor) {
        // Settings lives in an owned Dialog, whose window differs from the
        // Activity decor. Require its actual focused, attached originating view.
        if (Looper.myLooper() != Looper.getMainLooper() || !Activities.hasWindow(activity)
                || anchor == null || !anchor.isAttachedToWindow() || !anchor.hasWindowFocus()
                || Activities.unwrap(anchor.getContext()) != activity) return null;
        try {
            Object session = FollowingNative.session(activity);
            String owner = FeedMuteRules.id(FollowingNative.owner(session));
            if (session == null || owner == null) return null;
            if (active != null) active.close();
            active = new LocalDataSession(activity, session, owner);
            return active;
        } catch (RuntimeException | LinkageError ignored) { return null; }
    }

    static LocalDataSession take(long ticket) {
        LocalDataSession value = active;
        if (value == null || value.ticket != ticket || value.claimed || !value.current()) return null;
        value.claimed = true;
        value.main.removeCallbacksAndMessages(null);
        return value;
    }

    /** Appearance alone is safe to select before Android attaches its Window.
     * The launch ticket is still claimed and checked independently in onCreate. */
    static Configuration pendingAppearance() {
        LocalDataSession value = active;
        return value != null && !value.claimed && value.current() ? new Configuration(value.appearance) : null;
    }

    boolean current() {
        if (closed || active != this || session == null) return false;
        Activity origin = source.get();
        try {
            return Activities.isUsable(origin) && FollowingNative.session(origin) == session
                    && owner.equals(FollowingNative.owner(session));
        } catch (RuntimeException | LinkageError ignored) { return false; }
    }

    void onExpired(Runnable action) { expired = action; if (!current()) close(); }

    void close() {
        if (closed) return;
        closed = true;
        session = null;
        source.clear();
        main.removeCallbacksAndMessages(null);
        application.unregisterActivityLifecycleCallbacks(this);
        if (active == this) active = null;
        Runnable action = expired;
        expired = null;
        if (action != null) action.run();
    }

    @Override public void onActivityDestroyed(Activity activity) { if (activity == source.get()) close(); }
    @Override public void onActivityResumed(Activity activity) {
        if (!current() || (claimed && activity == source.get())) close();
    }
    @Override public void onActivityCreated(Activity activity, Bundle state) {}
    @Override public void onActivityStarted(Activity activity) {}
    @Override public void onActivityPaused(Activity activity) {}
    @Override public void onActivityStopped(Activity activity) {}
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
}
