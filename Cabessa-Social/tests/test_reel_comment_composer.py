"""Production composer: exact retained drafts, bounded Unicode and send ambiguity."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "extensions/extension/src/main/java/com/feurstagram/extension"
HARNESS = r'''package com.feurstagram.extension;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
public class ComposerHarness {
 static void check(boolean value,String label){if(!value)throw new AssertionError(label);}
 static String repeated(String value,int count){StringBuilder b=new StringBuilder();for(int i=0;i<count;i++)b.append(value);return b.toString();}
 static void draft(){
  ReelCommentComposer c=new ReelCommentComposer();
  check(!c.canSend()&&c.begin()==null,"blank start");
  String body="  שלום 👋\nA second line\t ";
  check(c.draft(body,null)&&c.canSend()&&c.text().equals(body),"exact retained text");
  check(c.replyTo("123")&&c.parentId().equals("123")&&c.text().equals(body),"reply preserves text");
  check(c.cancelReply()&&c.parentId()==null&&c.text().equals(body),"cancel reply preserves text");
  check(c.replyTo("123"),"reply target");
  ReelCommentComposer.Submission s=c.begin();
  check(s!=null&&s.text.equals(body)&&s.parentId.equals("123")&&UUID.fromString(s.clientToken)!=null,"immutable submission snapshot");
  check(c.busy()&&!c.canSend()&&c.begin()==null,"one pending send");
  check(!c.draft("different","456")&&!c.cancelReply()&&c.text().equals(body),"pending draft locked");
  check(c.confirmed(s)&&!c.busy()&&!c.uncertain()&&c.text().isEmpty()&&c.parentId()==null,"confirmed clears own draft");
  check(!c.confirmed(s)&&!c.notSent(s)&&!c.uncertain(s),"duplicate callbacks ignored");
 }
 static void bounds(){
  ReelCommentComposer c=new ReelCommentComposer();
  for(String bad:new String[]{"", " \t\r\n", "\u00a0\u2003", "\u200b\u200f", "\ud83d", "x\udc00", "x\ud83dy", "x\u0000", "x\u007f", repeated("a",2201)}){
   check(c.draft(bad,null),"invalid draft retained for editing");
   check(c.text().equals(bad)&&!c.canSend()&&c.begin()==null,"invalid input cannot submit");
  }
  check(c.draft(null,null)&&c.text().isEmpty()&&!c.canSend(),"null is empty input");
  String emoji=new String(Character.toChars(0x1f44b));
  check(c.draft(repeated(emoji,2200),null)&&c.canSend(),"code points not UTF16 units");
  check(c.text().length()==4400,"no surrogate truncation");
  check(c.draft(repeated(emoji,2201),null)&&!c.canSend()&&c.text().length()==4402,"overlong input retained not truncated");
  check(c.draft("valid","wrong_parent")&&!c.canSend()&&c.begin()==null,"invalid parent rejected");
  check(c.draft("valid","")&&!c.canSend(),"empty parent is not top level");
  check(c.cancelReply()&&c.canSend(),"explicit cancel restores top level");
  check(c.draft("valid",repeated("1",30))&&c.canSend(),"long native ID accepted");
  check(c.draft("valid",repeated("1",31))&&!c.canSend(),"oversized ID rejected");
 }
 static void outcomes(){
  ReelCommentComposer c=new ReelCommentComposer();c.draft("reply","7");
  ReelCommentComposer.Submission unsent=c.begin();
  check(c.notSent(unsent)&&c.canSend()&&c.text().equals("reply")&&c.parentId().equals("7"),"known unsent retains editable draft");
  ReelCommentComposer.Submission uncertain=c.begin();
  check(!uncertain.clientToken.equals(unsent.clientToken),"new operation token after known unsent");
  check(!c.confirmed(unsent)&&!c.uncertain(unsent)&&c.busy(),"old callback cannot complete newer send");
  check(c.uncertain(uncertain)&&c.uncertain()&&!c.busy()&&!c.canSend(),"ambiguous result locks retry");
  check(c.uncertainSubmission()==uncertain,"retain exact ambiguous operation");
  check(c.begin()==null&&!c.draft("resubmit",null)&&!c.cancelReply(),"no editing path clears ambiguity");
  check(!c.confirmed(uncertain)&&!c.notSent(uncertain)&&c.text().equals("reply"),"late callback cannot resolve ambiguity");
  check(!c.reconciled(null)&&!c.reconciled(unsent)&&c.uncertain(),"wrong reconciliation cannot unlock");
  check(c.reconciled(uncertain)&&!c.uncertain()&&c.uncertainSubmission()==null&&c.text().isEmpty()&&c.parentId()==null,"verified reconciliation clears exact draft");
  check(!c.reconciled(uncertain),"duplicate reconciliation rejected");
  check(c.draft("new draft",null)&&c.canSend(),"new draft allowed after proof");
  c.close();check(!c.canSend()&&c.begin()==null&&!c.draft("closed",null),"close not reset");
  c=new ReelCommentComposer();c.draft("new selection",null);
  ReelCommentComposer.Submission live=c.begin();c.close();
  check(c.uncertain()&&!c.confirmed(live)&&!c.notSent(live)&&!c.reconciled(live),"close in-flight send is terminal");
  c=new ReelCommentComposer();c.draft("safe draft",null);c.close();check(!c.uncertain(),"unsent close not fabricated as mutation");
 }
 static void metrics(){
  AtomicLong clock=new AtomicLong(100);ReelCommentComposer c=new ReelCommentComposer(clock::get);
  c.draft("",null);clock.set(200);c.draft("abc",null);clock.set(300);
  c.draft("abc",null);c.replyTo("17");c.cancelReply();
  clock.set(400);c.draft("ab",null);clock.set(450);c.draft("cd",null);
  clock.set(500);c.draft("",null);clock.set(650);c.draft("שלום 👋","17");
  clock.set(1000);ReelCommentComposer.Submission first=c.begin();
  check(first.compositionMillis==800&&first.deletionCount==2,"actual first edit and length-reduction events");
  check(first.text.length()==7,"native metric text uses UTF16 length");
  clock.set(1100);check(!c.draft("x",null),"pending edits ignored by metrics");
  check(c.notSent(first),"known not sent");clock.set(1200);c.draft("שלום","17");
  clock.set(1500);ReelCommentComposer.Submission retry=c.begin();
  check(retry.compositionMillis==1300&&retry.deletionCount==3,"not sent preserves first edit and deletion events");
  check(first.compositionMillis==800&&first.deletionCount==2,"submission metrics immutable");
  check(c.confirmed(retry),"confirmed");clock.set(2000);c.draft("fresh",null);
  clock.set(2300);ReelCommentComposer.Submission fresh=c.begin();
  check(fresh.compositionMillis==300&&fresh.deletionCount==0,"confirmation starts new metrics");
  check(c.uncertain(fresh)&&c.reconciled(fresh),"proof reconciles");
  clock.set(3000);c.draft("new",null);clock.set(3100);ReelCommentComposer.Submission reconciled=c.begin();
  check(reconciled.compositionMillis==100&&reconciled.deletionCount==0,"reconciliation resets metrics");
  check(c.notSent(reconciled),"release");clock.set(2900);
  check(c.begin().compositionMillis==0,"nonmonotonic test clock never emits negative duration");
 }
 static void concurrent()throws Exception{
  ReelCommentComposer c=new ReelCommentComposer();c.draft("one comment",null);
  CountDownLatch ready=new CountDownLatch(12),start=new CountDownLatch(1),done=new CountDownLatch(12);
  AtomicInteger submissions=new AtomicInteger();
  for(int i=0;i<12;i++)new Thread(()->{ready.countDown();try{start.await();if(c.begin()!=null)submissions.incrementAndGet();}catch(InterruptedException e){throw new AssertionError(e);}finally{done.countDown();}}).start();
  check(ready.await(5,TimeUnit.SECONDS),"workers ready");start.countDown();check(done.await(5,TimeUnit.SECONDS),"workers complete");
  check(submissions.get()==1&&c.busy(),"concurrent taps produce one submission");
 }
 public static void main(String[] args)throws Exception{
  switch(args[0]){case "draft":draft();break;case "bounds":bounds();break;case "outcomes":outcomes();break;case "concurrent":concurrent();break;case "metrics":metrics();break;default:throw new AssertionError(args[0]);}
 }
}'''


class ReelCommentComposerTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        harness = Path(cls.tmp.name) / "ComposerHarness.java"
        harness.write_text(HARNESS, encoding="utf-8")
        subprocess.run(["javac", "-encoding", "UTF-8", "-d", cls.tmp.name,
                        str(SRC / "ReelCommentComposer.java"), str(SRC / "FeedMuteRules.java"),
                        str(harness)], check=True)

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def run_case(self, case):
        result = subprocess.run(["java", "-cp", self.tmp.name,
                                 "com.feurstagram.extension.ComposerHarness", case],
                                capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_exact_draft_reply_target_and_acknowledgement(self):
        self.run_case("draft")

    def test_unicode_limits_invalid_input_and_explicit_reply_cancel(self):
        self.run_case("bounds")

    def test_known_unsent_ambiguous_and_stale_outcomes(self):
        self.run_case("outcomes")

    def test_concurrent_begin_only_claims_one_submission(self):
        self.run_case("concurrent")

    def test_native_composition_metrics_follow_actual_edits(self):
        self.run_case("metrics")


if __name__ == "__main__":
    unittest.main()
