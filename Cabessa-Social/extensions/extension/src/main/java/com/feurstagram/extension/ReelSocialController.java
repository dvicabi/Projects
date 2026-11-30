package com.feurstagram.extension;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import java.lang.ref.WeakReference;
import java.util.*;

/** Exact in-memory account/media binding; one native operation, acknowledged mutations only. */
final class ReelSocialController {
    private static final int MAX_REPLY_THREADS=20;
    private final Object session,media;
    private final String owner,selected,canonical;
    final ReelSocialState state;
    final ReelCommentPages commentPages=new ReelCommentPages();
    final ReelCommentComposer composer=new ReelCommentComposer(android.os.SystemClock::elapsedRealtime);
    final ReelCommentIndex commentIndex=new ReelCommentIndex();
    private static final class Replies {
        final ReelCommentPages head=new ReelCommentPages(),tail=new ReelCommentPages();
        boolean loaded;
    }
    private final Map<String,Replies> replyPages=new LinkedHashMap<>();
    private String thread,replyAuthorId;
    private boolean commentLimit;
    final String caption;
    Integer commentCount;
    private final Handler main=new Handler(Looper.getMainLooper());
    private WeakReference<SingleReelActivity> host=new WeakReference<>(null);
    private ReelSocialState.Ticket pending;
    private ReelCommentComposer.Submission submission;
    private Object request;
    private Runnable timeout;
    private String requestedCursor,requestedParent,requestedComment;
    private boolean closed,dispatchAttempted;
    private String error;
    private boolean mutationUncertain;
    private final Set<String> uncertainCommentLikes=new HashSet<>();

