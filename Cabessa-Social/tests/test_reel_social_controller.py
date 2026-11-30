"""Execute the real controller with deterministic Android/native request doubles."""
from pathlib import Path
import subprocess,tempfile,unittest
ROOT=Path(__file__).resolve().parents[1]
SRC=ROOT/"extensions/extension/src/main/java/com/feurstagram/extension"
FILES={
"android/app/Activity.java":'''package android.app; public class Activity { public Object session; public boolean usable=true; }''',
"android/os/Looper.java":'''package android.os; public class Looper {public static Looper getMainLooper(){return new Looper();}}''',
"android/os/Handler.java":'''package android.os; import java.util.*;
public class Handler {
 static final List<Runnable> posted=new ArrayList<>(),timers=new ArrayList<>();
 public Handler(Looper l){}
 public void post(Runnable r){posted.add(r);}
 public void postDelayed(Runnable r,long t){timers.add(r);}
 public void removeCallbacks(Runnable r){posted.remove(r);timers.remove(r);}
 public void removeCallbacksAndMessages(Object o){posted.clear();timers.clear();}
 public static void flush(){while(!posted.isEmpty())posted.remove(0).run();}
 public static void timeout(){for(Runnable r:new ArrayList<>(timers))if(timers.remove(r))r.run();}
}''',
"com/feurstagram/extension/SingleReelActivity.java":'''package com.feurstagram.extension;
import android.app.Activity;
class SingleReelActivity extends Activity {
 final Activity origin=new Activity(); boolean foreground=true,focus=true,commentsFocus=false;int updates;
 boolean socialForeground(){return foreground;} boolean socialActionFocus(boolean comments){return comments?commentsFocus:focus;}
 Activity socialOrigin(){return origin;} void socialChanged(){updates++;}
}''',
"com/feurstagram/extension/Activities.java":'''package com.feurstagram.extension;
class Activities {static boolean isUsable(android.app.Activity a){return a!=null&&a.usable;}}''',
"com/feurstagram/extension/FollowingNative.java":'''package com.feurstagram.extension;
class FollowingNative {
 static class Session {String id;boolean ended;Session(String id){this.id=id;}}
 static String owner(Object s){return s instanceof Session&&!((Session)s).ended?((Session)s).id:null;}
 static Object session(android.app.Activity a){return a.session;}
}''',
"com/feurstagram/extension/Block.java":'''package com.feurstagram.extension;
class Block {static boolean isReelMedia(Object m){return m instanceof ReelSocialNative.Media&&((ReelSocialNative.Media)m).reel;}}''',
"com/feurstagram/extension/SharedReelLoader.java":'''package com.feurstagram.extension;
class SharedReelLoader {static String nativeMediaId(Object m){return ((ReelSocialNative.Media)m).id;}}''',
"com/feurstagram/extension/NativePostInfo.java":'''package com.feurstagram.extension;
class NativePostInfo {static String authorId(Object m){return ((ReelSocialNative.Media)m).author;}}''',
"com/feurstagram/extension/ReelSocialNative.java":'''package com.feurstagram.extension;
import java.util.*;
class ReelSocialNative {
 static class Media {String id="123_4",author="4";boolean reel=true;}
 static class Request {Object session,media;String action,cursor;ReelActionCallback callback;int canceled;}
 static class Response {boolean ok;List<?> items;String cursor;Response(boolean ok){this.ok=ok;}}
 static Request last;static int requests;
 static Boolean liked(Object m){return false;}static Boolean saved(Object m){return true;}
 static Integer likes(Object m){return 12;}static Integer comments(Object m){return 5;}static String caption(Object m){return "caption";}
 static Object request(Object s,Object m,String a,String c){Request r=new Request();r.session=s;r.media=m;r.action=a;r.cursor=c;return r;}
 static Object likeRequest(Object s,Object m,boolean b){return request(s,m,b?"like":"unlike",null);}
 static Object saveRequest(Object s,Object m,boolean b){return request(s,m,b?"save":"unsave",null);}
 static Object commentsRequest(Object s,Object m,String c){return request(s,m,"comments",c);}
 static boolean acknowledged(Object r){return r instanceof Response&&((Response)r).ok;}
 static List<?> commentItems(Object r){return ((Response)r).items;}
 static String commentCursor(Object r){return ((Response)r).cursor;}
 static String commentId(Object c){return ((String[])c)[0];}
 static String commentAuthor(Object c){return ((String[])c)[1];}
 static String commentText(Object c){return ((String[])c)[2];}
 static boolean dispatch(Object r,ReelActionCallback cb){last=(Request)r;last.callback=cb;requests++;return true;}
 static void cancel(Object r){((Request)r).canceled++;}
}''',
"com/feurstagram/extension/ControllerHarness.java":'''package com.feurstagram.extension;
import java.util.*;import android.os.Handler;
class ControllerHarness {
 static void check(boolean c,String m){if(!c)throw new AssertionError(m);}
 public static void main(String[] args){
  SingleReelActivity host=new SingleReelActivity();
  FollowingNative.Session owner=new FollowingNative.Session("100");
  FollowingNative.Session other=new FollowingNative.Session("200");
  host.origin.session=owner;
  ReelSocialNative.Media media=new ReelSocialNative.Media();
  check(ReelSocialController.create(owner,media,"999")==null,"wrong selection");
  check(ReelSocialController.create(owner,media,"123_9")==null,"wrong owner suffix");
  ReelSocialController c=ReelSocialController.create(owner,media,"123");
  check(c!=null,"valid selection");c.attach(host);
  host.focus=false;c.like();check(ReelSocialNative.requests==0,"focus guard");
  host.focus=true;c.like();ReelSocialNative.Request first=ReelSocialNative.last;
  check(first.session==owner&&first.media==media&&"like".equals(first.action),"exact native selection");
  c.like();c.save();check(ReelSocialNative.requests==1&&!c.state.liked(),"double request");
  first.callback.success(new ReelSocialNative.Response(true));Handler.flush();
  check(c.state.liked()&&c.state.likes()==13,"confirmed like");
  c.like();ReelSocialNative.Request second=ReelSocialNative.last;
  check("unlike".equals(second.action),"unlike");
  first.callback.success(new ReelSocialNative.Response(true));Handler.flush();
  check(c.state.busy()&&c.state.liked(),"stale result");
  second.callback.success(new ReelSocialNative.Response(false));Handler.flush();
  check(c.state.liked()==null&&c.mutationUncertain(),"HTTP success without status ok not accepted");
  int n=ReelSocialNative.requests;c.like();check(ReelSocialNative.requests==n,"no ambiguous retry");
  host.origin.session=other;c.save();check(ReelSocialNative.requests==n,"other session rejected");
  host.origin.session=owner;media.id="123_9";c.save();check(ReelSocialNative.requests==n,"changed media rejected");
  media.id="123_4";c.save();ReelSocialNative.Request save=ReelSocialNative.last;
  check("unsave".equals(save.action),"native save state");host.foreground=false;c.pause();
  save.callback.success(new ReelSocialNative.Response(true));Handler.flush();
  check(c.state.saved()==null&&save.canceled==1,"pause cancels and rejects late success");
  host.foreground=true;host.commentsFocus=true;c.comments();
  ReelSocialNative.Request read=ReelSocialNative.last;
  ReelSocialNative.Response result=new ReelSocialNative.Response(true);
  result.items=Collections.singletonList(new String[]{"1","friend","text"});result.cursor="next";
  read.callback.success(result);Handler.flush();
  check(c.commentPages.items().size()==1&&"next".equals(c.commentPages.cursor()),"comment page");
  c.comments();check("next".equals(ReelSocialNative.last.cursor),"explicit next comments only");
  Handler.timeout();check(!c.state.busy()&&"comments_failed".equals(c.error())&&c.commentPages.items().size()==1,"comment timeout preserves page");
  c.detach(false);n=ReelSocialNative.requests;c.comments();check(ReelSocialNative.requests==n,"closed controller");
 }
}'''
}
class ReelControllerTests(unittest.TestCase):
 def test_native_actions_are_selected_scoped_and_acknowledged(self):
  with tempfile.TemporaryDirectory() as tmp:
   paths=[]
   for rel,body in FILES.items():
    p=Path(tmp)/rel;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(body,encoding="utf-8");paths.append(str(p))
   paths += [str(SRC/n) for n in ("ReelSocialController.java","ReelSocialState.java","ReelActionCallback.java","ReelCommentPages.java","SharedReelRequestGate.java","RequestPolicy.java","FeedMuteRules.java","FeedPostKey.java")]
   subprocess.run(["javac","-encoding","UTF-8","-d",tmp,*paths],check=True)
   subprocess.run(["java","-cp",tmp,"com.feurstagram.extension.ControllerHarness"],check=True)
if __name__=="__main__":unittest.main()
