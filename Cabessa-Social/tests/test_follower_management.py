"""Production Java relationship comparison: complete pages, stable IDs, fail-closed results."""
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT=Path(__file__).resolve().parents[1]
SRC=ROOT/"extensions/extension/src/main/java/com/feurstagram/extension"
HARNESS=r'''package com.feurstagram.extension;
import java.util.*;
public class RelationshipHarness {
 static void check(boolean ok,String m){if(!ok)throw new AssertionError(m);}
 static FollowingDirectory.Account a(String id,String name){return new FollowingDirectory.Account(id,name);}
 static FollowingDirectory complete(FollowingDirectory.Account... accounts){
  FollowingDirectory d=new FollowingDirectory();
  check(d.append(null,Arrays.asList(accounts),null,false),"complete fixture");return d;
 }
 public static void main(String[] args){
  FollowingDirectory outgoing=complete(a("1","old_handle"),a("2","same_handle"),a("3","outgoing"));
  FollowingDirectory incoming=complete(a("1","new_handle"),a("4","same_handle"),a("5","incoming"));
  check(RelationshipComparison.select(outgoing,incoming,RelationshipComparison.Mode.MUTUAL,"").size()==1,"stable ID over name");
  check(RelationshipComparison.select(outgoing,incoming,RelationshipComparison.Mode.NOT_FOLLOWING_BACK,"").size()==2,"nonreciprocal");
  check(RelationshipComparison.select(outgoing,incoming,RelationshipComparison.Mode.NOT_FOLLOWED_BACK,"").size()==2,"fans");
  check(RelationshipComparison.select(outgoing,incoming,RelationshipComparison.Mode.NOT_FOLLOWING_BACK,"@SAME").get(0).id.equals("2"),"search and ID");
  check(RelationshipComparison.relationship(outgoing,incoming,"1")==RelationshipComparison.Mode.MUTUAL,"mutual recheck");
  check(RelationshipComparison.relationship(outgoing,incoming,"2")==RelationshipComparison.Mode.NOT_FOLLOWING_BACK,"outgoing recheck");
  check(RelationshipComparison.relationship(outgoing,incoming,"4")==RelationshipComparison.Mode.NOT_FOLLOWED_BACK,"incoming recheck");
  check(RelationshipComparison.relationship(outgoing,incoming,"999")==null,"unknown ID");
  RelationshipComparison.Index index=RelationshipComparison.index(outgoing,incoming);
  check(index!=null&&index.count(RelationshipComparison.Mode.MUTUAL)==1,"indexed mutual");
  check(index.count(RelationshipComparison.Mode.NOT_FOLLOWING_BACK)==2,"indexed nonreciprocal");
  check(index.search(RelationshipComparison.Mode.NOT_FOLLOWING_BACK,"@SAME").get(0).id.equals("2"),"indexed search");
  check(index.search(RelationshipComparison.Mode.NOT_FOLLOWED_BACK,"").size()==2,"indexed incoming");
  try{index.search(RelationshipComparison.Mode.MUTUAL,"").clear();throw new AssertionError("mutable index");}catch(UnsupportedOperationException expected){}
  FollowingDirectory partial=new FollowingDirectory();
  check(partial.append(null,List.of(a("5","incoming")),"more",true),"partial fixture");
  for(RelationshipComparison.Mode mode:RelationshipComparison.Mode.values()){
   check(RelationshipComparison.select(outgoing,partial,mode,"").isEmpty(),"partial incoming fails closed");
   check(RelationshipComparison.select(partial,incoming,mode,"").isEmpty(),"partial outgoing fails closed");
  }
  check(RelationshipComparison.relationship(outgoing,partial,"1")==null,"no partial recheck");
  partial.fail("timeout");
  check(!RelationshipComparison.ready(outgoing,partial),"failure cannot become complete");
  check(RelationshipComparison.index(outgoing,partial)==null,"no partial index");
  check(RelationshipComparison.select(outgoing,complete(),RelationshipComparison.Mode.NOT_FOLLOWING_BACK,"").size()==3,"explicit empty");
  check(RelationshipComparison.select(complete(),incoming,RelationshipComparison.Mode.NOT_FOLLOWED_BACK,"").size()==3,"explicit no outgoing");
  outgoing.reset();check(!RelationshipComparison.ready(outgoing,incoming),"refresh invalidates");
  check(FollowingPageNative.requestAllowed("7","friendships/7/followers/",null),"own followers");
  check("reel_viewer_settings_page".equals(FollowingPageNative.requestModule("7","friendships/7/followers/")),"follower module");
  check("subscription_notification_management_page".equals(FollowingPageNative.requestModule("7","friendships/7/following/")),"following module");
  check(FollowingPageNative.requestModule("7","friendships/8/followers/")==null,"foreign module");
  check(FollowingPageNative.requestModule("7","friendships/7/followers/?query=x")==null,"filtered module");
  check(FollowingPageNative.requestModule("7","friendships/7/destroy/")==null,"write module");
  check(FollowingPageNative.requestModule(null,"friendships/7/followers/")==null,"missing owner");
  check(FollowingPageNative.requestAllowed("7","friendships/7/followers/","opaque+/=x"),"own continuation");
  check(!FollowingPageNative.requestAllowed("7","friendships/8/followers/",null),"foreign owner");
  check(!FollowingPageNative.requestAllowed("7","friendships/7/followers/?query=x",null),"filtered route");
  check(!FollowingPageNative.requestAllowed("7","friendships/7/destroy/",null),"mutations disallowed");
  check(!FollowingPageNative.requestAllowed("7","friendships/7/followers/"," "), "invalid cursor");
 }
}'''
class RelationshipTests(unittest.TestCase):
 def test_relationships(self):
  with tempfile.TemporaryDirectory() as tmp:
   root=Path(tmp)
   harness=root/"RelationshipHarness.java";harness.write_text(HARNESS)
   stub=root/"FollowingNative.java";stub.write_text('package com.feurstagram.extension; public class FollowingNative {public static String cursor(Object response){return null;}}')
   subprocess.run(["javac","-encoding","UTF-8","-d",tmp,*map(str,[SRC/"FeedMuteRules.java",SRC/"FollowingDirectory.java",SRC/"FollowingPageNative.java",SRC/"RelationshipComparison.java",harness,stub])],check=True)
   subprocess.run(["java","-cp",tmp,"com.feurstagram.extension.RelationshipHarness"],check=True)
if __name__=="__main__":unittest.main()