    private ReelSocialController(Object session,Object media,String owner,String selected,String canonical){
        this.session=session;this.media=media;this.owner=owner;this.selected=selected;this.canonical=canonical;
        state=new ReelSocialState(ReelSocialNative.liked(media),ReelSocialNative.saved(media),ReelSocialNative.likes(media));
        String text=ReelSocialNative.caption(media);caption=text==null?"":text.length()>4000?text.substring(0,4000):text;
        Integer count=ReelSocialNative.comments(media);commentCount=count!=null&&count>=0?count:null;
    }
    static ReelSocialController create(Object session,Object media,String selected){
        try{
            String owner=FeedMuteRules.id(FollowingNative.owner(session));
            String canonical=FeedPostKey.of(SharedReelLoader.nativeMediaId(media),NativePostInfo.authorId(media));
            if(owner==null||canonical==null||!Block.isReelMedia(media)||!SharedReelRequestGate.sameMediaId(selected,canonical))return null;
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
    boolean mutationUncertain(){return mutationUncertain||composer.uncertain()||commentLikeUncertain();}
    boolean commentLikeUncertain(){return !uncertainCommentLikes.isEmpty();}
    boolean commentLimit(){return commentLimit||commentIndex.size()>=ReelCommentIndex.MAX_RECORDS;}
    boolean commentsLimited(){
        Replies r=thread==null?null:replyPages.get(thread);
        return commentLimit()||(thread==null?commentPages.limited():r!=null&&(r.head.limited()||r.tail.limited()));
    }
    String thread(){return thread;}
    private boolean canAct(boolean inComments){SingleReelActivity a=host.get();return a!=null&&current()&&a.socialActionFocus(inComments);}
    void like(){if(canAct(false))launch(state.beginLike(),null,null);}
    void save(){if(canAct(false))launch(state.beginSave(),null,null);}
    boolean routeAvailable(int route){
        SingleReelActivity a=host.get();
        return a!=null&&current()&&ReelNativeRoutes.available(a.socialOrigin(),session,media,selected,route);
    }
    boolean launchRoute(int route){
        SingleReelActivity a=host.get();
        return a!=null&&canAct(false)&&!state.busy()&&ReelNativeRoutes.launch(a,a.socialOrigin(),session,media,selected,route);
    }
    String creatorName(){try{return current()?ReelRouteNative.creatorName(media):null;}catch(RuntimeException|LinkageError ignored){return null;}}
    String creatorBio(){try{return current()?ReelRouteNative.creatorBio(media):null;}catch(RuntimeException|LinkageError ignored){return null;}}
    private boolean reading(ReelSocialState.Action a){return a==ReelSocialState.Action.COMMENTS||a==ReelSocialState.Action.REPLIES||a==ReelSocialState.Action.REPLIES_TAIL;}
    List<ReelCommentIndex.Record> visibleComments(){
        LinkedHashMap<String,ReelCommentIndex.Record> rows=new LinkedHashMap<>();
        List<ReelCommentPages.Item> page=new ArrayList<>();
        if(thread==null)page.addAll(commentPages.items());
        else{Replies replies=replyPages.get(thread);if(replies!=null){page.addAll(replies.head.items());page.addAll(replies.tail.items());}}
        for(ReelCommentPages.Item item:page){ReelCommentIndex.Record record=commentIndex.get(item.id);if(record!=null)rows.put(record.id,record);}
        return new ArrayList<>(rows.values());
    }
    private boolean visible(String id){for(ReelCommentIndex.Record item:visibleComments())if(item.id.equals(id))return true;return false;}
    ReelCommentIndex.Record replyTarget(){
        ReelCommentIndex.Record target=commentIndex.get(composer.parentId());
        return target!=null&&target.parentId==null&&Objects.equals(replyAuthorId,target.authorId)?target:null;
    }
    boolean commentsLoaded(){Replies r=thread==null?null:replyPages.get(thread);return thread==null?commentPages.loaded():r!=null&&r.loaded;}
    boolean canLoadComments(boolean tail){
        if(commentLimit()||!current())return false;
        if(thread==null)return !tail&&!commentPages.complete()&&!commentPages.limited();
        Replies r=replyPages.get(thread);if(r==null)return false;
        ReelCommentPages page=tail?r.tail:r.head;
        return (!tail||r.loaded)&&!page.complete()&&!page.limited();
    }
    void comments(){loadComments(false);}
    void loadComments(boolean tail){
        if(!canAct(true)||!canLoadComments(tail))return;
        launch(state.begin(thread==null?ReelSocialState.Action.COMMENTS:tail?ReelSocialState.Action.REPLIES_TAIL:ReelSocialState.Action.REPLIES),thread,null);
    }
    void openReplies(String id){
        ReelCommentIndex.Record target=commentIndex.get(id);
        if(!canAct(true)||state.busy()||target==null||target.parentId!=null||!visible(id))return;
        if(!replyPages.containsKey(id)){
            if(replyPages.size()>=MAX_REPLY_THREADS){error="thread_limit";changed();return;}
            replyPages.put(id,new Replies());
        }
        thread=id;error=null;changed();if(!replyPages.get(id).loaded)comments();
    }
    void closeReplies(){if(canAct(true)&&!state.busy()){thread=null;changed();}}
    void refreshComments(){
        if(!canAct(true)||state.busy())return;
        thread=null;commentPages.clear();replyPages.clear();commentIndex.clear();commentLimit=false;error=null;
        changed();comments();
    }
    void draft(String text){composer.draft(text,composer.parentId());}
    void replyTo(String id){
        ReelCommentIndex.Record target=commentIndex.get(id);
        if(!canAct(true)||state.busy()||target==null||target.parentId!=null
                ||(!visible(id)&&!id.equals(thread)))return;
        // Child-to-child mention/parent semantics are not proven by this native contract.
        if(composer.replyTo(target.id))replyAuthorId=target.authorId;changed();
    }
    void cancelReply(){if(canAct(true)&&!state.busy()){if(composer.cancelReply())replyAuthorId=null;changed();}}
    boolean canSubmit(){return current()&&!state.busy()&&!commentLimit()&&composer.canSend()
            &&(composer.parentId()==null||replyTarget()!=null);}
    void submitComment(){
        if(!canAct(true)||!canSubmit())return;
        ReelSocialState.Ticket ticket=state.begin(ReelSocialState.Action.CREATE_COMMENT);
        if(ticket==null)return;
        submission=composer.begin();
        if(submission==null){state.notSent(ticket);return;}
        launch(ticket,submission.parentId,null);
    }
    void likeComment(String id){
        ReelCommentIndex.Record target=commentIndex.get(id);
        if(!canAct(true)||state.busy()||target==null||target.liked==null||!visible(id))return;
        launch(state.begin(target.liked?ReelSocialState.Action.UNLIKE_COMMENT:ReelSocialState.Action.LIKE_COMMENT),target.parentId,id);
    }
    private void launch(ReelSocialState.Ticket ticket,String parent,String comment){
        if(ticket==null)return;
        pending=ticket;error=null;requestedCursor=null;requestedParent=parent;requestedComment=comment;dispatchAttempted=false;
        changed();
        try{
            switch(ticket.action){
                case LIKE: case UNLIKE:request=ReelSocialNative.likeRequest(session,media,ticket.action==ReelSocialState.Action.LIKE);break;
                case SAVE: case UNSAVE:request=ReelSocialNative.saveRequest(session,media,ticket.action==ReelSocialState.Action.SAVE);break;
                case COMMENTS:requestedCursor=commentPages.cursor();request=ReelSocialNative.commentsRequest(session,media,requestedCursor);break;
                case REPLIES: case REPLIES_TAIL:
                    Replies r=replyPages.get(parent);boolean tail=ticket.action==ReelSocialState.Action.REPLIES_TAIL;
                    requestedCursor=(tail?r.tail:r.head).cursor();
                    request=tail?ReelCommentNative.repliesTailRequest(session,media,parent,requestedCursor):ReelCommentNative.repliesRequest(session,media,parent,requestedCursor);break;
                case CREATE_COMMENT:
                    request=ReelCommentNative.createRequest(session,media,submission.text,submission.parentId,submission.clientToken,submission.compositionMillis,submission.deletionCount);break;
                case LIKE_COMMENT: case UNLIKE_COMMENT:request=ReelCommentNative.likeRequest(session,media,comment,ticket.action==ReelSocialState.Action.LIKE_COMMENT);break;
            }
            if(request==null){complete(ticket,null,false);return;}
            timeout=()->complete(ticket,null,false);main.postDelayed(timeout,20000);
            // An exception after entering dispatch may still mean the server received the mutation.
            dispatchAttempted=true;
            if(!ReelSocialNative.dispatch(request,new ReelActionCallback(this,ticket)))complete(ticket,null,false);
        }catch(RuntimeException|LinkageError failure){complete(ticket,null,false);}
    }
    void result(ReelSocialState.Ticket ticket,Object response,boolean nativeSuccess){main.post(()->complete(ticket,response,nativeSuccess));}
    private ReelCommentIndex.Record record(Object row,String parent){
        String rawMedia=ReelCommentNative.mediaId(row),rawParent=ReelCommentNative.parentId(row);
        if(rawMedia!=null&&!SharedReelRequestGate.sameMediaId(rawMedia,canonical))return null;
        if(rawParent!=null&&!Objects.equals(rawParent,parent))return null;
        return new ReelCommentIndex.Record(ReelSocialNative.commentId(row),ReelCommentNative.authorId(row),ReelSocialNative.commentAuthor(row),
                ReelSocialNative.commentText(row),parent,ReelCommentNative.liked(row),ReelCommentNative.likes(row),ReelCommentNative.replyCount(row));
    }
    private ReelCommentPages.Item item(ReelCommentIndex.Record r){return new ReelCommentPages.Item(r.id,r.author,r.text);}
    private boolean sameIdentity(ReelCommentIndex.Record a,ReelCommentIndex.Record b){
        return a==null||(a.authorId.equals(b.authorId)&&Objects.equals(a.parentId,b.parentId));
    }
    private boolean matchesSubmission(Object row,Object response,ReelCommentComposer.Submission sent,boolean freshRead){
        if(row==null||sent==null)return false;
        if(!owner.equals(FeedMuteRules.id(ReelCommentNative.authorId(row)))||!sent.text.equals(ReelSocialNative.commentText(row)))return false;
        String mediaId=ReelCommentNative.mediaId(row),parentId=ReelCommentNative.parentId(row);
        if(mediaId!=null&&!SharedReelRequestGate.sameMediaId(mediaId,canonical))return false;
        if(parentId!=null&&!Objects.equals(parentId,sent.parentId))return false;
        String token=ReelCommentNative.token(row),echo=freshRead?null:ReelCommentNative.createdToken(response);
        if(token!=null&&!token.equals(sent.clientToken)||echo!=null&&!echo.equals(sent.clientToken))return false;
        boolean proof=sent.clientToken.equals(token)||sent.clientToken.equals(echo);
        if(freshRead)return proof;
        // Nullable identity fields alone are insufficient; the exact returned client token may bind them.
        return proof||(mediaId!=null&&(sent.parentId==null?parentId==null:sent.parentId.equals(parentId)));
    }
    private boolean readPage(ReelSocialState.Ticket ticket,Object response){
        boolean top=ticket.action==ReelSocialState.Action.COMMENTS;
        if(!top&&!ReelCommentNative.repliesPageValid(response))return false;
        List<?> rows=top?ReelSocialNative.commentItems(response):ReelCommentNative.replyItems(response);
        if(rows==null||rows.size()>500)return false;
        List<ReelCommentPages.Item> page=new ArrayList<>();
        LinkedHashMap<String,ReelCommentIndex.Record> accepted=new LinkedHashMap<>();
        Map<String,Object> nativeRows=new HashMap<>();
        Set<String> newIds=new HashSet<>();boolean reachedLimit=false;
        for(Object row:rows){
            ReelCommentIndex.Record r=record(row,requestedParent);if(r==null||!r.valid())continue;
            if(r.id.equals(composer.parentId())&&replyAuthorId!=null&&!replyAuthorId.equals(r.authorId))return false;
            // Validate identity before either the page or registry changes. Reusing an ID
            // under a different author/parent must never render the old row in this thread.
            if(!sameIdentity(commentIndex.get(r.id),r)||!sameIdentity(accepted.get(r.id),r))return false;
            if(!commentIndex.contains(r.id)&&!newIds.contains(r.id)){
                if(commentIndex.size()+newIds.size()>=ReelCommentIndex.MAX_RECORDS){reachedLimit=true;continue;}
                newIds.add(r.id);
            }
            accepted.put(r.id,r);nativeRows.put(r.id,row);
        }
        for(ReelCommentIndex.Record r:accepted.values())page.add(item(r));
        boolean ok;
        if(top)ok=commentPages.append(requestedCursor,page,ReelSocialNative.commentCursor(response));
        else{
            Replies r=replyPages.get(requestedParent);if(r==null)return false;
            String headCursor=ReelCommentNative.replyCursor(response),tailCursor=ReelCommentNative.replyTailCursor(response);
            if(!r.loaded){
                ok=r.head.append(null,page,headCursor)&&r.tail.append(null,page,tailCursor);r.loaded=ok;
            }else ok=ticket.action==ReelSocialState.Action.REPLIES_TAIL?r.tail.append(requestedCursor,page,tailCursor):r.head.append(requestedCursor,page,headCursor);
        }
        if(!ok)return false;
        for(ReelCommentIndex.Record r:accepted.values()){
            if(!commentIndex.put(r))return false; // Staging above guarantees this on the main thread.
            if(r.liked!=null)uncertainCommentLikes.remove(r.id);
            ReelCommentComposer.Submission unknown=composer.uncertainSubmission();
            if(unknown!=null&&Objects.equals(requestedParent,unknown.parentId)&&matchesSubmission(nativeRows.get(r.id),null,unknown,true)){
                if(composer.reconciled(unknown))replyAuthorId=null;
            }
        }
        commentLimit|=reachedLimit;
        return true;
    }
    private void complete(ReelSocialState.Ticket ticket,Object response,boolean nativeSuccess){
        if(pending!=ticket||closed)return;
        boolean ok=false;
        try{
            ok=nativeSuccess&&current()&&ReelSocialNative.acknowledged(response);
            if(ok&&reading(ticket.action))ok=readPage(ticket,response);
            else if(ok&&ticket.action==ReelSocialState.Action.CREATE_COMMENT){
                Object created=ReelCommentNative.createdComment(response);
                ReelCommentIndex.Record record=created==null?null:record(created,submission.parentId);
                ok=record!=null&&record.valid()&&sameIdentity(commentIndex.get(record.id),record)
                        &&matchesSubmission(created,response,submission,false);
                if(ok){
                    boolean existed=commentIndex.contains(record.id);
                    // An independently proven server success is not a failure just because
                    // the bounded local display cannot hold another row.
                    if(commentIndex.put(record)){
                        if(submission.parentId==null)commentPages.addConfirmed(item(record));
                        else{Replies r=replyPages.get(submission.parentId);if(r!=null)r.head.addConfirmed(item(record));}
                    }else commentLimit=true;
                    if(!existed&&submission.parentId!=null){
                        ReelCommentIndex.Record parent=commentIndex.get(submission.parentId);
                        if(parent!=null&&parent.replies!=null)commentIndex.put(new ReelCommentIndex.Record(parent.id,parent.authorId,parent.author,parent.text,parent.parentId,
                                parent.liked,parent.likes,(int)Math.min((long)parent.replies+1,Integer.MAX_VALUE)));
                    }
                    if(composer.confirmed(submission))replyAuthorId=null;
                    if(!existed&&commentCount!=null)commentCount=(int)Math.min((long)commentCount+1,Integer.MAX_VALUE);
                }
            }else if(ok&&(ticket.action==ReelSocialState.Action.LIKE_COMMENT||ticket.action==ReelSocialState.Action.UNLIKE_COMMENT)){
                ok=ReelCommentNative.likeAcknowledged(response)&&commentIndex.confirmLike(requestedComment,ticket.action==ReelSocialState.Action.LIKE_COMMENT);
            }
        }catch(RuntimeException|LinkageError failure){ok=false;}
        if(!ok&&!dispatchAttempted){
            state.notSent(ticket);if(submission!=null)composer.notSent(submission);error=reading(ticket.action)?"comments_failed":"not_sent";
        }else{
            state.finish(ticket,ok);
            if(!ok){
                if(reading(ticket.action))error="comments_failed";
                else if(ticket.action==ReelSocialState.Action.CREATE_COMMENT){composer.uncertain(submission);error="comment_uncertain";}
                else{
                    if(ticket.action==ReelSocialState.Action.LIKE_COMMENT||ticket.action==ReelSocialState.Action.UNLIKE_COMMENT){
                        commentIndex.uncertainLike(requestedComment);uncertainCommentLikes.add(requestedComment);error="comment_like_uncertain";
                    }else{error="mutation_uncertain";mutationUncertain=true;}
                }
            }
        }
        clearRequest();changed();
    }
    private void clearRequest(){
        pending=null;if(timeout!=null)main.removeCallbacks(timeout);timeout=null;
        Object old=request;request=null;requestedCursor=null;requestedParent=null;requestedComment=null;submission=null;dispatchAttempted=false;
        if(old!=null)try{ReelSocialNative.cancel(old);}catch(RuntimeException|LinkageError ignored){}
    }
    void pause(){if(pending!=null)complete(pending,null,false);}
    void detach(boolean retain){pause();host.clear();if(!retain){closed=true;state.close();composer.close();main.removeCallbacksAndMessages(null);}}
    private void changed(){SingleReelActivity a=host.get();if(a!=null)a.socialChanged();}
}
