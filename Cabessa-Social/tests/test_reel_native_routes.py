"""Behavioral tests for native sheet authority; no account action or Android device."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[1]
SRC=ROOT/'extensions/extension/src/main/java/com/feurstagram/extension'
HARNESS=r'''
package com.feurstagram.extension;
public final class RoutePermitHarness {
 private static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
 private static final Object session=new Object(),media=new Object();
 private static ReelRoutePermit permit(){return ReelRoutePermit.create(1,session,media,"11","123","123_22",100);}
 public static void main(String[] args){
  String mode=args[0];
  if(mode.equals("identity")){
   ReelRoutePermit p=permit();check(p!=null,"valid Direct permit");
   check(p.identity(session,media,"11","123_22"),"exact owner/session/media");
   check(!p.identity(new Object(),media,"11","123_22"),"replacement session with same user");
   check(!p.identity(session,new Object(),"11","123_22"),"replacement media object");
   check(!p.identity(session,media,"12","123_22"),"other signed-in owner");
   check(!p.identity(session,media,null,"123_22"),"ended session");
   check(!p.identity(session,media,"11","124_22"),"different video");
   check(!p.identity(session,media,"11","123_23"),"different creator");
   check(!p.identity(session,media,"11",null),"missing media identity");
  }else if(mode.equals("one_use")){
   ReelRoutePermit p=permit();check(p.pending(101)&&!p.active(),"pending before create");
   check(!p.consume(new Object(),media,"11","123_22",101)&&p.pending(101),"bad claimant cannot consume");
   check(p.consume(session,media,"11","123_22",101),"first Activity consumes");
   check(p.active()&&!p.pending(102),"consumed exactly once");
   check(!p.consume(session,media,"11","123_22",102),"duplicate/recreated Activity rejected");
   p.close();check(!p.active()&&!p.identity(session,media,"11","123_22"),"destroy closes capability");
   check(!p.consume(session,media,"11","123_22",103),"closed capability cannot reopen");
   p.close();check(!p.active(),"repeat destroy harmless");
  }else if(mode.equals("timeout")){
   ReelRoutePermit p=permit();check(!p.pending(99),"clock reversal rejected");
   check(p.pending(100+ReelRoutePermit.LAUNCH_TTL_NANOS-1),"last valid instant");
   check(!p.pending(100+ReelRoutePermit.LAUNCH_TTL_NANOS),"deadline expires");
   check(!p.consume(session,media,"11","123_22",100+ReelRoutePermit.LAUNCH_TTL_NANOS),"late Activity rejected");
   p=permit();p.close();check(!p.pending(101),"cancel before Activity");
  }else if(mode.equals("inputs")){
   check(ReelRoutePermit.create(2,session,media,"11","123_22","123_22",0)!=null,"report same canonical media");
   check(ReelRoutePermit.create(3,session,media,"11","123","123_22",0)==null,"unsupported route");
   check(ReelRoutePermit.create(1,null,media,"11","123","123_22",0)==null,"missing native session");
   check(ReelRoutePermit.create(1,session,null,"11","123","123_22",0)==null,"missing native media");
   check(ReelRoutePermit.create(1,session,media,"user","123","123_22",0)==null,"owner must stable numeric ID");
   check(ReelRoutePermit.create(1,session,media,"11","124","123_22",0)==null,"selected media mismatch");
   check(ReelRoutePermit.create(1,session,media,"11","123_23","123_22",0)==null,"selected author mismatch");
   check(ReelRoutePermit.create(1,session,media,"11","123","123",0)==null,"canonical author required");
   check(ReelRoutePermit.create(1,session,media,"11","123","123_22_33",0)==null,"ambiguous identifier");
  }else throw new AssertionError(mode);
 }
}
'''

class NativeRoutePermitTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.tmp=tempfile.TemporaryDirectory()
  harness=Path(cls.tmp.name)/'RoutePermitHarness.java';harness.write_text(HARNESS)
  names=('ReelRoutePermit.java','FeedPostKey.java','FeedMuteRules.java','SharedReelRequestGate.java','RequestPolicy.java')
  subprocess.run(['javac','-encoding','UTF-8','-d',cls.tmp.name,*[str(SRC/n) for n in names],str(harness)],check=True)
 @classmethod
 def tearDownClass(cls):cls.tmp.cleanup()
 def run_case(self,mode):
  subprocess.run(['java','-cp',self.tmp.name,'com.feurstagram.extension.RoutePermitHarness',mode],check=True)
 def test_exact_owner_session_media_identity(self):self.run_case('identity')
 def test_single_use_and_destruction(self):self.run_case('one_use')
 def test_pending_timeout_and_cancellation(self):self.run_case('timeout')
 def test_selected_media_and_route_validation(self):self.run_case('inputs')

if __name__=='__main__':unittest.main()
