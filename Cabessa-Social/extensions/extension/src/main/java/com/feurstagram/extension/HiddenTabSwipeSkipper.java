package com.feurstagram.extension;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import java.lang.reflect.Method;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Makes every tab hidden from the bottom bar un-reachable by horizontal swipe.
 *
 * Hiding a tab icon (see {@link Hiders}) only removes the button: the main
 * {@code swipeable_tab_view_pager} keeps the page, so a swipe still lands on the
 * surface the user chose to hide — and the permanent lock could be walked around
 * with a flick of the thumb (issues #92 and #121).
 *
 * Always on: a tab you removed from the bar should not be one flick away, and a
 * switch to turn that off would be a way around the permanent lock.
 *
 * The instant a swipe is released toward a page whose tab is gone, this listener
 * re-aims that same swipe at the nearest still-visible tab in the direction of
 * travel (falling back to the other direction when there is nothing that way), so
 * swiping only ever cycles through the tabs that are on the bar.
 *
 * Re-aiming rather than correcting afterwards is what keeps it feeling like one
 * gesture: ViewPager2 accepts {@code setCurrentItem} while a scroll is in flight
 * and simply retargets the animation, so the hidden page is passed over in a
 * single continuous motion instead of the pager landing on it and then cutting
 * away.
 *
 * <h3>Why it is written this way</h3>
 * The pager is an {@code androidx.viewpager2.widget.ViewPager2} whose androidx
 * code is obfuscated inside Instagram, so it can't be referenced at compile time
 * and its abstract page-change callback can't be subclassed. Instead this listens
 * on the framework {@link ViewTreeObserver.OnScrollChangedListener} (not
 * obfuscated) and reads the pager through its still-clear {@code getScrollState()}
 * / {@code setCurrentItem(int)} by reflection.
 *
 * Which page is showing is <em>not</em> read as an index: the tab bar marks the
 * live tab with {@link View#isSelected()}, and clicking another tab is how the
 * app itself changes page. Working in tab views rather than page indices means
 * nothing here depends on the pager and the tab bar agreeing on an order, or on
 * whether entries like Create even have a page.
 */
public final class HiddenTabSwipeSkipper {

    private HiddenTabSwipeSkipper() {}

    /** ViewPager2 scroll states. */
    private static final int STATE_IDLE = 0;
    private static final int STATE_DRAGGING = 1;

    /** How long to wait between checks that the pager has come to rest. */
    private static final long SETTLE_POLL_MS = 40;

    /** Delay after the last scroll callback before the selected tab is read again. */
    private static final long QUIET_RECHECK_MS = 120;

    /** Give up waiting for rest after this many polls (~1s). */
    private static final int MAX_SETTLE_POLLS = 25;

    /** Grace period before checking that re-aiming the swipe actually took. */
    private static final long VERIFY_DELAY_MS = 400;

    /** Pagers already hooked, so a re-install doesn't stack listeners. */
    private static final Set<View> INSTALLED =
            Collections.newSetFromMap(new WeakHashMap<View, Boolean>());

    /** Install on the tab-bar root; waits for the pager to appear, then hooks it once. */
    static void install(ViewGroup root) {
        if (root == null) return;
        root.getViewTreeObserver().addOnGlobalLayoutListener(new InstallWatcher(root));
    }

    /** Global-layout listener that locates the pager, hooks it, and detaches. */
    private static final class InstallWatcher
            implements ViewTreeObserver.OnGlobalLayoutListener {
        private WeakReference<ViewGroup> root;
        private WeakReference<View> bound=new WeakReference<>(null);
        private boolean hooked;

        InstallWatcher(ViewGroup root) {
            this.root = new WeakReference<>(root);
        }

        @Override
        public void onGlobalLayout() {
            ViewGroup r = root.get();
            if (r == null||!r.isAttachedToWindow()) return;
            View existing=bound.get();
            if(existing!=null&&existing.isAttachedToWindow()&&existing.getRootView()==r.getRootView()
                    &&(!hooked||INSTALLED.contains(existing)))return;
            Context context = r.getContext();
            if (context == null) return;

            int pagerId = Hiders.resolveId(context, "swipeable_tab_view_pager");
            if (pagerId == 0) { detach(); return; }

            View pager = r.getRootView().findViewById(pagerId);
            if (pager == null) return; // not laid out yet; keep waiting

            ViewGroup tabBar = Hiders.tabBar(r);
            if (tabBar == null || tabBar.getChildCount() == 0) return; // keep waiting for the bar

            if(attach(pager,tabBar)){
                bound=new WeakReference<>(pager);
                hooked=INSTALLED.contains(pager);
            }
        }

        private void detach() {
            ViewGroup r = root.get();
            if (r != null&&r.getViewTreeObserver().isAlive())
                r.getViewTreeObserver().removeOnGlobalLayoutListener(this);
            root.clear();
        }
    }

    /** Grab the pager's one clear-named method and hook the scroll listener. */
    private static boolean attach(View pager, ViewGroup tabBar) {
        if (INSTALLED.contains(pager)) return true;
        try {
            Method getScrollState = pager.getClass().getMethod("getScrollState");
            // Fallback for the jump; absent on an unexpected pager, in which case
            // the tab click is the only route.
            Method setCurrentItem = null;
            try {
                setCurrentItem = pager.getClass().getMethod("setCurrentItem", int.class);
            } catch (Throwable ignored) {
                // no direct paging API on this build
            }
            pager.getViewTreeObserver().addOnScrollChangedListener(
                    new Skipper(pager, tabBar, getScrollState, setCurrentItem));
            INSTALLED.add(pager);
            return true;
        } catch (Throwable ignored) {
            // Pager API not as expected on this build: leave swipe behaviour alone
            // and stop retrying.
            return true;
        }
    }

    /**
     * Fires on every scroll in the pager's window. When a swipe settles on a tab
     * that is hidden, jumps to the nearest visible one.
     */
    private static final class Skipper implements ViewTreeObserver.OnScrollChangedListener, View.OnAttachStateChangeListener {
        private final View pager;
        private final WeakReference<ViewGroup> tabBar;
        private final Method getScrollState;
        private final Method setCurrentItem;
        private final ViewTreeObserver observer;
        private int previous=-1;
        private boolean closed;
        private Jump jump;
        private final Runnable recheck=this::evaluate;
        private Runnable scheduled;
        private static final class Jump {
            final ViewGroup bar;
            final View from,to;
            final int index;
            Jump(ViewGroup bar,View from,View to,int index){this.bar=bar;this.from=from;this.to=to;this.index=index;}
        }

        Skipper(View pager,ViewGroup tabBar,Method getScrollState,Method setCurrentItem){
            this.pager=pager;this.tabBar=new WeakReference<>(tabBar);
            this.getScrollState=getScrollState;this.setCurrentItem=setCurrentItem;
            observer=pager.getViewTreeObserver();pager.addOnAttachStateChangeListener(this);
        }
        private ViewGroup bar(){
            if(closed||!pager.isAttachedToWindow())return null;
            ViewGroup live=Hiders.tabBar(pager),candidate=live!=null&&live.getChildCount()>0?live:tabBar.get();
            return candidate!=null&&candidate.isAttachedToWindow()&&candidate.getRootView()==pager.getRootView()
                    ?candidate:null;
        }
        @Override public void onScrollChanged(){
            if(closed||!pager.isAttachedToWindow()){cancelJump();return;}
            pager.removeCallbacks(recheck);
            pager.postDelayed(recheck,QUIET_RECHECK_MS);
            evaluate();
        }
        private void evaluate(){
            try{
                ViewGroup live=bar();if(live==null){cancelJump();return;}
                int current=selectedIndex(live);
                if(current<0){cancelJump();return;}
                View from=live.getChildAt(current);
                if(isReachable(from)){previous=current;cancelJump();return;}
                if(jump!=null){
                    if(!valid(jump))invalidateJump();
                    return;
                }
                int state=scrollState();if(state<0||state==STATE_DRAGGING)return;
                int direction=previous<=current?1:-1;
                int target=nearestReachable(live,current,direction);
                if(target<0)target=nearestReachable(live,current,-direction);
                if(target<0)return;
                Jump next=new Jump(live,from,live.getChildAt(target),target);
                jump=next;schedule(next,0,()->retarget(next));
            }catch(RuntimeException|LinkageError ignored){cancelJump();}
        }
        private boolean valid(Jump expected){
            if(closed||jump!=expected||bar()!=expected.bar)return false;
            if(expected.index<0||expected.index>=expected.bar.getChildCount()
                    ||expected.bar.getChildAt(expected.index)!=expected.to||!isReachable(expected.to))return false;
            int selected=selectedIndex(expected.bar);
            return selected>=0&&expected.bar.getChildAt(selected)==expected.from&&!isReachable(expected.from);
        }
        private void cancelJump(){
            jump=null;
            if(scheduled!=null)pager.removeCallbacks(scheduled);
            scheduled=null;
        }
        private void invalidateJump(){
            cancelJump();
            pager.removeCallbacks(recheck);
        }
        private void schedule(Jump expected,long delay,Runnable operation){
            if(scheduled!=null)pager.removeCallbacks(scheduled);
            scheduled=()->{
                scheduled=null;
                try{
                    if(!valid(expected)){if(jump==expected)invalidateJump();return;}
                    operation.run();
                }catch(RuntimeException|LinkageError ignored){if(jump==expected)invalidateJump();}
            };
            if(!pager.postDelayed(scheduled,delay))cancelJump();
        }
        private void retarget(Jump expected){
            int state=scrollState();
            if(state<0||state==STATE_DRAGGING){invalidateJump();return;}
            if(setCurrentItem==null){clickWhenSettled(expected,0);return;}
            try{setCurrentItem.invoke(pager,expected.index);}
            catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){clickWhenSettled(expected,0);return;}
            schedule(expected,VERIFY_DELAY_MS,()->clickWhenSettled(expected,0));
        }
        private void clickWhenSettled(Jump expected,int attempt){
            schedule(expected,SETTLE_POLL_MS,()->{
                int state=scrollState();
                if(state<0||state==STATE_DRAGGING){invalidateJump();return;}
                if(state!=STATE_IDLE){
                    if(attempt>=MAX_SETTLE_POLLS)invalidateJump();
                    else clickWhenSettled(expected,attempt+1);
                    return;
                }
                // Validate again after any delayed work. Click the exact same view,
                // never whichever item happens to occupy the previous index.
                if(!valid(expected)){invalidateJump();return;}
                invalidateJump();expected.to.performClick();
            });
        }
        private int selectedIndex(ViewGroup bar){
            for(int i=0;i<bar.getChildCount();i++){
                View child=bar.getChildAt(i);
                if(child!=null&&child.isSelected())return i;
            }
            return -1;
        }
        private int nearestReachable(ViewGroup bar,int from,int direction){
            for(int i=from+direction;i>=0&&i<bar.getChildCount();i+=direction)
                if(isReachable(bar.getChildAt(i)))return i;
            return -1;
        }
        private boolean isReachable(View tab){
            if(tab==null||tab.getVisibility()!=View.VISIBLE||!tab.isEnabled())return false;
            int id=tab.getId();
            try{return id!=View.NO_ID&&!"creation_tab".equals(tab.getResources().getResourceEntryName(id));}
            catch(RuntimeException|LinkageError ignored){return false;}
        }
        private int scrollState(){
            try{
                Object result=getScrollState.invoke(pager);
                return result instanceof Integer?(Integer)result:-1;
            }catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){return -1;}
        }
        @Override public void onViewAttachedToWindow(View view){}
        @Override public void onViewDetachedFromWindow(View view){
            if(closed)return;
            closed=true;cancelJump();pager.removeCallbacks(recheck);
            if(observer.isAlive())observer.removeOnScrollChangedListener(this);
            pager.removeOnAttachStateChangeListener(this);INSTALLED.remove(pager);
        }
    }
}
