package com.feurstagram.extension;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;

/** One explicit target at a time. Main-thread state, exact owner/session and callback ticket.
 * The screen cancels this on pause/dismiss. No automatic retries, batches or writes. */
final class RelationshipStatusCheck {
    interface Listener {void result(RelationshipStatusEvidence.Result value);}
    private final Activity activity;
    private final Object session;
    private final String owner;
    private final Handler main=new Handler(Looper.getMainLooper());
    private long ticket;
    private Object pending;
    private Runnable timeout;
    private Listener listener;
    private boolean closed;
    RelationshipStatusCheck(Activity activity,String owner){
        this.activity=activity;this.owner=owner;
        Object s=null;try{s=FollowingNative.session(activity);}catch(RuntimeException|LinkageError ignored){}
        session=s;
    }
    boolean running(){return ticket!=0;}
    private boolean current(){
        if(closed||session==null||owner==null||activity.isFinishing()||activity.isDestroyed())return false;
        try{return FollowingNative.session(activity)==session&&owner.equals(FollowingNative.owner(session));}
        catch(RuntimeException|LinkageError ignored){return false;}
    }
    boolean start(String target,Listener next){
        if(running()||next==null||!current()||!RelationshipStatusNative.allowed(owner,owner,target))return false;
        long id=RelationshipStatusEvidence.begin();if(id==0)return false;
        ticket=id;listener=next;
        timeout=()->finish(id,null,true);main.postDelayed(timeout,15000);
        try{
            pending=RelationshipStatusNative.request(session,owner,target,new RelationshipStatusCallback(this,id));
            if(pending==null)finish(id,null,true);
        }catch(RuntimeException|LinkageError error){finish(id,null,true);}
        return true;
    }
    void success(long id,Object response){
        main.post(()->{
            if(id!=ticket||ticket==0)return;
            RelationshipStatusEvidence.Result result=null;
            if(current()){
                try{if(RelationshipStatusNative.acknowledged(response))result=RelationshipStatusEvidence.take(id,response);}
                catch(RuntimeException|LinkageError ignored){}
            }
            finish(id,result,false);
        });
    }
    void failure(long id){main.post(()->finish(id,null,false));}
    private void finish(long id,RelationshipStatusEvidence.Result result,boolean cancelRequest){
        if(id==0||id!=ticket)return;
        Listener callback=listener;boolean deliver=current();
        clear(cancelRequest);
        if(deliver&&callback!=null)callback.result(result);
    }
    private void clear(boolean cancelRequest){
        long old=ticket;ticket=0;listener=null;
        if(timeout!=null)main.removeCallbacks(timeout);timeout=null;
        Object request=pending;pending=null;
        RelationshipStatusEvidence.cancel(old);
        if(cancelRequest&&request!=null)try{FollowingNative.cancel(request);}catch(RuntimeException|LinkageError ignored){}
    }
    void cancel(){clear(true);main.removeCallbacksAndMessages(null);}
    void close(){closed=true;cancel();}
}
