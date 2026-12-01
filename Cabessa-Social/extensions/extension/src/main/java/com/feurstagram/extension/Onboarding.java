package com.feurstagram.extension;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

/** A short local guide. It never requests content or changes content restrictions. */
public final class Onboarding {
    private static final WeakHashMap<ViewGroup, Boolean> INSTALLED = new WeakHashMap<>();
    private static WeakReference<Screen> open = new WeakReference<>(null);
    private static boolean offeredThisProcess;

    private Onboarding() {}

    /** Called alongside the native tab-bar observer, after its other controls are installed. */
    public static void install(ViewGroup tabBar) {
        if (Looper.myLooper() != Looper.getMainLooper() || tabBar == null
                || offeredThisProcess || INSTALLED.containsKey(tabBar)) return;
        INSTALLED.put(tabBar, Boolean.TRUE);
        AutoPrompt prompt = new AutoPrompt(tabBar);
        tabBar.addOnAttachStateChangeListener(prompt);
        if (tabBar.isAttachedToWindow()) prompt.attach();
    }

    /** Convenience for a focused Activity; Settings dialogs should supply their clicked anchor. */
    public static Dialog show(Activity activity) {
        if (activity == null || !activity.hasWindowFocus()) return null;
        return showInternal(activity);
    }

    /** The focused dialog anchor proves ownership even when the Activity's own window lacks focus. */
    public static Dialog show(Activity activity, View anchor) {
        if (anchor == null || !anchor.isAttachedToWindow() || !anchor.hasWindowFocus()
                || Activities.unwrap(anchor.getContext()) != activity) return null;
        return showInternal(activity);
    }

    private static Dialog showInternal(Activity activity) {
        if (Looper.myLooper() != Looper.getMainLooper() || !Activities.hasWindow(activity)) return null;
        Screen previous = open.get();
        if (previous != null && previous.dialog.isShowing()) {
            if (previous.activity == activity && previous.identityCurrent()) return previous.dialog;
            previous.dialog.dismiss();
        }
        Object session;
        String owner;
        try {
            session = FollowingNative.session(activity);
            owner = FeedMuteRules.id(FollowingNative.owner(session));
        } catch (RuntimeException | LinkageError ignored) { return null; }
        if (session == null || owner == null) return null;
        Screen screen = null;
        try {
            screen = new Screen(activity, session, owner);
            open = new WeakReference<>(screen);
            screen.dialog.show();
            offeredThisProcess = true;
            screen.main.postDelayed(screen.identityCheck, 250L);
            return screen.dialog;
        } catch (RuntimeException ignored) {
            if (screen != null) screen.dispose();
            return null;
        }
    }

    /** A weak, event-driven first-use probe, removed as soon as a decision is known. */
    private static final class AutoPrompt implements View.OnAttachStateChangeListener,
            ViewTreeObserver.OnGlobalLayoutListener, ViewTreeObserver.OnWindowFocusChangeListener, Runnable {
        private final WeakReference<ViewGroup> target;
        private ViewTreeObserver observer;
        private boolean queued;
        private int attempts;

        AutoPrompt(ViewGroup target) { this.target = new WeakReference<>(target); }

        void attach() {
            ViewGroup view = target.get();
            if (view == null) return;
            detach();
            observer = view.getViewTreeObserver();
            observer.addOnGlobalLayoutListener(this);
            observer.addOnWindowFocusChangeListener(this);
            schedule();
        }

        void detach() {
            ViewGroup view = target.get();
            if (view != null) view.removeCallbacks(this);
            queued = false;
            if (observer != null && observer.isAlive()) {
                observer.removeOnGlobalLayoutListener(this);
                observer.removeOnWindowFocusChangeListener(this);
            }
            observer = null;
        }

        void finish() {
            detach();
            ViewGroup view = target.get();
            if (view != null) view.removeOnAttachStateChangeListener(this);
        }

        private void schedule() {
            ViewGroup view = target.get();
            if (offeredThisProcess) { finish(); return; }
            if (view != null && !queued) { queued = true; view.post(this); }
        }

        @Override public void run() {
            queued = false;
            if (offeredThisProcess) { finish(); return; }
            ViewGroup view = target.get();
            if (view == null || !view.isAttachedToWindow() || !view.hasWindowFocus()) return;
            Activity activity = Activities.forViewStrict(view);
            if (activity == null || !activity.hasWindowFocus()) return;
            try {
                Object session = FollowingNative.session(activity);
                if (session == null || FeedMuteRules.id(FollowingNative.owner(session)) == null) return;
            } catch (RuntimeException | LinkageError ignored) { return; }
            int decision = OnboardingProgress.read(activity);
            if (decision != OnboardingProgress.UNSEEN) {
                // Corrupt/unreadable preferences do not cause a prompt on every layout.
                offeredThisProcess = true;
                finish();
                return;
            }
            if (showInternal(activity) != null) finish();
            else if (++attempts >= 3) {
                // A broken/vanishing window must not trigger a dialog attempt on every layout.
                offeredThisProcess = true;
                finish();
            }
        }

        @Override public void onGlobalLayout() { schedule(); }
        @Override public void onWindowFocusChanged(boolean focused) { if (focused) schedule(); }
        @Override public void onViewAttachedToWindow(View view) { attach(); }
        @Override public void onViewDetachedFromWindow(View view) { detach(); }
    }

