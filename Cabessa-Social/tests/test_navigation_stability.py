"""Lifecycle guard and asynchronous navigation regression tests with deterministic Java doubles."""
import subprocess
import tempfile
import unittest
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
SRC=ROOT/"extensions/extension/src/main/java/com/feurstagram/extension"
STUBS={
"android/app/Activity.java":"""package android.app; public class Activity {public boolean finishing,destroyed; public boolean isFinishing(){return finishing;} public boolean isDestroyed(){return destroyed;}}""",
"android/content/Context.java":"package android.content; public class Context {}",
"android/content/res/Resources.java":"""package android.content.res; public class Resources {public String getResourceEntryName(int id){if(id==4)return "creation_tab";if(id<1)throw new IllegalArgumentException();return "tab_"+id;}}""",
"android/view/ViewTreeObserver.java":r'''package android.view;
import java.util.*;
public class ViewTreeObserver {
 public interface OnGlobalLayoutListener{void onGlobalLayout();}
 public interface OnScrollChangedListener{void onScrollChanged();}
 public final List<OnGlobalLayoutListener> layouts=new ArrayList<>();
 public final List<OnScrollChangedListener> scrolls=new ArrayList<>();
 public boolean isAlive(){return true;}
 public void addOnGlobalLayoutListener(OnGlobalLayoutListener l){layouts.add(l);}
 public void removeOnGlobalLayoutListener(OnGlobalLayoutListener l){layouts.remove(l);}
 public void addOnScrollChangedListener(OnScrollChangedListener l){scrolls.add(l);}
 public void removeOnScrollChangedListener(OnScrollChangedListener l){scrolls.remove(l);}
 public void layout(){for(var l:new ArrayList<>(layouts))l.onGlobalLayout();}
 public void scroll(){for(var l:new ArrayList<>(scrolls))l.onScrollChanged();}
}''',
"android/view/View.java":r'''package android.view;
import java.util.*;
public class View {
 public static final int NO_ID=-1,VISIBLE=0,GONE=8;
 public boolean attached=true,selected,enabled=true;public int visibility=VISIBLE,id=1,clicks;
 public View root=this,found;
 public final ViewTreeObserver observer=new ViewTreeObserver();
 private final List<OnAttachStateChangeListener> listeners=new ArrayList<>();
 public interface OnAttachStateChangeListener{void onViewAttachedToWindow(View v);void onViewDetachedFromWindow(View v);}
 static final class Work {final Runnable run;final long due;Work(Runnable r,long d){run=r;due=d;}}
 public static final List<Work> queued=new ArrayList<>();public static long clock;
 public android.content.Context getContext(){return new android.content.Context();}
 public android.content.res.Resources getResources(){return new android.content.res.Resources();}
 public View getRootView(){return root;}
 public View findViewById(int id){return found;}
 public boolean isAttachedToWindow(){return attached;}public boolean isSelected(){return selected;}
 public boolean isEnabled(){return enabled;}public int getVisibility(){return visibility;}
 public int getId(){return id;}public ViewTreeObserver getViewTreeObserver(){return observer;}
 public void addOnAttachStateChangeListener(OnAttachStateChangeListener l){listeners.add(l);}
 public void removeOnAttachStateChangeListener(OnAttachStateChangeListener l){listeners.remove(l);}
 public boolean postDelayed(Runnable r,long d){queued.add(new Work(r,clock+d));return true;}
 public void removeCallbacks(Runnable r){queued.removeIf(x->x.run==r);}
 public boolean performClick(){clicks++;return true;}
 public void detach(){attached=false;for(var l:new ArrayList<>(listeners))l.onViewDetachedFromWindow(this);}
 public static void drain(){int max=100;while(!queued.isEmpty()){
  if(--max==0)throw new AssertionError("unbounded callbacks");
  queued.sort(Comparator.comparingLong(w->w.due));Work work=queued.remove(0);clock=work.due;work.run.run();
 }}
}''',
"android/view/ViewGroup.java":r'''package android.view;
public class ViewGroup extends View {public final java.util.List<View> children=new java.util.ArrayList<>();public int getChildCount(){return children.size();}public View getChildAt(int i){return i>=0&&i<children.size()?children.get(i):null;}}''',
"androidx/fragment/app/Fragment.java":r'''package androidx.fragment.app;
public class Fragment { public boolean added=true,broken;public android.app.Activity host=new android.app.Activity();public android.view.View view=new android.view.View();public boolean isAdded(){if(broken)throw new IllegalStateException();return added;}public android.app.Activity getActivity(){return host;}public android.view.View getView(){return view;}}''',
"Hiders.java":r'''package com.feurstagram.extension;
import android.view.*;import android.content.Context;
class Hiders {static ViewGroup bar;static int resolveId(Context c,String key){return 1;}static ViewGroup tabBar(View v){return bar;}}''',
"NavigationHarness.java":r'''package com.feurstagram.extension;
import android.view.*;
import androidx.fragment.app.Fragment;
public class NavigationHarness {
 static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
 static final class Controller {Fragment owner=new Fragment();}
 static final class Ambiguous {Fragment first=new Fragment(),second=new Fragment();}
 public static final class Pager extends View {int state=0,jumps;boolean throwsOnJump,throwsOnState;public int getScrollState(){if(throwsOnState)throw new IllegalStateException();return state;}public void setCurrentItem(int target){jumps++;if(throwsOnJump)throw new IllegalStateException();}}
 static class Fixture {
  final ViewGroup root=new ViewGroup(),bar=new ViewGroup();
  final Pager pager=new Pager();final View hidden=new View(),next=new View(){@Override public boolean performClick(){hidden.selected=false;selected=true;return super.performClick();}},create=new View();
  Fixture(){
   View.queued.clear();View.clock=0;bar.root=root;pager.root=root;root.found=pager;hidden.id=1;hidden.selected=true;hidden.visibility=View.GONE;next.id=2;create.id=4;
   bar.children.add(hidden);bar.children.add(create);bar.children.add(next);Hiders.bar=bar;
   HiddenTabSwipeSkipper.install(root);root.observer.layout();
   check(pager.observer.scrolls.size()==1,"installed once");
  }
  void scroll(){pager.observer.scroll();}
 }
 static void tray(){
  Controller c=new Controller();check(TrayLifecycleGuard.attached(c),"live controller");
  c.owner.added=false;check(!TrayLifecycleGuard.attached(c),"detached fragment");
  c.owner.added=true;c.owner.view=null;check(!TrayLifecycleGuard.attached(c),"destroyed view");
  c.owner.view=new View();c.owner.host.destroyed=true;check(!TrayLifecycleGuard.attached(c),"destroyed host");
  c.owner.host.destroyed=false;c.owner.broken=true;check(!TrayLifecycleGuard.attached(c),"failed reflection is not attached");
  c.owner=null;check(!TrayLifecycleGuard.attached(c),"null owner");
  check(!TrayLifecycleGuard.attached(new Ambiguous())&&!TrayLifecycleGuard.attached(new Object())&&!TrayLifecycleGuard.attached(null),"unknown ownership");
 }
 static void nav(){
  Fixture f=new Fixture();f.scroll();f.pager.detach();View.drain();check(f.pager.jumps==0&&f.next.clicks==0&&f.pager.observer.scrolls.isEmpty(),"detached pager work revoked");
  f=new Fixture();f.scroll();View replacement=new View();replacement.id=3;f.bar.children.set(2,replacement);View.drain();check(f.pager.jumps==0&&replacement.clicks==0,"replaced target not reused");
  f=new Fixture();f.scroll();f.hidden.selected=false;f.next.selected=true;View.drain();check(f.pager.jumps==0&&f.next.clicks==0,"already reached live page");
  f=new Fixture();f.pager.throwsOnJump=true;f.scroll();View.drain();check(f.pager.jumps>=1&&f.next.clicks==1&&f.create.clicks==0,"one fallback to the exact real page");
  f=new Fixture();f.pager.throwsOnState=true;f.scroll();View.drain();check(f.pager.jumps==0&&f.next.clicks==0,"unknown state never retargets");
  f=new Fixture();f.scroll();f.pager.throwsOnState=true;View.drain();check(f.pager.jumps==0&&f.next.clicks==0,"state failure between scheduling and dispatch");
  f=new Fixture();f.root.observer.layout();f.root.observer.layout();check(f.pager.observer.scrolls.size()==1,"repeat layout does not stack listeners");
  f=new Fixture();f.scroll();f.pager.state=1;View.drain();check(f.pager.jumps==0&&f.next.clicks==0,"finger down prevents retarget");
  f=new Fixture();f.pager.throwsOnJump=true;f.pager.state=2;f.scroll();View.drain();check(f.next.clicks==0,"bounded settling never forces click while moving");
 }
 public static void main(String[] args){if(args[0].equals("tray"))tray();else nav();}
}'''
}
class NavigationStabilityTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.tmp=tempfile.TemporaryDirectory();root=Path(cls.tmp.name);paths=[]
  for name,body in STUBS.items():
   p=root/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(body,encoding="utf-8");paths.append(p)
  subprocess.run(["javac","-encoding","UTF-8","-d",cls.tmp.name,*map(str,[*paths,SRC/"TrayLifecycleGuard.java",SRC/"HiddenTabSwipeSkipper.java"])],check=True)
 @classmethod
 def tearDownClass(cls):cls.tmp.cleanup()
 def case(self,name):subprocess.run(["java","-cp",self.tmp.name,"com.feurstagram.extension.NavigationHarness",name],check=True)
 def test_tray_requires_live_fragment_and_activity(self):self.case("tray")
 def test_stale_swipe_and_bounded_fallback(self):self.case("nav")
