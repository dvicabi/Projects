"""Pure state tests for explicit Reel social actions, confirmed status and bounded comments."""
from pathlib import Path
import subprocess,tempfile,unittest
ROOT=Path(__file__).resolve().parents[1]
SRC=ROOT/"extensions/extension/src/main/java/com/feurstagram/extension"
HARNESS=r'''package com.feurstagram.extension;
import java.util.*;
public class SocialHarness {
 static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
 static void actions(){
  ReelSocialState s=new ReelSocialState(false,true,100);
  ReelSocialState.Ticket first=s.beginLike();
  check(first.action==ReelSocialState.Action.LIKE&&s.busy()&&!s.liked()&&s.likes()==100,"no optimistic success");
  check(s.beginLike()==null&&s.beginSave()==null&&s.beginComments()==null,"no concurrent mutation");
  check(s.finish(first,true)&&s.liked()&&s.likes()==101,"acknowledged like");
  ReelSocialState.Ticket second=s.beginLike();
  check(second.action==ReelSocialState.Action.UNLIKE&&!s.finish(first,true)&&s.liked(),"late callback rejected");
  check(s.finish(second,true)&&!s.liked()&&s.likes()==100,"acknowledged unlike");
  ReelSocialState.Ticket save=s.beginSave();
  check(save.action==ReelSocialState.Action.UNSAVE&&s.saved(),"unsave request not yet confirmed");
  check(s.finish(save,true)&&!s.saved(),"confirmed unsave");
  save=s.beginSave();check(save.action==ReelSocialState.Action.SAVE,"save");
  s.interrupt();check(s.saved()==null&&s.beginSave()==null&&!s.finish(save,true),"unknown result requires reopening");
  ReelSocialState.Ticket read=s.beginComments();check(s.finish(read,false)&&s.liked()!=null,"read failure cannot change like");
  ReelSocialState.Ticket like=s.beginLike();check(s.finish(like,false)&&s.liked()==null&&s.likes()==null&&s.beginLike()==null,"ambiguous like disabled");
  s.close();check(s.beginComments()==null,"closed state");
  s=new ReelSocialState(null,null,null);check(s.beginLike()==null&&s.beginSave()==null&&s.beginComments()!=null,"missing state not fabricated");
  s=new ReelSocialState(false,false,Integer.MAX_VALUE);s.finish(s.beginLike(),true);check(s.likes()==Integer.MAX_VALUE,"count overflow");
  s=new ReelSocialState(true,false,0);s.finish(s.beginLike(),true);check(s.likes()==0,"count floor");
 }
 static void comments(){
  ReelCommentPages p=new ReelCommentPages();
  ReelCommentPages.Item one=new ReelCommentPages.Item("1","example","hello");
  ReelCommentPages.Item two=new ReelCommentPages.Item("2","second","שלום");
  check(p.append(null,Arrays.asList(one),"opaque"),"first page");
  check(!p.complete()&&p.loaded()&&p.items().size()==1&&"opaque".equals(p.cursor()),"partial");
  check(!p.append(null,Arrays.asList(two),null),"stale page");
  check(!p.append("opaque",Arrays.asList(two),"opaque"),"cursor loop");
  check(p.append("opaque",Arrays.asList(one,two),null)&&p.complete()&&p.items().size()==2,"dedup and completion");
  check(!p.append(null,Collections.emptyList(),null),"terminal");
  p=new ReelCommentPages();
  for(int i=0;i<50;i++)check(p.append(p.cursor(),Collections.emptyList(),"c"+i),"bounded pages");
  check(p.limited()&&!p.complete(),"partial cap");
  check(!p.append(p.cursor(),Collections.emptyList(),null),"cap enforced");
  p=new ReelCommentPages();check(p.append(null,Arrays.asList(new ReelCommentPages.Item("3","a/b","fake"),one),null)&&p.items().size()==1,"invalid comment not fabricated");
 }
 public static void main(String[] args){if("actions".equals(args[0]))actions();else comments();}
}'''
class ReelSocialTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.temp=tempfile.TemporaryDirectory()
  p=Path(cls.temp.name)/"SocialHarness.java";p.write_text(HARNESS,encoding="utf-8")
  subprocess.run(["javac","-encoding","UTF-8","-d",cls.temp.name,*map(str,[SRC/"ReelSocialState.java",SRC/"ReelCommentPages.java",SRC/"FeedMuteRules.java",p])],check=True)
 @classmethod
 def tearDownClass(cls):cls.temp.cleanup()
 def run_case(self,name):subprocess.run(["java","-cp",self.temp.name,"com.feurstagram.extension.SocialHarness",name],check=True)
 def test_native_acknowledgement_required(self):self.run_case("actions")
 def test_comments_are_bounded_and_deduplicated(self):self.run_case("comments")
if __name__=="__main__":unittest.main()
