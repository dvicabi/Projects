"""Production loader/state/page validation with deterministic Android/native boundaries.

Only the three page-native getter stubs are replaced in a temporary Java copy.
Production validation, lifecycle, pagination, callbacks, request sequencing and
cancellation execute unchanged. This never contacts Instagram or proves ART.
"""
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "extensions/extension/src/main/java/com/feurstagram/extension"
STUBS = {
 "android/os/Bundle.java": "package android.os; public class Bundle {}",
 "android/os/Looper.java": "package android.os; public class Looper {public static Looper getMainLooper(){return new Looper();}}",
 "android/os/Handler.java": r'''package android.os;
import java.util.*;
public class Handler {
 static class Task {final Handler owner;final Runnable work;final long delay;Task(Handler o,Runnable w,long d){owner=o;work=w;delay=d;}}
 static final List<Task> tasks=new ArrayList<>();
 public Handler(Looper l){}
 public boolean post(Runnable r){tasks.add(new Task(this,r,0));return true;}
 public boolean postDelayed(Runnable r,long d){tasks.add(new Task(this,r,d));return true;}
 public void removeCallbacks(Runnable r){tasks.removeIf(t->t.owner==this&&t.work==r);}
 public void removeCallbacksAndMessages(Object token){tasks.removeIf(t->t.owner==this);}
 public static int count(long delay){int n=0;for(Task t:tasks)if(t.delay==delay)n++;return n;}
 public static int count(){return tasks.size();}
 public static void drain(){int guard=100;while(count(0)>0){run(0);if(--guard==0)throw new AssertionError("post loop");}}
 public static void run(long delay){
  Task next=null;for(Task t:tasks)if(t.delay==delay){next=t;break;}
  if(next==null)throw new AssertionError("no task with delay "+delay);
  tasks.remove(next);next.work.run();
 }
}''',
 "android/app/Activity.java": r'''package android.app;
public class Activity {
 public boolean finishing,destroyed;
 public final Application app=new Application();
 public Application getApplication(){return app;}
 public boolean isFinishing(){return finishing;}
 public boolean isDestroyed(){return destroyed;}
}''',
 "android/app/Application.java": r'''package android.app;
import java.util.*;
public class Application {
 public final List<ActivityLifecycleCallbacks> callbacks=new ArrayList<>();
 public void registerActivityLifecycleCallbacks(ActivityLifecycleCallbacks c){callbacks.add(c);}
 public void unregisterActivityLifecycleCallbacks(ActivityLifecycleCallbacks c){callbacks.remove(c);}
 public interface ActivityLifecycleCallbacks {
  void onActivityCreated(Activity a,android.os.Bundle b);void onActivityStarted(Activity a);void onActivityResumed(Activity a);
  void onActivityPaused(Activity a);void onActivityStopped(Activity a);void onActivitySaveInstanceState(Activity a,android.os.Bundle b);void onActivityDestroyed(Activity a);
 }
}''',
 "com/feurstagram/extension/FollowingNative.java": r'''package com.feurstagram.extension;
import java.util.*;
public class FollowingNative {
 static Object active=new Object();static String owner="7";static boolean throwFetch,nullFetch;
 static final List<Request> requests=new ArrayList<>();static int cancels;
 static class User {final String id,name;User(String i,String n){id=i;name=n;}}
 static class Page {boolean ok;List<?> users;String cursor;Boolean more;Page(boolean o,List<?> u,String c,Boolean m){ok=o;users=u;cursor=c;more=m;}}
 static class Request {final Object session;final String path,cursor;final FollowingCallback callback;boolean cancelled;
  Request(Object s,String p,String c,FollowingCallback cb){session=s;path=p;cursor=c;callback=cb;}}
 public static Object session(android.app.Activity a){return active;}
 public static String owner(Object s){return s!=null&&s==active?owner:null;}
 public static Object fetch(Object s,String p,String c,FollowingCallback cb){
  if(s!=active||(!p.equals("friendships/"+owner+"/following/")&&!p.equals("friendships/"+owner+"/followers/")))throw new AssertionError("wrong account request");
  Request r=new Request(s,p,c,cb);requests.add(r);
  if(throwFetch)throw new IllegalStateException("native construction failed");
  return nullFetch?null:r;
 }
 public static void cancel(Object r){((Request)r).cancelled=true;cancels++;}
 public static List<?> users(Object r){return r instanceof Page?((Page)r).users:null;}
 public static String cursor(Object r){return r instanceof Page?((Page)r).cursor:null;}
 public static String id(Object u){return u instanceof User?((User)u).id:null;}
 public static String username(Object u){return u instanceof User?((User)u).name:null;}
}''',
 "com/feurstagram/extension/FollowingLoaderHarness.java": r'''package com.feurstagram.extension;
import android.app.Activity;
import android.os.Handler;
import java.util.*;
public class FollowingLoaderHarness {
 static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
 static class Screen {
  final Activity host=new Activity();int renders;
  final FollowingAccountLoader loader=new FollowingAccountLoader(host,()->renders++);
 }
 static FollowingNative.Request last(){return FollowingNative.requests.get(FollowingNative.requests.size()-1);}
 static FollowingNative.User user(int id){return new FollowingNative.User(""+id,"acct_"+id);}
 static FollowingNative.Page page(String next,Boolean more,Object... users){return new FollowingNative.Page(true,Arrays.asList(users),next,more);}
 static void success(FollowingNative.Page p){last().callback.success(p);Handler.drain();}
 static void seed(Screen s){check(s.loader.directory.append(null,List.of(new FollowingDirectory.Account("1","old")),"second",true),"seed");}
 static void sequence(){
  Screen s=new Screen();check(FollowingNative.requests.isEmpty()&&Handler.count()==0,"constructor fetched");
  s.loader.start();s.loader.start();
  check(s.loader.running()&&FollowingNative.requests.size()==1&&last().cursor==null&&Handler.count(20000)==1,"explicit sequential start");
  FollowingNative.Request first=last();first.callback.success(page("p2",true,user(1)));first.callback.success(page(null,false,user(99)));
  check(s.loader.directory.size()==0,"callback committed before main dispatch");
  Handler.drain();check(s.loader.directory.size()==1&&!s.loader.directory.complete()&&Handler.count(850)==1&&Handler.count(20000)==0,"duplicate committed or timeout retained");
  Handler.run(850);check(last().cursor.equals("p2")&&FollowingNative.requests.size()==2,"wrong continuation");
  success(page("p3",true));check(s.loader.running()&&s.loader.directory.size()==1&&!s.loader.directory.complete(),"empty continuation ended directory");
  Handler.run(850);check(last().cursor.equals("p3"),"empty continuation cursor lost");
  success(page(null,false,new FollowingNative.User("1","renamed"),user(2)));
  check(!s.loader.running()&&s.loader.directory.complete()&&s.loader.directory.size()==2&&s.loader.directory.find("1").name.equals("renamed")&&Handler.count()==0,"explicit end/dedup");
  s.loader.start();check(FollowingNative.requests.size()==3,"complete directory fetched again");
  s.loader.close();
 }
 static void malformed(){
  List<FollowingNative.Page> bad=Arrays.asList(
   new FollowingNative.Page(false,List.of(user(2)),null,false),
   new FollowingNative.Page(true,null,null,false),
   page(null,null,user(2)),page(null,true,user(2)),page("contradiction",false,user(2)),
   page(null,false,user(2),null),page(null,false,new FollowingNative.User("bad","invalid")));
  for(FollowingNative.Page p:bad){
   Screen s=new Screen();seed(s);s.loader.start();success(p);
   check(!s.loader.running()&&s.loader.directory.failed()&&!s.loader.directory.complete()&&s.loader.directory.size()==1&&s.loader.directory.cursor().equals("second")&&Handler.count()==0,"invalid page changed prior directory");
   check(s.loader.directory.problem().equals("invalid_response"),"invalid response reason");
   int before=FollowingNative.requests.size();s.loader.start();
   check(FollowingNative.requests.size()==before+1&&last().cursor.equals("second"),"explicit retry lost continuation");
   s.loader.close();
  }
 }
 static void oversized(){
  List<?> oversized=new AbstractList<Object>(){public int size(){return 501;}public Object get(int i){throw new AssertionError("oversized response traversed");}};
  Screen s=new Screen();s.loader.start();success(new FollowingNative.Page(true,oversized,"more",true));
  check(s.loader.directory.failed()&&s.loader.directory.size()==0&&Handler.count()==0,"oversized page accepted");s.loader.close();
 }
 static void timeout(){
  Screen s=new Screen();seed(s);s.loader.start();FollowingNative.Request expired=last();
  Handler.run(20000);check(expired.cancelled&&!s.loader.running()&&s.loader.directory.problem().equals("timeout")&&Handler.count()==0,"timeout failed to cancel");
  expired.callback.success(page(null,false,user(9)));expired.callback.failure(null);Handler.drain();
  check(s.loader.directory.size()==1&&!s.loader.directory.complete()&&s.loader.directory.problem().equals("timeout"),"late timeout callback committed");
  s.loader.start();check(last().cursor.equals("second"),"timeout retry lost cursor");
  FollowingNative.Request retry=last();expired.callback.success(page(null,false,user(9)));Handler.drain();
  check(s.loader.running()&&s.loader.directory.size()==1,"old ticket replaced retry");
  retry.callback.success(page(null,false,user(2)));Handler.drain();check(s.loader.directory.complete()&&s.loader.directory.size()==2,"retry did not finish");s.loader.close();
 }
 static void lifecycle(){
  Screen s=new Screen();Activity other=new Activity();s.loader.start();FollowingNative.Request first=last();
  s.loader.onActivityPaused(other);check(s.loader.running()&&!first.cancelled,"unrelated activity pause cancelled");
  s.loader.onActivityPaused(s.host);check(!s.loader.current()&&!s.loader.running()&&first.cancelled&&Handler.count()==0,"pause did not stop");
  int requests=FollowingNative.requests.size();s.loader.start();check(FollowingNative.requests.size()==requests,"background start fetched");
  first.callback.success(page(null,false,user(9)));Handler.drain();check(s.loader.directory.size()==0,"background callback committed");
  s.loader.onActivityResumed(s.host);check(s.loader.current()&&FollowingNative.requests.size()==requests&&!s.loader.running(),"resume fetched");
  s.loader.start();success(page("second",true,user(1)));check(Handler.count(850)==1,"continuation missing");
  s.loader.stop();check(Handler.count()==0&&!s.loader.running(),"stop left scheduled continuation");
  s.loader.start();check(last().cursor.equals("second"),"explicit restart lost cursor");
  FollowingNative.Request stopped=last();s.loader.onActivityStopped(s.host);check(stopped.cancelled&&!s.loader.current()&&Handler.count()==0,"stop fallback failed");
  s.loader.onActivityResumed(s.host);s.loader.start();FollowingNative.Request destroyed=last();
  destroyed.callback.success(page(null,false,user(2)));check(Handler.count(0)==1,"fixture callback missing");
  s.loader.onActivityDestroyed(s.host);check(destroyed.cancelled&&s.host.app.callbacks.isEmpty()&&Handler.count()==0&&!s.loader.current(),"destroy leaked work");
  int renders=s.renders;destroyed.callback.success(page(null,false,user(2)));destroyed.callback.failure(null);Handler.drain();
  check(s.loader.directory.size()==1&&s.renders==renders&&Handler.count()==0,"closed callback rendered or queued");
 }
 static void accounts(){
  Screen s=new Screen();seed(s);s.loader.start();FollowingNative.Request old=last();FollowingNative.active=new Object();
  old.callback.success(page(null,false,user(2)));Handler.drain();
  check(!s.loader.current()&&!s.loader.running()&&s.loader.directory.size()==1&&s.loader.directory.problem().equals("account_changed")&&old.cancelled&&Handler.count()==0,"same-owner session replacement accepted");
  int count=FollowingNative.requests.size();s.loader.start();check(FollowingNative.requests.size()==count,"stale session fetched");s.loader.close();
  Screen between=new Screen();between.loader.start();success(page("second",true,user(1)));FollowingNative.owner=null;
  Handler.run(850);check(!between.loader.running()&&between.loader.directory.problem().equals("account_changed")&&Handler.count()==0,"logout continuation fetched");between.loader.close();
  FollowingNative.owner="7";Screen paused=new Screen();paused.loader.start();paused.loader.onActivityPaused(paused.host);FollowingNative.active=new Object();
  paused.loader.onActivityResumed(paused.host);check(!paused.loader.current()&&!paused.loader.running(),"resume exposed stale session");paused.loader.close();
  FollowingNative.owner=null;Screen missing=new Screen();missing.loader.start();check(missing.loader.directory.failed()&&!missing.loader.running()&&Handler.count()==0,"missing owner requested");missing.loader.close();
 }
 static void failures(){
  for(int mode=0;mode<2;mode++){
   FollowingNative.throwFetch=mode==0;FollowingNative.nullFetch=mode==1;Screen s=new Screen();s.loader.start();
   check(!s.loader.running()&&s.loader.directory.problem().equals("native_unavailable")&&Handler.count()==0,"construction failure left timer");s.loader.close();
  }
  FollowingNative.throwFetch=false;FollowingNative.nullFetch=false;
  Screen s=new Screen();s.loader.start();FollowingNative.Request failed=last();failed.callback.failure(null);failed.callback.success(page(null,false,user(2)));Handler.drain();
  check(!s.loader.running()&&failed.cancelled&&s.loader.directory.problem().equals("request_failed")&&s.loader.directory.size()==0&&Handler.count()==0,"failure callback did not settle once");
  s.loader.start();FollowingNative.Request pending=last();s.host.finishing=true;pending.callback.success(page(null,false,user(2)));Handler.drain();
  check(pending.cancelled&&!s.loader.running()&&!s.loader.current()&&s.loader.directory.size()==0,"finishing activity committed");s.loader.close();
 }
 static void limits(){
  Screen s=new Screen();
  for(int i=0;i<20;i++){
   List<FollowingDirectory.Account> rows=new ArrayList<>();for(int j=0;j<500;j++)rows.add(new FollowingDirectory.Account(""+(i*500+j+1),"acct_"+(i*500+j+1)));
   check(s.loader.directory.append(s.loader.directory.cursor(),rows,"c"+i,true),"bound fixture");
  }
  int count=FollowingNative.requests.size();s.loader.start();check(FollowingNative.requests.size()==count&&!s.loader.running()&&s.loader.directory.restartRequired(),"hard limit refetched");
  Object original=FollowingNative.active;FollowingNative.active=null;s.loader.start();FollowingNative.active=original;s.loader.start();
  check(FollowingNative.requests.size()==count&&s.loader.directory.restartRequired(),"temporary unavailable session erased hard bound");
  s.loader.refresh();check(FollowingNative.requests.size()==count+1&&last().cursor==null&&s.loader.directory.size()==0&&s.loader.running(),"refresh did not reset hard bound");s.loader.close();
  Screen stuck=new Screen();stuck.loader.start();
  for(int i=0;i<5;i++){success(page("empty"+i,true));if(i<4)Handler.run(850);}
  check(!stuck.loader.running()&&stuck.loader.directory.problem().equals("no_progress")&&Handler.count()==0&&!stuck.loader.directory.complete(),"empty loop continued");
  String cursor=stuck.loader.directory.cursor();stuck.loader.start();check(last().cursor.equals(cursor),"no-progress retry lost cursor");success(page(null,false,user(1)));check(stuck.loader.directory.complete(),"no-progress retry did not recover");stuck.loader.close();
 }
 static void followersRoute(){
  Activity host=new Activity();int[] renders={0};
  FollowingAccountLoader loader=new FollowingAccountLoader(host,()->renders[0]++,true);
  check(FollowingNative.requests.isEmpty(),"constructors never fetch");
  loader.start();check(last().path.equals("friendships/7/followers/")&&last().cursor==null,"own follower first page");
  success(page("next",true,user(1)));check(loader.directory.size()==1&&!loader.directory.complete(),"partial follower page");
  Handler.run(850);check(last().path.equals("friendships/7/followers/")&&last().cursor.equals("next"),"same follower route continuation");
  success(page(null,false,user(2)));check(loader.directory.complete()&&loader.directory.size()==2,"explicit follower exhaustion");
  loader.refresh();FollowingNative.Request old=last();check(old.path.equals("friendships/7/followers/"),"refresh remains followers");
  loader.onActivityPaused(host);check(old.cancelled&&!loader.current(),"pause cancels follower request");
  old.callback.success(page(null,false,user(9)));Handler.drain();check(!loader.directory.contains("9"),"late response ignored");
  loader.close();
 }
 public static void main(String[] args){switch(args[0]){
  case "followers":followersRoute();break;
  case "sequence":sequence();break;case "malformed":malformed();break;case "oversized":oversized();break;case "timeout":timeout();break;
  case "lifecycle":lifecycle();break;case "accounts":accounts();break;case "failures":failures();break;case "limits":limits();break;
  default:throw new AssertionError("unknown case");
 }}
}''',
}

class FollowingLoaderTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.temp=tempfile.TemporaryDirectory();cls.directory=cls.temp.name
  files=[]
  for relative,source in STUBS.items():
   path=Path(cls.directory)/relative;path.parent.mkdir(parents=True,exist_ok=True);path.write_text(source,encoding="utf-8");files.append(path)
  page=(SOURCE/"FollowingPageNative.java").read_text()
  replacements={
   'public static boolean acknowledged(Object response){return false;}':'public static boolean acknowledged(Object response){return response instanceof FollowingNative.Page&&((FollowingNative.Page)response).ok;}',
   'public static List<?> rawUsers(Object response){return null;}':'public static List<?> rawUsers(Object response){return response instanceof FollowingNative.Page?((FollowingNative.Page)response).users:null;}',
   'public static Boolean hasMore(Object response){return null;}':'public static Boolean hasMore(Object response){return response instanceof FollowingNative.Page?((FollowingNative.Page)response).more:null;}',
  }
  for original,replacement in replacements.items():
   if page.count(original)!=1:raise AssertionError("Native test boundary changed: "+original)
   page=page.replace(original,replacement)
  path=Path(cls.directory)/"com/feurstagram/extension/FollowingPageNative.java";path.write_text(page,encoding="utf-8");files.append(path)
  files += [SOURCE/name for name in ("FeedMuteRules.java","FollowingDirectory.java","FollowingCallback.java","FollowingAccountLoader.java")]
  subprocess.run(["javac","-encoding","UTF-8","-d",cls.directory,*map(str,files)],check=True)
 @classmethod
 def tearDownClass(cls):cls.temp.cleanup()
 def run_case(self,case):subprocess.run(["java","-cp",self.directory,"com.feurstagram.extension.FollowingLoaderHarness",case],check=True)
 def test_sequential_explicit_native_exhaustion(self):self.run_case("sequence")
 def test_owner_follower_route_continuations_and_cancellation(self):self.run_case("followers")
 def test_missing_status_or_metadata_preserves_partial_state(self):self.run_case("malformed")
 def test_page_bound_before_native_user_traversal(self):self.run_case("oversized")
 def test_timeout_retry_rejects_late_callbacks(self):self.run_case("timeout")
 def test_pause_stop_destroy_cancel_work(self):self.run_case("lifecycle")
 def test_account_or_session_replacement_blocks_stale_work(self):self.run_case("accounts")
 def test_native_construction_and_failure_settle_once(self):self.run_case("failures")
 def test_hard_limits_refresh_and_no_progress_explicit_retry(self):self.run_case("limits")

if __name__=="__main__":unittest.main()
