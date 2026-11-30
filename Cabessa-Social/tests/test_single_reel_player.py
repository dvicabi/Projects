"""Execute the real selected-player boundary with explicit native/Android doubles.

The only production method replaced is the empty mediaVideoUrl bridge. These
tests establish identity/control-flow behavior, not native decoding or server
authorization. The production handoff and CDN/key validators are included.
"""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[1]
SOURCE=ROOT/'extensions/extension/src/main/java/com/feurstagram/extension'
STUBS={
'android/os/Bundle.java':'package android.os;public class Bundle {}',
'android/os/Looper.java':'package android.os;public class Looper {static final Looper MAIN=new Looper();public static Looper getMainLooper(){return MAIN;}public static Looper myLooper(){return MAIN;}}',
'android/os/Handler.java':'''package android.os;public class Handler {public Handler(Looper l){}public void post(Runnable r){r.run();}public void postDelayed(Runnable r,long t){}public void removeCallbacks(Runnable r){}public void removeCallbacksAndMessages(Object x){}}''',
'android/content/Context.java':'''package android.content;public class Context {public android.content.res.Resources getResources(){return new android.content.res.Resources();}}''',
'android/content/res/Resources.java':'''package android.content.res;public class Resources {public Configuration getConfiguration(){return new Configuration();}}''',
'android/content/res/Configuration.java':'''package android.content.res;public class Configuration {public java.util.List<java.util.Locale> getLocales(){return java.util.List.of(java.util.Locale.ENGLISH);}}''',
'android/content/Intent.java':'''package android.content;import java.util.*;public class Intent {final Map<String,Object> extras=new HashMap<>();public Intent(Context c,Class<?> target){}public Intent putExtra(String k,Object v){extras.put(k,v);return this;}public long getLongExtra(String k,long fallback){return extras.get(k) instanceof Long?(Long)extras.get(k):fallback;}}''',
'android/widget/Toast.java':'''package android.widget;public class Toast {public static final int LENGTH_LONG=1;public static Toast makeText(android.content.Context c,String text,int length){return new Toast();}public void show(){}}''',
'android/app/Application.java':'''package android.app;public class Application {
 public final java.util.List<ActivityLifecycleCallbacks> callbacks=new java.util.ArrayList<>();
 public void registerActivityLifecycleCallbacks(ActivityLifecycleCallbacks c){callbacks.add(c);}public void unregisterActivityLifecycleCallbacks(ActivityLifecycleCallbacks c){callbacks.remove(c);}
 public interface ActivityLifecycleCallbacks {void onActivityCreated(Activity a,android.os.Bundle b);void onActivityStarted(Activity a);void onActivityResumed(Activity a);void onActivityPaused(Activity a);void onActivityStopped(Activity a);void onActivityDestroyed(Activity a);void onActivitySaveInstanceState(Activity a,android.os.Bundle b);}
}''',
'android/app/Activity.java':'''package android.app;public class Activity extends android.content.Context {
 public static class Session {public String owner;public boolean ended;public Session(String owner){this.owner=owner;}}
 public Object session=new Session("100");public boolean destroyed,paused,focus=true;public int launches;public android.content.Intent intent;public Application app=new Application();
 public Application getApplication(){return app;}public boolean hasWindowFocus(){return focus&&!paused&&!destroyed;}
 public void startActivity(android.content.Intent value){intent=value;launches++;}public android.content.Intent getIntent(){return intent;}public void finish(){destroyed=true;}
}''',
'com/feurstagram/extension/FollowingNative.java':'''package com.feurstagram.extension;class FollowingNative {
 static Object session(android.app.Activity a){return a.session;}static String owner(Object s){return s instanceof android.app.Activity.Session&&!((android.app.Activity.Session)s).ended?((android.app.Activity.Session)s).owner:null;}
}''',
'com/feurstagram/extension/Activities.java':'''package com.feurstagram.extension;class Activities {
 static android.app.Activity unwrap(android.content.Context c){return c instanceof android.app.Activity?(android.app.Activity)c:null;}
 static boolean isUsable(android.app.Activity a){return a!=null&&!a.destroyed;}static boolean hasWindow(android.app.Activity a){return isUsable(a)&&!a.paused;}
}''',
'com/feurstagram/extension/MediaFixture.java':'''package com.feurstagram.extension;class MediaFixture {
 String id="123_4",author="4",name="creator",code="Short_code",url="https://video.cdninstagram.com/selected.mp4?sig=keep%2Bexact";boolean reel=true;
}''',
'com/feurstagram/extension/Block.java':'''package com.feurstagram.extension;class Block {static boolean isReelMedia(Object m){return m instanceof MediaFixture&&((MediaFixture)m).reel;}}''',
'com/feurstagram/extension/NativePostInfo.java':'''package com.feurstagram.extension;class NativePostInfo {
 static String authorId(Object m){return ((MediaFixture)m).author;}static String authorName(Object m){return ((MediaFixture)m).name;}static String shortcode(Object m){return ((MediaFixture)m).code;}
}''',
'com/feurstagram/extension/SharedReelLoader.java':'''package com.feurstagram.extension;class SharedReelLoader {
 static int loads;static Object session;static android.content.Context context;static String selected;
 static String nativeMediaId(Object m){return ((MediaFixture)m).id;}
 static void open(android.content.Context c,Object s,String id,String code){loads++;context=c;session=s;selected=id;}
}''',
'com/feurstagram/extension/ReelSocialController.java':'''package com.feurstagram.extension;class ReelSocialController {
 static boolean ready=true;static int creates;static ReelSocialController create(Object s,Object m,String id){creates++;return ready?new ReelSocialController():null;}
}''',
'com/feurstagram/extension/SingleReelActivity.java':'''package com.feurstagram.extension;class SingleReelActivity extends android.app.Activity {
 static final String EXTRA_SOURCE="source",EXTRA_AUTHOR="author",EXTRA_CODE="code",EXTRA_HANDOFF="handoff",EXTRA_LOOKUP="lookup";
 final android.app.Activity origin;int presents,binds;String source,author,code;SingleReelActivity(android.app.Activity origin){this.origin=origin;app=origin.app;intent=origin.intent;}
 android.app.Activity socialOrigin(){return origin;}boolean socialForeground(){return !paused&&!destroyed;}
 void bindSocial(ReelSocialController c){binds++;}void presentSource(String s){presentSource(s,null,null);}void presentSource(String s,String a,String c){presents++;source=s;author=a;code=c;}
}''',
'com/feurstagram/extension/PlayerHarness.java':r'''package com.feurstagram.extension;import android.app.Activity;
public class PlayerHarness {
 static int urlReads;static String url(Object m){urlReads++;return ((MediaFixture)m).url;}
 static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
 static SingleReelActivity viewer(Activity origin){return new SingleReelActivity(origin);}
 static void denied(SingleReelActivity v,Object session,MediaFixture m,String selected,String why){int reads=urlReads,presents=v.presents;check(!SingleReelPlayer.openSelected(v,session,m,selected),why);check(reads==urlReads&&presents==v.presents,"rejected identity read/opened private media");}
 public static void main(String[] args){switch(args[0]){
 case "selected":{
  Activity origin=new Activity();SingleReelActivity v=viewer(origin);MediaFixture m=new MediaFixture();
  check(SingleReelPlayer.openSelected(v,origin.session,m,"123"),"selected media rejected");check(m.url.equals(v.source)&&v.binds==1&&"creator".equals(v.author)&&"Short_code".equals(v.code),"selected metadata/source changed");
  denied(v,origin.session,m,"999","other media selected");denied(v,origin.session,m,"123_9","other author selected");
  m.author="9";denied(v,origin.session,m,"123","cache raw ID and author conflict");m.author="4";
  m.reel=false;denied(v,origin.session,m,"123","ordinary post consumed as Reel");m.reel=true;
  Object original=origin.session;origin.session=new Activity.Session("100");denied(v,original,m,"123","same-owner replacement session accepted");origin.session=original;
  ((Activity.Session)original).ended=true;denied(v,original,m,"123","ended session accepted");((Activity.Session)original).ended=false;
  v.paused=true;denied(v,original,m,"123","background player accepted");v.paused=false;
  int count=v.presents;ReelSocialController.ready=false;check(!SingleReelPlayer.openSelected(v,original,m,"123")&&count==v.presents,"failed social ownership still played private URL");ReelSocialController.ready=true;
  m.url="https://example.test/private.mp4";check(SingleReelPlayer.openSelected(v,original,m,"123")&&v.source==null,"non-CDN URL accepted");break;
 }
 case "cache":{
  Activity origin=new Activity();MediaFixture m=new MediaFixture();check(SingleReelPlayer.open(origin,m),"known Reel must be consumed");
  check(SharedReelLoader.loads==1&&SharedReelLoader.context==origin&&SharedReelLoader.session==origin.session&&"123_4".equals(SharedReelLoader.selected),"cached click did not resolve exact ID in origin session");
  check(urlReads==0&&origin.launches==0,"cached private CDN URL bypassed authenticated lookup");
  check(SingleReelPlayer.open(new android.content.Context(),m)&&SharedReelLoader.loads==1,"unowned Context adopted latest Activity");
  m.reel=false;check(!SingleReelPlayer.open(origin,m)&&SharedReelLoader.loads==1,"ordinary post intercepted");break;
 }
 case "launch":{
  Activity origin=new Activity();origin.focus=false;SingleReelPlayer.launch(origin,"https://video.cdninstagram.com/clip.mp4");check(origin.launches==0&&origin.app.callbacks.isEmpty(),"unfocused source launched");origin.focus=true;
  origin.session=null;SingleReelPlayer.launch(origin,null);check(origin.launches==0&&origin.app.callbacks.isEmpty(),"missing owner retained handoff");
  origin.session=new Activity.Session("100");SingleReelPlayer.launch(origin,null);check(origin.launches==1&&origin.app.callbacks.size()==1,"owned source did not launch");
  SingleReelActivity v=viewer(origin);SingleReelPlayer.created(v);long token=origin.intent.getLongExtra(SingleReelActivity.EXTRA_HANDOFF,-1);SingleReelHandoff h=SingleReelHandoff.find(token);check(h!=null&&h.validIdentity(),"launch lost live identity");h.close();SingleReelPlayer.destroyed(v);check(origin.app.callbacks.isEmpty(),"closed player leaked observer");break;
 }
 default:throw new AssertionError(args[0]);}}
}''',
}

class SingleReelPlayerTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.tmp=tempfile.TemporaryDirectory();folder=Path(cls.tmp.name)
  player=(SOURCE/'SingleReelPlayer.java').read_text()
  original='public static String mediaVideoUrl(Object media) { return null; }'
  if player.count(original)!=1:raise AssertionError('Review changed native URL bridge')
  player=player.replace(original,'public static String mediaVideoUrl(Object media) { return PlayerHarness.url(media); }')
  paths=[]
  for name,body in {**STUBS,'com/feurstagram/extension/SingleReelPlayer.java':player}.items():
   path=folder/name;path.parent.mkdir(parents=True,exist_ok=True);path.write_text(body);paths.append(str(path))
  paths += [str(SOURCE/n) for n in ('SingleReelHandoff.java','SingleReelSource.java','SharedReelRequestGate.java','RequestPolicy.java','FeedMuteRules.java','FeedPostKey.java','ReelDetails.java')]
  subprocess.run(['javac','-encoding','UTF-8','-d',cls.tmp.name,*paths],check=True)
 @classmethod
 def tearDownClass(cls):cls.tmp.cleanup()
 def run_case(self,mode):subprocess.run(['java','-cp',self.tmp.name,'com.feurstagram.extension.PlayerHarness',mode],check=True)
 def test_exact_session_selected_media_and_author_before_private_url(self):self.run_case('selected')
 def test_cached_media_requires_new_owned_lookup(self):self.run_case('cache')
 def test_launch_requires_focused_source_and_live_session(self):self.run_case('launch')

if __name__=='__main__':unittest.main()
