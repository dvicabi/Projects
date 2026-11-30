"""Run the retained-feed policy with real account stores and native-boundary doubles."""
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_content_mutes import STUBS as CONTENT_STUBS

ROOT=Path(__file__).resolve().parents[1]
SRC=ROOT/'extensions/extension/src/main/java/com/feurstagram/extension'
STUBS={name:body for name,body in CONTENT_STUBS.items() if not name.endswith('ContentHarness.java')}
STUBS['android/content/Context.java']=STUBS['android/content/Context.java'].replace(
 'public boolean failReads;', 'public boolean failReads;public String failFile;').replace(
 'if(failReads)', 'if(failReads||(failFile!=null&&disk.getFileName().toString().equals(failFile+".properties")))')
STUBS.update({
 'com/feurstagram/extension/FeedCacheNative.java': '''package com.feurstagram.extension;
final class FeedCacheNative {
 static final class Row {final Media media;boolean broken;Row(Media value){media=value;}}
 static final class Media {String id,author;boolean reel;Media(String i,String a){id=i;author=a;}}
 static Object media(Object row){if(!(row instanceof Row))return null;if(((Row)row).broken)throw new IllegalStateException("native row");return ((Row)row).media;}
}''',
 'com/feurstagram/extension/FollowingNative.java': '''package com.feurstagram.extension;
final class FollowingNative {
 static final class Session {String id;boolean ended;int reads,endAt;Session(String id){this.id=id;}}
 static String owner(Object value){if(!(value instanceof Session))return null;Session s=(Session)value;s.reads++;if(s.endAt>0&&s.reads>=s.endAt)s.ended=true;return s.ended?null:s.id;}
}''',
 'com/feurstagram/extension/NativePostInfo.java': '''package com.feurstagram.extension;
final class NativePostInfo {static String mediaId(Object m){return ((FeedCacheNative.Media)m).id;}static String authorId(Object m){return ((FeedCacheNative.Media)m).author;}}''',
 'com/feurstagram/extension/Block.java': '''package com.feurstagram.extension;
final class Block {static boolean isReelMedia(Object m){return ((FeedCacheNative.Media)m).reel;}}''',
})
HARNESS=r'''package com.feurstagram.extension;
import java.util.*;import android.content.Context;import java.nio.ByteBuffer;import java.nio.charset.StandardCharsets;
public class FeedCacheHarness {
 static final Context c=Config.context;
 static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
 static FollowingNative.Session session(String id){return new FollowingNative.Session(id);}
 static FeedCacheNative.Row row(String id,String author){return new FeedCacheNative.Row(new FeedCacheNative.Media(id,author));}
 static void mute(String owner,String author,ScopedContentMutes.Target target){check(ScopedContentMutes.set(c,owner,author,"friend",target,true),"save exclusion");}
 static void viewed(String owner,String post){check(FeedPostState.mark(c,owner,post,true)&&FeedPostState.setFilter(c,owner,true),"save viewed choice");}
 static String stream(String owner,String input){
  FollowingMuteFilter filter=new FollowingMuteFilter(owner);java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();
  for(byte value:input.getBytes(StandardCharsets.UTF_8)){
   ByteBuffer source=ByteBuffer.wrap(new byte[]{value}).asReadOnlyBuffer();ByteBuffer result=filter.filter(source);
   check(source.position()==0,"stream does not consume source");while(result.hasRemaining())out.write(result.get());
  }
  return new String(out.toByteArray(),StandardCharsets.UTF_8);
 }
 public static void main(String[] args){switch(args[0]){
 case "ownership": {
  var first=session("100");var second=session("200");var candidate=row("12_99","99");
  check(!FeedCacheAccess.hide(first,candidate),"known feed candidate");
  check(FeedDeliveryLedger.matches("100","12_99","99")&&!FeedDeliveryLedger.matches("200","12_99","99"),"ledger belongs to supplied account");
  check(FeedCacheAccess.hide(null,candidate)&&FeedCacheAccess.hide(new Object(),candidate)&&FeedCacheAccess.hide(session("bad"),candidate),"unknown owner fails closed");
  first.ended=true;check(FeedCacheAccess.hide(first,candidate),"ended native session");
  check(!FeedCacheAccess.hide(second,candidate),"other account uses its own active session");
  check(FeedCacheAccess.hide(second,row("13_98","99"))&&FeedCacheAccess.hide(second,row("bad","99"))&&FeedCacheAccess.hide(second,row("13",null)),"conflicting media author identity rejected");
  break;
 }
 case "policies": {
  var first=session("100");var second=session("200");FeedCacheNative.Row hidden=row("12_99","99"),storyOnly=row("13_98","98");
  mute("100","99",ScopedContentMutes.Target.FEED);mute("100","98",ScopedContentMutes.Target.STORY);
  check(FeedCacheAccess.hide(first,hidden)&&!FeedCacheAccess.hide(first,storyOnly),"feed and Story exclusions stay independent");
  check(!FeedCacheAccess.hide(second,hidden),"feed selection isolated to owner");
  viewed("200","12_99");check(FeedCacheAccess.hide(second,hidden)&&!FeedCacheAccess.hide(second,row("14_99","99")),"viewed selection is exact post, not whole author");
  check(FeedPostState.setFilter(c,"200",false)&&!FeedCacheAccess.hide(second,hidden),"turn off viewed filter");
  Set<String> before=new HashSet<>(FeedPostState.snapshot(c,"100").viewed);int writes=c.commitCalls;
  for(int i=0;i<100;i++)FeedCacheAccess.hide(first,storyOnly);
  check(before.equals(FeedPostState.snapshot(c,"100").viewed)&&writes==c.commitCalls,"candidate reads never mark viewed or write preferences");
  break;
 }
 case "collections": {
  var owner=session("100");Object marker=new Object();FeedCacheNative.Row hidden=row("12_99","99"),seen=row("14_98","98"),visible=row("13_98","98"),reel=row("15_97","97");reel.media.reel=true;
  mute("100","99",ScopedContentMutes.Target.FEED);viewed("100","14_98");
  List<Object> original=Collections.unmodifiableList(Arrays.asList(marker,hidden,seen,visible,null,reel));
  List<?> result=FeedCacheAccess.filter(owner,original);
  check(result.equals(Arrays.asList(marker,visible,null)),"survivors and unrelated rows retain native order");
  check(original.size()==6&&original.get(1)==hidden,"native retained collection untouched");
  check(FeedDeliveryLedger.matches("100","13_98","98")&&!FeedDeliveryLedger.matches("100","12_99","99")&&!FeedDeliveryLedger.matches("100","14_98","98")&&!FeedDeliveryLedger.matches("100","15_97","97"),"only eligible media creates menu delivery evidence");
  check(FeedCacheAccess.filter(owner,List.of(hidden,seen,reel)).isEmpty(),"all hidden cache page becomes empty");
  List<Object> clean=List.of(marker,visible);check(FeedCacheAccess.filter(owner,clean)==clean,"unchanged native collection retained");
  check(FeedCacheAccess.filter(owner,null).isEmpty()&&FeedCacheAccess.filter(owner,Collections.nCopies(10001,visible)).isEmpty(),"bounded cache input");
  List<Object> unrelated=Arrays.asList(marker,null);check(FeedCacheAccess.filter(null,unrelated)==unrelated,"non-media native rows preserved even without an owner");
  break;
 }
 case "failures": {
  var owner=session("100");FeedCacheNative.Row hidden=row("12_99","99"),other=row("13_98","98");mute("100","99",ScopedContentMutes.Target.FEED);
  c.failCommits=2;check(!ScopedContentMutes.set(c,"100","99","friend",ScopedContentMutes.Target.FEED,false),"ambiguous feed unhide");
  check(FeedCacheAccess.hide(owner,hidden)&&!FeedCacheAccess.hide(owner,other),"uncertain feed memory never replaces confirmed policy");
  viewed("200","14_97");c.failCommits=2;check(!FeedPostState.mark(c,"200","14_97",false),"ambiguous viewed undo");
  check(FeedCacheAccess.hide(session("200"),row("14_97","97"))&&!FeedCacheAccess.hide(session("200"),row("15_97","97")),"uncertain viewed state uses confirmed exact posts");
  c.failReads=true;check(FeedCacheAccess.hide(session("300"),other),"unreadable unconfirmed policy denies native media");
  c.failReads=false;var broken=row("16_96","96");broken.broken=true;check(FeedCacheAccess.hide(owner,broken),"native accessor failure cannot deliver");
  break;
 }
 case "session_changes": {
  var owner=session("100");owner.endAt=2;var candidate=row("12_99","99");
  check(FeedCacheAccess.hide(owner,candidate)&&!FeedDeliveryLedger.matches("100","12_99","99"),"session ends between identity and policy");
  var duringList=session("200");duringList.endAt=4;
  check(FeedCacheAccess.filter(duringList,List.of(candidate)).isEmpty(),"session ending after candidate check invalidates returned list");
  check(FeedPostState.snapshot(c,"100").viewed.isEmpty()&&FeedPostState.snapshot(c,"200").viewed.isEmpty(),"ownership failure is never viewed evidence");
  break;
 }
 case "network_failures": {
  var owner=session("100");var candidate=row("12_99","99");
  check(!FeedCacheAccess.hide(owner,candidate),"fill known native policy first");
  String post="{\"media_or_ad\":{\"id\":\"12_99\",\"user\":{\"pk\":99,\"username\":\"friend\"}}}";
  String tail=",\"next_max_id\":\"opaque/=?&_\",\"more_available\":true,\"paging_info\":{\"has_more\":true,\"max_id\":\"nested\"},\"nested\":{\"items\":["+post+"]},\"status\":\"ok\"}";
  String input="{\"feed_items\":["+post+",{\"unrelated\":true},null]"+tail;
  String expected="{\"feed_items\":[{\"unrelated\":true},null]"+tail;
  int writes=c.commitCalls;
  c.failFile="cabessa_feed_exclusions_v2";check(!ScopedContentMutes.snapshot(c,"100").valid,"observe failed feed store read");
  check(stream("100",input).equals(expected),"unconfirmed feed choices hide only recognized root feed rows and preserve every cursor");
  c.failFile="cabessa_viewed_posts_v1";
  check(stream("100",input).equals(expected),"unconfirmed viewed history cannot expose cached or network feed posts");
  check(FeedCacheAccess.hide(owner,candidate),"network snapshot failure invalidates native hot policy");
  c.failFile=null;check(stream("100",input).equals(input),"successful read recovers original preferences");
  check(stream(null,input).equals(expected),"unknown request owner never borrows another account policy");
  check(c.commitCalls==writes,"all read failures are read-only");break;
 }
 case "network_quarantine": {
  String first="{\"media_or_ad\":{\"id\":\"12_99\",\"user\":{\"pk\":99,\"username\":\"friend\"}}}";
  String second="{\"media_or_ad\":{\"id\":\"13_98\",\"user\":{\"pk\":98,\"username\":\"other\"}}}";
  String input="{\"items\":["+first+","+second+"],\"next_max_id\":\"continue\",\"has_more\":true}";
  String expected="{\"items\":["+second+"],\"next_max_id\":\"continue\",\"has_more\":true}";
  viewed("100","12_99");c.failCommits=2;check(!FeedPostState.mark(c,"100","12_99",false),"unconfirmed viewed undo");
  check(stream("100",input).equals(expected),"quarantined viewed snapshot retains confirmed effective policy");
  mute("200","99",ScopedContentMutes.Target.FEED);c.failCommits=2;
  check(!ScopedContentMutes.set(c,"200","99","friend",ScopedContentMutes.Target.FEED,false),"unconfirmed feed undo");
  check(stream("200",input).equals(expected),"quarantined feed snapshot retains confirmed choices without hiding everyone");break;
 }
 default:throw new AssertionError(args[0]);
 }}
}'''