    private static final class Screen implements Application.ActivityLifecycleCallbacks {
        final Activity activity;
        final Object session;
        final String owner;
        final Settings.Page page;
        final Dialog dialog;
        final Button primary, secondary;
        final TextView progress, error;
        final Handler main = new Handler(Looper.getMainLooper());
        final Runnable identityCheck = new Runnable() {
            @Override public void run() {
                if (closed) return;
                if (!identityCurrent()) { dialog.dismiss(); return; }
                main.postDelayed(this, 250L);
            }
        };
        int step;
        boolean closed, resumed = true;

        Screen(Activity activity, Object session, String owner) {
            this.activity = activity;
            this.session = session;
            this.owner = owner;
            page = Settings.newPage(activity);
            page.header.setPadding(0, Settings.dp(activity, 6), 0, Settings.dp(activity, 14));
            LinearLayout brand = new LinearLayout(activity);
            brand.setGravity(Gravity.CENTER_VERTICAL);
            ImageView mark = new ImageView(activity);
            mark.setImageDrawable(new CabessaMark());
            mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams markParams = new LinearLayout.LayoutParams(
                    Settings.dp(activity, 40), Settings.dp(activity, 40));
            markParams.setMarginEnd(Settings.dp(activity, 12));
            brand.addView(mark, markParams);
            LinearLayout words = new LinearLayout(activity);
            words.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(activity);
            name.setText("Cabessa Social");
            Settings.titleLarge(name);
            name.setTextDirection(View.TEXT_DIRECTION_LTR);
            words.addView(name);
            progress = new TextView(activity);
            Settings.body(progress);
            progress.setTextSize(12);
            words.addView(progress);
            brand.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            page.header.addView(brand);

            error = new TextView(activity);
            Settings.body(error);
            error.setTextColor(CabessaUi.colors(activity).dark ? 0xFFFF8C96 : 0xFFB42332);
            error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            error.setPadding(0, Settings.dp(activity, 8), 0, 0);
            error.setVisibility(View.GONE);
            page.root.addView(error, page.root.indexOfChild(page.actions));

            secondary = page.addAction(CabessaUi.secondaryButton(activity, ""));
            primary = page.addAction(CabessaUi.primaryButton(activity, ""));
            dialog = Settings.newPageDialog(activity, page.root);
            dialog.setCanceledOnTouchOutside(false);
            secondary.setOnClickListener(view -> {
                if (!actionCurrent()) return;
                if (step == 0) decide(OnboardingProgress.DEFERRED);
                else { step--; render(); }
            });
            primary.setOnClickListener(view -> {
                if (!actionCurrent()) return;
                if (step < 2) { step++; render(); }
                else decide(OnboardingProgress.COMPLETE);
            });
            dialog.setOnCancelListener(ignored -> {
                if (!identityCurrent()) return;
                // System Back closes immediately; a failed deferral remains unseen on disk.
                if (!OnboardingProgress.save(activity, OnboardingProgress.DEFERRED))
                    Toast.makeText(activity, saveError(), Toast.LENGTH_LONG).show();
            });
            dialog.setOnDismissListener(ignored -> dispose());
            render();
            activity.getApplication().registerActivityLifecycleCallbacks(this);
        }

        private boolean identityCurrent() {
            if (closed || !resumed || !Activities.hasWindow(activity)) return false;
            try {
                Object now = FollowingNative.session(activity);
                return now == session && owner.equals(FollowingNative.owner(now));
            } catch (RuntimeException | LinkageError ignored) { return false; }
        }

