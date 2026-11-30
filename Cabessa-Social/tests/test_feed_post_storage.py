"""Viewed-state durability with Android-like commit(false)-after-memory semantics."""
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_content_mutes import STUBS as CONTENT_STUBS

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'extensions/extension/src/main/java/com/feurstagram/extension'
STUBS = {name: body for name, body in CONTENT_STUBS.items() if not name.endswith('ContentHarness.java')}
STUBS['android/content/Context.java'] = STUBS['android/content/Context.java'].replace(
    'public int failCommits,commitCalls,readCalls;', 'public int failCommits,throwCommits,commitCalls,readCalls;').replace(
    'commitCalls++;memory.putAll(pending);', 'commitCalls++;memory.putAll(pending);if(throwCommits>0){throwCommits--;throw new IllegalStateException("commit failed after memory write");}')
HARNESS = r'''package com.feurstagram.extension;
import android.content.*;import java.util.*;
public class ViewedStorageHarness {
 static final Context c=Config.context;static final String FILE="cabessa_viewed_posts_v1",POST="12_99";
 static void check(boolean value,String reason){if(!value)throw new AssertionError(reason);}
 static FeedPostState.Snapshot s(String owner){return FeedPostState.snapshot(c,owner);}
 static void seed(String owner,Set<String> values){check(c.getSharedPreferences(FILE,0).edit().putStringSet("account_"+owner,values).commit(),"seed");}
 static void initial(){check(FeedPostState.mark(c,"100",POST,true),"mark");check(FeedPostState.setFilter(c,"100",true),"filter");}
 public static void main(String[] args){switch(args[0]){
 case "persist":
  initial();check(s("100").valid&&s("100").hides(POST),"confirmed hide");
  check(!s("200").hides(POST),"owner isolation");
  int count=c.commitCalls;check(FeedPostState.mark(c,"100",POST,true)&&FeedPostState.setFilter(c,"100",true)&&c.commitCalls==count,"no-op does not rewrite storage");
  try{s("100").viewed.clear();throw new AssertionError("mutable");}catch(UnsupportedOperationException expected){}break;
 case "restart":
  check(s("100").valid&&s("100").hideViewed&&s("100").viewed.contains(POST),"durable restart");check(!s("200").hides(POST),"other account unchanged");break;
 case "rollback":
  initial();c.failCommits=1;check(!FeedPostState.mark(c,"100",POST,false),"failed unmark reported");
  check(s("100").valid&&s("100").hides(POST)&&!FeedPostState.restartRequired("100"),"confirmed rollback retains prior mark and usability");
  c.failCommits=1;check(!FeedPostState.setFilter(c,"100",false),"failed filter reported");
  check(s("100").valid&&s("100").hides(POST),"failed filter did not change effective policy");
  c.throwCommits=1;check(!FeedPostState.mark(c,"100",POST,false),"throw after memory reported");
  check(s("100").valid&&s("100").hides(POST),"exception rollback preserves effective policy");break;
 case "quarantine":
  initial();c.failCommits=2;check(!FeedPostState.mark(c,"100",POST,false),"failed write and rollback");
  check(!s("100").valid&&FeedPostState.restartRequired("100"),"unconfirmed store not writable");
  check(s("100").hides(POST)&&FeedPostState.hidesCached("100",POST),"confirmed policy remains effective");
  check(!FeedPostState.hidesCached("100","13_99"),"quarantine does not invent viewed posts");
  int quarantineWrites=c.commitCalls;check(!FeedPostState.mark(c,"100","13_99",true)&&!FeedPostState.setFilter(c,"100",false)&&c.commitCalls==quarantineWrites,"no overwrite uncertain store");
  check(FeedPostState.mark(c,"200","14_99",true),"quarantine isolated to owner");break;
 case "restart_quarantine":
  check(s("100").valid&&s("100").hides(POST)&&!s("100").viewed.contains("13_99"),"only prior confirmed values survive restart");
  check(!FeedPostState.restartRequired("100")&&FeedPostState.mark(c,"100",POST,false),"fresh process can edit durable state");
  check(s("200").viewed.contains("14_99"),"independent account persisted");break;
 case "reads_and_bounds":
  initial();check(!FeedPostState.hidesCached("100","13_99"),"fill a visible hot cache policy");c.failReads=true;int before=c.commitCalls;
  check(!s("100").valid&&!FeedPostState.mark(c,"100",POST,false)&&c.commitCalls==before,"read failure cannot overwrite");
  check(!s("100").confirmed&&s("100").hides(POST),"unknown effective policy denies recognized network feed candidates");
  check(FeedPostState.hidesCached("100","13_99"),"observed read failure invalidates previously visible hot policy");
  c.failReads=false;check(s("100").hides(POST),"read failure preserves stored values");
  seed("200",Set.of("12_99","bad"));before=c.commitCalls;check(!s("200").valid&&!FeedPostState.setFilter(c,"200",true)&&c.commitCalls==before,"corrupt history not rewritten");
  check(FeedPostState.hidesCached("200",POST),"corrupt cached policy denies");
  Set<String> full=new LinkedHashSet<>();for(int i=0;i<10000;i++)full.add(i+"_99");full.add("!hide_viewed");seed("300",full);
  before=c.commitCalls;check(!FeedPostState.mark(c,"300","10001_99",true)&&c.commitCalls==before,"capacity never evicts arbitrary marks");
  check(FeedPostState.mark(c,"300","12_99",true)&&c.commitCalls==before,"known mark at cap is no-op");
  check(FeedPostState.mark(c,"300","12_99",false)&&FeedPostState.mark(c,"300","10001_99",true),"explicit removal frees capacity");
  check(!FeedPostState.mark(c,null,POST,true)&&!FeedPostState.mark(c,"100","12_98_99",true),"invalid owner/post rejected");break;
 case "cache":
  check(!FeedPostState.hidesCached("100",POST),"default visible");int reads=c.readCalls;
  for(int i=0;i<100;i++)check(!FeedPostState.hidesCached("100",POST),"cache result");check(c.readCalls==reads,"hot path reuses bounded owner policy");
  initial();check(FeedPostState.hidesCached("100",POST),"successful writes invalidate cache");check(!FeedPostState.hidesCached("200",POST),"cached accounts separate");
  check(FeedPostState.mark(c,"100",POST,false)&&!FeedPostState.hidesCached("100",POST),"unmark invalidates cache");
  check(FeedPostState.mark(c,"100",POST,true)&&FeedPostState.setFilter(c,"100",false)&&!FeedPostState.hidesCached("100",POST),"filter changes invalidate cache");
  for(int i=300;i<310;i++)FeedPostState.hidesCached(Integer.toString(i),POST);
  check(!FeedPostState.hidesCached("100",POST),"bounded cache reload retains real policy");break;
 default:throw new AssertionError(args[0]);
 }}
}'''

class FeedPostStorageTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        paths=[]
        for name,body in STUBS.items():
            path=Path(cls.tmp.name)/name;path.parent.mkdir(parents=True,exist_ok=True);path.write_text(body);paths.append(str(path))
        harness=Path(cls.tmp.name)/'ViewedStorageHarness.java';harness.write_text(HARNESS);paths.append(str(harness))
        paths.extend(str(SRC/name) for name in ('FeedPostState.java','FeedPostKey.java','FeedMuteRules.java'))
        subprocess.run(['javac','-encoding','UTF-8','-d',cls.tmp.name,*paths],check=True)
    @classmethod
    def tearDownClass(cls): cls.tmp.cleanup()
    def run_cases(self,*modes):
        with tempfile.TemporaryDirectory() as disk:
            for mode in modes:
                result=subprocess.run(['java','-Dtest.store='+disk,'-cp',self.tmp.name,'com.feurstagram.extension.ViewedStorageHarness',mode],capture_output=True,text=True)
                self.assertEqual(result.returncode,0,mode+'\n'+result.stdout+result.stderr)
    def test_confirmed_values_survive_process_restart(self):self.run_cases('persist','restart')
    def test_failed_or_throwing_commit_rolls_back_memory_and_disk(self):self.run_cases('rollback','restart')
    def test_failed_rollback_preserves_policy_and_blocks_writes_until_restart(self):self.run_cases('quarantine','restart_quarantine')
    def test_failed_reads_corruption_and_capacity_never_overwrite(self):self.run_cases('reads_and_bounds')
    def test_hot_policy_cache_is_owner_scoped_and_invalidated(self):self.run_cases('cache')

if __name__=='__main__':unittest.main()
