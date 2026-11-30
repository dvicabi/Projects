"""Production selected-Reel comment identities and a global bounded interaction registry."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "extensions/extension/src/main/java/com/feurstagram/extension"
HARNESS = r'''package com.feurstagram.extension;
public class CommentIndexHarness {
 static void check(boolean value,String label){if(!value)throw new AssertionError(label);}
 static ReelCommentIndex.Record row(String id,String authorId,String name,String parent,Boolean liked,Integer likes){
  return new ReelCommentIndex.Record(id,authorId,name,"comment",parent,liked,likes,2);
 }
 static void identities(){
  ReelCommentIndex index=new ReelCommentIndex();
  check(index.put(row("1","10","friend",null,false,4)),"root accepted");
  ReelCommentIndex.Record original=index.get("1");
  check(!index.put(row("1","11","friend",null,false,4)),"same handle cannot replace stable author");
  check(index.get("1")==original&&index.size()==1,"conflicting author leaves registry intact");
  check(!index.put(row("1","10","friend","2",false,4)),"ID cannot move between root/reply");
  check(index.put(row("1","10","renamed",null,false,4)),"stable author may rename");
  check("renamed".equals(index.get("1").author),"updated handle");
  check(index.put(row("2","20","reply","1",true,7)),"reply accepted");
  check(!index.put(row("2","20","reply","3",true,7)),"reply cannot move parents");
  check(!index.put(row("2","20","reply",null,true,7)),"reply cannot become root");
  check(index.size()==2&&index.contains("2")&&!index.contains("99"),"membership by stable ID");
 }
 static void bounds(){
  ReelCommentIndex index=new ReelCommentIndex();
  for(int i=1;i<=ReelCommentIndex.MAX_RECORDS;i++)
   check(index.put(row(Integer.toString(i),"10","friend",i==1?null:"1",false,0)),"shared root/reply budget");
  check(index.size()==1000&&!index.put(row("1001","10","friend","1",false,0)),"global limit");
  check(index.contains("1")&&index.contains("1000"),"cap does not evict earlier identities");
  check(index.put(row("1000","10","renamed","1",true,12)),"known record refresh at cap");
  check(index.size()==1000&&index.get("1000").liked,"known state refreshed");
  index.clear();check(index.size()==0&&index.get("1")==null&&!index.confirmLike("1",true),"explicit refresh clears identities");
 }
 static void likes(){
  ReelCommentIndex index=new ReelCommentIndex();
  check(index.put(row("1","10","a",null,false,4)),"fixture");
  ReelCommentIndex.Record before=index.get("1");
  check(index.confirmLike("1",true)&&index.get("1").liked&&index.get("1").likes==5,"confirmed like");
  check(!before.liked&&before.likes==4,"record immutable");
  check(index.confirmLike("1",true)&&index.get("1").likes==5,"same target state never increments twice");
  check(index.confirmLike("1",false)&&!index.get("1").liked&&index.get("1").likes==4,"confirmed unlike");
  check(index.uncertainLike("1")&&index.get("1").liked==null&&index.get("1").likes==null,"ambiguous like becomes unknown");
  check(index.get("1").replies==2&&index.get("1").authorId.equals("10"),"unknown like preserves identity and other metadata");
  check(index.confirmLike("1",true)&&index.get("1").liked&&index.get("1").likes==null,"known acknowledgement cannot invent unknown count");
  index.put(row("2","20","b",null,null,10));index.confirmLike("2",true);
  check(index.get("2").likes==null,"unknown prior like cannot invent delta");
  index.put(row("3","30","c",null,false,Integer.MAX_VALUE));index.confirmLike("3",true);
  check(index.get("3").likes==Integer.MAX_VALUE,"overflow bounded");
  index.put(row("4","40","d",null,true,0));index.confirmLike("4",false);
  check(index.get("4").likes==0,"count floor");
  check(!index.confirmLike("99",true)&&!index.uncertainLike("99"),"unknown target never created");
 }
 static void invalid(){
  ReelCommentIndex index=new ReelCommentIndex();
  for(ReelCommentIndex.Record record:new ReelCommentIndex.Record[]{null,row("bad","10","a",null,false,0),row("1",null,"a",null,false,0),row("1","10","bad/name",null,false,0),row("1","10","a","invalid",false,0),row("1","10","a","1",false,0),new ReelCommentIndex.Record("1","10","a","  ",null,false,0,0)})
   check(!index.put(record),"invalid identity/display rejected");
  check(index.size()==0,"invalid entries leave no action targets");
  ReelCommentIndex.Record unknown=new ReelCommentIndex.Record("1","10","@Friend","text",null,null,-1,-2);
  check(index.put(unknown)&&unknown.likes==null&&unknown.replies==null&&"friend".equals(unknown.author),"unknown counts not fabricated");
  String longText="a".repeat(3999)+new String(Character.toChars(0x1f44b))+"tail";
  ReelCommentIndex.Record large=new ReelCommentIndex.Record("2","10","friend",longText,null,false,0,0);
  check(large.text.length()==3999&&!Character.isHighSurrogate(large.text.charAt(large.text.length()-1)),"display limit never splits emoji");
 }
 public static void main(String[] args){switch(args[0]){case "identities":identities();break;case "bounds":bounds();break;case "likes":likes();break;case "invalid":invalid();break;default:throw new AssertionError(args[0]);}}
}'''


class ReelCommentIndexTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        harness = Path(cls.tmp.name) / "CommentIndexHarness.java"
        harness.write_text(HARNESS, encoding="utf-8")
        subprocess.run(["javac", "-encoding", "UTF-8", "-d", cls.tmp.name,
                        str(SRC / "ReelCommentIndex.java"), str(SRC / "FeedMuteRules.java"),
                        str(harness)], check=True)

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def run_case(self, case):
        result = subprocess.run(["java", "-cp", self.tmp.name,
                                 "com.feurstagram.extension.CommentIndexHarness", case],
                                capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_comment_id_cannot_move_author_or_parent(self):
        self.run_case("identities")

    def test_root_and_reply_rows_share_global_budget(self):
        self.run_case("bounds")

    def test_confirmed_and_unknown_likes_preserve_truthful_counts(self):
        self.run_case("likes")

    def test_invalid_rows_and_bounded_unicode_display(self):
        self.run_case("invalid")


if __name__ == "__main__":
    unittest.main()
