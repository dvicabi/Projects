package com.feurstagram.extension;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import java.util.*;

/** Explicit, sequential native requests; closes/cancels on background or account change. */
final class FollowingAccountLoader implements Application.ActivityLifecycleCallbacks {
    private final Activity activity;
    private final Object session;
    private final boolean followers;
    final String owner;
    final FollowingDirectory directory=new FollowingDirectory();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable changed;
    private Object pending;
    private boolean running,paused;
    private volatile boolean closed;
    private String requestedCursor;
    private long ticket;
    private final Runnable nextPage=this::request;
    private Runnable timeout;
    FollowingAccountLoader(Activity activity,Runnable changed){this(activity,changed,false);}
    FollowingAccountLoader(Activity activity,Runnable changed,boolean followers){
        this.activity=activity;this.changed=changed;this.followers=followers;
        Object nativeSession=null; String id=null;
        try{nativeSession=FollowingNative.session(activity);id=FeedMuteRules.id(FollowingNative.owner(nativeSession));}
        catch(RuntimeException|LinkageError ignored){}
        session=nativeSession;owner=id;
        activity.getApplication().registerActivityLifecycleCallbacks(this);
    }
    boolean current(){
        if(closed||paused||owner==null||activity.isFinishing()||activity.isDestroyed())return false;
        try {Object now=FollowingNative.session(activity);return now==session && owner.equals(FollowingNative.owner(now));}
        catch(RuntimeException|LinkageError error){return false;}
    }
    boolean running(){return running;}
    void start(){
        if(closed||paused||running||directory.complete())return;
        if(!current()){directory.fail("account_unavailable");changed.run();return;}
        directory.retry();if(directory.failed()){changed.run();return;}
        running=true;changed.run();request();
    }
    void refresh(){if(!closed&&!running&&current()){directory.reset();start();}}
    void stop(){if(!closed){cancelPending();running=false;changed.run();}}
    void close(){
        if(closed)return;
        closed=true;running=false;cancelPending();
        main.removeCallbacksAndMessages(null);
        activity.getApplication().unregisterActivityLifecycleCallbacks(this);
    }
    private void cancelPending(){
        ++ticket;main.removeCallbacks(nextPage);
        if(timeout!=null)main.removeCallbacks(timeout);
        timeout=null;Object request=pending;pending=null;requestedCursor=null;
        if(request!=null)try{FollowingNative.cancel(request);}catch(RuntimeException|LinkageError ignored){}
    }
    private void fail(String reason){
        cancelPending();running=false;directory.fail(reason);changed.run();
    }
    private void request(){
        if(!running||closed)return;
        if(!current()){fail("account_changed");return;}
        final long id=++ticket;
        requestedCursor=directory.cursor();
        timeout=()->{if(id==ticket&&running)fail("timeout");};
        main.postDelayed(timeout,20000);
        try {
            // Only the current authenticated account, no search query, no mutation.
            pending=FollowingNative.fetch(session,"friendships/"+owner+(followers?"/followers/":"/following/"),requestedCursor,new FollowingCallback(this,id));
            if(pending==null)fail("native_unavailable");
        } catch(RuntimeException|LinkageError error){fail("native_unavailable");}
    }
    void success(long id,Object response){
        if(closed)return;
        main.post(()->{
            if(closed||!running||id!=ticket)return;
            if(!current()){fail("account_changed");return;}
            if(timeout!=null)main.removeCallbacks(timeout);timeout=null;pending=null;
            ++ticket; // duplicate/late callbacks cannot commit another page
            try{
                if(!FollowingPageNative.valid(response)){fail("invalid_response");return;}
                List<?> users=FollowingNative.users(response);
                if(users==null||users.size()>FollowingDirectory.MAX_PAGE_ACCOUNTS){fail("invalid_response");return;}
                List<FollowingDirectory.Account> page=new ArrayList<>();
                for(Object user:users)page.add(new FollowingDirectory.Account(FollowingNative.id(user),FollowingNative.username(user)));
                if(!directory.append(requestedCursor,page,FollowingNative.cursor(response),FollowingPageNative.hasMore(response))){fail(directory.problem()==null?"stale_page":directory.problem());return;}
                requestedCursor=null;
                if(directory.complete()||directory.failed())running=false;
                changed.run();
                // One page at a time; no automatic error retry or background fetch.
                if(running)main.postDelayed(nextPage,850);
            }catch(RuntimeException|LinkageError error){fail("invalid_response");}
        });
    }
    void failure(long id){if(!closed)main.post(()->{if(!closed&&running&&id==ticket)fail("request_failed");});}
    @Override public void onActivityPaused(Activity a){if(a==activity){paused=true;stop();}}
    @Override public void onActivityDestroyed(Activity a){if(a==activity)close();}
    @Override public void onActivityCreated(Activity a,Bundle b){}
    @Override public void onActivityStarted(Activity a){}
    // The signed-in account can change while this screen is in the background.
    // Refresh visibility immediately; loading still requires an explicit action.
    @Override public void onActivityResumed(Activity a){if(a==activity&&!closed){paused=false;if(running&&!current())fail("account_changed");else changed.run();}}
    @Override public void onActivityStopped(Activity a){if(a==activity&&!paused){paused=true;stop();}}
    @Override public void onActivitySaveInstanceState(Activity a,Bundle b){}
}
