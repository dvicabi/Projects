package com.feurstagram.extension;

import android.app.Activity;
import java.util.*;

/** In-memory only. No URL, socket, authenticated request or real account mutation. */
final class SmokeRelationshipBridge {
    enum Kind { FOLLOWING, FOLLOWERS, STATUS, WRITE }
    enum Token { VALUE_TRUE, VALUE_FALSE }
    static final class User {
        final String id,name;
        User(String id,String name){this.id=id;this.name=name;}
    }
    static final class Page {
        final List<User> users;
        final String cursor;
        final Boolean more;
        Page(List<User> users,String cursor,Boolean more){this.users=users;this.cursor=cursor;this.more=more;}
    }
    static final class Pending {
        final Kind kind;
        final String cursor,target;
        final Object callback;
        boolean cancelled;
        Pending(Kind kind,String cursor,String target,Object callback){
            this.kind=kind;this.cursor=cursor;this.target=target;this.callback=callback;
        }
    }
    static final User ALICE=new User("101","alice_review"), KEEP=new User("102","keep_friend"),
        MUTUAL=new User("103","mutual_friend"), FAN=new User("106","fan_only");
    static final List<User> outgoing=new ArrayList<>(),incoming=new ArrayList<>();
    static Object active;
    static Pending pending;
    static int reads,writes,lists;
    static void reset(Object session){
        if(!"100".equals(SmokeNativeBridge.owner(session)))throw new AssertionError("Unexpected fixture owner");
        active=session;pending=null;reads=writes=lists=0;
        outgoing.clear();outgoing.addAll(Arrays.asList(ALICE,KEEP,MUTUAL));
        incoming.clear();incoming.addAll(Arrays.asList(MUTUAL,FAN));
    }
    static void clear(){active=null;pending=null;outgoing.clear();incoming.clear();}
    static boolean allowed(Object session,String owner){
        return active!=null&&session==active&&owner.equals(SmokeNativeBridge.owner(session));
    }
    static Pending install(Kind kind,String cursor,String target,Object callback){
        if(pending!=null)throw new AssertionError("Concurrent synthetic request");
        pending=new Pending(kind,cursor,target,callback);return pending;
    }
    static Object fetch(Object session,String path,String cursor,FollowingCallback callback){
        if(!allowed(session,"100"))return null;
        if(!FollowingPageNative.requestAllowed("100",path,cursor))throw new AssertionError("Unexpected fixture route");
        lists++;
        return install(path.endsWith("/followers/")?Kind.FOLLOWERS:Kind.FOLLOWING,cursor,null,callback);
    }
    static Object status(Object session,String owner,String target,RelationshipStatusCallback callback){
        if(!allowed(session,owner)||!RelationshipStatusNative.allowed(owner,owner,target))return null;
        reads++;return install(Kind.STATUS,null,target,callback);
    }
    static Object write(Activity activity,Object session,String owner,String target,RelationshipUnfollowCallback callback){
        if(!allowed(session,owner)||!RelationshipUnfollowNative.allowed(activity,session,owner,target))return null;
        writes++;return install(Kind.WRITE,null,target,callback);
    }
    static void cancel(Object value){
        if(value instanceof Pending){Pending p=(Pending)value;p.cancelled=true;if(pending==p)pending=null;}
    }
    static boolean contains(List<User> users,String id){
        for(User user:users)if(user.id.equals(id))return true;return false;
    }
    static boolean waiting(Kind kind,String cursor,String target){
        return pending!=null&&pending.kind==kind&&Objects.equals(cursor,pending.cursor)&&Objects.equals(target,pending.target);
    }
    static void deliver(Kind kind){
        Pending p=pending;
        if(p==null||p.kind!=kind||p.cancelled)throw new AssertionError("No matching fixture request: "+kind);
        pending=null;
        switch(kind){
            case FOLLOWING:
                List<User> list=new ArrayList<>(outgoing);
                int split=Math.min(1,list.size());
                Page page=p.cursor==null?new Page(new ArrayList<>(list.subList(0,split)),"fixture_next",true):
                    new Page(new ArrayList<>(list.subList(split,list.size())),null,false);
                ((FollowingCallback)p.callback).success(page);break;
            case FOLLOWERS:
                ((FollowingCallback)p.callback).success(new Page(new ArrayList<>(incoming),null,false));break;
            case STATUS:
                Object response=new Object();
                RelationshipStatusEvidence.observe(response,"following",contains(outgoing,p.target)?Token.VALUE_TRUE:Token.VALUE_FALSE);
                RelationshipStatusEvidence.observe(response,"followed_by",contains(incoming,p.target)?Token.VALUE_TRUE:Token.VALUE_FALSE);
                ((RelationshipStatusCallback)p.callback).success(response);break;
            case WRITE:
                if(!"101".equals(p.target))throw new AssertionError("Unexpected fixture write target");
                outgoing.removeIf(u->u.id.equals(p.target));
                ((RelationshipUnfollowCallback)p.callback).success(Boolean.TRUE);break;
        }
    }
}
