"""Window observer callbacks are asynchronous, deduplicated and outside native lock."""
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT=Path(__file__).resolve().parents[1]
SRC=ROOT/"extensions/extension/src/main/java/com/feurstagram/extension"
STUBS={
"android/os/Looper.java":"package android.os; public final class Looper {public static Looper getMainLooper(){return new Looper();}}",
"android/os/Handler.java":r'''package android.os;
import java.util.ArrayDeque;
public class Handler {
 private static final ArrayDeque<Runnable> queue=new ArrayDeque<>();
 public Handler(Looper l){}
 public boolean post(Runnable r){queue.add(r);return true;}
 public static void drain(){int limit=100;while(!queue.isEmpty()){if(--limit==0)throw new AssertionError("loop");queue.remove().run();}}
}''',
"android/view/View.java":"package android.view; public class View {}",
"android/view/WindowManagerGlobal.java":r'''package android.view;
import java.util.ArrayList;
public class WindowManagerGlobal {
 private static final WindowManagerGlobal INSTANCE=new WindowManagerGlobal();
 private final Object mLock=new Object();
 private ArrayList<View> mViews=new ArrayList<>();
 public static WindowManagerGlobal getInstance(){return INSTANCE;}
 public void add(View v){synchronized(mLock){mViews.add(v);}}
 public void remove(View v){synchronized(mLock){mViews.remove(v);}}
 public boolean locked(){return Thread.holdsLock(mLock);}
 public boolean has(View v){synchronized(mLock){return mViews.contains(v);}}
 public void addAt(int i,View v){synchronized(mLock){mViews.add(i,v);}}
}''',
"WindowHarness.java":r'''package com.feurstagram.extension;
import android.os.Handler;
import android.view.*;
import java.util.*;
public class WindowHarness {
 static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
 public static void main(String[] args){
  WindowManagerGlobal manager=WindowManagerGlobal.getInstance();
  View first=new View(),second=new View(),removed=new View(),nested=new View(),indexed=new View();
  manager.add(first);
  List<View> seen=new ArrayList<>(),other=new ArrayList<>();
  Windows.add(v->{check(!manager.locked(),"callback under manager lock");check(manager.has(v),"not registered");
   seen.add(v);if(v==second)manager.add(nested);});
  check(seen.isEmpty(),"registration must queue");
  Handler.drain();check(seen.equals(List.of(first)),"existing view");
  Windows.add(v->{throw new IllegalStateException("fixture");});
  Windows.add(other::add);
  manager.add(second);manager.add(removed);manager.remove(removed);manager.addAt(0,indexed);
  check(seen.size()==1,"callback executed inline");
  Handler.drain();
  check(seen.size()==4&&seen.containsAll(List.of(first,second,nested,indexed))&&!seen.contains(removed),"new windows delivered once");
  check(other.size()==4&&other.containsAll(seen),"broken listener or duplicate delivery");
  check("java_crash".equals(ExitReasonSummary.label(4))&&"native_crash".equals(ExitReasonSummary.label(5))
       &&"anr".equals(ExitReasonSummary.label(6))&&"low_memory".equals(ExitReasonSummary.label(3))
       &&"unrecognized".equals(ExitReasonSummary.label(99)),"exit reason classification");
 }
}'''
}
class StabilityTests(unittest.TestCase):
 def test_windows_and_exit_reason(self):
  with tempfile.TemporaryDirectory() as tmp:
   root=Path(tmp);paths=[]
   for name,content in STUBS.items():
    p=root/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(content,encoding="utf-8");paths.append(p)
   subprocess.run(["javac","-encoding","UTF-8","-d",tmp,*map(str,[*paths,SRC/"Windows.java",SRC/"ExitReasonSummary.java"])],check=True)
   subprocess.run(["java","-cp",tmp,"com.feurstagram.extension.WindowHarness"],check=True)
