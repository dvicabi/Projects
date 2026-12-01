"""The real onboarding decision store must survive failed Android-style commits.

The fake store changes memory before returning false or throwing, and persists
successful writes to disk so a second JVM observes only durable decisions.
"""
from pathlib import Path
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "extensions/extension/src/main/java/com/feurstagram/extension"
STUBS = {
    "android/content/SharedPreferences.java": """package android.content;
public interface SharedPreferences {
 int getInt(String key,int fallback);
 Editor edit();
 interface Editor {Editor putInt(String key,int value);boolean commit();}
}""",
    "android/content/Context.java": r"""package android.content;
import java.util.*;import java.nio.file.*;import java.io.*;
public class Context {
 public static final int MODE_PRIVATE=0;
 public int failCommits,throwCommits,commitCalls;public boolean failReads;
 private final Map<String,SharedPreferences> stores=new HashMap<>();
 public Context getApplicationContext(){return this;}
 public SharedPreferences getSharedPreferences(String file,int mode){
  return stores.computeIfAbsent(file,ignored->new Store(file));
 }
 private final class Store implements SharedPreferences {
  final Map<String,Integer> memory=new HashMap<>();final Path disk;
  Store(String file){disk=Path.of(System.getProperty("test.store"),file+".properties");
   if(Files.exists(disk))try(InputStream in=Files.newInputStream(disk)){
    Properties values=new Properties();values.load(in);
    for(String key:values.stringPropertyNames())memory.put(key,Integer.parseInt(values.getProperty(key)));
   }catch(IOException error){throw new IllegalStateException(error);}
  }
  public int getInt(String key,int fallback){if(failReads)throw new IllegalStateException("read");return memory.getOrDefault(key,fallback);}
  public Editor edit(){return new Editor(){
   final Map<String,Integer> pending=new HashMap<>();
   public Editor putInt(String key,int value){pending.put(key,value);return this;}
   public boolean commit(){commitCalls++;memory.putAll(pending);
    if(throwCommits>0){throwCommits--;throw new IllegalStateException("write");}
    if(failCommits>0){failCommits--;return false;}
    Properties values=new Properties();for(var entry:memory.entrySet())values.setProperty(entry.getKey(),Integer.toString(entry.getValue()));
    try{Files.createDirectories(disk.getParent());try(OutputStream out=Files.newOutputStream(disk)){values.store(out,"");}return true;}
    catch(IOException error){return false;}
   }
  };}
 }
}""",
    "com/feurstagram/extension/OnboardingHarness.java": r"""package com.feurstagram.extension;
import android.content.*;
public class OnboardingHarness {
 static final Context context=new Context();
 static void check(boolean actual,String message){if(!actual)throw new AssertionError(message);}
 static int read(){return OnboardingProgress.read(context);}
 static boolean save(int value){return OnboardingProgress.save(context,value);}
 public static void main(String[] args){switch(args[0]){
 case "unseen":
  check(read()==OnboardingProgress.UNSEEN,"fresh install is unseen");
  check(context.commitCalls==0,"reading does not mark offered or complete");
  check(!save(OnboardingProgress.UNSEEN)&&!save(1234),"no reset or unknown decision writes");
  check(context.commitCalls==0,"invalid decision leaves disk untouched");break;
 case "defer":
  check(save(OnboardingProgress.DEFERRED),"explicit later persists");
  check(read()==OnboardingProgress.DEFERRED,"later is distinct from complete");break;
 case "defer_restart":
  check(read()==OnboardingProgress.DEFERRED,"deferral survives process restart");
  check(save(OnboardingProgress.COMPLETE),"manual replay may complete deferred guide");break;
 case "complete_restart":
  check(read()==OnboardingProgress.COMPLETE,"completed decision survives restart");
  int count=context.commitCalls;
  check(save(OnboardingProgress.DEFERRED)&&read()==OnboardingProgress.COMPLETE,"replay deferral cannot undo completion");
  check(save(OnboardingProgress.COMPLETE)&&context.commitCalls==count,"idempotent completed guide");break;
 case "false_rollback":
  check(save(OnboardingProgress.DEFERRED),"initial saved deferral");context.failCommits=1;
  check(!save(OnboardingProgress.COMPLETE),"failed disk write reported as failure");
  check(read()==OnboardingProgress.DEFERRED,"failed write's new in-memory value rolled back");
  check(!OnboardingProgress.restartRequired(),"confirmed rollback allows retry");break;
 case "throw_rollback":
  context.throwCommits=1;
  check(!save(OnboardingProgress.COMPLETE),"throw after memory mutation reported as failure");
  check(read()==OnboardingProgress.UNSEEN,"exception does not falsely complete guide");
  check(save(OnboardingProgress.COMPLETE),"retry works after confirmed rollback");break;
 case "quarantine_false":
  check(save(OnboardingProgress.DEFERRED),"initial durable deferral");context.failCommits=2;
  check(!save(OnboardingProgress.COMPLETE),"both failing commits rejected");
  check(OnboardingProgress.restartRequired()&&read()==OnboardingProgress.INVALID,"ambiguous memory quarantined");
  int before=context.commitCalls;
  check(!save(OnboardingProgress.COMPLETE)&&!save(OnboardingProgress.DEFERRED),"no action can clear quarantine");
  check(context.commitCalls==before,"quarantine avoids further writes");break;
 case "quarantine_throw":
  check(save(OnboardingProgress.DEFERRED),"initial durable deferral");context.throwCommits=2;
  check(!save(OnboardingProgress.COMPLETE),"both throwing commits rejected");
  check(OnboardingProgress.restartRequired()&&read()==OnboardingProgress.INVALID,"throwing rollback quarantined");break;
 case "read_failure":
  context.failReads=true;
  check(read()==OnboardingProgress.INVALID,"read failure is not a fresh install");
  check(!save(OnboardingProgress.COMPLETE)&&context.commitCalls==0,"read failure never overwrites saved state");
  context.failReads=false;check(read()==OnboardingProgress.UNSEEN,"read failure may recover");
  check(OnboardingProgress.read((Context)null)==OnboardingProgress.INVALID,"no implicit global context");
  check(!OnboardingProgress.save(null,OnboardingProgress.COMPLETE),"missing context never reports success");break;
 case "invalid_store":
  check(context.getSharedPreferences("cabessa_onboarding_v1",0).edit().putInt("decision",99).commit(),"seed corrupt state");
  int corruptBefore=context.commitCalls;
  check(read()==OnboardingProgress.INVALID&&!save(OnboardingProgress.COMPLETE),"unknown stored state rejected");
  check(context.commitCalls==corruptBefore,"corrupt storage remains untouched");break;
 default:throw new AssertionError(args[0]);
 }}
}""",
}


class OnboardingTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.compiled = tempfile.TemporaryDirectory()
        paths = []
        for name, text in STUBS.items():
            path = Path(cls.compiled.name) / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(text)
            paths.append(str(path))
        paths.append(str(SRC / "OnboardingProgress.java"))
        subprocess.run(["javac", "-encoding", "UTF-8", "-d", cls.compiled.name, *paths], check=True)

    @classmethod
    def tearDownClass(cls):
        cls.compiled.cleanup()

    def run_cases(self, *cases):
        with tempfile.TemporaryDirectory() as store:
            for case in cases:
                result = subprocess.run(["java", "-Dtest.store=" + store, "-cp", self.compiled.name,
                                         "com.feurstagram.extension.OnboardingHarness", case],
                                        capture_output=True, text=True)
                self.assertEqual(result.returncode, 0, case + "\n" + result.stdout + result.stderr)

    def test_fresh_install_reads_and_invalid_decisions_do_not_write(self):
        self.run_cases("unseen")

    def test_defer_complete_and_manual_replay_across_real_process_restarts(self):
        self.run_cases("defer", "defer_restart", "complete_restart")

    def test_false_commit_rolls_back_before_retry(self):
        self.run_cases("false_rollback", "defer_restart", "complete_restart")

    def test_throw_after_memory_mutation_rolls_back_before_retry(self):
        self.run_cases("throw_rollback", "complete_restart")

    def test_failed_rollback_quarantines_until_process_restart(self):
        self.run_cases("quarantine_false", "defer_restart", "complete_restart")

    def test_throwing_rollback_quarantines_until_process_restart(self):
        self.run_cases("quarantine_throw", "defer_restart", "complete_restart")

    def test_missing_or_unreadable_context_cannot_write_a_decision(self):
        self.run_cases("read_failure")

    def test_unknown_saved_state_is_not_silently_overwritten(self):
        self.run_cases("invalid_store")


if __name__ == "__main__":
    unittest.main()
