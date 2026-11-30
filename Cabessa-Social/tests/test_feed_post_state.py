"""Production local post state, identity and delivery boundary with local preference doubles."""
from pathlib import Path
import subprocess, tempfile, unittest
from test_feed_mutes import STUBS
ROOT=Path(__file__).resolve().parents[1]
SRC=ROOT/"extensions/extension/src/main/java/com/feurstagram/extension"
HARNESS=r'''package com.feurstagram.extension;
import java.util.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
public class PostHarness {
 static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
 static String filter(String owner,String body){
  ByteBuffer result=new FollowingMuteFilter(owner).filter(ByteBuffer.wrap(body.getBytes(StandardCharsets.UTF_8)));
  byte[] bytes=new byte[result.remaining()];result.get(bytes);return new String(bytes,StandardCharsets.UTF_8);
 }
 public static void main(String[] args){
  android.content.Context c=Config.context;
  String post=FeedPostKey.of("12","99");
  check("12_99".equals(post)&&post.equals(FeedPostKey.of("12_99","99")),"canonical key");
  check(FeedPostKey.of("12_98","99")==null&&FeedPostKey.of("12_99_3","99")==null,"mismatched ownership");
  check(FeedPostKey.of("bad","99")==null&&!FeedPostKey.valid("12_99/x"),"malformed");
  check(!FeedDeliveryLedger.matches("100",post,"99"),"unknown delivery");
  String payload="{\"feed_items\":[{\"media_or_ad\":{\"id\":\"12_99\",\"pk\":\"12\",\"user\":{\"pk\":99,\"username\":\"friend\"}}}],\"next_max_id\":\"cursor\"}";
  check(filter("100",payload).equals(payload),"initial feed retained");
  check(FeedDeliveryLedger.matches("100",post,"99"),"delivery ledger");
  check(!FeedDeliveryLedger.matches("200",post,"99"),"ledger scoped");
  check(FeedPostState.snapshot(c,"100").viewed.isEmpty(),"download counted as viewed");
  check(FeedPostState.mark(c,"100",post,true),"explicit mark");
  check(FeedPostState.snapshot(c,"100").viewed.contains(post),"mark persisted");
  check(!FeedPostState.snapshot(c,"200").viewed.contains(post),"marks crossed accounts");
  check(filter("100",payload).equals(payload),"filter disabled by default");
  check(FeedPostState.setFilter(c,"100",true),"enable viewed filter");
  check(filter("100",payload).equals("{\"feed_items\":[],\"next_max_id\":\"cursor\"}"),"viewed-only removal keeps cursor");
  check(filter("200",payload).equals(payload),"other account retains item");
  String malformed=payload.replace("12_99","12_98");
  check(filter("100",malformed).equals(malformed),"unknown item retained");
  String conflict=payload.replace("\"pk\":\"12\"","\"pk\":\"13\"");
  check(filter("100",conflict).equals(conflict),"conflicting post IDs retained");
  check(FeedPostState.setFilter(c,"100",false),"show marked again");
  check(filter("100",payload).equals(payload),"show again");
  c.readFail=true;check(!FeedPostState.mark(c,"100","13_99",true),"read failure rejected");
  c.readFail=false;check(FeedPostState.snapshot(c,"100").viewed.contains(post),"read failure destroyed marks");
  c.fail=true;check(!FeedPostState.mark(c,"100",post,false),"write failure reported");c.fail=false;
  check(FeedPostState.snapshot(c,"100").viewed.contains(post),"failed unmark preserved");
  check(FeedPostState.restartRequired("100")&&!FeedPostState.mark(c,"100",post,false),"failed rollback requires restart before another edit");
  check(FeedPostState.mark(c,"200",post,true)&&FeedPostState.mark(c,"200",post,false)&&FeedPostState.snapshot(c,"200").viewed.isEmpty(),"undo on independent valid account");
  check("https://www.instagram.com/reel/Ab_9-x/".equals(ReelDetails.shareUrl("Ab_9-x")),"canonical link");
  for(String s:new String[]{"https://cdninstagram.com/path?token=abc","abc?x=1","../post","a/b"," ",""})check(ReelDetails.shareUrl(s)==null,"unsafe share source");
  for(int i=0;i<6100;i++)FeedDeliveryLedger.remember("300",i+"_99","99");
  check(!FeedDeliveryLedger.matches("100",post,"99"),"ledger bounded");
 }
}'''
class FeedPostStateTests(unittest.TestCase):
 def test_local_marks_and_feed_boundary(self):
  with tempfile.TemporaryDirectory() as tmp:
   paths=[]
   for name,content in STUBS.items():
    if name.endswith("MuteHarness.java"):continue
    p=Path(tmp)/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(content);paths.append(str(p))
   harness=Path(tmp)/"PostHarness.java";harness.write_text(HARNESS);paths.append(str(harness))
   paths += [str(SRC/n) for n in ["FeedMuteRules.java","ScopedFeedMutes.java","ScopedContentMutes.java","FeedAuthor.java","FeedPostKey.java","FeedDeliveryLedger.java","FeedPostState.java","FollowingMuteFilter.java","ReelDetails.java"]]
   subprocess.run(["javac","-encoding","UTF-8","-d",tmp,*paths],check=True)
   subprocess.run(["java","-cp",tmp,"com.feurstagram.extension.PostHarness"],check=True)
if __name__=="__main__":unittest.main()
