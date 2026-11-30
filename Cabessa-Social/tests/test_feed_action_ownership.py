"""Real Activities/FeedPostActions ownership and delayed callback behavior.

Android UI and native/storage boundaries are deterministic doubles. Only the
three empty FeedPostActions native bridges are substituted in a temporary copy;
its offer/current/valid and callback bodies execute unchanged. No native action
or local user preference is sent or written by this harness.
"""
import subprocess
import tempfile
import unittest
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
SOURCE=ROOT/'extensions/extension/src/main/java/com/feurstagram/extension'
STUBS={
 'android/os/Bundle.java':'package android.os;public class Bundle{}',
 'android/os/IBinder.java':'package android.os;public interface IBinder{}',
 'android/os/Looper.java':'''package android.os;public class Looper {static final Looper MAIN=new Looper();public static boolean main=true;public static Looper myLooper(){return main?MAIN:null;}public static Looper getMainLooper(){return MAIN;}}''',
 'android/content/Context.java':'''package android.content;public class Context {private final android.content.res.Resources resources=new android.content.res.Resources();public android.content.res.Resources getResources(){return resources;}}''',
 'android/content/ContextWrapper.java':'''package android.content;public class ContextWrapper extends Context {public Context base;public ContextWrapper(Context c){base=c;}public Context getBaseContext(){return base;}}''',
 'android/content/res/Configuration.java':'package android.content.res;public class Configuration {public int getLayoutDirection(){return 0;}}',
 'android/content/res/Resources.java':'''package android.content.res;public class Resources {public static class Metrics {public int widthPixels=400;}public Configuration getConfiguration(){return new Configuration();}public Metrics getDisplayMetrics(){return new Metrics();}}''',
 'android/app/Application.java':'''package android.app;public class Application extends android.content.Context {
 public final java.util.List<ActivityLifecycleCallbacks> callbacks=new java.util.ArrayList<>();
 public void registerActivityLifecycleCallbacks(ActivityLifecycleCallbacks c){callbacks.add(c);}
 public interface ActivityLifecycleCallbacks {void onActivityCreated(Activity a,android.os.Bundle b);void onActivityStarted(Activity a);void onActivityResumed(Activity a);void onActivityPaused(Activity a);void onActivityStopped(Activity a);void onActivitySaveInstanceState(Activity a,android.os.Bundle b);void onActivityDestroyed(Activity a);}
}''',
 'android/app/Activity.java':'''package android.app;public class Activity extends android.content.Context {
 public static final Application APP=new Application();public final android.view.Window window=new android.view.Window(this);public boolean finishing,destroyed;
 public Application getApplication(){return APP;}public android.view.Window getWindow(){return window;}public boolean isFinishing(){return finishing;}public boolean isDestroyed(){return destroyed;}
}''',
 'android/view/View.java':'''package android.view;public class View {
 public static final int TEXT_DIRECTION_LTR=3;protected final android.content.Context context;public android.os.IBinder token,appToken;public boolean attached=true;
 public View(android.content.Context c){context=c;}public android.content.Context getContext(){return context;}public android.os.IBinder getWindowToken(){return token;}public android.os.IBinder getApplicationWindowToken(){return appToken;}public boolean isAttachedToWindow(){return attached;}
 public void setPadding(int a,int b,int c,int d){}public void setLayoutDirection(int d){}public void setTextDirection(int d){}public void setBackground(Object b){}
 public interface OnClickListener {void onClick(View v);}public OnClickListener listener;public void setOnClickListener(OnClickListener l){listener=l;}public boolean performClick(){if(listener==null)return false;listener.onClick(this);return true;}
 public static final java.util.List<Runnable> posted=new java.util.ArrayList<>();public boolean post(Runnable r){posted.add(r);return true;}public static void drain(){while(!posted.isEmpty())posted.remove(0).run();}
}''',
 'android/view/ViewGroup.java':'''package android.view;public class ViewGroup extends View {public final java.util.List<View> children=new java.util.ArrayList<>();public ViewGroup(android.content.Context c){super(c);}public void addView(View v){children.add(v);}public void addView(View v,LayoutParams p){children.add(v);}public static class LayoutParams {public static final int MATCH_PARENT=-1,WRAP_CONTENT=-2;public LayoutParams(int a,int b){}}}''',
 'android/view/Window.java':'''package android.view;public class Window {public static final int FEATURE_NO_TITLE=1;public final View decor;public Window(android.content.Context c){decor=new View(c);decor.token=new android.os.IBinder(){};}public View getDecorView(){return decor;}public void setBackgroundDrawable(Object d){}public void setLayout(int w,int h){}}''',
 'android/app/Dialog.java':'''package android.app;public class Dialog {public static final java.util.List<Dialog> created=new java.util.ArrayList<>();public final Activity activity;public android.view.View content;public boolean showing;final android.view.Window window;public Dialog(Activity a){activity=a;window=new android.view.Window(a);created.add(this);}public void requestWindowFeature(int f){}public void setContentView(android.view.View v){content=v;}public void setCanceledOnTouchOutside(boolean b){}public void show(){showing=true;}public boolean isShowing(){return showing;}public void dismiss(){showing=false;}public android.view.Window getWindow(){return window;}}''',
 'android/graphics/Color.java':'package android.graphics;public class Color {public static final int TRANSPARENT=0;}',
 'android/graphics/drawable/ColorDrawable.java':'package android.graphics.drawable;public class ColorDrawable {public ColorDrawable(int c){}}',
 'android/widget/LinearLayout.java':'''package android.widget;public class LinearLayout extends android.view.ViewGroup {public static final int VERTICAL=1;public LinearLayout(android.content.Context c){super(c);}public void setOrientation(int o){}public static class LayoutParams extends android.view.ViewGroup.LayoutParams {public int topMargin;public LayoutParams(int a,int b){super(a,b);}}}''',
 'android/widget/TextView.java':'''package android.widget;public class TextView extends android.view.View {public String text;public TextView(android.content.Context c){super(c);}public void setText(String s){text=s;}}''',
 'android/widget/Button.java':'package android.widget;public class Button extends TextView {public Button(android.content.Context c){super(c);}}',
 'android/widget/ScrollView.java':'package android.widget;public class ScrollView extends android.view.ViewGroup {public ScrollView(android.content.Context c){super(c);}public void setFillViewport(boolean b){}}',
 'android/widget/Toast.java':'package android.widget;public class Toast {public static final int LENGTH_SHORT=0;public static Toast makeText(android.content.Context c,String s,int n){return new Toast();}public void show(){}}',
 'com/feurstagram/extension/FollowingNative.java':'''package com.feurstagram.extension;public class FollowingNative {static final java.util.Map<android.app.Activity,Session> sessions=new java.util.IdentityHashMap<>();static class Session {String owner;Session(String o){owner=o;}}public static Object session(android.app.Activity a){return sessions.get(a);}public static String owner(Object s){return s instanceof Session?((Session)s).owner:null;}}''',
 'com/feurstagram/extension/NativePostInfo.java':'''package com.feurstagram.extension;public class NativePostInfo {static class Media {String id="100",author="9",name="alice";boolean reel;}public static String authorId(Object m){return ((Media)m).author;}public static String authorName(Object m){return ((Media)m).name;}public static String mediaId(Object m){return ((Media)m).id;}}''',
 'com/feurstagram/extension/Block.java':'package com.feurstagram.extension;public class Block {static boolean isReelMedia(Object m){return ((NativePostInfo.Media)m).reel;}}',
 'com/feurstagram/extension/FeedPostState.java':'''package com.feurstagram.extension;public class FeedPostState {static int writes;static boolean valid=true;static class Snapshot {boolean valid=FeedPostState.valid;java.util.Set<String> viewed=new java.util.HashSet<>();}static Snapshot snapshot(android.app.Activity a,String owner){return new Snapshot();}static boolean mark(android.app.Activity a,String owner,String key,boolean value){writes++;return true;}}''',
 'com/feurstagram/extension/ScopedFeedMutes.java':'''package com.feurstagram.extension;public class ScopedFeedMutes {static int writes;static java.util.Map<String,String> hidden(android.app.Activity a,String owner){return java.util.Collections.emptyMap();}static boolean set(android.app.Activity a,String owner,String author,String name,boolean value){writes++;return true;}}''',
 'com/feurstagram/extension/CabessaUi.java':'''package com.feurstagram.extension;public class CabessaUi {static class Palette {int surface;}static Palette colors(android.content.Context c){return new Palette();}static int dp(android.content.Context c,int n){return n;}static Object rounded(android.content.Context c,int v,int n){return null;}static android.widget.Button primaryButton(android.content.Context c,String text){android.widget.Button b=new android.widget.Button(c);b.setText(text);return b;}static android.widget.Button secondaryButton(android.content.Context c,String t){return primaryButton(c,t);}static android.widget.Button textButton(android.content.Context c,String t){return primaryButton(c,t);}}''',
 'com/feurstagram/extension/Settings.java':'''package com.feurstagram.extension;public class Settings {static void titleLarge(android.widget.TextView t){}static void body(android.widget.TextView t){}static String label(android.app.Activity a,String en,String he){return en;}}''',
 'com/feurstagram/extension/ActionBoundary.java':'''package com.feurstagram.extension;final class ActionBoundary {static class Delegate {Object session;String owner;Delegate(Object s,String o){session=s;owner=o;}}static int calls;static Object lastMedia,lastRow,lastDelegate;static int lastPosition;static android.view.View lastView;static Object session(Object d){return ((Delegate)d).session;}static String owner(Object d){return ((Delegate)d).owner;}static void options(Object d,android.view.View v,Object m,Object r,int p){calls++;lastMedia=m;lastRow=r;lastDelegate=d;lastView=v;lastPosition=p;}}''',
 'com/feurstagram/extension/FeedActionHarness.java':r'''package com.feurstagram.extension;
import android.app.*;import android.content.*;import android.view.*;import android.widget.*;
public class FeedActionHarness {
 static void check(boolean c,String m){if(!c)throw new AssertionError(m);}
 static class Case {
  final Activity host=new Activity();final FollowingNative.Session session=new FollowingNative.Session("7");
  final ActionBoundary.Delegate delegate=new ActionBoundary.Delegate(session,"7");final NativePostInfo.Media media=new NativePostInfo.Media();final Object row=new Object();final View view=new View(new ContextWrapper(host));
  Case(){view.token=host.window.decor.token;FollowingNative.sessions.put(host,session);Activities.track(host);FeedDeliveryLedger.remember("7","100_9","9");}
  boolean offer(){return FeedPostActions.offer(delegate,view,media,row,17);}
 }
 static Dialog last(){return Dialog.created.get(Dialog.created.size()-1);}
 static Button button(View view,String name){
  if(view instanceof Button&&name.equals(((Button)view).text))return (Button)view;
  if(view instanceof ViewGroup)for(View child:((ViewGroup)view).children){Button found=button(child,name);if(found!=null)return found;}
  return null;
 }
 static void click(String text){Button b=button(last().content,text);check(b!=null,"missing action "+text);b.performClick();}
 static void strict(){
  Case c=new Case();Activity latest=new Activity();Activities.track(latest);
  check(Activities.latest()==latest&&Activities.forViewStrict(c.view)==c.host,"real context token lost to latest");
  View app=new View(new Context());app.appToken=c.host.window.decor.token;
  check(Activities.forViewStrict(app)==c.host,"tracked token owner not resolved");
  View unknown=new View(new Context());unknown.token=new android.os.IBinder(){};
  check(Activities.forViewStrict(unknown)==null,"strict used latest for unknown token");
  c.view.token=latest.window.decor.token;check(Activities.forViewStrict(c.view)==latest,"context incorrectly trumped real token");
  c.view.token=c.host.window.decor.token;c.view.attached=false;check(Activities.forViewStrict(c.view)==null,"detached view accepted");c.view.attached=true;
  c.host.finishing=true;check(Activities.forViewStrict(c.view)==null,"finishing owner accepted");c.host.finishing=false;
  c.host.destroyed=true;check(Activities.forViewStrict(c.view)==null,"destroyed owner accepted");
 }
 static void accepted(){
  Case c=new Case();Activity newer=new Activity();Activities.track(newer);
  check(c.offer()&&last().activity==c.host&&last().showing,"valid attached feed item rejected");
  click("Instagram options");check(ActionBoundary.calls==0&&View.posted.size()==1&&!last().showing,"native options ran synchronously");View.drain();
  check(ActionBoundary.calls==1&&ActionBoundary.lastMedia==c.media&&ActionBoundary.lastRow==c.row&&ActionBoundary.lastDelegate==c.delegate&&ActionBoundary.lastView==c.view&&ActionBoundary.lastPosition==17,"native callback changed selected identity");
  check(c.offer(),"second valid offer");click("Mark as viewed");check(FeedPostState.writes==1&&ScopedFeedMutes.writes==0,"mark did not save once");
  check(c.offer(),"third valid offer");click("Hide this account from feed");check(ScopedFeedMutes.writes==1,"hide did not save once");
 }
 static void initial(){
  Case c=new Case();c.view.token=new android.os.IBinder(){};check(!c.offer(),"unknown token opened");c.view.token=c.host.window.decor.token;
  c.delegate.session=new FollowingNative.Session("7");check(!c.offer(),"same-owner different delegate session opened");c.delegate.session=c.session;
  FollowingNative.sessions.put(c.host,new FollowingNative.Session("7"));check(!c.offer(),"same-owner different host session opened");FollowingNative.sessions.put(c.host,c.session);
  c.delegate.owner="8";check(!c.offer(),"delegate owner mismatch opened");c.delegate.owner="7";
  c.media.id="101";check(!c.offer(),"undelivered post opened");c.media.id="100";
  c.media.reel=true;check(!c.offer(),"Reel entered feed actions");c.media.reel=false;
  c.media.author="7";check(!c.offer(),"own post opened");c.media.author="9";
  android.os.Looper.main=false;check(!c.offer(),"background-thread dialog opened");android.os.Looper.main=true;
  FeedPostState.valid=false;check(!c.offer(),"invalid local snapshot opened");
 }
 static void stale(){
  for(int type=0;type<8;type++){
   Case c=new Case();check(c.offer(),"valid fixture");click("Instagram options");
   switch(type){
    case 0:c.delegate.session=new FollowingNative.Session("7");break;
    case 1:FollowingNative.sessions.put(c.host,new FollowingNative.Session("7"));break;
    case 2:c.media.id="101";break;case 3:c.media.author="8";break;
    case 4:c.media.reel=true;break;case 5:c.view.attached=false;break;
    case 6:c.view.token=new android.os.IBinder(){};break;case 7:c.session.owner=null;break;
   }
   View.drain();check(ActionBoundary.calls==0,"stale delayed native options escaped: "+type);
  }
  Case c=new Case();check(c.offer(),"mark fixture");FollowingNative.sessions.put(c.host,new FollowingNative.Session("7"));click("Mark as viewed");check(FeedPostState.writes==0,"stale mark wrote");
  Case hidden=new Case();check(hidden.offer(),"hide fixture");hidden.media.id="900";click("Hide this account from feed");check(ScopedFeedMutes.writes==0,"changed media hid account");
 }
 static void replacement(){
  Case first=new Case();check(first.offer(),"first sheet");Dialog old=last();
  Case next=new Case();next.session.owner="8";next.delegate.owner="8";next.media.name="new_account";FeedDeliveryLedger.remember("8","100_9","9");
  check(next.offer()&&!old.showing&&last()!=old&&last().activity==next.host&&last().showing,"old owner sheet blocked current sheet");
  click("Instagram options");View.drain();check(ActionBoundary.calls==1&&ActionBoundary.lastDelegate==next.delegate,"replacement retained old native callback");
 }
 public static void main(String[] args){switch(args[0]){case "strict":strict();break;case "accepted":accepted();break;case "initial":initial();break;case "stale":stale();break;case "replacement":replacement();break;default:throw new AssertionError();}}
}''',
}
class FeedActionOwnershipTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.temp=tempfile.TemporaryDirectory();cls.directory=cls.temp.name;files=[]
  for name,source in STUBS.items():
   p=Path(cls.directory)/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(source,encoding='utf-8');files.append(p)
  source=(SOURCE/'FeedPostActions.java').read_text()
  replacements={
   'public static String nativeOwner(Object delegate){return null;}':'public static String nativeOwner(Object delegate){return ActionBoundary.owner(delegate);}',
   'public static Object nativeSession(Object delegate){return null;}':'public static Object nativeSession(Object delegate){return ActionBoundary.session(delegate);}',
   'public static void nativeOptions(Object delegate,View view,Object media,Object row,int position){}':'public static void nativeOptions(Object delegate,View view,Object media,Object row,int position){ActionBoundary.options(delegate,view,media,row,position);}',
  }
  for old,new in replacements.items():
   if source.count(old)!=1:raise AssertionError('Native boundary changed: '+old)
   source=source.replace(old,new)
  p=Path(cls.directory)/'com/feurstagram/extension/FeedPostActions.java';p.write_text(source,encoding='utf-8');files.append(p)
  files += [SOURCE/name for name in ('Activities.java','FeedMuteRules.java','FeedPostKey.java','FeedDeliveryLedger.java')]
  subprocess.run(['javac','-encoding','UTF-8','-d',cls.directory,*map(str,files)],check=True)
 @classmethod
 def tearDownClass(cls):cls.temp.cleanup()
 def run_case(self,case):subprocess.run(['java','-cp',self.directory,'com.feurstagram.extension.FeedActionHarness',case],check=True)
 def test_actual_attached_window_owns_sensitive_actions(self):self.run_case('strict')
 def test_valid_native_options_preserve_selected_post_and_arguments(self):self.run_case('accepted')
 def test_initial_session_owner_delivery_guards(self):self.run_case('initial')
 def test_delayed_native_and_local_actions_reject_replacement(self):self.run_case('stale')
 def test_new_valid_sheet_replaces_stale_active_sheet(self):self.run_case('replacement')
if __name__=='__main__':unittest.main()
