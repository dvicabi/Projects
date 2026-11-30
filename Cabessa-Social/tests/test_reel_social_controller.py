"""Run the production controller against deterministic Android/native request doubles.

No network, account, or mutation is exercised: these tests deliver synthetic
native responses and assert user-visible state and exact selected identities.
"""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "extensions/extension/src/main/java/com/feurstagram/extension"
FILES = {
    "android/app/Activity.java": r'''package android.app;
public class Activity { public Object session; public boolean usable=true; }
''',
    "android/os/Looper.java": r'''package android.os;
public class Looper {public static Looper getMainLooper(){return new Looper();}}
''',
    "android/os/SystemClock.java": r'''package android.os;
public class SystemClock {public static long now=100; public static long elapsedRealtime(){return now;}}
''',
    "android/os/Handler.java": r'''package android.os;
import java.util.*;
public class Handler {
 static final List<Runnable> posted=new ArrayList<>(),timers=new ArrayList<>();
 public Handler(Looper looper){}
 public void post(Runnable task){posted.add(task);}
 public void postDelayed(Runnable task,long delay){timers.add(task);}
 public void removeCallbacks(Runnable task){posted.remove(task);timers.remove(task);}
 public void removeCallbacksAndMessages(Object token){posted.clear();timers.clear();}
 public static void flush(){while(!posted.isEmpty())posted.remove(0).run();}
 public static void timeout(){for(Runnable task:new ArrayList<>(timers))if(timers.remove(task))task.run();}
}
''',
    "com/feurstagram/extension/SingleReelActivity.java": r'''package com.feurstagram.extension;
import android.app.Activity;
class SingleReelActivity extends Activity {
 final Activity origin=new Activity();
 boolean foreground=true,focus=true,commentsFocus=false;
 int updates;
 boolean socialForeground(){return foreground;}
 boolean socialActionFocus(boolean comments){return comments?commentsFocus:focus;}
 Activity socialOrigin(){return origin;}
 void socialChanged(){updates++;}
}
''',
    "com/feurstagram/extension/Activities.java": r'''package com.feurstagram.extension;
class Activities {static boolean isUsable(android.app.Activity activity){return activity!=null&&activity.usable;}}
''',
    "com/feurstagram/extension/FollowingNative.java": r'''package com.feurstagram.extension;
class FollowingNative {
 static class Session {String id;boolean ended;Session(String id){this.id=id;}}
 static String owner(Object session){return session instanceof Session&&!((Session)session).ended?((Session)session).id:null;}
 static Object session(android.app.Activity activity){return activity.session;}
}
''',
    "com/feurstagram/extension/Block.java": r'''package com.feurstagram.extension;
class Block {static boolean isReelMedia(Object media){return media instanceof ReelSocialNative.Media&&((ReelSocialNative.Media)media).reel;}}
''',
    "com/feurstagram/extension/SharedReelLoader.java": r'''package com.feurstagram.extension;
class SharedReelLoader {static String nativeMediaId(Object media){return ((ReelSocialNative.Media)media).id;}}
''',
    "com/feurstagram/extension/NativePostInfo.java": r'''package com.feurstagram.extension;
class NativePostInfo {static String authorId(Object media){return ((ReelSocialNative.Media)media).author;}}
''',
    "com/feurstagram/extension/ReelNativeRoutes.java": r'''package com.feurstagram.extension;
class ReelNativeRoutes {
 static boolean available(android.app.Activity origin,Object session,Object media,String selected,int route){return false;}
 static boolean launch(SingleReelActivity host,android.app.Activity origin,Object session,Object media,String selected,int route){return false;}
}
''',
    "com/feurstagram/extension/ReelRouteNative.java": r'''package com.feurstagram.extension;
class ReelRouteNative {
 static String creatorName(Object media){return "Creator";}
 static String creatorBio(Object media){return "Creator biography";}
}
''',
    "com/feurstagram/extension/ReelSocialNative.java": r'''package com.feurstagram.extension;
import java.util.*;
class ReelSocialNative {
 static class Media {String id="123_4",author="4";boolean reel=true;}
 static class Row {
  String id,authorId="7",author="friend",text="comment",parent,media="123_4",token;
  Boolean liked=false;Integer likes=2,replies=0;
  Row(String id){this.id=id;}
 }
 static class Request {
  Object session,media;String action,cursor,parent,comment,text,token;
  long compositionMillis;int deletionCount,canceled;ReelActionCallback callback;
 }
 static class Response {
  boolean ok,replyValid=true,createdValid=true,likeAck=true;
  List<?> items=new ArrayList<>();String cursor,tailCursor,createdToken;Row created;
  Response(boolean ok){this.ok=ok;}
 }
 static Request last;static int requests;static boolean dispatchResult=true;
 static Boolean liked(Object media){return false;}static Boolean saved(Object media){return true;}
 static Integer likes(Object media){return 12;}static Integer comments(Object media){return 5;}
 static String caption(Object media){return "caption";}
 static Request request(Object session,Object media,String action,String cursor){
  Request request=new Request();request.session=session;request.media=media;request.action=action;request.cursor=cursor;return request;
 }
 static Object likeRequest(Object session,Object media,boolean like){return request(session,media,like?"like":"unlike",null);}
 static Object saveRequest(Object session,Object media,boolean save){return request(session,media,save?"save":"unsave",null);}
 static Object commentsRequest(Object session,Object media,String cursor){return request(session,media,"comments",cursor);}
 static boolean acknowledged(Object response){return response instanceof Response&&((Response)response).ok;}
 static List<?> commentItems(Object response){return ((Response)response).items;}
 static String commentCursor(Object response){return ((Response)response).cursor;}
 static String commentId(Object row){return ((Row)row).id;}
 static String commentAuthor(Object row){return ((Row)row).author;}
 static String commentText(Object row){return ((Row)row).text;}
 static boolean dispatch(Object request,ReelActionCallback callback){
  last=(Request)request;last.callback=callback;requests++;return dispatchResult;
 }
 static void cancel(Object request){((Request)request).canceled++;}
}
''',
    "com/feurstagram/extension/ReelCommentNative.java": r'''package com.feurstagram.extension;
import java.util.*;
class ReelCommentNative {
 static boolean rejectCreate;
 static Object createRequest(Object session,Object media,String text,String parent,String token,long elapsed,int deletions){
  if(rejectCreate)return null;
  ReelSocialNative.Request request=ReelSocialNative.request(session,media,"create",null);
  request.text=text;request.parent=parent;request.token=token;request.compositionMillis=elapsed;request.deletionCount=deletions;
  return request;
 }
 static Object likeRequest(Object session,Object media,String comment,boolean like){
  ReelSocialNative.Request request=ReelSocialNative.request(session,media,like?"comment_like":"comment_unlike",null);
  request.comment=comment;return request;
 }
 static Object repliesRequest(Object session,Object media,String parent,String cursor){return replies(session,media,parent,cursor,"replies_head");}
 static Object repliesTailRequest(Object session,Object media,String parent,String cursor){return replies(session,media,parent,cursor,"replies_tail");}
 private static Object replies(Object session,Object media,String parent,String cursor,String action){
  ReelSocialNative.Request request=ReelSocialNative.request(session,media,action,cursor);request.parent=parent;return request;
 }
 static boolean likeAcknowledged(Object response){return ((ReelSocialNative.Response)response).likeAck;}
 static Object createdComment(Object response){ReelSocialNative.Response r=(ReelSocialNative.Response)response;return r.createdValid?r.created:null;}
 static String createdToken(Object response){return ((ReelSocialNative.Response)response).createdToken;}
 static boolean repliesPageValid(Object response){return ((ReelSocialNative.Response)response).replyValid;}
 static List<?> replyItems(Object response){return ((ReelSocialNative.Response)response).items;}
 static String replyCursor(Object response){return ((ReelSocialNative.Response)response).cursor;}
 static String replyTailCursor(Object response){return ((ReelSocialNative.Response)response).tailCursor;}
 static Boolean liked(Object row){return ((ReelSocialNative.Row)row).liked;}
 static Integer likes(Object row){return ((ReelSocialNative.Row)row).likes;}
 static Integer replyCount(Object row){return ((ReelSocialNative.Row)row).replies;}
 static String parentId(Object row){return ((ReelSocialNative.Row)row).parent;}
 static String authorId(Object row){return ((ReelSocialNative.Row)row).authorId;}
 static String mediaId(Object row){return ((ReelSocialNative.Row)row).media;}
 static String token(Object row){return ((ReelSocialNative.Row)row).token;}
}
''',
    "com/feurstagram/extension/ControllerHarness.java": r'''package com.feurstagram.extension;
import java.util.*;
import android.os.Handler;
import android.os.SystemClock;
class ControllerHarness {
 static class Fixture {
  final SingleReelActivity host=new SingleReelActivity();
  final FollowingNative.Session owner=new FollowingNative.Session("100");
  final ReelSocialNative.Media media=new ReelSocialNative.Media();
  final ReelSocialController c;
  Fixture(){host.origin.session=owner;c=ReelSocialController.create(owner,media,"123");check(c!=null,"valid selection");c.attach(host);}
  void commentsFocus(){host.focus=false;host.commentsFocus=true;}
 }
 static void check(boolean value,String label){if(!value)throw new AssertionError(label);}
 static ReelSocialNative.Row row(String id){return new ReelSocialNative.Row(id);}
 static ReelSocialNative.Row child(String id,String parent){ReelSocialNative.Row row=row(id);row.parent=parent;return row;}
 static ReelSocialNative.Response page(String cursor,ReelSocialNative.Row... rows){
  ReelSocialNative.Response response=new ReelSocialNative.Response(true);response.items=Arrays.asList(rows);response.cursor=cursor;return response;
 }
 static void deliver(ReelSocialNative.Request request,ReelSocialNative.Response response){request.callback.success(response);Handler.flush();}
 static void deliver(ReelSocialNative.Response response){deliver(ReelSocialNative.last,response);}
 static ReelSocialNative.Row submitted(ReelSocialNative.Request request,String id){
  ReelSocialNative.Row row=row(id);row.authorId="100";row.author="owner";row.text=request.text;row.parent=request.parent;row.token=request.token;return row;
 }
 static ReelSocialNative.Response creation(ReelSocialNative.Request request,String id){
  ReelSocialNative.Response response=new ReelSocialNative.Response(true);response.created=submitted(request,id);response.createdToken=request.token;return response;
 }
 static void roots(Fixture f,ReelSocialNative.Row... rows){f.commentsFocus();f.c.comments();deliver(page(null,rows));}
 static Set<String> ids(Fixture f){Set<String> result=new LinkedHashSet<>();for(ReelCommentIndex.Record row:f.c.visibleComments())result.add(row.id);return result;}

 static void actions(){
  Fixture f=new Fixture();ReelSocialController c=f.c;
  check(ReelSocialController.create(f.owner,f.media,"999")==null,"wrong selection");
  check(ReelSocialController.create(f.owner,f.media,"123_9")==null,"wrong media author suffix");
  f.host.focus=false;c.like();check(ReelSocialNative.requests==0,"window focus required");
  f.host.focus=true;c.like();ReelSocialNative.Request first=ReelSocialNative.last;
  check(first.session==f.owner&&first.media==f.media&&"like".equals(first.action),"exact native account/media selection");
  c.like();c.save();check(ReelSocialNative.requests==1&&!c.state.liked(),"one pending action; no optimistic state");
  deliver(first,new ReelSocialNative.Response(true));check(c.state.liked()&&c.state.likes()==13,"confirmed like");
  c.like();ReelSocialNative.Request second=ReelSocialNative.last;check("unlike".equals(second.action),"unlike action");
  deliver(first,new ReelSocialNative.Response(true));check(c.state.busy()&&c.state.liked(),"stale callback cannot complete new action");
  deliver(second,new ReelSocialNative.Response(false));check(c.state.liked()==null&&c.mutationUncertain(),"native status required");
  int n=ReelSocialNative.requests;c.like();check(ReelSocialNative.requests==n,"no ambiguous like retry");
  f.host.origin.session=new FollowingNative.Session("200");c.save();check(ReelSocialNative.requests==n,"account switch rejected");
  f.host.origin.session=f.owner;f.media.id="123_9";c.save();check(ReelSocialNative.requests==n,"media change rejected");
  f.media.id="123_4";c.save();ReelSocialNative.Request save=ReelSocialNative.last;
  check("unsave".equals(save.action),"uses known native saved state");f.host.foreground=false;c.pause();
  deliver(save,new ReelSocialNative.Response(true));check(c.state.saved()==null&&save.canceled==1,"pause cancels and rejects late mutation");
  f.host.foreground=true;f.commentsFocus();c.comments();deliver(page("next",row("1")));
  check(c.visibleComments().size()==1&&"next".equals(c.commentPages.cursor()),"read page stored");
  c.comments();check("next".equals(ReelSocialNative.last.cursor),"explicit next-page cursor");Handler.timeout();
  check(!c.state.busy()&&"comments_failed".equals(c.error())&&c.visibleComments().size()==1,"read timeout preserves loaded page");
  c.detach(false);n=ReelSocialNative.requests;c.comments();check(ReelSocialNative.requests==n,"closed controller cannot read");
 }

 static void create(){
  Fixture f=new Fixture();ReelSocialController c=f.c;
  SystemClock.now=100;c.draft("שלום 👋!");SystemClock.now=150;c.draft("שלום 👋");
  c.submitComment();check(ReelSocialNative.requests==0,"composer requires actual comments window focus");
  f.commentsFocus();SystemClock.now=400;c.submitComment();ReelSocialNative.Request request=ReelSocialNative.last;
  check("create".equals(request.action)&&request.session==f.owner&&request.media==f.media,"exact selected native create");
  check("שלום 👋".equals(request.text)&&request.parent==null&&request.token!=null&&!request.token.isEmpty(),"exact text and token");
  check(request.compositionMillis==300&&request.deletionCount==1,"real edits use Android elapsedRealtime breadcrumb metrics");
  check(c.state.busy()&&c.composer.busy()&&c.commentCount==5&&c.commentIndex.size()==0,"creation has no optimistic success");
  c.draft("must not replace pending text");c.submitComment();check(ReelSocialNative.requests==1&&c.composer.text().equals(request.text),"pending exact draft frozen");
  deliver(request,creation(request,"500"));
  check(!c.state.busy()&&!c.composer.busy()&&!c.composer.uncertain()&&c.composer.text().isEmpty(),"only acknowledged exact draft cleared");
  check(c.commentCount==6&&c.commentIndex.get("500").authorId.equals("100")&&ids(f).contains("500"),"confirmed comment visible once");
  deliver(request,creation(request,"500"));check(c.commentCount==6&&c.commentIndex.size()==1,"late duplicate acknowledgement ignored");
 }

 static void uncertain(){
  Fixture f=new Fixture();f.commentsFocus();ReelSocialController c=f.c;c.draft("keep this exact draft");
  ReelCommentNative.rejectCreate=true;c.submitComment();
  check(ReelSocialNative.requests==0&&!c.state.busy()&&!c.composer.uncertain()&&c.canSubmit(),"construction failure stays safely editable");
  check("not_sent".equals(c.error())&&c.composer.text().equals("keep this exact draft"),"known-unsent draft retained");
  ReelCommentNative.rejectCreate=false;c.submitComment();ReelSocialNative.Request sent=ReelSocialNative.last;Handler.timeout();
  check(c.composer.uncertain()&&!c.canSubmit()&&!c.state.busy()&&sent.canceled==1,"timeout locks uncertain draft");
  int n=ReelSocialNative.requests;c.submitComment();c.draft("replacement");
  check(ReelSocialNative.requests==n&&c.composer.text().equals(sent.text),"no automatic or manual duplicate send");
  deliver(sent,creation(sent,"500"));check(c.composer.uncertain()&&c.commentIndex.size()==0,"late callback is not reconciliation");

  c.refreshComments();ReelSocialNative.Row wrongToken=submitted(sent,"501");wrongToken.token="another-operation";deliver(page(null,wrongToken));
  check(c.composer.uncertain(),"matching body alone cannot reconcile");
  c.refreshComments();ReelSocialNative.Row wrongOwner=submitted(sent,"502");wrongOwner.authorId="200";deliver(page(null,wrongOwner));
  check(c.composer.uncertain(),"another author cannot reconcile token");
  c.refreshComments();ReelSocialNative.Row wrongMedia=submitted(sent,"503");wrongMedia.media="999_4";deliver(page(null,wrongMedia));
  check(c.composer.uncertain()&&c.commentIndex.size()==0,"another selected media cannot reconcile");
  c.refreshComments();ReelSocialNative.Row wrongParent=submitted(sent,"504");wrongParent.parent="10";deliver(page(null,wrongParent));
  check(c.composer.uncertain()&&c.commentIndex.size()==0,"another parent cannot reconcile");
  c.refreshComments();ReelSocialNative.Row wrongText=submitted(sent,"505");wrongText.text="different";deliver(page(null,wrongText));
  check(c.composer.uncertain(),"another body cannot reconcile token");
  c.refreshComments();deliver(page(null,submitted(sent,"500")));
  check(!c.composer.uncertain()&&c.composer.text().isEmpty()&&c.commentIndex.contains("500"),"fresh exact server proof reconciles retained draft");
  c.draft("next independent comment");c.submitComment();ReelSocialNative.Request next=ReelSocialNative.last;
  check(!sent.token.equals(next.token)&&c.state.busy(),"next explicit send has distinct token");
  deliver(sent,creation(sent,"500"));check(c.state.busy()&&c.composer.text().equals(next.text),"old callback cannot clear new draft");
  deliver(next,creation(next,"506"));check(c.composer.text().isEmpty(),"new acknowledgement completes normally");
 }

 static void replies(){
  Fixture f=new Fixture();ReelSocialController c=f.c;roots(f,row("10"),row("11"));
  c.openReplies("10");check("replies_head".equals(ReelSocialNative.last.action)&&"10".equals(ReelSocialNative.last.parent),"thread request binds root ID");
  ReelSocialNative.Response conflict=page("head-one",child("20","10"),child("11","10"));conflict.tailCursor="tail-one";deliver(conflict);
  check("comments_failed".equals(c.error())&&c.commentIndex.size()==2&&ids(f).isEmpty(),"conflicting parent rejects entire staged page without leaking root row");
  c.comments();ReelSocialNative.Row first=child("20","10");ReelSocialNative.Row changedAuthor=child("20","10");changedAuthor.authorId="8";
  ReelSocialNative.Response samePageConflict=page("head-one",first,changedAuthor);samePageConflict.tailCursor="tail-one";deliver(samePageConflict);
  check(c.commentIndex.size()==2&&ids(f).isEmpty(),"same-page duplicate ID cannot change author");
  c.comments();ReelSocialNative.Row invalid=child("22","10");invalid.authorId=null;
  ReelSocialNative.Row wrongMedia=child("23","10");wrongMedia.media="999_4";
  ReelSocialNative.Response valid=page("head-one",first,invalid,wrongMedia);valid.tailCursor="tail-one";deliver(valid);
  check(ids(f).equals(Collections.singleton("20"))&&c.commentIndex.size()==3,"only valid bound child visible");
  c.replyTo("20");check(c.composer.parentId()==null,"unverified child-to-child reply semantics unavailable");
  c.replyTo("10");check("10".equals(c.composer.parentId()),"proven thread root can be reply target");c.cancelReply();
  c.loadComments(false);check("head-one".equals(ReelSocialNative.last.cursor),"independent head cursor");
  ReelSocialNative.Response head=page("head-two",child("24","10"));head.tailCursor="ignored-tail";deliver(head);
  c.loadComments(true);check("replies_tail".equals(ReelSocialNative.last.action)&&"tail-one".equals(ReelSocialNative.last.cursor),"head response does not overwrite tail cursor");
  ReelSocialNative.Response tail=page("ignored-head",child("25","10"));tail.tailCursor="tail-two";deliver(tail);
  check(ids(f).equals(new LinkedHashSet<>(Arrays.asList("20","24","25"))),"both reply directions merged without root contamination");
  c.replyTo("10");c.draft("answer to root");c.submitComment();ReelSocialNative.Request sent=ReelSocialNative.last;
  check("10".equals(sent.parent),"submitted parent is proven selected root");deliver(sent,creation(sent,"26"));
  check(ids(f).contains("26")&&"10".equals(c.commentIndex.get("26").parentId)&&c.composer.parentId()==null,"acknowledged reply inserted in selected thread");
  c.closeReplies();check(ids(f).equals(new LinkedHashSet<>(Arrays.asList("10","11"))),"back returns to root rows only");
 }

 static void commentLikes(){
  Fixture f=new Fixture();ReelSocialController c=f.c;roots(f,row("10"));
  int initial=ReelSocialNative.requests;f.host.commentsFocus=false;c.likeComment("10");check(ReelSocialNative.requests==initial,"comment like requires comments focus");
  f.host.commentsFocus=true;c.likeComment("10");ReelSocialNative.Request sent=ReelSocialNative.last;
  check("comment_like".equals(sent.action)&&"10".equals(sent.comment)&&sent.media==f.media&&sent.session==f.owner,"exact comment like binding");
  check(!c.commentIndex.get("10").liked&&c.commentIndex.get("10").likes==2,"no optimistic comment like");
  c.likeComment("10");check(ReelSocialNative.requests==initial+1,"duplicate comment mutation suppressed");
  ReelSocialNative.Response rejected=new ReelSocialNative.Response(true);rejected.likeAck=false;deliver(sent,rejected);
  check(c.commentIndex.get("10").liked==null&&c.commentIndex.get("10").likes==null,"generic status alone does not confirm native comment like");
  c.likeComment("10");check(ReelSocialNative.requests==initial+1,"unknown comment like cannot blindly retry");
  c.refreshComments();ReelSocialNative.Row refreshed=row("10");refreshed.liked=true;refreshed.likes=4;deliver(page(null,refreshed));
  c.likeComment("10");ReelSocialNative.Request unlike=ReelSocialNative.last;check("comment_unlike".equals(unlike.action),"fresh read restores known like state");
  deliver(sent,new ReelSocialNative.Response(true));check(c.state.busy()&&c.commentIndex.get("10").liked,"late old acknowledgement cannot alter new request");
  deliver(unlike,new ReelSocialNative.Response(true));check(!c.commentIndex.get("10").liked&&c.commentIndex.get("10").likes==3,"confirmed unlike adjusts known count once");
  int n=ReelSocialNative.requests;c.likeComment("999");check(ReelSocialNative.requests==n,"unloaded arbitrary comment cannot be mutated");
 }

 static void refreshedReplyTarget(){
  Fixture f=new Fixture();ReelSocialController c=f.c;roots(f,row("10"));
  c.replyTo("10");c.draft("retain body and exact root author");
  check(c.replyTarget()!=null&&c.canSubmit(),"loaded root is initially sendable");
  c.refreshComments();check(c.replyTarget()==null&&!c.canSubmit()&&"10".equals(c.composer.parentId()),"refresh retains target but requires renewed identity proof");
  deliver(page(null,row("11")));
  check(c.replyTarget()==null&&!c.canSubmit()&&c.composer.text().equals("retain body and exact root author"),"missing target keeps body and blocks accidental top-level send");
  c.refreshComments();ReelSocialNative.Row substituted=row("10");substituted.authorId="8";deliver(page(null,substituted));
  check("comments_failed".equals(c.error())&&c.commentIndex.size()==0&&c.replyTarget()==null&&!c.canSubmit(),"refresh cannot rebind selected reply ID to a different author");
  c.refreshComments();ReelSocialNative.Row renamed=row("10");renamed.author="renamed_friend";deliver(page(null,renamed));
  check(c.replyTarget()!=null&&"renamed_friend".equals(c.replyTarget().author)&&c.canSubmit(),"same stable root author may change handle");
  c.cancelReply();check(c.composer.parentId()==null&&c.composer.text().equals("retain body and exact root author"),"explicit cancellation retains body");
  c.replyTo("10");check(c.commentIndex.get("10").replies==0,"zero replies before first reply");
  c.submitComment();ReelSocialNative.Request sent=ReelSocialNative.last;deliver(sent,creation(sent,"12"));
  check(c.commentIndex.get("10").replies==1&&c.composer.parentId()==null&&c.replyTarget()==null,"confirmed first reply makes zero-count root thread reachable and clears target proof");
  deliver(sent,creation(sent,"12"));check(c.commentIndex.get("10").replies==1,"late duplicate acknowledgement cannot increment root twice");
  c.openReplies("10");check("replies_head".equals(ReelSocialNative.last.action)&&"10".equals(ReelSocialNative.last.parent),"first confirmed reply can be opened from root");
  deliver(page(null,submitted(sent,"12")));check(ids(f).equals(Collections.singleton("12")),"fresh thread loads confirmed reply");
 }

 static ReelSocialNative.Response range(int from,int through,String cursor){
  ReelSocialNative.Response response=new ReelSocialNative.Response(true);List<ReelSocialNative.Row> rows=new ArrayList<>();
  for(int i=from;i<=through;i++)rows.add(row(Integer.toString(i)));response.items=rows;response.cursor=cursor;return response;
 }
 static void capacity(){
  Fixture f=new Fixture();f.commentsFocus();ReelSocialController c=f.c;
  c.comments();deliver(range(1,500,"second"));c.comments();deliver(range(501,990,"third"));
  check(c.commentIndex.size()==990&&!c.commentLimit(),"below global capacity");
  c.comments();ReelSocialNative.Response duplicates=new ReelSocialNative.Response(true);List<ReelSocialNative.Row> rows=new ArrayList<>();
  for(int i=1;i<=10;i++){rows.add(row(Integer.toString(i)));rows.add(row(Integer.toString(i)));}
  for(int i=991;i<=1000;i++)rows.add(row(Integer.toString(i)));duplicates.items=rows;duplicates.cursor="fourth";deliver(duplicates);
  check(c.commentIndex.size()==1000&&ids(f).size()==1000&&c.commentIndex.contains("1000"),"only unique new IDs consume global capacity");
  c.draft("must not dispatch at full capacity");int n=ReelSocialNative.requests;c.submitComment();c.comments();
  check(!c.canSubmit()&&ReelSocialNative.requests==n&&c.composer.text().equals("must not dispatch at full capacity"),"exactly-full registry blocks new send and page");

  // The returned server outcome remains authoritative even if the display has
  // no space when completion runs; capacity is never evidence of send failure.
  Fixture another=new Fixture();another.commentsFocus();another.c.draft("proved server success");another.c.submitComment();ReelSocialNative.Request sent=ReelSocialNative.last;
  for(int i=1;i<=1000;i++)check(another.c.commentIndex.put(new ReelCommentIndex.Record(Integer.toString(i),"7","friend","comment",null,false,2,0)),"capacity fixture");
  deliver(sent,creation(sent,"1001"));
  check(!another.c.composer.uncertain()&&another.c.composer.text().isEmpty()&&another.c.commentCount==6,"proven create is confirmed independently of local display capacity");
  check(another.c.commentIndex.size()==1000&&another.c.commentLimit(),"acknowledgement never overflows bounded registry");
 }

 static void lifecycle(){
  Fixture f=new Fixture();f.commentsFocus();ReelSocialController c=f.c;c.draft("retained on rotation");c.submitComment();ReelSocialNative.Request sent=ReelSocialNative.last;
  f.host.foreground=false;c.detach(true);check(c.composer.uncertain()&&sent.canceled==1,"retained controller marks interrupted send uncertain");
  SingleReelActivity replacement=new SingleReelActivity();replacement.origin.session=f.owner;replacement.focus=false;replacement.commentsFocus=true;c.attach(replacement);
  deliver(sent,creation(sent,"500"));check(c.composer.uncertain()&&c.composer.text().equals(sent.text),"rotation cannot let late callback clear draft");
  c.refreshComments();deliver(page(null,submitted(sent,"500")));check(!c.composer.uncertain(),"new focused host can reconcile same exact account/media");
  c.draft("account changes during pending send");c.submitComment();ReelSocialNative.Request accountRequest=ReelSocialNative.last;
  replacement.origin.session=new FollowingNative.Session("200");deliver(accountRequest,creation(accountRequest,"501"));
  check(c.composer.uncertain()&&!c.commentIndex.contains("501"),"callback after account change cannot confirm in wrong owner");
  int n=ReelSocialNative.requests;c.refreshComments();c.submitComment();check(ReelSocialNative.requests==n,"inactive selected account cannot read or write");
  replacement.origin.session=f.owner;c.refreshComments();deliver(page(null,submitted(accountRequest,"501")));check(!c.composer.uncertain(),"restored original owner requires fresh proof");
  c.draft("dispatch returned false");ReelSocialNative.dispatchResult=false;c.submitComment();
  check(c.composer.uncertain()&&!c.canSubmit(),"failure after entering dispatch is conservatively ambiguous");
 }

 public static void main(String[] args){
  switch(args[0]){case "actions":actions();break;case "create":create();break;case "uncertain":uncertain();break;
   case "replies":replies();break;case "comment_likes":commentLikes();break;case "capacity":capacity();break;
   case "lifecycle":lifecycle();break;case "refreshed_reply_target":refreshedReplyTarget();break;default:throw new AssertionError(args[0]);}
 }
}
''',
}


class ReelControllerTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        paths = []
        for relative, body in FILES.items():
            path = Path(cls.tmp.name) / relative
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(body, encoding="utf-8")
            paths.append(str(path))
        paths += [str(SRC / name) for name in (
            "ReelSocialController.java", "ReelSocialState.java", "ReelActionCallback.java",
            "ReelCommentPages.java", "ReelCommentComposer.java", "ReelCommentIndex.java",
            "SharedReelRequestGate.java", "RequestPolicy.java", "FeedMuteRules.java", "FeedPostKey.java",
        )]
        subprocess.run(["javac", "-encoding", "UTF-8", "-d", cls.tmp.name, *paths], check=True)

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def run_case(self, case):
        result = subprocess.run(
            ["java", "-cp", self.tmp.name, "com.feurstagram.extension.ControllerHarness", case],
            capture_output=True, text=True,
        )
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_native_actions_are_selected_scoped_and_acknowledged(self):
        self.run_case("actions")

    def test_create_preserves_exact_draft_until_native_acknowledgement(self):
        self.run_case("create")

    def test_unknown_create_only_reconciles_from_fresh_exact_server_proof(self):
        self.run_case("uncertain")

    def test_reply_identity_conflicts_and_independent_pagination(self):
        self.run_case("replies")

    def test_comment_likes_require_exact_acknowledged_target(self):
        self.run_case("comment_likes")

    def test_refresh_preserves_reply_author_and_first_reply_reaches_thread(self):
        self.run_case("refreshed_reply_target")

    def test_global_capacity_counts_unique_rows_and_does_not_erase_success(self):
        self.run_case("capacity")

    def test_rotation_account_change_and_dispatch_ambiguity_preserve_draft(self):
        self.run_case("lifecycle")


if __name__ == "__main__":
    unittest.main()
