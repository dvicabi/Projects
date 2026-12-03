package com.feurstagram.extension;

import android.os.Handler;
import android.os.Looper;
import android.view.View;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Observe app windows without running feature code under WindowManagerGlobal.mLock.
 * All registration and notification happens on the main queue, after list insertion.
 * The system list is only read while holding its own lock; no extension lock is nested. */
final class Windows {
    interface Listener { void onWindow(View root); }
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final List<Registration> LISTENERS=new ArrayList<>();
    private static RootViews roots;
    private Windows(){}

    static void add(Listener listener){
        if(listener==null)return;
        try{MAIN.post(()->register(listener));}
        catch(RuntimeException|LinkageError ignored){/* optional display hook */}
    }
    private static void register(Listener listener){
        try{
            if(roots==null)roots=install();
            Registration registration=new Registration(listener);
            LISTENERS.add(registration);
            for(View view:roots.snapshot())registration.deliver(view);
        }catch(Exception|LinkageError ignored){/* no hidden API on some devices */}
    }
    @SuppressWarnings("unchecked")
    private static RootViews install() throws Exception{
        Class<?> global=Class.forName("android.view.WindowManagerGlobal");
        Object instance=global.getMethod("getInstance").invoke(null);
        Field views=global.getDeclaredField("mViews"),lock=global.getDeclaredField("mLock");
        views.setAccessible(true);lock.setAccessible(true);
        Object monitor=lock.get(instance);
        synchronized(monitor){
            Object current=views.get(instance);
            if(current instanceof RootViews)return (RootViews)current;
            RootViews replacement=new RootViews((Collection<View>)current,monitor);
            views.set(instance,replacement);
            return replacement;
        }
    }
    private static final class Registration {
        final Listener listener;
        final List<WeakReference<View>> seen=new ArrayList<>();
        Registration(Listener listener){this.listener=listener;}
        void deliver(View view){
            if(view==null)return;
            for(int i=seen.size()-1;i>=0;i--){
                View old=seen.get(i).get();
                if(old==null)seen.remove(i);
                else if(old==view)return;
            }
            seen.add(new WeakReference<>(view));
            try{listener.onWindow(view);}
            catch(RuntimeException|LinkageError ignored){/* do not abort other window observers */}
        }
    }
    private static void report(RootViews source,View view){
        if(view==null)return;
        WeakReference<View> ref=new WeakReference<>(view);
        try{
            MAIN.post(()->{
                View candidate=ref.get();
                if(candidate==null||roots!=source||!source.present(candidate))return;
                // The monitor is released before any feature callback.
                for(Registration registration:new ArrayList<>(LISTENERS))
                    registration.deliver(candidate);
            });
        }catch(RuntimeException|LinkageError ignored){/* must never break native insertion */}
    }
    private static final class RootViews extends ArrayList<View>{
        final Object monitor;
        RootViews(Collection<View> existing,Object monitor){super(existing);this.monitor=monitor;}
        List<View> snapshot(){synchronized(monitor){return new ArrayList<>(this);}}
        boolean present(View view){
            synchronized(monitor){for(View item:this)if(item==view)return true;return false;}
        }
        @Override public boolean add(View view){
            boolean added=super.add(view);
            if(added)report(this,view);
            return added;
        }
        @Override public void add(int index,View view){
            super.add(index,view);report(this,view);
        }
        @Override public boolean addAll(Collection<? extends View> items){
            List<View> added=new ArrayList<>(items);
            boolean changed=super.addAll(added);
            if(changed)for(View view:added)report(this,view);
            return changed;
        }
        @Override public boolean addAll(int index,Collection<? extends View> items){
            List<View> added=new ArrayList<>(items);
            boolean changed=super.addAll(index,added);
            if(changed)for(View view:added)report(this,view);
            return changed;
        }
    }
}