        private boolean actionCurrent() {
            if (!identityCurrent()) { dialog.dismiss(); return false; }
            return dialog.isShowing() && dialog.getWindow() != null
                    && dialog.getWindow().getDecorView().hasWindowFocus();
        }

        private void decide(int decision) {
            if (!actionCurrent()) return;
            if (OnboardingProgress.save(activity, decision)) { dialog.dismiss(); return; }
            error.setText(saveError());
            error.setVisibility(View.VISIBLE);
        }

        private String saveError() {
            return OnboardingProgress.restartRequired()
                    ? tr(activity, "The guide decision could not be saved. Close and reopen the app before trying again.",
                            "לא ניתן לשמור את מצב ההדרכה. יש לסגור ולפתוח מחדש את האפליקציה לפני ניסיון נוסף.")
                    : tr(activity, "Could not save. Try again, or use Back to close the guide.",
                            "לא ניתן לשמור. אפשר לנסות שוב או לסגור את ההדרכה באמצעות חזרה.");
        }

        private void render() {
            page.content.removeAllViews();
            error.setVisibility(View.GONE);
            progress.setText(tr(activity, "Step ", "שלב ") + (step + 1)
                    + tr(activity, " of 3", " מתוך 3"));
            secondary.setText(step == 0 ? tr(activity, "Later", "אחר כך") : tr(activity, "Previous", "הקודם"));
            primary.setText(step == 2 ? tr(activity, "Done", "סיום") : tr(activity, "Continue", "להמשיך"));
            if (step == 0) {
                heading(tr(activity, "Your people, your pace", "האנשים שלך, בקצב שלך"));
                paragraph(tr(activity, "Keep the conversations and content you came for.",
                        "מקום לשיחות ולתוכן שבחרת לראות."));
                feature(CabessaUi.Icon.SEND, tr(activity, "Stories and messages", "סטורי והודעות"),
                        tr(activity, "Home opens your inbox, with Stories in the same place.",
                                "מסך הבית נפתח בתיבת ההודעות, עם הסטורי באותו המקום."));
                feature(CabessaUi.Icon.BOOKMARK, tr(activity, "A following feed", "פיד של הנעקבים שלך"),
                        tr(activity, "Open the separate feed for chronological posts from people you follow.",
                                "כניסה נפרדת לפוסטים של האנשים שאתה עוקב אחריהם, בסדר כרונולוגי."));
                note(tr(activity, "Cabessa Social is an independent project based on Instagram. It is not an official Meta app.",
                        "Cabessa Social הוא פרויקט עצמאי המבוסס על Instagram. זו אינה אפליקציה רשמית של Meta."));
            } else if (step == 1) {
                heading(tr(activity, "One Reel at a time", "ריל אחד בכל פעם"));
                paragraph(tr(activity, "A Reel you open from a message or Story plays in a separate player.",
                        "ריל שפתחת מתוך הודעה או סטורי מופעל בנגן נפרד."));
                feature(CabessaUi.Icon.PLAY, tr(activity, "Only the video you selected", "רק הסרטון שבחרת"),
                        tr(activity, "There is no swipe to the next Reel and no recommendation feed.",
                                "אין מעבר בגלילה לריל הבא ואין פיד המלצות."));
                feature(CabessaUi.Icon.HEART, tr(activity, "React inside the player", "מגיבים מתוך הנגן"),
                        tr(activity, "Like, save and use the available comment actions for this Reel. Back returns you to where you opened it.",
                                "אפשר לסמן לייק, לשמור ולהשתמש באפשרויות התגובה הזמינות לריל הזה. חזרה מחזירה למקום שממנו פתחת אותו."));
                note(tr(activity, "Explore and the endless Reels feed stay unavailable.",
                        "האקספלור ופיד הרילס האינסופי נשארים חסומים."));
            } else {
                heading(tr(activity, "Choose what you see", "בוחרים מה יופיע אצלך"));
                paragraph(tr(activity, "In Manage my content, choose separately for each account you follow:",
                        "בניהול התוכן שלי אפשר לבחור בנפרד לכל חשבון שאתה עוקב אחריו:"));
                feature(CabessaUi.Icon.BOOKMARK, tr(activity, "Feed", "פיד"),
                        tr(activity, "Hide this account's posts from your following feed.", "מסתיר את הפוסטים של החשבון מהפיד שלך."));
                feature(CabessaUi.Icon.EYE_OFF, tr(activity, "Stories", "סטורי"),
                        tr(activity, "Hide this account's Stories.", "מסתיר את הסטורי של החשבון."));
                feature(CabessaUi.Icon.SLIDERS, tr(activity, "Both", "שניהם"),
                        tr(activity, "Select or clear Feed and Stories together.", "מסמן או מבטל יחד את פיד ואת סטורי."));
                note(tr(activity, "Choices are saved on this phone for the signed-in account. You can change them, or reopen this guide, in Settings.",
                        "הבחירות נשמרות בטלפון עבור החשבון המחובר. אפשר לשנות אותן ולפתוח שוב את ההדרכה דרך ההגדרות."));
            }
            page.scroll.scrollTo(0, 0);
        }