class FeedCacheAccessTests(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.tmp=tempfile.TemporaryDirectory();paths=[]
  for name,body in STUBS.items():
   path=Path(cls.tmp.name)/name;path.parent.mkdir(parents=True,exist_ok=True);path.write_text(body);paths.append(str(path))
  harness=Path(cls.tmp.name)/'FeedCacheHarness.java';harness.write_text(HARNESS);paths.append(str(harness))
  paths.extend(str(SRC/name) for name in ('FeedCacheAccess.java','FeedDeliveryLedger.java','FeedPostState.java','FeedPostKey.java','FeedMuteRules.java','ScopedContentMutes.java','FollowingMuteFilter.java','FeedAuthor.java'))
  subprocess.run(['javac','-encoding','UTF-8','-d',cls.tmp.name,*paths],check=True)
 @classmethod
 def tearDownClass(cls):cls.tmp.cleanup()
 def run_case(self,mode):
  with tempfile.TemporaryDirectory() as disk:
   result=subprocess.run(['java','-Dtest.store='+disk,'-cp',self.tmp.name,'com.feurstagram.extension.FeedCacheHarness',mode],capture_output=True,text=True)
   self.assertEqual(result.returncode,0,result.stdout+result.stderr)
 def test_real_session_and_exact_media_ownership(self):self.run_case('ownership')
 def test_feed_story_and_viewed_rules_are_independent(self):self.run_case('policies')
 def test_native_order_nonmedia_rows_and_retained_collection(self):self.run_case('collections')
 def test_failed_storage_uses_confirmed_policy(self):self.run_case('failures')
 def test_session_must_remain_live_through_delivery(self):self.run_case('session_changes')
 def test_network_read_failures_keep_unknown_rows_and_all_cursors(self):self.run_case('network_failures')
 def test_network_quarantine_keeps_last_confirmed_effective_policy(self):self.run_case('network_quarantine')

if __name__=='__main__':unittest.main()
