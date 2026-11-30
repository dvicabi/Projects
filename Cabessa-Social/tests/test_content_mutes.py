"""Exercise production content choices against a durable, Android-like preference double.

The double updates memory before reporting a failed disk commit, unlike the old
feed-only test double. Restart checks use a second JVM reading the same store.
"""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'extensions/extension/src/main/java/com/feurstagram/extension'
STUBS = {
    'android/content/SharedPreferences.java': '''package android.content;
import java.util.Set;
public interface SharedPreferences {
 Set<String> getStringSet(String key,Set<String> fallback);
 Editor edit();
 interface Editor { Editor putStringSet(String key,Set<String> values); boolean commit(); }
}''',
    'android/content/Context.java': r'''package android.content;
import java.util.*;import java.nio.file.*;import java.io.*;
public class Context {
 public static final int MODE_PRIVATE=0;
 public int failCommits,commitCalls,readCalls; public boolean failReads;
 private final Map<String,SharedPreferences> stores=new HashMap<>();
 public Context getApplicationContext(){return this;}
 public SharedPreferences getSharedPreferences(String file,int mode){
  return stores.computeIfAbsent(file,ignored->new Store(file));
 }
 private final class Store implements SharedPreferences {
  final Map<String,Set<String>> memory=new HashMap<>();final Path disk;
  Store(String file){disk=Path.of(System.getProperty("test.store"),file+".properties");
   if(Files.exists(disk))try(InputStream in=Files.newInputStream(disk)){
    Properties p=new Properties();p.load(in);
    for(String key:p.stringPropertyNames()){String value=p.getProperty(key);memory.put(key,new HashSet<>(value.isEmpty()?List.of():Arrays.asList(value.split(","))));}
   }catch(IOException e){throw new IllegalStateException(e);}
  }
  public Set<String> getStringSet(String key,Set<String> fallback){readCalls++;if(failReads)throw new IllegalStateException("Read failure");return new HashSet<>(memory.getOrDefault(key,fallback));}
  public Editor edit(){return new Editor(){
   final Map<String,Set<String>> pending=new HashMap<>();
   public Editor putStringSet(String key,Set<String> values){pending.put(key,new HashSet<>(values));return this;}
   public boolean commit(){commitCalls++;memory.putAll(pending);
    if(failCommits>0){failCommits--;return false;}
    Properties p=new Properties();for(var e:memory.entrySet())p.setProperty(e.getKey(),String.join(",",e.getValue()));
    try{Files.createDirectories(disk.getParent());try(OutputStream out=Files.newOutputStream(disk)){p.store(out,"");}return true;}catch(IOException e){return false;}
   }
  };}
 }
}''',
    'com/feurstagram/extension/Config.java': '''package com.feurstagram.extension;
final class Config {static final android.content.Context context=new android.content.Context();static android.content.Context getAppContext(){return context;}}''',
    'com/feurstagram/extension/ContentHarness.java': r'''package com.feurstagram.extension;
import android.content.*;import java.util.*;
public class ContentHarness {
 static final Context c=Config.context;static final String FILE="cabessa_feed_exclusions_v2";
 static void check(boolean v,String m){if(!v)throw new AssertionError(m);}
 static ScopedContentMutes.Snapshot s(String owner){return ScopedContentMutes.snapshot(c,owner);}
 static boolean set(String owner,String id,ScopedContentMutes.Target target,boolean hide){return ScopedContentMutes.set(c,owner,id,"friend",target,hide);}
 static void flags(String owner,String id,boolean feed,boolean story){var s=s(owner);check(s.valid,"valid choices");check(s.hidden(id,ScopedContentMutes.Target.FEED)==feed,"feed flag");check(s.hidden(id,ScopedContentMutes.Target.STORY)==story,"story flag");check(s.hidden(id,ScopedContentMutes.Target.BOTH)==(feed&&story),"both derived");}
 static void seed(String key,Set<String> values){check(c.getSharedPreferences(FILE,0).edit().putStringSet(key,values).commit(),"seed");}
 public static void main(String[] args){switch(args[0]){
 case "choices":
  seed("hidden_100",Set.of("12|old_name"));flags("100","12",true,false);
  check(ScopedFeedMutes.hiddenIds("100").contains("12"),"existing feed selection retained");
  check(!ScopedContentMutes.hidesStory("100","12"),"feed never upgrades to story");
  check(set("100","12",ScopedContentMutes.Target.STORY,true),"select story");flags("100","12",true,true);
  check(set("100","12",ScopedContentMutes.Target.FEED,false),"clear feed");flags("100","12",false,true);
  check(set("100","12",ScopedContentMutes.Target.BOTH,false),"clear both");flags("100","12",false,false);
  int commits=c.commitCalls;check(set("100","12",ScopedContentMutes.Target.BOTH,true),"select both");check(c.commitCalls==commits+1,"both uses one commit");flags("100","12",true,true);
  check(set("100","12",ScopedContentMutes.Target.STORY,false),"clear story");flags("100","12",true,false);
  check(ScopedFeedMutes.set(c,"100","12","friend",false),"feed-only menu");flags("100","12",false,false);
  check(set("100","12",ScopedContentMutes.Target.STORY,true),"story-only");
  check(ScopedFeedMutes.set(c,"100","12","friend",true),"feed menu preserves story");flags("100","12",true,true);
  flags("200","12",false,false);check(set("200","99",ScopedContentMutes.Target.STORY,true),"other account");
  check(ScopedContentMutes.set(c,"100","12","renamed",ScopedContentMutes.Target.BOTH,true),"rename");
  check(!s("100").stories.containsKey("99"),"renamed handle cannot transfer ID");
  check(!set(null,"12",ScopedContentMutes.Target.BOTH,true)&&!set("100","bad",ScopedContentMutes.Target.STORY,true),"invalid identity");
  try{s("100").stories.clear();throw new AssertionError("mutable snapshot");}catch(UnsupportedOperationException expected){}
  break;
 case "restart":
  flags("100","12",true,true);flags("200","12",false,false);flags("200","99",false,true);
  check("renamed".equals(s("100").stories.get("12")),"renamed choice persisted");break;
 case "failed_commit":
  check(set("100","12",ScopedContentMutes.Target.FEED,true),"initial");
  c.failCommits=1;check(!set("100","12",ScopedContentMutes.Target.BOTH,true),"failed write reported");
  flags("100","12",true,false);check(!ScopedContentMutes.restartRequired("100"),"confirmed rollback usable");
  c.failCommits=2;check(!set("100","12",ScopedContentMutes.Target.BOTH,true),"failed write and rollback");
  check(!s("100").valid&&ScopedContentMutes.restartRequired("100"),"ambiguous disk unavailable");
  check(ScopedFeedMutes.hiddenIds("100").contains("12"),"confirmed feed hide retained during storage quarantine");
  check(ScopedContentMutes.hidesFeed("100","12")&&!ScopedContentMutes.hidesFeed("100","99"),"cached feed uses only confirmed pre-failure choices");
  check(ScopedContentMutes.hidesStory("100","99"),"unknown storage blocks story access");
  check(!set("100","13",ScopedContentMutes.Target.STORY,true),"no overwrite uncertain store");
  check(set("200","99",ScopedContentMutes.Target.STORY,true),"failure does not quarantine other account");break;
 case "restart_failed_commit":
  flags("100","12",true,false);flags("200","99",false,true);check(!s("100").stories.containsKey("13"),"failed choice absent on disk");break;
 case "bad_storage":
  check(set("100","12",ScopedContentMutes.Target.BOTH,true),"initial");
  c.failReads=true;check(!s("100").valid,"read error is not empty");
  check(ScopedContentMutes.hidesStory("100","13"),"read error blocks story access");
  int before=c.commitCalls;check(!set("100","99",ScopedContentMutes.Target.BOTH,true)&&before==c.commitCalls,"read error never writes");
  c.failReads=false;flags("100","12",true,true);
  seed("story_hidden_200",Set.of("12|name","12|other"));check(!s("200").valid,"duplicate author rejected");
  check(!set("200","99",ScopedContentMutes.Target.BOTH,true),"corrupt store not overwritten");
  Set<String> full=new LinkedHashSet<>();for(int i=0;i<10000;i++)full.add(i+"|friend");seed("hidden_300",full);
  check(!set("300","10001",ScopedContentMutes.Target.BOTH,true),"limit blocks both transaction");check(s("300").stories.isEmpty(),"no partial story write on full feed");
  check(set("300","12",ScopedContentMutes.Target.BOTH,true),"existing ID may change at cap");break;
 case "independent_reads":
  seed("hidden_200",Set.of("12|name"));
  seed("story_hidden_200",Set.of("12|name","12|other"));
  check(!s("200").valid,"combined UI rejects corrupt Story preferences");
  check(ScopedFeedMutes.hiddenIds("200").contains("12"),"valid feed not lost when Story key corrupt");
  check(ScopedFeedMutes.hidden(c,"200").containsKey("12"),"feed menu still sees original exclusion");
  check(ScopedContentMutes.hidesStory("200","99"),"corrupt Story preferences deny Story access");
  seed("hidden_300",Set.of("12|name","12|other"));
  seed("story_hidden_300",Set.of("34|friend"));
  check(ScopedContentMutes.hidesStory("300","34"),"valid Story choice survives bad feed key");
  check(!ScopedContentMutes.hidesStory("300","12"),"native Story choice does not borrow feed rule");break;
 case "feed_cache":
  check(!ScopedContentMutes.hidesFeed("100","12"),"initial feed visible");int feedReads=c.readCalls;
  for(int i=0;i<100;i++)check(!ScopedContentMutes.hidesFeed("100","12"),"cached feed visible");
  check(c.readCalls==feedReads,"feed cache does not reparse per pool item");
  check(set("100","12",ScopedContentMutes.Target.STORY,true),"story-only choice");
  check(!ScopedContentMutes.hidesFeed("100","12"),"story choice never hides cached feed");
  check(set("100","12",ScopedContentMutes.Target.FEED,true),"feed hide");
  check(ScopedContentMutes.hidesFeed("100","12"),"feed policy invalidated on save");
  check(!ScopedContentMutes.hidesFeed("200","12"),"cached choices do not cross accounts");
  check(set("100","12",ScopedContentMutes.Target.FEED,false),"restore feed");
  check(!ScopedContentMutes.hidesFeed("100","12")&&ScopedContentMutes.hidesStory("100","12"),"restoring feed preserves Story policy");
  for(int i=300;i<309;i++)ScopedContentMutes.hidesFeed(Integer.toString(i),"12");
  int afterOwners=c.readCalls;ScopedContentMutes.hidesFeed("100","12");
  check(c.readCalls==afterOwners+1,"feed policy cache bounded to eight owners");
  check(ScopedContentMutes.hidesFeed(null,"12")&&ScopedContentMutes.hidesFeed("100","bad"),"unknown identity cannot borrow a policy");
  c.failReads=true;check(!s("100").valid&&ScopedContentMutes.hidesFeed("100","12"),"known read failure invalidates cached policy and denies feed row");
  c.failReads=false;check(!ScopedContentMutes.hidesFeed("100","12"),"successful reread recovers confirmed policy");break;
 case "cache":
  check(!ScopedContentMutes.hidesStory("100","12"),"initial visible");int reads=c.readCalls;
  for(int i=0;i<100;i++)check(!ScopedContentMutes.hidesStory("100","12"),"cached visible");check(c.readCalls==reads,"no full store parse per viewer item");
  check(set("100","12",ScopedContentMutes.Target.STORY,true),"hide after cache");check(ScopedContentMutes.hidesStory("100","12"),"cache invalidated on hide");
  check(!ScopedContentMutes.hidesStory("200","12"),"cache owner isolation");
  check(set("100","12",ScopedContentMutes.Target.STORY,false),"show after cache");check(!ScopedContentMutes.hidesStory("100","12"),"cache invalidated on restore");
  check(ScopedContentMutes.hidesStory(null,"12"),"unknown auth has no global fallback");break;
 default:throw new AssertionError(args[0]);
 }}
}''',
}


class ContentMuteTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.compiled = tempfile.TemporaryDirectory()
        paths = []
        for name, text in STUBS.items():
            p = Path(cls.compiled.name) / name
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(text)
            paths.append(str(p))
        paths.extend(str(SRC / name) for name in ('ScopedContentMutes.java', 'ScopedFeedMutes.java', 'FeedMuteRules.java'))
        subprocess.run(['javac', '-encoding', 'UTF-8', '-d', cls.compiled.name, *paths], check=True)

    @classmethod
    def tearDownClass(cls):
        cls.compiled.cleanup()

    def run_cases(self, *cases):
        with tempfile.TemporaryDirectory() as store:
            for case in cases:
                result = subprocess.run(['java', '-Dtest.store=' + store, '-cp', self.compiled.name,
                                         'com.feurstagram.extension.ContentHarness', case], capture_output=True, text=True)
                self.assertEqual(result.returncode, 0, case + '\n' + result.stdout + result.stderr)

    def test_independent_choices_migration_and_real_process_restart(self):
        self.run_cases('choices', 'restart')

    def test_failed_commit_in_memory_and_durable_rollback(self):
        self.run_cases('failed_commit', 'restart_failed_commit')

    def test_corrupt_or_unreadable_store_and_atomic_limit(self):
        self.run_cases('bad_storage')

    def test_native_lookup_cache_invalidates_without_account_leak(self):
        self.run_cases('cache')

    def test_corrupt_story_preferences_never_disable_valid_feed_exclusions(self):
        self.run_cases('independent_reads')

    def test_native_feed_cache_is_bounded_account_scoped_and_invalidated(self):
        self.run_cases('feed_cache')


if __name__ == '__main__':
    unittest.main()
