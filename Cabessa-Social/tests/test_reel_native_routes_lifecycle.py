"""Exercise the real route coordinator with deterministic Android/native stubs."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[1]
SRC=ROOT/'extensions/extension/src/main/java/com/feurstagram/extension'
STUBS={
'android/R.java':'''package android; public final class R { public static final class color { public static final int black=1; } }''',
'android/content/Context.java':'''package android.content; public class Context { public String getPackageName(){return "com.dvircab.social";} }''',
'android/content/ContextWrapper.java':'''package android.content; public class ContextWrapper extends Context { private final Context base; public ContextWrapper(Context b){base=b;} public Context getBaseContext(){return base;} }''',
'android/os/Bundle.java':'''package android.os; public class Bundle { public final java.util.Map<String,Object> data=new java.util.HashMap<>(); }''',
'android/content/Intent.java':'''package android.content; public class Intent { public final java.util.Map<String,Object> data=new java.util.HashMap<>(); public String target; public Intent setClassName(String p,String c){target=c;return this;} public Intent putExtras(android.os.Bundle b){data.putAll(b.data);return this;} public Intent putExtra(String k,String v){data.put(k,v);return this;} public boolean hasExtra(String k){return data.containsKey(k);} public String getStringExtra(String k){return (String)data.get(k);} }''',
'android/os/Looper.java':'''package android.os; public final class Looper { private static final Looper MAIN=new Looper(); public static boolean background; public static Looper getMainLooper(){return MAIN;} public static Looper myLooper(){return background?null:MAIN;} }''',
'android/os/Handler.java':'''package android.os; public final class Handler { private static final java.util.List<Runnable> delayed=new java.util.ArrayList<>(); public Handler(Looper l){} public boolean postDelayed(Runnable r,long delay){delayed.add(r);return true;} public static void runDelayed(){java.util.List<Runnable> copy=new java.util.ArrayList<>(delayed);delayed.clear();for(Runnable r:copy)r.run();} }''',
'android/view/Window.java':'''package android.view; public class Window { public void setBackgroundDrawableResource(int id){} }''',
'android/app/Application.java':'''package android.app; public class Application extends android.content.Context { public interface ActivityLifecycleCallbacks { void onActivityCreated(Activity a,android.os.Bundle b); void onActivityStarted(Activity a); void onActivityResumed(Activity a); void onActivityPaused(Activity a); void onActivityStopped(Activity a); void onActivitySaveInstanceState(Activity a,android.os.Bundle b); void onActivityDestroyed(Activity a); } private final java.util.List<ActivityLifecycleCallbacks> hooks=new java.util.ArrayList<>(); public void registerActivityLifecycleCallbacks(ActivityLifecycleCallbacks c){hooks.add(c);} public void pause(Activity a){for(ActivityLifecycleCallbacks c:hooks)c.onActivityPaused(a);} public void resume(Activity a){for(ActivityLifecycleCallbacks c:hooks)c.onActivityResumed(a);} public void destroy(Activity a){a.destroyed=true;for(ActivityLifecycleCallbacks c:hooks)c.onActivityDestroyed(a);} }''',
'android/app/Activity.java':'''package android.app; public class Activity extends android.content.Context { public static final Application APP=new Application(); public Object session; public boolean finishing,destroyed,focus=true,window=true,throwLaunch; public android.content.Intent started,intent=new android.content.Intent(); public boolean isFinishing(){return finishing;} public boolean isDestroyed(){return destroyed;} public boolean hasWindowFocus(){return focus;} public Application getApplication(){return APP;} public android.view.Window getWindow(){return new android.view.Window();} public android.content.Intent getIntent(){return intent;} public void setIntent(android.content.Intent i){intent=i;session=i.data.get("nativeSession");} public void startActivity(android.content.Intent i){if(throwLaunch)throw new IllegalStateException("launch failed");started=i;} public void finish(){finishing=true;} }''',
'android/widget/Toast.java':'''package android.widget; public final class Toast { public static final int LENGTH_SHORT=0,LENGTH_LONG=1; public static Toast makeText(android.content.Context c,String t,int d){return new Toast();} public void show(){} }''',
'com/instagram/urlhandlers/sharesheet/ShareSheetUrlHandlerActivity.java':'''package com.instagram.urlhandlers.sharesheet; public final class ShareSheetUrlHandlerActivity extends android.app.Activity {}''',
'com/feurstagram/extension/RouteModels.java':'''package com.feurstagram.extension; final class RouteModels { static final class Session { String owner="11"; boolean ended; Media cached; } static final class Media { String id="123_22",author="22"; boolean reel=true; } }''',
'com/feurstagram/extension/Activities.java':'''package com.feurstagram.extension; final class Activities { static boolean isUsable(android.app.Activity a){return a!=null&&!a.isFinishing()&&!a.isDestroyed();} static boolean hasWindow(android.app.Activity a){return isUsable(a)&&a.window;} static android.app.Activity unwrap(android.content.Context c){for(int i=0;c!=null&&i<32;i++){if(c instanceof android.app.Activity)return (android.app.Activity)c;if(!(c instanceof android.content.ContextWrapper))return null;c=((android.content.ContextWrapper)c).getBaseContext();}return null;} }''',
'com/feurstagram/extension/FollowingNative.java':'''package com.feurstagram.extension; public final class FollowingNative { public static Object session(android.app.Activity a){if(a.session instanceof String)throw new IllegalStateException("session unavailable");return a.session;} public static String owner(Object o){RouteModels.Session s=(RouteModels.Session)o;return s==null||s.ended?null:s.owner;} }''',
'com/feurstagram/extension/SharedReelLoader.java':'''package com.feurstagram.extension; final class SharedReelLoader { static String nativeMediaId(Object o){return o instanceof RouteModels.Media?((RouteModels.Media)o).id:null;} }''',
'com/feurstagram/extension/NativePostInfo.java':'''package com.feurstagram.extension; final class NativePostInfo { static String authorId(Object o){return o instanceof RouteModels.Media?((RouteModels.Media)o).author:null;} }''',
'com/feurstagram/extension/Block.java':'''package com.feurstagram.extension; final class Block { static boolean isReelMedia(Object o){return o instanceof RouteModels.Media&&((RouteModels.Media)o).reel;} }''',
'com/feurstagram/extension/SingleReelPlayer.java':'''package com.feurstagram.extension; final class SingleReelPlayer { static String text(android.content.Context c,String he,String en){return en;} }''',
'com/feurstagram/extension/ReelRouteNative.java':'''package com.feurstagram.extension; public final class ReelRouteNative { static boolean enabled=true,opens=true; static int direct,report; static Object usedMedia,usedSession; static String usedId; public static boolean ready(){return enabled;} public static android.os.Bundle sessionBundle(Object s){android.os.Bundle b=new android.os.Bundle();b.data.put("nativeSession",s);return b;} public static Object cachedMedia(Object s,String id){RouteModels.Media m=((RouteModels.Session)s).cached;return m!=null&&id.equals(m.id)?m:null;} public static boolean showDirect(android.app.Activity a,Object s,Object m,String id){direct++;usedMedia=m;usedSession=s;usedId=id;return opens;} public static boolean showReport(android.app.Activity a,Object s,String id){report++;usedSession=s;usedId=id;return opens;} }''',
}
HARNESS=r'''
package com.feurstagram.extension;
import android.app.Activity;
import android.os.Bundle;
import com.instagram.urlhandlers.sharesheet.ShareSheetUrlHandlerActivity;
public final class RouteLifecycleHarness {
 static final String MARKER="com.dvircab.social.ISOLATED_REEL_ROUTE";
 static void check(boolean x,String why){if(!x)throw new AssertionError(why);}
 static RouteModels.Session session=new RouteModels.Session();
 static RouteModels.Media media=new RouteModels.Media();
 static Activity player=new Activity(),origin=new Activity();
 static void setup(){origin.session=session;session.cached=media;}
 static boolean launch(int kind){return ReelNativeRoutes.launch(player,origin,session,media,"123",kind);}
 static ShareSheetUrlHandlerActivity host(){ShareSheetUrlHandlerActivity h=new ShareSheetUrlHandlerActivity();h.setIntent(player.started);return h;}
 static ShareSheetUrlHandlerActivity open(int kind){check(launch(kind),"launch accepted");ShareSheetUrlHandlerActivity h=host();check(ReelNativeRoutes.created(h)&&!h.finishing,"native host opened");return h;}
 public static void main(String[] args){
  setup();String mode=args[0];
  if(mode.equals("direct_and_scope")){
   check(ReelNativeRoutes.available(origin,session,media,"123",1),"available");
   ShareSheetUrlHandlerActivity h=open(1);
   check(ReelRouteNative.direct==1&&ReelRouteNative.report==0,"Direct only");
   check(ReelRouteNative.usedMedia==media&&ReelRouteNative.usedSession==session&&"123_22".equals(ReelRouteNative.usedId),"exact selected native payload");
   check(ReelNativeRoutes.directOnly(h)&&ReelNativeRoutes.blocksReelViewer(h),"owned Direct scoped");
   check(ReelNativeRoutes.directOnly(new android.content.ContextWrapper(h)),"owned wrapper scoped");
   check(!ReelNativeRoutes.directOnly(origin)&&!ReelNativeRoutes.blocksReelViewer(player),"source and player unrelated to native guard");
   check(!ReelNativeRoutes.blocksReelViewer(new Activity())&&!ReelNativeRoutes.blocksReelViewer(Activity.APP)&&!ReelNativeRoutes.blocksReelViewer(null),"no last-resumed ownership fallback");
   check(!launch(1),"duplicate launch blocked");
  }else if(mode.equals("ordinary_and_replay")){
   ShareSheetUrlHandlerActivity ordinary=new ShareSheetUrlHandlerActivity();Bundle saved=new Bundle();
   check(ReelNativeRoutes.prepareHost(ordinary,saved)==saved&&!ReelNativeRoutes.created(ordinary)&&!ordinary.finishing,"ordinary native host untouched");
   ShareSheetUrlHandlerActivity h=open(1);
   check(ReelNativeRoutes.prepareHost(h,saved)==null,"no saved native fragment replay");
   ShareSheetUrlHandlerActivity replay=host();check(ReelNativeRoutes.created(replay)&&replay.finishing,"replayed nonce rejected");
   check(!h.finishing&&ReelNativeRoutes.directOnly(h)&&ReelRouteNative.direct==1,"duplicate claimant cannot kill or resend legitimate host");
   ReelNativeRoutes.closeFor(player);
   ShareSheetUrlHandlerActivity stale=host();check(ReelNativeRoutes.created(stale)&&stale.finishing&&ReelRouteNative.direct==1,"stale closed nonce rejected");
  }else if(mode.equals("wrong_session")){
   check(launch(1),"queued");ShareSheetUrlHandlerActivity h=host();h.session=new RouteModels.Session();
   check(ReelNativeRoutes.created(h)&&h.finishing&&ReelRouteNative.direct==0,"wrong native host session rejected before show");
   check(launch(1),"bad pending claim revoked immediately");h=host();check(ReelNativeRoutes.created(h)&&!h.finishing,"fresh attempt works");
   origin.session=new RouteModels.Session();Activity.APP.resume(h);check(h.finishing,"same owner replacement session closes");
  }else if(mode.equals("owner_and_logout")){
   ShareSheetUrlHandlerActivity h=open(2);session.owner="12";Activity.APP.resume(h);check(h.finishing,"owner change closes");
   session.owner="11";h=open(2);session.ended=true;Activity.APP.resume(h);check(h.finishing,"ended session closes");
   session.ended=false;h=open(2);h.session="THROW";Activity.APP.resume(h);check(h.finishing,"native session exception fails closed");
  }else if(mode.equals("destruction_and_rotation")){
   ShareSheetUrlHandlerActivity h=open(1);Activity.APP.destroy(origin);check(h.finishing&&!ReelNativeRoutes.blocksReelViewer(h),"source destruction revokes host");
   origin=new Activity();origin.session=session;h=open(1);ReelNativeRoutes.closeFor(player);check(h.finishing,"player configuration destruction closes host");
   ShareSheetUrlHandlerActivity restored=host();check(ReelNativeRoutes.created(restored)&&restored.finishing,"configuration replay rejected");
   h=open(1);Activity.APP.destroy(h);check(launch(1),"native host destruction releases next route");
  }else if(mode.equals("report_and_return")){
   ShareSheetUrlHandlerActivity h=open(2);
   check(ReelRouteNative.report==1&&ReelRouteNative.direct==0&&"123".equals(ReelRouteNative.usedId),"report selected primary media ID only");
   check(!ReelNativeRoutes.directOnly(h)&&ReelNativeRoutes.blocksReelViewer(h),"report retains native reasons but no native Reel viewer");
   Activity.APP.resume(player);check(h.finishing,"return closes owned host; coordinator never calls playback");
   ReelRouteNative.opens=false;h=openFailure();check(h.finishing,"native flow failed to open");
  }else if(mode.equals("timeout_and_launch_failure")){
   player.throwLaunch=true;check(!launch(1),"Android launch failure");player.throwLaunch=false;
   check(launch(1),"retry after launch failure");ShareSheetUrlHandlerActivity stale=host();android.os.Handler.runDelayed();
   check(ReelNativeRoutes.created(stale)&&stale.finishing&&ReelRouteNative.direct==0,"late Activity after timeout cannot send");
   check(launch(1),"timeout releases capacity");
  }else if(mode.equals("pending_return")){
   check(launch(1),"queued native launch");ShareSheetUrlHandlerActivity stale=host();
   Activity.APP.pause(player);Activity.APP.resume(player);
   check(launch(2),"return before host creation must cancel pending launch immediately");
   check(ReelNativeRoutes.created(stale)&&stale.finishing&&ReelRouteNative.direct==0,"late canceled host must not open its native sheet");
   ShareSheetUrlHandlerActivity fresh=host();
   check(ReelNativeRoutes.created(fresh)&&!fresh.finishing&&ReelRouteNative.report==1,"old callback must not cancel a fresh launch");
  }else if(mode.equals("pending_lifecycle_scope")){
   check(launch(1),"queued native launch");
   Activity.APP.resume(player);
   Activity unrelated=new Activity();Activity.APP.pause(unrelated);Activity.APP.resume(unrelated);
   ShareSheetUrlHandlerActivity h=host();
   check(ReelNativeRoutes.created(h)&&!h.finishing&&ReelRouteNative.direct==1,"initial resume and unrelated lifecycle must not revoke pending launch");
  }else if(mode.equals("late_media_and_cache")){
   check(launch(1),"queued");ShareSheetUrlHandlerActivity h=host();media.author="23";
   check(ReelNativeRoutes.created(h)&&h.finishing&&ReelRouteNative.direct==0,"media author mutation before host");
   media.author="22";check(launch(1),"queued2");h=host();session.cached=null;
   check(ReelNativeRoutes.created(h)&&h.finishing&&ReelRouteNative.direct==0,"cache eviction before native sheet");
   session.cached=media;check(launch(1),"queued3");h=host();media.reel=false;
   check(ReelNativeRoutes.created(h)&&h.finishing&&ReelRouteNative.direct==0,"product type changed before native sheet");
  }else if(mode.equals("unavailable_and_focus")){
   ReelRouteNative.enabled=false;check(!ReelNativeRoutes.available(origin,session,media,"123",1)&&!launch(1),"unpatched route disabled");ReelRouteNative.enabled=true;
   check(!ReelNativeRoutes.available(origin,session,media,"124",1),"different selected media disabled");
   player.focus=false;check(!launch(1),"unfocused launch denied");player.focus=true;
   android.os.Looper.background=true;check(!launch(1),"background-thread launch denied");android.os.Looper.background=false;
   session.cached=null;check(!ReelNativeRoutes.available(origin,session,media,"123",1),"missing Direct native media disabled");
   check(ReelNativeRoutes.available(origin,session,media,"123",2),"report does not require Direct cache");
  }else throw new AssertionError(mode);
 }
 static ShareSheetUrlHandlerActivity openFailure(){check(launch(2),"Android accepted before native fail");ShareSheetUrlHandlerActivity h=host();check(ReelNativeRoutes.created(h),"handled failed host");return h;}
}
'''

class NativeRouteLifecycleTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.tmp=tempfile.TemporaryDirectory();base=Path(cls.tmp.name)
  sources=[]
  for name,text in STUBS.items():
   path=base/name;path.parent.mkdir(parents=True,exist_ok=True);path.write_text(text);sources.append(str(path))
  harness=base/'RouteLifecycleHarness.java';harness.write_text(HARNESS);sources.append(str(harness))
  sources += [str(SRC/n) for n in ('ReelNativeRoutes.java','ReelRoutePermit.java','FeedPostKey.java','FeedMuteRules.java','SharedReelRequestGate.java','RequestPolicy.java')]
  subprocess.run(['javac','-encoding','UTF-8','-d',cls.tmp.name,*sources],check=True)
 @classmethod
 def tearDownClass(cls):cls.tmp.cleanup()
 def case(self,mode):subprocess.run(['java','-cp',self.tmp.name,'com.feurstagram.extension.RouteLifecycleHarness',mode],check=True)
 def test_direct_exact_payload_and_context_scope(self):self.case('direct_and_scope')
 def test_native_default_path_and_replayed_marker(self):self.case('ordinary_and_replay')
 def test_wrong_host_session_and_replacement_session(self):self.case('wrong_session')
 def test_owner_change_logout_and_native_exception(self):self.case('owner_and_logout')
 def test_origin_host_destruction_and_player_rotation(self):self.case('destruction_and_rotation')
 def test_native_reporting_identity_failure_and_return(self):self.case('report_and_return')
 def test_launch_failure_timeout_and_late_host(self):self.case('timeout_and_launch_failure')
 def test_return_before_host_creation_revokes_pending_launch(self):self.case('pending_return')
 def test_pending_launch_ignores_unrelated_lifecycle(self):self.case('pending_lifecycle_scope')
 def test_late_media_mutation_and_native_cache_change(self):self.case('late_media_and_cache')
 def test_native_availability_and_focused_foreground_launch(self):self.case('unavailable_and_focus')

if __name__=='__main__':unittest.main()
