"""History uses only complete snapshots, durable per-owner storage and safe failure handling."""
import subprocess
import tempfile
import unittest
from pathlib import Path
from test_content_mutes import STUBS

ROOT=Path(__file__).resolve().parents[1]
SRC=ROOT/"extensions/extension/src/main/java/com/feurstagram/extension"
HARNESS=r'''package com.feurstagram.extension;
import android.content.Context;
import java.util.*;
public class HistoryHarness {
 static final Context c=new Context();
 static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
 static RelationshipHistory.Record read(String owner){return RelationshipHistory.snapshot(c,owner);}
 static boolean save(String owner,Map<String,String> map,long time){return RelationshipHistory.save(c,owner,map,time);}
 static void saveCases(){
  check(read("7").valid&&read("7").latestTime==0,"no baseline");
  check(!save("7",null,100)&&!save("7",Map.of("bad","alice"),100),"invalid snapshot");
  FollowingDirectory d=new FollowingDirectory();check(RelationshipHistory.capture(d)==null,"not complete");
  check(d.append(null,List.of(new FollowingDirectory.Account("1","old")),"more",true),"partial");
  check(RelationshipHistory.capture(d)==null,"partial cannot save");
  check(d.append("more",List.of(new FollowingDirectory.Account("2","left")),null,false),"complete");
  check(save("7",RelationshipHistory.capture(d),100),"first save");
  var r=read("7");check(r.previousTime==0&&r.gained.isEmpty()&&r.missing.isEmpty(),"first scan not changes");
  check(save("7",Map.of("1","renamed","3","new"),200),"second");
  r=read("7");check(r.previousTime==100&&r.latestTime==200&&r.gained.size()==1&&r.missing.size()==1,"only ID differences");
  check(r.gained.get(0).id.equals("3")&&r.missing.get(0).id.equals("2"),"rename is not a new or lost follower");
  check(r.search(true,"@NEW").size()==1&&r.search(false,"nomatch").isEmpty(),"search");
  check(save("7",Map.of("1","renamed","3","new"),200)&&read("7").missing.size()==1,"same scan preserves previous delta");
  check(!save("7",Map.of("4","other"),200)&&!save("7",Map.of("4","other"),199),"stale or contradictory timestamp");
  check(save("8",Map.of(),300)&&read("8").latestTime==300,"explicit empty complete snapshot");
 }
 static void restart(){
  var r=read("7");check(r.valid&&r.latestTime==200&&r.gained.get(0).id.equals("3")&&r.missing.get(0).id.equals("2"),"history after restart");
  check(read("8").latestTime==300&&read("8").latest.isEmpty(),"owner isolation and empty baseline");
  check(RelationshipHistory.clear(c,"7")&&read("7").latestTime==0&&read("8").latestTime==300,"owner-local clear");
 }
 static void fault(){
  check(save("7",Map.of("1","alice"),100),"baseline");
  c.failCommits=1;check(!save("7",Map.of(),200)&&read("7").latestTime==100,"failed save rolled back");
  c.failCommits=2;check(!save("7",Map.of(),200)&&!read("7").valid,"failed rollback quarantines");
  check(!RelationshipHistory.clear(c,"7")&&!save("7",Map.of(),300),"no unsafe writes");
  check(save("8",Map.of("2","bob"),200),"other owner independent");
 }
 static void corrupt(){
  c.getSharedPreferences(RelationshipHistory.PREFS,0).edit().putStringSet("history_7",Set.of("v1","p=0","l=100","l|1|alice","l|1|other")).commit();
  int calls=c.commitCalls;check(!read("7").valid&&!save("7",Map.of(),200)&&calls==c.commitCalls,"corrupt history not overwritten");
 }
 public static void main(String[] args){switch(args[0]){
  case "save":saveCases();break;case "restart":restart();break;case "fault":fault();break;case "corrupt":corrupt();break;
  default:throw new AssertionError(args[0]);
 }}
}'''
class RelationshipHistoryTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.tmp=tempfile.TemporaryDirectory();root=Path(cls.tmp.name);paths=[]
  def put(name,body):
   p=root/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(body,encoding="utf-8");paths.append(p)
  for name,body in STUBS.items():
   if name.startswith("android/"):put(name,body)
  put("HistoryHarness.java",HARNESS)
  put("FollowingNative.java",'package com.feurstagram.extension; public class FollowingNative {public static String cursor(Object response){return null;}}')
  paths.extend(SRC/n for n in ("FeedMuteRules.java","FollowingDirectory.java","FollowingPageNative.java","RelationshipHistory.java"))
  subprocess.run(["javac","-encoding","UTF-8","-d",cls.tmp.name,*map(str,paths)],check=True)
 @classmethod
 def tearDownClass(cls):cls.tmp.cleanup()
 def cases(self,*names):
  with tempfile.TemporaryDirectory() as store:
   for name in names:
    subprocess.run(["java","-Dtest.store="+store,"-cp",self.tmp.name,"com.feurstagram.extension.HistoryHarness",name],check=True)
 def test_complete_scans_and_durable_history(self):self.cases("save","restart")
 def test_failed_save_rollback_and_isolation(self):self.cases("fault")
 def test_corrupt_store_is_not_overwritten(self):self.cases("corrupt")
