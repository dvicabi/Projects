"""A feed exclusion must be bound to one unambiguous direct author identity."""
from pathlib import Path
import subprocess,tempfile,unittest
ROOT=Path(__file__).resolve().parents[1]
SRC=ROOT/'extensions/extension/src/main/java/com/feurstagram/extension'
HARNESS=r'''package com.feurstagram.extension;
import java.nio.charset.StandardCharsets;
class FeedAuthorHarness {
 static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
 static FeedAuthor read(String user){return FeedAuthor.fromItem(("{\"media_or_ad\":{\"id\":\"12_99\",\"pk\":12,\"user\":{"+user+"}}}").getBytes(StandardCharsets.UTF_8));}
 public static void main(String[] args){switch(args[0]){
 case "consistent":
  for(String ids:new String[]{"\"pk\":99","\"pk_id\":\"99\"","\"id\":\"99\"","\"pk\":99,\"pk_id\":\"99\",\"id\":\"99\""}){
   FeedAuthor a=read(ids+",\"username\":\"Friend\"");check(a!=null&&"99".equals(a.id)&&"friend".equals(a.username)&&"12_99".equals(a.postKey),"same canonical author");
  }break;
 case "contradictions":
  for(String ids:new String[]{"\"pk\":99,\"pk_id\":98","\"pk\":99,\"id\":98","\"pk_id\":99,\"id\":98","\"pk\":99,\"pk\":99"})
   check(read(ids+",\"username\":\"friend\"")==null,"conflicting or duplicate author identity rejected");break;
 case "invalid":
  for(String ids:new String[]{"\"pk\":null,\"id\":99","\"pk\":true,\"id\":99","\"pk\":1e2,\"id\":99","\"pk\":\"bad\",\"id\":99","\"pk\":{},\"id\":99","\"pk\":[],\"id\":99"})
   check(read(ids+",\"username\":\"friend\"")==null,"invalid present identity cannot fall back");break;
 case "scope":
  String body="{\"media_or_ad\":{\"id\":\"12_99\",\"caption\":{\"user\":{\"pk\":98,\"username\":\"hidden\"}},\"user\":{\"pk\":99,\"username\":\"friend\"}}}";
  FeedAuthor a=FeedAuthor.fromItem(body.getBytes(StandardCharsets.UTF_8));check(a!=null&&a.id.equals("99"),"caption user is not direct author");
  check(FeedAuthor.fromItem("{\"nested\":{\"media_or_ad\":{\"user\":{\"pk\":99,\"username\":\"friend\"}}}}".getBytes(StandardCharsets.UTF_8))==null,"nested delivery does not grant feed identity");break;
 default:throw new AssertionError(args[0]);
 }}
}'''
class FeedAuthorIdentityTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.tmp=tempfile.TemporaryDirectory();h=Path(cls.tmp.name)/'FeedAuthorHarness.java';h.write_text(HARNESS)
  subprocess.run(['javac','-encoding','UTF-8','-d',cls.tmp.name,*[str(SRC/n) for n in ('FeedAuthor.java','FeedMuteRules.java','FeedPostKey.java')],str(h)],check=True)
 @classmethod
 def tearDownClass(cls):cls.tmp.cleanup()
 def case(self,mode):subprocess.run(['java','-cp',self.tmp.name,'com.feurstagram.extension.FeedAuthorHarness',mode],check=True)
 def test_consistent_alternative_author_keys(self):self.case('consistent')
 def test_conflicting_and_duplicate_identity_keys(self):self.case('contradictions')
 def test_invalid_present_identity_never_falls_back(self):self.case('invalid')
 def test_only_direct_feed_author_is_actionable(self):self.case('scope')
if __name__=='__main__':unittest.main()
