package com.feurstagram.extension;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;

/** Explicit one-target transaction: fresh read -> one native write -> one readback.
 * No batch, retries, optimistic relationship changes, or bypass of server friction.
 * Cancellation cannot undo a write already accepted by the service. */
final class RelationshipUnfollow {
    enum Outcome { REMOVED, NOT_FOLLOWING, NOW_MUTUAL, STILL_FOLLOWING, NOT_VERIFIED, PROTECTED, UNKNOWN }
    interface Listener {void result(Outcome outcome);}
    private final Activity activity;
    private final Object session;
    private final String owner;
    private final RelationshipStatusCheck status;
    private final Handler main=new Handler(Looper.getMainLooper());
    private int phase; // 0 idle, 1 fresh check, 2 write, 3 readback
    private long ticket;
    private String target;
    private Listener listener;
    private Object pending;
    private Runnable timeout;
    private boolean closed, acknowledged;
    RelationshipUnfollow(Activity activity,String owner){
        this.activity=activity;this.owner=owner;
        Object s=null;try{s=FollowingNative.session(activity);}catch(RuntimeException|LinkageError ignored){}
        session=s;status=new RelationshipStatusCheck(activity,owner);
    }
    boolean running(){return phase!=0;}
    boolean mayHaveSent(){return phase==2||phase==3;}
    private boolean current(){
        if(closed||session==null||owner==null||activity.isFinishing()||activity.isDestroyed())return false;
        try{return FollowingNative.session(activity)==session&&owner.equals(FollowingNative.owner(session));}
        catch(RuntimeException|LinkageError error){return false;}
    }
    /** Only called after a positive confirmation for the exact target. */
    boolean startConfirmed(String id,Listener next){
        if(running()||next==null||!current()||!RelationshipUnfollowNative.allowed(activity,session,owner,id))return false;
        final long operation=++ticket;
        phase=1;target=id;listener=next;acknowledged=false;
        boolean started=status.start(id,result->beforeWrite(operation,result));
        if(!started)finish(operation,Outcome.NOT_VERIFIED);
        return true;
    }
    private void beforeWrite(long id,RelationshipStatusEvidence.Result result){
        if(id!=ticket||phase!=1)return;
        if(!current()){cancel();return;}
        if(result==null){finish(id,Outcome.NOT_VERIFIED);return;}
        if(!result.following){finish(id,Outcome.NOT_FOLLOWING);return;}
        if(result.followedBy){finish(id,Outcome.NOW_MUTUAL);return;}
        if(!RelationshipUnfollowNative.allowed(activity,session,owner,target)){
            finish(id,Outcome.PROTECTED);return;
        }
        phase=2;
        timeout=()->settleWrite(id,false,true);
        main.postDelayed(timeout,20000);
        try{
            pending=RelationshipUnfollowNative.request(activity,session,owner,target,
                    new RelationshipUnfollowCallback(this,id));
            if(pending==null)settleWrite(id,false,true);
        }catch(RuntimeException|LinkageError error){settleWrite(id,false,true);}
    }
    void success(long id,Object response){
        main.post(()->{
            if(id!=ticket||phase!=2)return;
            boolean ok=false;
            try{ok=RelationshipUnfollowNative.acknowledged(response);}catch(RuntimeException|LinkageError ignored){}
            settleWrite(id,ok,false);
        });
    }
    void failure(long id){main.post(()->settleWrite(id,false,false));}
    private void settleWrite(long id,boolean ok,boolean cancelRequest){
        if(id!=ticket||phase!=2)return;
        if(!current()){cancel();return;}
        clearPending(cancelRequest);
        acknowledged=ok;phase=3;
        // Even if the transport failed, the server may have accepted the write.
        // Never issue another mutation automatically; obtain one fresh read.
        if(!status.start(target,result->afterWrite(id,result)))finish(id,Outcome.UNKNOWN);
    }
    private void afterWrite(long id,RelationshipStatusEvidence.Result result){
        if(id!=ticket||phase!=3)return;
        if(result==null){finish(id,Outcome.UNKNOWN);return;}
        if(!result.following){finish(id,acknowledged?Outcome.REMOVED:Outcome.NOT_FOLLOWING);return;}
        finish(id,result.followedBy?Outcome.NOW_MUTUAL:Outcome.STILL_FOLLOWING);
    }
    private void clearPending(boolean cancelRequest){
        if(timeout!=null)main.removeCallbacks(timeout);timeout=null;
        Object request=pending;pending=null;
        if(cancelRequest&&request!=null)try{FollowingNative.cancel(request);}catch(RuntimeException|LinkageError ignored){}
    }
    private void finish(long id,Outcome outcome){
        if(id!=ticket||phase==0)return;
        Listener next=listener;boolean deliver=current();
        phase=0;target=null;listener=null;clearPending(false);
        if(deliver&&next!=null)next.result(outcome);
    }
    void cancel(){
        ++ticket;phase=0;target=null;listener=null;
        status.cancel();clearPending(true);main.removeCallbacksAndMessages(null);
    }
    void close(){closed=true;cancel();status.close();}
}
