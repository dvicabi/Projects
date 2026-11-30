"""Directory logic: actual production Java, synthetic native pages, no network."""
import subprocess,tempfile,unittest
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
SRC=ROOT/"extensions/extension/src/main/java/com/feurstagram/extension"
HARNESS=r'''package com.feurstagram.extension;
import java.util.*;
public class DirectoryHarness {
 static void check(boolean x,String m){if(!x)throw new AssertionError(m);}
 static FollowingDirectory.Account a(String id,String name){return new FollowingDirectory.Account(id,name);}
 public static void main(String[] ignored){
  FollowingDirectory d=new FollowingDirectory();
  check(d.append(null,Arrays.asList(a("1","alice"),a("2","bob")),"opaque-a"),"first page");
  check(!d.complete()&&d.size()==2,"partial");
  check(!d.append(null,Arrays.asList(a("9","stale")),null),"late page");
  check(d.append("opaque-a",Collections.emptyList(),"opaque-b"),"empty continuation");
  check(d.append("opaque-b",Arrays.asList(a("1","renamed"),a("3","never_in_feed")),null),"last");
  check(d.complete()&&d.size()==3&&!d.contains("9"),"complete dedup");
  check(d.search("@NEVER").size()==1&&d.find("1").name.equals("renamed"),"full search and rename");
  FollowingDirectory loop=new FollowingDirectory();
  check(loop.append(null,Arrays.asList(a("1","alice")),"same"),"loop start");
  check(!loop.append("same",Arrays.asList(a("2","bob")),"same")&&loop.failed()&&!loop.complete()&&loop.size()==1,"loop fail atomic");
  loop.retry();check(loop.append("same",Arrays.asList(a("2","bob")),null)&&loop.complete(),"explicit retry");
  FollowingDirectory malformed=new FollowingDirectory();
  check(!malformed.append(null,Arrays.asList(a("1","alice"),null),null)&&malformed.size()==0&&!malformed.complete(),"malformed atomic");
  FollowingDirectory big=new FollowingDirectory();
  for(int i=0;i<150;i++){
   List<FollowingDirectory.Account> p=new ArrayList<>();
   for(int x=0;x<50;x++)p.add(a(Integer.toString(i*50+x+1),"acct_"+(i*50+x+1)));
   check(big.append(big.cursor(),p,i==149?null:"p"+i),"many pages");
  }
  check(big.complete()&&big.size()==7500&&big.search("acct_7499").size()==1,"7500 without feed visit");
  big.reset();check(!big.complete()&&!big.failed()&&big.size()==0&&big.cursor()==null,"refresh resets directory only");
 }
}'''
class FollowingDirectoryTests(unittest.TestCase):
 def test_native_pagination_contract(self):
  with tempfile.TemporaryDirectory() as tmp:
   f=Path(tmp)/"DirectoryHarness.java";f.write_text(HARNESS)
   subprocess.run(["javac","-encoding","UTF-8","-d",tmp,str(SRC/"FeedMuteRules.java"),str(SRC/"FollowingDirectory.java"),str(f)],check=True)
   subprocess.run(["java","-cp",tmp,"com.feurstagram.extension.DirectoryHarness"],check=True)
if __name__=="__main__":unittest.main()
