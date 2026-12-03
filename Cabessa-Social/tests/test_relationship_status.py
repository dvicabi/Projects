"""Direct friendship status: real Java evidence and controller, deterministic native doubles."""
import subprocess
import tempfile
import unittest
from pathlib import Path
from test_following_loader import STUBS

ROOT=Path(__file__).resolve().parents[1]
SRC=ROOT/"extensions/extension/src/main/java/com/feurstagram/extension"
FOLLOWING=r'''package com.feurstagram.extension;
public class FollowingNative {
 static Object active=new Object();static String owner="7";static int cancels;
 public static Object session(android.app.Activity a){return active;}
 public static String owner(Object s){return s==active?owner:null;}
 public static void cancel(Object r){cancels++;}
}'''
HARNESS=r'''package com.feurstagram.extension;
import android.app.Activity;
import android.os.Handler;
public class StatusHarness {
 enum Token {VALUE_TRUE,VALUE_FALSE,VALUE_NULL,VALUE_STRING}
 static void check(boolean x,String why){if(!x)throw new AssertionError(why);}
 static void fields(Object obj,Token f,Token by){RelationshipStatusEvidence.observe(obj,"following",f);RelationshipStatusEvidence.observe(obj,"followed_by",by);}
 static void evidence(){
  Object a=new Object(),b=new Object();
  fields(a,Token.VALUE_TRUE,Token.VALUE_FALSE);
  long t=RelationshipStatusEvidence.begin();check(t!=0,"begin");check(RelationshipStatusEvidence.begin()==0,"single capture");
  check(RelationshipStatusEvidence.take(t,a)==null,"inactive parsing does not count");
  t=RelationshipStatusEvidence.begin();fields(a,Token.VALUE_TRUE,Token.VALUE_FALSE);
  check(RelationshipStatusEvidence.take(t,b)==null,"object identity");
  t=RelationshipStatusEvidence.begin();fields(a,Token.VALUE_TRUE,Token.VALUE_FALSE);
  var r=RelationshipStatusEvidence.take(t,a);check(r!=null&&r.following&&!r.followedBy,"explicit booleans");
  t=RelationshipStatusEvidence.begin();RelationshipStatusEvidence.observe(a,"followed_by",Token.VALUE_FALSE);
  check(RelationshipStatusEvidence.take(t,a)==null,"missing primitive cannot become false");
  t=RelationshipStatusEvidence.begin();fields(a,Token.VALUE_NULL,Token.VALUE_FALSE);
  check(RelationshipStatusEvidence.take(t,a)==null,"JSON null is not false");
  t=RelationshipStatusEvidence.begin();fields(a,Token.VALUE_STRING,Token.VALUE_TRUE);
  check(RelationshipStatusEvidence.take(t,a)==null,"string is not boolean");
  t=RelationshipStatusEvidence.begin();fields(a,Token.VALUE_TRUE,Token.VALUE_TRUE);RelationshipStatusEvidence.observe(a,"following",Token.VALUE_FALSE);
  check(RelationshipStatusEvidence.take(t,a)==null,"duplicate field invalidates");
  t=RelationshipStatusEvidence.begin();fields(a,Token.VALUE_FALSE,Token.VALUE_TRUE);
  check(RelationshipStatusEvidence.take(t+1,a)==null,"wrong ticket");
  r=RelationshipStatusEvidence.take(t,a);check(r!=null&&!r.following&&r.followedBy,"right ticket");
  t=RelationshipStatusEvidence.begin();RelationshipStatusEvidence.cancel(t);check(RelationshipStatusEvidence.take(t,a)==null,"cancel");
  t=RelationshipStatusEvidence.begin();fields(a,Token.VALUE_TRUE,Token.VALUE_FALSE);
  check(RelationshipStatusEvidence.take(t,null)==null,"null callback never matches cleared weak ref");
  t=RelationshipStatusEvidence.begin();java.util.List<Object> retained=new java.util.ArrayList<>();
  for(int i=0;i<257;i++){Object model=new Object();retained.add(model);fields(model,Token.VALUE_TRUE,Token.VALUE_FALSE);}
  check(RelationshipStatusEvidence.take(t,retained.get(0))==null,"overflow fails closed");
  t=RelationshipStatusEvidence.begin();fields(a,Token.VALUE_TRUE,Token.VALUE_TRUE);
  check(RelationshipStatusEvidence.take(t,a)!=null,"capture usable after overflow");
 }
 static void controller(){
  Activity a=new Activity();RelationshipStatusCheck c=new RelationshipStatusCheck(a,"7");final int[] called={0};final RelationshipStatusEvidence.Result[] last={null};
  RelationshipStatusCheck.Listener listener=r->{called[0]++;last[0]=r;};
  check(!c.start("7",listener)&&!c.start("bad",listener),"invalid target");
  check(c.start("12",listener)&&c.running()&&!c.start("13",listener),"one request");
  var old=RelationshipStatusNative.callback;Object response=new Object();
  fields(response,Token.VALUE_TRUE,Token.VALUE_FALSE);old.success(response);old.success(response);Handler.drain();
  check(called[0]==1&&last[0]!=null&&!last[0].followedBy&&!c.running(),"one verified response");
  check(c.start("13",listener),"next");
  old.success(response);Handler.drain();check(c.running()&&called[0]==1,"late callback ignored");
  Handler.run(15000);check(called[0]==2&&last[0]==null&&FollowingNative.cancels==1&&!c.running(),"timeout unknown");
  check(c.start("14",listener),"next after timeout");
  RelationshipStatusNative.callback.success(new Object());Handler.drain();check(called[0]==3&&last[0]==null,"missing fields unknown");
  check(c.start("14",listener),"start failed acknowledgment");
  Object denied=new Object();fields(denied,Token.VALUE_TRUE,Token.VALUE_FALSE);
  RelationshipStatusNative.ok=false;RelationshipStatusNative.callback.success(denied);Handler.drain();RelationshipStatusNative.ok=true;
  check(called[0]==4&&last[0]==null,"unacknowledged response unknown");
  check(c.start("15",listener),"start before cancel");var cancelled=RelationshipStatusNative.callback;c.cancel();
  cancelled.success(response);Handler.drain();check(called[0]==4&&!c.running(),"cancel no late result");
  check(c.start("16",listener),"start before account change");FollowingNative.active=new Object();
  RelationshipStatusNative.callback.success(response);Handler.drain();check(called[0]==4&&!c.running(),"changed session no result");
  check(!c.start("17",listener),"stale account cannot request");c.close();
 }
 public static void main(String[] args){
  check(RelationshipStatusNative.allowed("7","7","12"),"own status");
  check(!RelationshipStatusNative.allowed("7","8","12")&&!RelationshipStatusNative.allowed("7","7","7")&&!RelationshipStatusNative.allowed("7","7","12/"),"invalid identities");
  if(args[0].equals("evidence"))evidence();else controller();
 }
}'''
class RelationshipStatusTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.tmp=tempfile.TemporaryDirectory();root=Path(cls.tmp.name);paths=[]
  def put(name,body):
   p=root/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(body,encoding="utf-8");paths.append(p)
  for name,body in STUBS.items():
   if name.startswith("android/"):put(name,body)
  put("FollowingNative.java",FOLLOWING)
  native=(SRC/"RelationshipStatusNative.java").read_text()
  native=native.replace("public static Object request(Object session,String owner,String target,RelationshipStatusCallback callback){return null;}",
   "static RelationshipStatusCallback callback; public static Object request(Object session,String owner,String target,RelationshipStatusCallback cb){if(!allowed(FollowingNative.owner(session),owner,target))return null;callback=cb;return new Object();}")
  native=native.replace("public static boolean acknowledged(Object response){return false;}","static boolean ok=true;public static boolean acknowledged(Object response){return ok&&response!=null;}")
  put("RelationshipStatusNative.java",native);put("StatusHarness.java",HARNESS)
  paths.extend(SRC/n for n in ("FeedMuteRules.java","RelationshipStatusEvidence.java","RelationshipStatusCallback.java","RelationshipStatusCheck.java"))
  subprocess.run(["javac","-encoding","UTF-8","-d",cls.tmp.name,*map(str,paths)],check=True)
 @classmethod
 def tearDownClass(cls):cls.tmp.cleanup()
 def case(self,name):subprocess.run(["java","-cp",self.tmp.name,"com.feurstagram.extension.StatusHarness",name],check=True)
 def test_explicit_boolean_evidence(self):self.case("evidence")
 def test_single_request_and_lifecycle(self):self.case("controller")
