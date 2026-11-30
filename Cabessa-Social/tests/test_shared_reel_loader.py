"""Execute the real loader and handoff identity boundary with native/Android doubles.

Only the five empty native bridges are replaced. No account, network transport,
Android rendering, or native parser execution is represented by this JVM test.
"""
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT=Path(__file__).resolve().parents[1]
SOURCE=ROOT/'extensions/extension/src/main/java/com/feurstagram/extension'
STUBS={
'android/os/Bundle.java':'package android.os;public class Bundle {}',
'android/os/Looper.java':'''package android.os;public class Looper {static final Looper MAIN=new Looper(),OTHER=new Looper();public static boolean main=true;public static Looper getMainLooper(){return MAIN;}public static Looper myLooper(){return main?MAIN:OTHER;}}''',
'android/os/Handler.java':'''package android.os;import java.util.*;public class Handler {
 static final List<Handler> all=new ArrayList<>();final List<Runnable> posted=new ArrayList<>(),timers=new ArrayList<>();
 public Handler(Looper l){all.add(this);}public void post(Runnable r){posted.add(r);}public void postDelayed(Runnable r,long ms){timers.add(r);}
 public void removeCallbacks(Runnable r){posted.remove(r);timers.remove(r);}public void removeCallbacksAndMessages(Object x){posted.clear();timers.clear();}
 public static void flush(){for(Handler h:new ArrayList<>(all)){for(Runnable r:new ArrayList<>(h.posted))if(h.posted.remove(r))r.run();}}
 public static void timeout(){for(Handler h:new ArrayList<>(all)){for(Runnable r:new ArrayList<>(h.timers))if(h.timers.remove(r))r.run();}}
}''',
'android/content/Context.java':'package android.content;public class Context {}',
'android/app/Activity.java':'''package android.app;public class Activity extends android.content.Context {
 public static final class Session {public String owner;public boolean ended;public Session(String owner){this.owner=owner;}}
 public Object session=new Session("100");public boolean paused,destroyed,focus=true,throwSession;public Application app=new Application();
 public Application getApplication(){return app;}public boolean hasWindowFocus(){return focus&&!paused&&!destroyed;}
 public void pause(){paused=true;for(Application.ActivityLifecycleCallbacks c:new java.util.ArrayList<>(app.callbacks))c.onActivityPaused(this);}
}''',
'android/app/Application.java':'''package android.app;public class Application {
 public final java.util.List<ActivityLifecycleCallbacks> callbacks=new java.util.ArrayList<>();
 public void registerActivityLifecycleCallbacks(ActivityLifecycleCallbacks c){callbacks.add(c);}public void unregisterActivityLifecycleCallbacks(ActivityLifecycleCallbacks c){callbacks.remove(c);}
 public interface ActivityLifecycleCallbacks {void onActivityCreated(Activity a,android.os.Bundle b);void onActivityStarted(Activity a);void onActivityResumed(Activity a);void onActivityPaused(Activity a);void onActivityStopped(Activity a);void onActivityDestroyed(Activity a);void onActivitySaveInstanceState(Activity a,android.os.Bundle b);}
}''',
'com/feurstagram/extension/FollowingNative.java':'''package com.feurstagram.extension;class FollowingNative {
 static Object session(android.app.Activity a){if(a.throwSession)throw new IllegalStateException();return a.session;}
 static String owner(Object s){return s instanceof android.app.Activity.Session&&!((android.app.Activity.Session)s).ended?((android.app.Activity.Session)s).owner:null;}
}''',
'com/feurstagram/extension/Activities.java':'''package com.feurstagram.extension;class Activities {
 static android.app.Activity unwrap(android.content.Context c){return c instanceof android.app.Activity?(android.app.Activity)c:null;}
 static boolean isUsable(android.app.Activity a){return a!=null&&!a.destroyed;}
 static boolean hasWindow(android.app.Activity a){return isUsable(a)&&!a.paused;}
}''',
'com/feurstagram/extension/SingleReelActivity.java':'''package com.feurstagram.extension;class SingleReelActivity extends android.app.Activity {
 final android.app.Activity origin;SingleReelActivity(android.app.Activity origin){this.origin=origin;app=origin.app;}
 android.app.Activity socialOrigin(){return origin;}boolean socialForeground(){return !paused&&!destroyed;}
}''',
'com/feurstagram/extension/SingleReelPlayer.java':'''package com.feurstagram.extension;class SingleReelPlayer {
 static int opens,errors;static Object selected;static SingleReelActivity viewer;
 static void resolve(android.content.Context c,Object session,String id){viewer=new SingleReelActivity((android.app.Activity)c);SharedReelLoader.loadInPlayer(viewer,session,id);}
 static boolean openSelected(android.app.Activity a,Object session,Object media,String id){if(session==null)throw new AssertionError("lost session");opens++;selected=media;return true;}
 static void unavailable(android.content.Context c){errors++;}
}''',
'com/feurstagram/extension/FakeNative.java':'''package com.feurstagram.extension;import java.util.*;class FakeNative {
 static final class Response {boolean ok=true;List<?> items;Response(Object...rows){items=Arrays.asList(rows);}}
 static final class Request {Object session,observer;NativeReelCallback callback;java.net.URI uri;int cancellations;String json;SingleReelActivity viewer;}
 static final List<Request> requests=new ArrayList<>();static boolean synchronous,throwsOnFetch;static int codeLookups;
 static Object fetch(Object session,String json,String module,NativeReelCallback callback){
  Request r=new Request();r.session=session;r.json=json;r.callback=callback;r.viewer=SingleReelPlayer.viewer;
  r.observer=r.viewer.app.callbacks.get(r.viewer.app.callbacks.size()-1);
  r.uri=java.net.URI.create("https://i.instagram.com/api/v1/clips/items/?clips_media_ids="+java.net.URLEncoder.encode(json,java.nio.charset.StandardCharsets.UTF_8)+"&container_module="+module);
  requests.add(r);if(!SharedReelRequestGate.allows(r.uri))throw new AssertionError("selected request lacks live capability");
  if(throwsOnFetch)throw new IllegalStateException("scheduler");if(synchronous)callback.success(new Response("123_4"));return r;
 }
 static void cancel(Object r){((Request)r).cancellations++;}
 static Request last(){return requests.get(requests.size()-1);}
}''',
'com/feurstagram/extension/LoaderHarness.java':r'''package com.feurstagram.extension;import android.app.Activity;import android.os.Handler;
public class LoaderHarness {
 static void check(boolean c,String why){if(!c)throw new AssertionError(why);}
 static FakeNative.Request start(Activity origin,String id){SharedReelLoader.open(origin,origin.session,id,null);return FakeNative.last();}
 static void success(FakeNative.Request request,Object...rows){request.callback.success(new FakeNative.Response(rows));}
 static void cleaned(FakeNative.Request request){check(!SharedReelRequestGate.allows(request.uri),"capability leaked");check(request.cancellations==1,"native cancel count");check(!request.viewer.app.callbacks.contains(request.observer),"lifecycle observer leaked");}
 public static void main(String[] args){switch(args[0]){
 case "selection":{
  Activity origin=new Activity();FakeNative.Request r=start(origin,"123_4");check(r.session==origin.session&&r.json.equals("[\"123_4\"]"),"exact ID/session lost");success(r,"123_4");cleaned(r);check(SingleReelPlayer.opens==1,"selected media not opened");
  r=start(origin,"123");success(r,"999_4");cleaned(r);check(SingleReelPlayer.opens==1&&SingleReelPlayer.errors==1,"other ID opened");
  r=start(origin,"123");success(r,"123_4","123_4");cleaned(r);check(SingleReelPlayer.opens==1&&SingleReelPlayer.errors==2,"ambiguous selected result accepted");
  r=start(origin,"123_4");success(r,"123_9");cleaned(r);check(SingleReelPlayer.opens==1,"wrong author suffix accepted");
  r=start(origin,"123");FakeNative.Response failed=new FakeNative.Response("123_4");failed.ok=false;r.callback.success(failed);cleaned(r);check(SingleReelPlayer.opens==1,"error result played");break;
 }
 case "cancel":{
  Activity origin=new Activity();FakeNative.Request r=start(origin,"123");r.viewer.pause();cleaned(r);success(r,"123_4");check(SingleReelPlayer.opens==0,"paused callback reopened");
  r=start(origin,"123");Handler.timeout();cleaned(r);success(r,"123_4");check(SingleReelPlayer.opens==0&&SingleReelPlayer.errors==1,"late timeout callback played");
  FakeNative.Request old=start(origin,"123");r=start(origin,"456");cleaned(old);success(old,"123_4");success(r,"456_7");cleaned(r);check(SingleReelPlayer.opens==1&&"456_7".equals(SingleReelPlayer.selected),"old selection won");
  r=start(origin,"123");android.os.Looper.main=false;success(r,"123_4");android.os.Looper.main=true;r.viewer.pause();Handler.flush();cleaned(r);check(SingleReelPlayer.opens==1,"queued response reopened background");break;
 }
 case "entry":{
  Activity origin=new Activity();Object old=origin.session;origin.session=new Activity.Session("200");SharedReelLoader.open(origin,old,"123",null);check(FakeNative.requests.isEmpty(),"old session entered lookup");
  origin.focus=false;SharedReelLoader.open(origin,origin.session,"123",null);check(FakeNative.requests.isEmpty(),"unfocused caller launched");origin.focus=true;
  SharedReelLoader.open(new android.content.Context(),origin.session,"123",null);check(FakeNative.requests.isEmpty(),"unowned Context got an Activity fallback");
  android.os.Looper.main=false;SharedReelLoader.open(origin,origin.session,"123",null);android.os.Looper.main=true;origin.session=new Activity.Session("200");Handler.flush();check(FakeNative.requests.isEmpty(),"queued selection adopted replacement session");
  SharedReelLoader.loadInPlayer(origin,origin.session,"123");check(FakeNative.requests.isEmpty(),"non-player fetched selected media");break;
 }
 case "owner":{
  for(int mode=0;mode<5;mode++){
   Activity origin=new Activity();Object original=origin.session;FakeNative.Request r=start(origin,"123");
   if(mode==0)origin.session=new Activity.Session("100");
   if(mode==1)origin.session=new Activity.Session("200");
   if(mode==2)((Activity.Session)original).ended=true;
   if(mode==3)origin.destroyed=true;
   if(mode==4)origin.throwSession=true;
   check(!SharedReelRequestGate.allows(r.uri),"revoked account retained URI capability: "+mode);
   origin.session=original;origin.destroyed=false;origin.throwSession=false;((Activity.Session)original).ended=false;
   check(!SharedReelRequestGate.allows(r.uri),"revoked URI resurrected");success(r,"123_4");cleaned(r);
   check(SingleReelPlayer.opens==0,"stale account media opened after identity restored: "+mode);
  }
  break;
 }
 case "metadata":{
  Activity origin=new Activity();SharedReelLoader.open(origin,origin.session,null,"test-shortcode");FakeNative.Request r=FakeNative.last();check(r.json.equals("[\"777\"]")&&FakeNative.codeLookups==1,"shortcode lookup mismatch");r.viewer.pause();cleaned(r);
  int count=FakeNative.requests.size(),conversions=FakeNative.codeLookups;
  for(String code:new String[]{"","a/b","bad space","a".repeat(33)})SharedReelLoader.open(origin,origin.session,null,code);
  check(FakeNative.requests.size()==count&&FakeNative.codeLookups==conversions,"malformed shortcode reached native converter");
  SharedReelLoader.open(origin,origin.session,"bad-id","validCode");check(FakeNative.requests.size()==count&&FakeNative.codeLookups==conversions,"invalid primary silently replaced by shortcode");
  SharedReelLoader.openFromStory(origin,origin.session,"456_7","999");r=FakeNative.last();check(r.json.equals("[\"456_7\"]"),"Story primary selection lost");success(r,"456_7");cleaned(r);
  SharedReelLoader.openFromStory(origin,origin.session,null,"888");r=FakeNative.last();check(r.json.equals("[\"888\"]"),"Story null fallback lost");r.viewer.pause();cleaned(r);
  count=FakeNative.requests.size();SharedReelLoader.openFromStory(origin,origin.session,"bad-id","888");check(FakeNative.requests.size()==count,"Story malformed primary replaced by another ID");break;
 }
 case "schedule":{
  Activity origin=new Activity();FakeNative.synchronous=true;FakeNative.Request r=start(origin,"123");FakeNative.synchronous=false;cleaned(r);check(SingleReelPlayer.opens==1,"synchronous callback lost");
  FakeNative.throwsOnFetch=true;r=start(origin,"123");FakeNative.throwsOnFetch=false;check(!SharedReelRequestGate.allows(r.uri)&&r.viewer.app.callbacks.isEmpty(),"scheduler exception leaked authority");
  r=start(origin,"123");r.callback.failure(new Object());cleaned(r);check(SingleReelPlayer.opens==1,"error callback played");break;
 }
 default:throw new AssertionError(args[0]);
 }}
}'''
}

class SharedReelLoaderTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.tmp=tempfile.TemporaryDirectory();folder=Path(cls.tmp.name)
  loader=(SOURCE/'SharedReelLoader.java').read_text()
  overrides={
   'public static Object nativeFetch(Object session, String jsonIds, String module, NativeReelCallback callback) { return null; }':'public static Object nativeFetch(Object session, String jsonIds, String module, NativeReelCallback callback) { return FakeNative.fetch(session,jsonIds,module,callback); }',
   'public static void nativeCancel(Object request) {}':'public static void nativeCancel(Object request) { FakeNative.cancel(request); }',
   'public static List<?> nativeResponseMedia(Object response) { return null; }':'public static List<?> nativeResponseMedia(Object response) { return response instanceof FakeNative.Response&&((FakeNative.Response)response).ok?((FakeNative.Response)response).items:null; }',
   'public static String nativeMediaId(Object media) { return null; }':'public static String nativeMediaId(Object media) { return media instanceof String?(String)media:null; }',
   'public static String nativeIdFromCode(String shortcode) { return null; }':'public static String nativeIdFromCode(String shortcode) { FakeNative.codeLookups++;return "777"; }',
  }
  for original,replacement in overrides.items():
   if loader.count(original)!=1:raise AssertionError('Native bridge changed; review before changing test')
   loader=loader.replace(original,replacement)
  paths=[]
  for name,body in {**STUBS,'com/feurstagram/extension/SharedReelLoader.java':loader}.items():
   path=folder/name;path.parent.mkdir(parents=True,exist_ok=True);path.write_text(body);paths.append(str(path))
  paths += [str(SOURCE/n) for n in ('NativeReelCallback.java','SharedReelRequestGate.java','RequestPolicy.java','SingleReelHandoff.java','FeedMuteRules.java','ReelDetails.java')]
  subprocess.run(['javac','-encoding','UTF-8','-d',cls.tmp.name,*paths],check=True)
 @classmethod
 def tearDownClass(cls):cls.tmp.cleanup()
 def run_case(self,mode):subprocess.run(['java','-cp',self.tmp.name,'com.feurstagram.extension.LoaderHarness',mode],check=True)
 def test_exact_selected_response_only(self):self.run_case('selection')
 def test_cancel_timeout_and_stale_callbacks(self):self.run_case('cancel')
 def test_exact_focused_origin_and_queued_selection(self):self.run_case('entry')
 def test_account_replacement_revokes_request_and_playback(self):self.run_case('owner')
 def test_shortcode_bounds_and_story_id_precedence(self):self.run_case('metadata')
 def test_synchronous_completion_and_scheduler_failure(self):self.run_case('schedule')

if __name__=='__main__':unittest.main()
