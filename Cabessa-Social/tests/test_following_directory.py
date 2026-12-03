"""Production Java directory: explicit metadata, atomic pages, and bounded progress."""
import subprocess
import tempfile
import unittest
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
SRC=ROOT/"extensions/extension/src/main/java/com/feurstagram/extension"
HARNESS=r'''package com.feurstagram.extension;
import java.util.*;
public class DirectoryHarness {
 static void check(boolean x,String m){if(!x)throw new AssertionError(m);}
 static FollowingDirectory.Account a(String id,String name){return new FollowingDirectory.Account(id,name);}
 static List<FollowingDirectory.Account> rows(int start,int count){
  List<FollowingDirectory.Account> result=new ArrayList<>();
  for(int i=0;i<count;i++)result.add(a(""+(start+i),"acct_"+(start+i)));
  return result;
 }
 static void pages(){
  FollowingDirectory d=new FollowingDirectory();
  check(d.append(null,Arrays.asList(a("1","alice"),a("2","bob")),"opaque-a",true),"first page");
  check(!d.complete()&&d.size()==2,"partial");
  check(!d.append(null,rows(9,1),null,false)&&!d.failed(),"late page");
  check(d.append("opaque-a",Collections.emptyList(),"opaque-b",true),"empty continuation");
  check(d.append("opaque-b",Arrays.asList(a("1","renamed"),a("3","never_in_feed")),null,false),"last");
  check(d.complete()&&d.size()==3&&!d.contains("9"),"complete dedup");
  check(d.search("@NEVER").size()==1&&d.find("1").name.equals("renamed"),"full search and rename");
  FollowingDirectory big=new FollowingDirectory();
  for(int i=0;i<150;i++)check(big.append(big.cursor(),rows(i*50+1,50),i==149?null:"p"+i,i!=149),"many pages");
  check(big.complete()&&big.size()==7500&&big.search("acct_7499").size()==1,"7500 without feed visit");
  big.reset();check(!big.complete()&&!big.failed()&&big.size()==0&&big.cursor()==null,"refresh resets");
 }
 static void metadata(){
  Object[][] bad={{null,null},{true,null},{true,""},{true," "},{true,"x\nx"},{true,"x".repeat(4097)},{false,"unexpected"}};
  for(Object[] values:bad){
   FollowingDirectory d=new FollowingDirectory();
   check(!d.append(null,rows(1,1),(String)values[1],(Boolean)values[0])&&d.failed()&&d.size()==0&&!d.complete(),"missing or contradictory page");
  }
  FollowingDirectory empty=new FollowingDirectory();
  check(empty.append(null,Collections.emptyList(),"",false)&&empty.complete()&&empty.cursor()==null,"explicit empty final page");
  check(FollowingPageNative.requestAllowed("7","friendships/7/following/",null),"own initial route");
  check(FollowingPageNative.requestAllowed("7","friendships/7/following/","opaque+/=x"),"own continuation");
  check(!FollowingPageNative.requestAllowed("7","friendships/8/following/",null),"foreign account");
  check(!FollowingPageNative.requestAllowed("7","friendships/7/following/?query=alice",null),"query route");
  check(!FollowingPageNative.requestAllowed(null,"friendships/7/following/",null),"unknown owner");
 }
 static void atomic(){
  FollowingDirectory d=new FollowingDirectory();
  check(d.append(null,rows(1,1),"a",true),"start");
  check(d.append("a",rows(2,1),"b",true),"second");
  check(!d.append("b",rows(3,1),"a",true)&&d.size()==2&&d.cursor().equals("b")&&d.problem().equals("cursor_loop"),"cycle atomic");
  d.retry();check(d.append("b",rows(3,1),null,false)&&d.complete(),"explicit retry");
  FollowingDirectory duplicate=new FollowingDirectory();
  check(duplicate.append(null,Arrays.asList(a("1","first"),a("1","last"),a("2","second")),"x",true),"duplicate page IDs");
  check(duplicate.size()==2&&duplicate.find("1").name.equals("last"),"delta deduplicates and retains last name");
  check(!duplicate.append("x",Arrays.asList(a("1","changed"),a("3","new"),null),null,false),"atomic mixed delta");
  check(duplicate.size()==2&&duplicate.find("1").name.equals("last")&&!duplicate.contains("3"),"invalid delta never mutates old names");
  FollowingDirectory malformed=new FollowingDirectory();
  check(!malformed.append(null,Arrays.asList(a("1","alice"),null),null,false)&&malformed.size()==0&&!malformed.complete(),"malformed atomic");
  List<FollowingDirectory.Account> oversized=new AbstractList<>(){
   public int size(){return 501;} public FollowingDirectory.Account get(int i){throw new AssertionError("oversized page traversed");}
  };
  FollowingDirectory bounded=new FollowingDirectory();
  check(!bounded.append(null,oversized,"next",true)&&bounded.size()==0,"page bound before traversal");
 }
 static void limits(){
  FollowingDirectory accounts=new FollowingDirectory();
  for(int i=0;i<20;i++)check(accounts.append(accounts.cursor(),rows(i*500+1,500),"a"+i,true),"account bound page");
  check(accounts.size()==10000&&accounts.failed()&&!accounts.complete()&&accounts.restartRequired()&&accounts.problem().equals("account_limit"),"account bound partial");
  accounts.retry();check(accounts.failed()&&!accounts.append(accounts.cursor(),List.of(),null,false),"hard limit cannot continue");
  accounts.fail("account_unavailable");accounts.retry();check(accounts.failed()&&accounts.restartRequired(),"later failure erased hard bound");
  accounts.reset();check(accounts.append(null,List.of(),null,false)&&accounts.complete(),"refresh after bound");
  FollowingDirectory pages=new FollowingDirectory();
  for(int i=0;i<1000;i++)check(pages.append(pages.cursor(),rows(i+1,1),"p"+i,true),"page bound page");
  check(pages.size()==1000&&pages.failed()&&pages.problem().equals("page_limit")&&pages.restartRequired()&&!pages.complete(),"page bound partial");
  FollowingDirectory finalAtBound=new FollowingDirectory();
  for(int i=0;i<20;i++)check(finalAtBound.append(finalAtBound.cursor(),rows(i*500+1,500),i==19?null:"f"+i,i!=19),"explicit final at bound");
  check(finalAtBound.complete()&&!finalAtBound.failed(),"explicit final remains complete");
 }
 static void progress(){
  FollowingDirectory d=new FollowingDirectory();check(d.append(null,rows(1,1),"p0",true),"start");
  for(int i=1;i<5;i++)check(d.append(d.cursor(),i%2==0?rows(1,1):List.of(),"p"+i,true),"limited empty or duplicate continuation");
  check(!d.append("p4",List.of(),"p5",true)&&d.problem().equals("no_progress")&&d.cursor().equals("p4")&&d.size()==1&&!d.complete()&&!d.restartRequired(),"stop no progress atomically");
  d.retry();check(d.append("p4",rows(2,1),null,false)&&d.complete()&&d.size()==2,"explicit retry restores progress");
 }
 public static void main(String[] args){switch(args[0]){
  case "pages":pages();break;case "metadata":metadata();break;case "atomic":atomic();break;case "limits":limits();break;case "progress":progress();break;
  default:throw new AssertionError("unknown case");
 }}
}'''
class FollowingDirectoryTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.temp=tempfile.TemporaryDirectory(); cls.directory=cls.temp.name
  f=Path(cls.directory)/"DirectoryHarness.java";f.write_text(HARNESS)
  stub=Path(cls.directory)/"FollowingNative.java"
  stub.write_text('package com.feurstagram.extension; public class FollowingNative {public static String cursor(Object response){return null;}}')
  subprocess.run(["javac","-encoding","UTF-8","-d",cls.directory,*map(str,[SRC/"FeedMuteRules.java",SRC/"FollowingDirectory.java",SRC/"FollowingPageNative.java",f,stub])],check=True)
 @classmethod
 def tearDownClass(cls):cls.temp.cleanup()
 def run_case(self,case):subprocess.run(["java","-cp",self.directory,"com.feurstagram.extension.DirectoryHarness",case],check=True)
 def test_full_pagination_and_rename(self):self.run_case("pages")
 def test_explicit_native_metadata(self):self.run_case("metadata")
 def test_malformed_pages_commit_atomically(self):self.run_case("atomic")
 def test_limits_are_partial_and_require_refresh(self):self.run_case("limits")
 def test_repeated_empty_or_duplicate_pages_stop(self):self.run_case("progress")
if __name__=="__main__":unittest.main()
