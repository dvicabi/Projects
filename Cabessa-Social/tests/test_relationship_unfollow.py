"""Test the production single-target unfollow transaction with deterministic native doubles."""
import subprocess
import tempfile
import unittest
from pathlib import Path
from test_following_loader import STUBS

ROOT=Path(__file__).resolve().parents[1]
SRC=ROOT/"extensions/extension/src/main/java/com/feurstagram/extension"
FOLLOWING=r'''package com.feurstagram.extension;
import android.app.Activity;
public class FollowingNative {
 static Object active=new Object();static String owner="7";static int cancels;
 public static Object session(Activity a){return active;}
 public static String owner(Object s){return s==active?owner:null;}
 public static void cancel(Object r){cancels++;}
}'''
STATUS=r'''package com.feurstagram.extension;
import android.app.Activity;
final class RelationshipStatusCheck {
 interface Listener {void result(RelationshipStatusEvidence.Result r);}
 static Listener pending;static String target;static int reads;static boolean available=true;
 RelationshipStatusCheck(Activity a,String owner){}
 boolean start(String id,Listener next){
  if(!available||pending!=null)return false;
  reads++;target=id;pending=next;return true;
 }
 static void reply(RelationshipStatusEvidence.Result r){
  Listener l=pending;pending=null;if(l==null)throw new AssertionError("No read pending");l.result(r);
 }
 void cancel(){pending=null;}
 void close(){cancel();}
}'''
STATUS_NATIVE=r'''package com.feurstagram.extension;
public final class RelationshipStatusNative {
 public static boolean allowed(String a,String b,String t){
  return FeedMuteRules.id(a)!=null&&a.equals(b)&&FeedMuteRules.id(t)!=null&&!a.equals(t);
 }
}'''
EXCLUSIONS=r'''package com.feurstagram.extension;
import android.app.Activity;
final class RelationshipExclusions {
 static boolean valid=true,kept=false;
 static class Snapshot {
  final boolean valid=RelationshipExclusions.valid;
  boolean contains(String target){return kept;}
 }
 static Snapshot snapshot(Activity a,String owner){return new Snapshot();}
}'''
HARNESS=r'''package com.feurstagram.extension;
import android.app.Activity;
import android.os.Handler;
import java.util.*;
public class UnfollowHarness {
 static void check(boolean x,String m){if(!x)throw new AssertionError(m);}
 static RelationshipStatusEvidence.Result result(boolean following,boolean followedBy){
  return new RelationshipStatusEvidence.Result(following,followedBy);
 }
 static final List<RelationshipUnfollow.Outcome> outcomes=new ArrayList<>();
 static RelationshipUnfollow controller(){
  return new RelationshipUnfollow(new Activity(),"7");
 }
 static void start(RelationshipUnfollow c){
  check(c.startConfirmed("12",outcomes::add),"explicit confirmed operation");
 }
 static void expect(RelationshipUnfollow.Outcome value){
  check(outcomes.size()==1&&outcomes.get(0)==value,"unexpected outcome "+outcomes);
 }
 static void successful(){
  var c=controller();start(c);
  check(c.running()&&RelationshipUnfollowNative.writes==0&&RelationshipStatusCheck.reads==1,"first read before write");
  check(!c.startConfirmed("13",outcomes::add),"parallel operation refused");
  RelationshipStatusCheck.reply(result(true,false));
  check(RelationshipUnfollowNative.writes==1&&c.mayHaveSent(),"one write");
  var cb=RelationshipUnfollowNative.callback;
  cb.success(Boolean.TRUE);cb.success(Boolean.TRUE);Handler.drain();
  check(RelationshipStatusCheck.reads==2&&outcomes.isEmpty(),"callback not proof; independent readback");
  RelationshipStatusCheck.reply(result(false,false));
  expect(RelationshipUnfollow.Outcome.REMOVED);
  check(!c.running()&&RelationshipUnfollowNative.writes==1,"settled once");
  c.close();
 }
 static void mutual(){
  var c=controller();start(c);RelationshipStatusCheck.reply(result(true,true));
  expect(RelationshipUnfollow.Outcome.NOW_MUTUAL);check(RelationshipUnfollowNative.writes==0,"no removal of mutual account");
 }
 static void protectedTarget(){
  var c=controller();start(c);RelationshipExclusions.kept=true;
  RelationshipStatusCheck.reply(result(true,false));expect(RelationshipUnfollow.Outcome.PROTECTED);
  check(RelationshipUnfollowNative.writes==0,"recheck protection before write");
  check(!c.startConfirmed("12",outcomes::add),"protected cannot start");
 }
 static void unknown(){
  var c=controller();start(c);RelationshipStatusCheck.reply(null);
  expect(RelationshipUnfollow.Outcome.NOT_VERIFIED);check(RelationshipUnfollowNative.writes==0,"unknown precheck is not negative");
 }
 static void alreadyGone(){
  var c=controller();start(c);RelationshipStatusCheck.reply(result(false,false));
  expect(RelationshipUnfollow.Outcome.NOT_FOLLOWING);check(RelationshipUnfollowNative.writes==0,"no unnecessary write");
 }
 static void timeout(){
  var c=controller();start(c);RelationshipStatusCheck.reply(result(true,false));
  var cb=RelationshipUnfollowNative.callback;
  Handler.run(20000);check(RelationshipStatusCheck.reads==2&&RelationshipUnfollowNative.writes==1&&FollowingNative.cancels==1,"timeout reads once, no retry");
  cb.success(Boolean.TRUE);Handler.drain();check(RelationshipStatusCheck.reads==2,"late write callback ignored");
  RelationshipStatusCheck.reply(null);expect(RelationshipUnfollow.Outcome.UNKNOWN);
 }
 static void rejected(){
  var c=controller();start(c);RelationshipStatusCheck.reply(result(true,false));
  RelationshipUnfollowNative.callback.failure(null);Handler.drain();
  RelationshipStatusCheck.reply(result(true,false));
  expect(RelationshipUnfollow.Outcome.STILL_FOLLOWING);check(RelationshipUnfollowNative.writes==1,"no retry after failure");
 }
 static void ambiguousButGone(){
  var c=controller();start(c);RelationshipStatusCheck.reply(result(true,false));
  RelationshipUnfollowNative.callback.failure(null);Handler.drain();
  RelationshipStatusCheck.reply(result(false,false));expect(RelationshipUnfollow.Outcome.NOT_FOLLOWING);
 }
 static void cancellation(){
  var c=controller();start(c);var old=RelationshipStatusCheck.pending;c.cancel();
  old.result(result(true,false));check(RelationshipUnfollowNative.writes==0&&outcomes.isEmpty(),"cancel precheck blocks write");
  start(c);RelationshipStatusCheck.reply(result(true,false));var cb=RelationshipUnfollowNative.callback;
  c.cancel();cb.success(Boolean.TRUE);Handler.drain();check(!c.running()&&outcomes.isEmpty()&&RelationshipStatusCheck.pending==null,"cancel write ignores late callback");
 }
 static void switched(){
  var c=controller();start(c);FollowingNative.active=new Object();
  RelationshipStatusCheck.reply(result(true,false));check(RelationshipUnfollowNative.writes==0&&outcomes.isEmpty()&&!c.running(),"session replacement blocks write");
  check(!c.startConfirmed("12",outcomes::add),"stale controller refused");
 }
 public static void main(String[] args){
  switch(args[0]){
   case "success":successful();break;case "mutual":mutual();break;case "protected":protectedTarget();break;
   case "unknown":unknown();break;case "already":alreadyGone();break;case "timeout":timeout();break;
   case "rejected":rejected();break;case "ambiguous":ambiguousButGone();break;case "cancel":cancellation();break;
   case "switched":switched();break;default:throw new AssertionError(args[0]);
  }
 }
}'''
class RelationshipUnfollowTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.tmp=tempfile.TemporaryDirectory();root=Path(cls.tmp.name);paths=[]
  def put(name,body):
   p=root/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(body,encoding="utf-8");paths.append(p)
  for name,body in STUBS.items():
   if name.startswith("android/"):put(name,body)
  put("FollowingNative.java",FOLLOWING)
  put("RelationshipStatusNative.java",STATUS_NATIVE)
  put("RelationshipStatusCheck.java",STATUS)
  put("RelationshipExclusions.java",EXCLUSIONS)
  native=(SRC/"RelationshipUnfollowNative.java").read_text()
  native=native.replace("static Object request(Activity activity,Object session,String owner,String target,RelationshipUnfollowCallback callback){return null;}",
   "static int writes;static RelationshipUnfollowCallback callback;static Object request(Activity activity,Object session,String owner,String target,RelationshipUnfollowCallback cb){if(!allowed(activity,session,owner,target))return null;writes++;callback=cb;return new Object();}")
  native=native.replace("static boolean acknowledged(Object response){return false;}","static boolean acknowledged(Object response){return Boolean.TRUE.equals(response);}")
  put("RelationshipUnfollowNative.java",native);put("UnfollowHarness.java",HARNESS)
  paths.extend(SRC/n for n in ("FeedMuteRules.java","RelationshipStatusEvidence.java","RelationshipUnfollow.java","RelationshipUnfollowCallback.java"))
  subprocess.run(["javac","-encoding","UTF-8","-d",cls.tmp.name,*map(str,paths)],check=True)
 @classmethod
 def tearDownClass(cls):cls.tmp.cleanup()
 def case(self,*names):
  for name in names:
   subprocess.run(["java","-cp",self.tmp.name,"com.feurstagram.extension.UnfollowHarness",name],check=True)
 def test_write_requires_readback_and_cannot_duplicate(self):self.case("success")
 def test_mutual_unknown_and_already_removed_do_not_write(self):self.case("mutual","unknown","already")
 def test_protection_is_rechecked(self):self.case("protected")
 def test_timeout_and_failed_write_read_back_without_retry(self):self.case("timeout","rejected","ambiguous")
 def test_cancel_and_account_switch(self):self.case("cancel","switched")