        private void heading(String text) {
            TextView heading = new TextView(activity);
            Settings.headline(heading);
            heading.setText(text);
            heading.setAccessibilityHeading(true);
            heading.setPadding(0, Settings.dp(activity, 6), 0, Settings.dp(activity, 6));
            page.content.addView(heading);
        }

        private void paragraph(String text) {
            TextView paragraph = new TextView(activity);
            Settings.body(paragraph);
            paragraph.setText(text);
            paragraph.setPadding(0, 0, 0, Settings.dp(activity, 14));
            page.content.addView(paragraph);
        }

        private void feature(CabessaUi.Icon icon, String title, String detail) {
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.TOP);
            row.setPadding(0, Settings.dp(activity, 12), 0, Settings.dp(activity, 12));
            ImageView image = new ImageView(activity);
            image.setImageDrawable(new CabessaUi.LineIcon(icon, CabessaUi.colors(activity).text));
            image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(
                    Settings.dp(activity, 24), Settings.dp(activity, 24));
            iconParams.setMarginEnd(Settings.dp(activity, 14));
            row.addView(image, iconParams);
            LinearLayout words = new LinearLayout(activity);
            words.setOrientation(LinearLayout.VERTICAL);
            TextView label = new TextView(activity);
            Settings.titleLarge(label);
            label.setTextSize(15);
            label.setText(title);
            words.addView(label);
            TextView support = new TextView(activity);
            Settings.body(support);
            support.setTextSize(13);
            support.setText(detail);
            support.setPadding(0, Settings.dp(activity, 4), 0, 0);
            words.addView(support);
            row.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            page.content.addView(row);
        }

        private void note(String text) {
            TextView note = new TextView(activity);
            Settings.body(note);
            note.setTextSize(12);
            // The independent-project note starts with a Latin brand in Hebrew too.
            note.setTextDirection(page.root.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL
                    ? View.TEXT_DIRECTION_RTL : View.TEXT_DIRECTION_LTR);
            note.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            note.setText(text);
            note.setPadding(0, Settings.dp(activity, 14), 0, Settings.dp(activity, 4));
            page.content.addView(note);
        }

        void dispose() {
            if (closed) return;
            closed = true;
            main.removeCallbacksAndMessages(null);
            activity.getApplication().unregisterActivityLifecycleCallbacks(this);
            if (open.get() == this) open = new WeakReference<>(null);
        }

        @Override public void onActivityPaused(Activity host) {
            if (host == activity) { resumed = false; dialog.dismiss(); }
        }
        @Override public void onActivityDestroyed(Activity host) {
            if (host == activity) { dialog.dismiss(); dispose(); }
        }
        @Override public void onActivityCreated(Activity host, Bundle state) {}
        @Override public void onActivityStarted(Activity host) {}
        @Override public void onActivityResumed(Activity host) {}
        @Override public void onActivityStopped(Activity host) {
            if (host == activity) { resumed = false; dialog.dismiss(); }
        }
        @Override public void onActivitySaveInstanceState(Activity host, Bundle state) {}
    }

    /** Original resource-free C mark; deliberately separate from Instagram's camera branding. */
    private static final class CabessaMark extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            float side = Math.min(bounds.width(), bounds.height());
            float left = bounds.exactCenterX() - side / 2f;
            float top = bounds.exactCenterY() - side / 2f;
            canvas.save();
            canvas.translate(left, top);
            canvas.scale(side / 40f, side / 40f);
            paint.setColor(0xFF4A5DF9);
            paint.setStyle(Paint.Style.FILL);
            rect.set(0, 0, 40, 40);
            canvas.drawRoundRect(rect, 12, 12, paint);
            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(3.5f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            rect.set(11, 10, 30, 30);
            canvas.drawArc(rect, 47, 266, false, paint);
            canvas.restore();
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static String tr(Context context, String english, String hebrew) {
        return Settings.label(context, english, hebrew);
    }
}
