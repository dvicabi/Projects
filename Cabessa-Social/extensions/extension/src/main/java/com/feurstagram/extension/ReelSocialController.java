package com.feurstagram.extension;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import java.lang.ref.WeakReference;
import java.util.*;

/** Holds the exact authenticated native session/media only in memory. */
final class ReelSocialController {
    private final Object session,media;
    private final String owner,selected,canonical;
    final ReelSocialState state;
    final ReelCommentPages commentPages=new ReelCommentPages();
    final String caption;
    final Integer commentCount;
    private final Handler main=new Handler(Looper.getMainLooper());
    private WeakReference<SingleReelActivity> host=new WeakReference<>(null);
    private ReelSocialState.Ticket pending;
    private Object request;
    private Runnable timeout;
    private String requestedCursor;
    private boolean closed;
    private String error;
    private boolean mutationUncertain;
    private ReelSocialController(Object session,Object media,String owner,String selected,String canonical){
        this.session=session;this.media=media;this.owner=owner;this.selected=selected;this.canonical=canonical;
        state=new ReelSocialState(ReelSocialNative.liked(media),ReelSocialNative.saved(media),ReelSocialNative.likes(media));
        String text=ReelSocialNative.caption(media);caption=text==null?"":text.length()>4000?text.substring(0,4000):text;
        Integer count=ReelSocialNative.comments(media);commentCount=count!=null&&count>=0?count:null;
    }
    static ReelSocialController create(Object session,Object media,String selected){
        try{
            String owner=FeedMuteRules.id(FollowingNative.owner(session));
            String id=SharedReelLoader.nativeMediaId(media);
            String canonical=FeedPostKey.of(id,NativePostInfo.authorId(media));
            if(owner==null||canonical==null||!Block.isReelMedia(media)
                ||!SharedReelRequestGate.sameMediaId(selected,canonical))return null;
            return new ReelSocialController(session,media,owner,selected,canonical);
        }catch(RuntimeException|LinkageError ignored){return null;}
    }
    void attach(SingleReelActivity activity){host=new WeakReference<>(activity);}
    boolean current(){
        SingleReelActivity a=host.get();
        if(closed||a==null||!a.socialForeground())return false;
        try{
            Activity origin=a.socialOrigin();
            return origin!=null&&Activities.isUsable(origin)&&session==FollowingNative.session(origin)
                &&owner.equals(FollowingNative.owner(session))
                &&canonical.equals(FeedPostKey.of(SharedReelLoader.nativeMediaId(media),NativePostInfo.authorId(media)))
                &&SharedReelRequestGate.sameMediaId(selected,canonical);
        }catch(RuntimeException|LinkageError error){return false;}
    }
    String error(){return error;}
    boolean mutationUncertain(){return mutationUncertain;}
    private boolean canAct(boolean inComments){SingleReelActivity a=host.get();return a!=null&&current()&&a.socialActionFocus(inComments);}
    void like(){if(canAct(false))launch(state.beginLike());}
    void save(){if(canAct(false))launch(state.beginSave());}
    void comments(){
        if(!canAct(true)||commentPages.complete()||commentPages.limited())return;
        launch(state.beginComments());
    }
    private void launch(ReelSocialState.Ticket ticket){
        if(ticket==null)return;
        pending=ticket;error=null;requestedCursor=null;
        changed();
        try{
            switch(ticket.action){
                case LIKE: case UNLIKE:request=ReelSocialNative.likeRequest(session,media,ticket.action==ReelSocialState.Action.LIKE);break;
                case SAVE: case UNSAVE:request=ReelSocialNative.saveRequest(session,media,ticket.action==ReelSocialState.Action.SAVE);break;
                case COMMENTS:requestedCursor=commentPages.cursor();request=ReelSocialNative.commentsRequest(session,media,requestedCursor);break;
            }
            if(request==null){complete(ticket,null,false);return;}
            timeout=()->complete(ticket,null,false);main.postDelayed(timeout,20000);
            if(!ReelSocialNative.dispatch(request,new ReelActionCallback(this,ticket)))complete(ticket,null,false);
        }catch(RuntimeException|LinkageError failure){complete(ticket,null,false);}
    }
    void result(ReelSocialState.Ticket ticket,Object response,boolean nativeSuccess){
        main.post(()->complete(ticket,response,nativeSuccess));
    }
    private void complete(ReelSocialState.Ticket ticket,Object response,boolean nativeSuccess){
        if(pending!=ticket||closed)return;
        boolean ok=false;
        try{
            ok=nativeSuccess&&current()&&ReelSocialNative.acknowledged(response);
            if(ok&&ticket.action==ReelSocialState.Action.COMMENTS){
                List<?> rows=ReelSocialNative.commentItems(response);
                if(rows==null||rows.size()>500)ok=false;
                else {
                    List<ReelCommentPages.Item> page=new ArrayList<>();
                    for(Object row:rows)page.add(new ReelCommentPages.Item(ReelSocialNative.commentId(row),ReelSocialNative.commentAuthor(row),ReelSocialNative.commentText(row)));
                    ok=commentPages.append(requestedCursor,page,ReelSocialNative.commentCursor(response));
                }
            }
        }catch(RuntimeException|LinkageError failure){ok=false;}
        state.finish(ticket,ok);clearRequest();
        if(!ok){
            if(ticket.action==ReelSocialState.Action.COMMENTS)error="comments_failed";
            else{error="mutation_uncertain";mutationUncertain=true;}
        }
        changed();
    }
    private void clearRequest(){
        pending=null;if(timeout!=null)main.removeCallbacks(timeout);timeout=null;
        Object old=request;request=null;requestedCursor=null;
        if(old!=null)try{ReelSocialNative.cancel(old);}catch(RuntimeException|LinkageError ignored){}
    }
    void pause(){
        if(pending!=null){
            state.interrupt();
            if(pending.action==ReelSocialState.Action.COMMENTS)error="comments_failed";
            else{error="mutation_uncertain";mutationUncertain=true;}
            clearRequest();changed();
        }
    }
    void detach(boolean retain){pause();host.clear();if(!retain){closed=true;state.close();main.removeCallbacksAndMessages(null);}}
    private void changed(){SingleReelActivity a=host.get();if(a!=null)a.socialChanged();}
}
