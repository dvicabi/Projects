"""Exercise account-local protection choices using the existing durable Android double."""
import subprocess
import tempfile
import unittest
from pathlib import Path
from test_content_mutes import STUBS

ROOT=Path(__file__).resolve().parents[1]
SRC=ROOT/"extensions/extension/src/main/java/com/feurstagram/extension"
HARNESS=r'''package com.feurstagram.extension;
import android.content.Context;
import java.util.Set;
public class ProtectionHarness {
 static final Context c=new Context();
 static void check(boolean x,String msg){if(!x)throw new AssertionError(msg);}
 static RelationshipExclusions.Snapshot s(String owner){return RelationshipExclusions.snapshot(c,owner);}
 static boolean set(String owner,String id,String name,boolean keep){return RelationshipExclusions.set(c,owner,id,name,keep);}
 public static void main(String[] args){
  switch(args[0]){
   case "save":
    check(set("100","1","alice",true),"protect");
    check(s("100").contains("1")&&!s("200").contains("1"),"owner isolation");
    check(set("100","1","renamed",true),"stable id rename");
    check("renamed".equals(s("100").entries.get("1")),"rename persisted");
    check(set("200","2","bob",true),"other owner");
    check(!set(null,"2","bob",true)&&!set("100","bad","bob",true)&&!set("100","100","self",true),"bad identity");
    check(!set("100","2","invalid name",true),"bad name");
    try{s("100").entries.clear();throw new AssertionError("mutable snapshot");}catch(UnsupportedOperationException expected){}
    break;
   case "restart":
    check(s("100").contains("1")&&"renamed".equals(s("100").entries.get("1")),"restart persisted");
    check(s("200").contains("2")&&!s("100").contains("2"),"restart isolation");
    check(set("100","1",null,false)&&!s("100").contains("1"),"remove local protection");
    break;
   case "fault":
    check(set("100","1","alice",true),"initial");
    c.failCommits=1;
    check(!set("100","1",null,false)&&s("100").contains("1"),"failed write restores previous selection");
    c.failCommits=2;
    check(!set("100","1",null,false)&&!s("100").valid,"unconfirmed rollback quarantines owner");
    check(!set("100","2","bob",true),"quarantine no further writes");
    check(set("200","2","bob",true)&&s("200").contains("2"),"other owner usable");
    break;
   case "corrupt":
    c.getSharedPreferences(RelationshipExclusions.PREFS,0).edit().putStringSet("keep_100",Set.of("1|alice","1|other")).commit();
    check(!s("100").valid,"duplicate ID unavailable");
    int commits=c.commitCalls;check(!set("100","2","bob",true)&&commits==c.commitCalls,"corrupt choices not overwritten");
    break;
   default:throw new AssertionError(args[0]);
  }
 }
}'''
class RelationshipExclusionsTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.tmp=tempfile.TemporaryDirectory()
  root=Path(cls.tmp.name)
  paths=[]
  for name,content in STUBS.items():
   if not name.startswith("android/"):continue
   p=root/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(content);paths.append(p)
  harness=root/"ProtectionHarness.java";harness.write_text(HARNESS)
  subprocess.run(["javac","-encoding","UTF-8","-d",cls.tmp.name,*map(str,[*paths,SRC/"FeedMuteRules.java",SRC/"RelationshipExclusions.java",harness])],check=True)
 @classmethod
 def tearDownClass(cls):cls.tmp.cleanup()
 def cases(self,*names):
  with tempfile.TemporaryDirectory() as store:
   for name in names:
    subprocess.run(["java","-Dtest.store="+store,"-cp",self.tmp.name,"com.feurstagram.extension.ProtectionHarness",name],check=True)
 def test_persistence_isolation_and_rename(self):self.cases("save","restart")
 def test_failed_save_and_rollback(self):self.cases("fault")
 def test_corrupt_store_not_overwritten(self):self.cases("corrupt")
