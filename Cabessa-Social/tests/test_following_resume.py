"""Real loader resume lifecycle with Android/session doubles; no UI or native HTTP."""
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "extensions/extension/src/main/java/com/feurstagram/extension"
STUBS = {
    "android/os/Bundle.java": "package android.os; public class Bundle {}",
    "android/os/Looper.java": "package android.os; public class Looper {public static Looper getMainLooper(){return new Looper();}}",
    "android/os/Handler.java": """package android.os;
public class Handler {
 public static final java.util.List<Runnable> delayed=new java.util.ArrayList<>();
 public Handler(Looper looper){}
 public boolean post(Runnable task){task.run();return true;}
 public boolean postDelayed(Runnable task,long delay){delayed.add(task);return true;}
 public void removeCallbacks(Runnable task){delayed.remove(task);}
 public void removeCallbacksAndMessages(Object ignored){delayed.clear();}
}""",
    "android/app/Activity.java": """package android.app;
public class Activity {
 private final Application app=new Application();
 public Application getApplication(){return app;}
 public boolean isFinishing(){return false;}
 public boolean isDestroyed(){return false;}
}""",
    "android/app/Application.java": """package android.app;
public class Application {
 public final java.util.List<ActivityLifecycleCallbacks> callbacks=new java.util.ArrayList<>();
 public void registerActivityLifecycleCallbacks(ActivityLifecycleCallbacks c){callbacks.add(c);}
 public void unregisterActivityLifecycleCallbacks(ActivityLifecycleCallbacks c){callbacks.remove(c);}
 public void resume(Activity activity){for(ActivityLifecycleCallbacks c:new java.util.ArrayList<>(callbacks))c.onActivityResumed(activity);}
 public interface ActivityLifecycleCallbacks {
  void onActivityCreated(Activity a,android.os.Bundle b);void onActivityStarted(Activity a);
  void onActivityResumed(Activity a);void onActivityPaused(Activity a);void onActivityStopped(Activity a);
  void onActivitySaveInstanceState(Activity a,android.os.Bundle b);void onActivityDestroyed(Activity a);
 }
}""",
    "com/feurstagram/extension/FollowingNative.java": """package com.feurstagram.extension;
public class FollowingNative {
 static Object active=new Object();static String owner="7";static int requests,cancels;
 public static Object session(android.app.Activity activity){return active;}
 public static String owner(Object session){return session==active?owner:null;}
 public static Object fetch(Object session,String path,String cursor,FollowingCallback callback){
  if(session!=active||!path.equals("friendships/7/following/"))throw new AssertionError("wrong request owner");
  requests++;return new Object();
 }
 public static void cancel(Object request){cancels++;}
 public static java.util.List<?> users(Object response){return null;}
 public static String cursor(Object response){return null;}
 public static String id(Object user){return null;}
 public static String username(Object user){return null;}
}""",
    "com/feurstagram/extension/FollowingResumeHarness.java": """package com.feurstagram.extension;
import android.app.Activity;
import android.os.Handler;
public class FollowingResumeHarness {
 static void check(boolean condition,String message){if(!condition)throw new AssertionError(message);}
 public static void main(String[] ignored){
  Activity host=new Activity(),other=new Activity();
  Object original=FollowingNative.active;
  int[] renders={0},visible={-1};boolean[] current={false};
  FollowingAccountLoader[] ref=new FollowingAccountLoader[1];
  ref[0]=new FollowingAccountLoader(host,()->{
   renders[0]++;current[0]=ref[0].current();
   // The screen only exposes its cached directory when current() is still true.
   visible[0]=current[0]?ref[0].directory.size():0;
  });
  FollowingAccountLoader loader=ref[0];
  check(loader.directory.append(null,java.util.List.of(new FollowingDirectory.Account("12","friend")),"page-2",true),"fixture page");
  host.getApplication().resume(other);
  check(renders[0]==0,"unrelated resume rendered owner screen");
  host.getApplication().resume(host);
  check(renders[0]==1&&current[0]&&visible[0]==1,"matching resume did not refresh screen");
  check(FollowingNative.requests==0&&Handler.delayed.isEmpty(),"resume started loading");
  loader.start();
  check(FollowingNative.requests==1&&loader.running(),"explicit loading did not start");
  loader.onActivityPaused(host);
  check(!loader.running()&&FollowingNative.cancels==1&&Handler.delayed.isEmpty(),"pause failed to stop pending load");
  int before=renders[0];
  FollowingNative.active=new Object();FollowingNative.owner="99";
  host.getApplication().resume(host);
  check(renders[0]==before+1&&!current[0]&&visible[0]==0,"account switch left old rows visible on resume");
  check(FollowingNative.requests==1&&!loader.running()&&Handler.delayed.isEmpty(),"resume refetched or scheduled background work");
  host.getApplication().resume(other);
  check(renders[0]==before+1,"unrelated resumed activity refreshed stale screen");
  FollowingNative.active=original;FollowingNative.owner="7";
  host.getApplication().resume(host);
  check(current[0]&&visible[0]==1&&FollowingNative.requests==1,"returning to original session lost cached state or refetched");
  loader.close();before=renders[0];
  check(host.getApplication().callbacks.isEmpty(),"close leaked lifecycle callback");
  loader.onActivityResumed(host);
  host.getApplication().resume(host);
  check(renders[0]==before&&FollowingNative.requests==1&&Handler.delayed.isEmpty(),"closed loader reacted to resume");
  System.out.println("Following resume: owner visibility refreshed, unrelated/closed ignored, no automatic fetch: OK");
 }
}""",
}


class FollowingResumeTests(unittest.TestCase):
    def test_resume_refreshes_account_visibility_without_loading(self):
        with tempfile.TemporaryDirectory() as directory:
            files = []
            for relative, source in STUBS.items():
                path = Path(directory) / relative
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(source, encoding="utf-8")
                files.append(path)
            files += [SOURCE / name for name in (
                "FeedMuteRules.java", "FollowingDirectory.java", "FollowingPageNative.java",
                "FollowingCallback.java", "FollowingAccountLoader.java",
            )]
            subprocess.run(["javac", "-encoding", "UTF-8", "-d", directory, *map(str, files)], check=True)
            subprocess.run(["java", "-cp", directory, "com.feurstagram.extension.FollowingResumeHarness"], check=True)


if __name__ == "__main__":
    unittest.main()
