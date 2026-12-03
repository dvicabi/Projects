package com.feurstagram.extension;

import android.app.Activity;

/** One native unfollow action, only for the authenticated owner and a selected target. */
public final class RelationshipUnfollowNative {
    private RelationshipUnfollowNative(){}
    public static boolean allowed(Activity activity,Object session,String owner,String target){
        if(activity==null||session==null||activity.isFinishing()||activity.isDestroyed())return false;
        try{
            if(FollowingNative.session(activity)!=session||
                    !RelationshipStatusNative.allowed(FollowingNative.owner(session),owner,target))return false;
            RelationshipExclusions.Snapshot kept=RelationshipExclusions.snapshot(activity,owner);
            return kept.valid&&!kept.contains(target);
        }catch(RuntimeException|LinkageError error){return false;}
    }
    static Object request(Activity activity,Object session,String owner,String target,RelationshipUnfollowCallback callback){return null;}
    static boolean acknowledged(Object response){return false;}
}
