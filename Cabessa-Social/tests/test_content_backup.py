"""Portable choices: hostile files, reviewed transactions, and failed durable writes.

Production Java runs against the same Android-like memory-before-disk store as
content-choice tests. No provider, Instagram, or local account data is involved.
"""
from pathlib import Path
import subprocess
import tempfile
import unittest

from test_content_mutes import STUBS as CONTENT_STUBS

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'extensions/extension/src/main/java/com/feurstagram/extension'
STUBS = {name: text for name, text in CONTENT_STUBS.items() if not name.endswith('ContentHarness.java')}
STUBS['android/content/Context.java'] = STUBS['android/content/Context.java'].replace(
    'public int failCommits,commitCalls,readCalls;', 'public int failCommits,throwCommits,commitCalls,readCalls;'
).replace(
    'if(failCommits>0){failCommits--;return false;}',
    'if(throwCommits>0){throwCommits--;throw new IllegalStateException("Disk exception after memory update");}'
    'if(failCommits>0){failCommits--;return false;}'
)
STUBS['com/feurstagram/extension/BackupHarness.java'] = r'''package com.feurstagram.extension;
import android.content.*;import java.util.*;import java.nio.charset.StandardCharsets;import java.io.*;
public class BackupHarness {
 static final Context c=Config.context;
 static final String FILE="cabessa_feed_exclusions_v2";
 static final String BASE="{\"format\":\"cabessa-content-preferences\",\"version\":1,\"owner\":\"100\",\"feed\":[{\"id\":\"12\",\"name\":\"friend\"}],\"stories\":[]}";
 static void check(boolean value,String note){if(!value)throw new AssertionError(note);}
 static byte[] bytes(String text){return text.getBytes(StandardCharsets.UTF_8);}
 static ContentPreferencesBackup.Document parse(String text)throws IOException{return ContentPreferencesBackup.parse(bytes(text));}
 static void reject(String text)throws IOException{
  try{parse(text);throw new AssertionError("Accepted invalid backup: "+text.substring(0,Math.min(text.length(),180)));}
  catch(IOException expected){}
 }
 static void rejectBytes(byte[] bytes)throws IOException{
  try{ContentPreferencesBackup.parse(bytes);throw new AssertionError("Accepted invalid bytes");}catch(IOException expected){}
 }
 static ScopedContentMutes.Snapshot s(String owner){return ScopedContentMutes.snapshot(c,owner);}
 static void set(String owner,String id,String name,ScopedContentMutes.Target target){check(ScopedContentMutes.set(c,owner,id,name,target,true),"seed choice");}
 static ContentPreferencesBackup.Document incoming()throws IOException{return parse(BASE.replace("\"12\",\"name\":\"friend\"","\"34\",\"name\":\"new_friend\"").replace("\"stories\":[]","\"stories\":[{\"id\":\"34\",\"name\":\"new_friend\"}]"));}
 static void original(){set("100","12","friend",ScopedContentMutes.Target.FEED);set("100","56","old_story",ScopedContentMutes.Target.STORY);set("200","99","other_account",ScopedContentMutes.Target.BOTH);}
 static void originalUnchanged(){
  check(s("100").valid,"storage valid");check(s("100").feed.equals(Map.of("12","friend")),"original feed remains");
  check(s("100").stories.equals(Map.of("56","old_story")),"original story remains");
  check(s("200").feed.equals(Map.of("99","other_account"))&&s("200").stories.equals(Map.of("99","other_account")),"other owner remains");
 }
 static String rules(int count){StringBuilder out=new StringBuilder("[");for(int i=0;i<count;i++){
  if(i>0)out.append(',');out.append("{\"id\":\"").append("1234567890123456789012345").append(String.format(java.util.Locale.ROOT,"%05d",i))
    .append("\",\"name\":\"abcdefghijklmnopqrstuvwxyz1234\"}");}return out.append(']').toString();}
 public static void main(String[] args)throws Exception {switch(args[0]){
 case "roundtrip": {
  set("100","12","friend",ScopedContentMutes.Target.FEED);set("100","34","second_friend",ScopedContentMutes.Target.STORY);
  set("100","56","both_friend",ScopedContentMutes.Target.BOTH);int commits=c.commitCalls;
  String expected="{\"format\":\"cabessa-content-preferences\",\"version\":1,\"owner\":\"100\",\"feed\":[{\"id\":\"12\",\"name\":\"friend\"},{\"id\":\"56\",\"name\":\"both_friend\"}],\"stories\":[{\"id\":\"34\",\"name\":\"second_friend\"},{\"id\":\"56\",\"name\":\"both_friend\"}]}\n";
  byte[] exported=ContentPreferencesBackup.export("100",s("100"));
  check(expected.equals(new String(exported,StandardCharsets.UTF_8)),"deterministic documented schema only");
  var doc=ContentPreferencesBackup.parse(exported);check(doc.feed.equals(s("100").feed)&&doc.stories.equals(s("100").stories),"round trip");
  check(doc.accountCount()==3&&doc.bothCount()==1,"derived both, no third flag");
  try{doc.feed.clear();throw new AssertionError("mutable document");}catch(UnsupportedOperationException expectedError){}
  try{ContentPreferencesBackup.export("200",s("100"));throw new AssertionError("cross-owner export");}catch(IllegalArgumentException expectedError){}
  try{ContentPreferencesBackup.export("100",s(null));throw new AssertionError("invalid storage export");}catch(IllegalArgumentException expectedError){}
  String reordered=" { \"stories\" : [], \"owner\" : \"100\", \"version\" : 1, \"feed\" : [ {\"name\":\"friend\",\"id\":\"12\"}], \"format\": \"cabessa-content-preferences\" } \r\n";
  check(parse(reordered).feed.equals(Map.of("12","friend")),"valid JSON key order and whitespace");
  check(parse(BASE.replace("friend","fr\\u0069end")).feed.get("12").equals("friend"),"valid escape retains exact decoded identity");
  check(c.commitCalls==commits,"export/parse do not write preferences");break; }
 case "strict_schema": {
  for(String bad:new String[]{"", "null", "[]", "{}", BASE+"{}", BASE+"true", BASE+"/*comment*/", "\ufeff"+BASE,
    BASE.replace("\"version\":1","\"version\":0"),BASE.replace("\"version\":1","\"version\":2"),BASE.replace("\"version\":1","\"version\":1.0"),
    BASE.replace("\"version\":1","\"version\":1e0"),BASE.replace("\"version\":1","\"version\":\"1\""),BASE.replace("\"version\":1","\"version\":true"),
    BASE.replace("\"version\":1,",""),BASE.replace("\"owner\":\"100\",",""),BASE.replace("\"stories\":[]","\"stories\":null"),
    BASE.replace("\"stories\":[]","\"stories\":{}"),BASE.replace("\"owner\":\"100\"","\"owner\":100"),
    BASE.replace("\"format\":\"cabessa-content-preferences\"","\"format\":\"other\""),
    BASE.replace("\"stories\":[]","\"stories\":[],\"token\":\"private\""),
    BASE.replace("\"stories\":[]","\"stories\":[],\"block_reels\":false"),
    BASE.replace("\"name\":\"friend\"","\"name\":\"friend\",\"extra\":1"),
    BASE.replace("\"name\":\"friend\"","\"name\":null"),BASE.replace("\"id\":\"12\",",""),
    BASE.replace("\"feed\":[{\"id\":\"12\",\"name\":\"friend\"}]","\"feed\":[[]]"),
    BASE.replace("\"stories\":[]","\"stories\":[true]"),BASE.replace("\"stories\":[]","\"stories\":[{\"id\":\"2\",\"name\":\"ok\"},]"),
    BASE.substring(0,BASE.length()-1)+",}", BASE.replace("\"stories\":[]","\"stories\":[],\"stories\":[]"),
    BASE.replace("\"owner\":\"100\"","\"owner\":\"100\",\"own\\u0065r\":\"100\""),
    BASE.replace("\"id\":\"12\",","\"id\":\"12\",\"id\":\"12\","),
    BASE.replace("\"name\":\"friend\"","\"name\":\"friend\",\"name\":\"friend\""),
    BASE.replace("\"stories\":[]","\"stories\":[{\"id\":\"12\",\"name\":\"friend\"},{\"id\":\"12\",\"name\":\"friend\"}]"),
    BASE.replace("\"name\":\"friend\"","\"name\":\"fr\\qend\""),BASE.replace("friend","fr\\u00Q0end")})reject(bad);
  check(parse(BASE.replace("\"stories\":[]","\"stories\":[{\"id\":\"12\",\"name\":\"renamed\"}]")).bothCount()==1,"same stable ID may occur once in each channel");
  check(c.commitCalls==0,"hostile files never write");break; }
 case "canonical_identity": {
  for(String id:new String[]{"", "01", " 12", "12 ", "-1", "+1", "1.0", "1e2", "1234567890123456789012345678901", "١٢", "12/34"}){
   reject(BASE.replace("\"12\"","\""+id+"\""));reject(BASE.replace("\"100\"","\""+id+"\""));
  }
  for(String name:new String[]{"", "Friend", "@friend", " friend", "friend ", "abcdefghijklmnopqrstuvwxyz12345", "fr-nd", "שלום", "a/b", "a\\n", "a\n", "\\ud800"})reject(BASE.replace("friend",name));
  check(parse(BASE.replace("\"12\"","\"0\"")).feed.containsKey("0"),"zero ID has one canonical form");
  check(parse(BASE.replace("friend","a._9")).feed.get("12").equals("a._9"),"supported handle alphabet");break; }
 case "byte_boundaries": {
  rejectBytes(null);rejectBytes(new byte[0]);rejectBytes(new byte[]{(byte)0xc3,(byte)0x28});
  byte[] exact=new byte[ContentPreferencesBackup.MAX_BYTES];Arrays.fill(exact,(byte)' ');System.arraycopy(bytes(BASE),0,exact,0,bytes(BASE).length);
  check(ContentPreferencesBackup.parse(exact).owner.equals("100"),"exact byte cap accepted");
  rejectBytes(Arrays.copyOf(exact,exact.length+1));
  class Endless extends InputStream {int readBytes;public int read(){readBytes++;return ' ';}public int read(byte[] b,int off,int len){Arrays.fill(b,off,off+len,(byte)' ');readBytes+=len;return len;}}
  Endless endless=new Endless();try{ContentPreferencesBackup.read(endless);throw new AssertionError("unbounded stream accepted");}catch(IOException expected){}
  check(endless.readBytes==ContentPreferencesBackup.MAX_BYTES+1,"read stops at cap plus one, no unbounded allocation");
  class ZeroFirst extends ByteArrayInputStream {boolean zero=true,closed;ZeroFirst(){super(bytes(BASE));}public synchronized int read(byte[] b,int off,int len){if(zero){zero=false;return 0;}return super.read(b,off,len);}public void close(){closed=true;}}
  ZeroFirst input=new ZeroFirst();check(ContentPreferencesBackup.read(input).owner.equals("100"),"zero read cannot spin forever");check(!input.closed,"caller retains stream ownership");
  try{ContentPreferencesBackup.read(new InputStream(){public int read()throws IOException{throw new IOException("Provider lost");}});throw new AssertionError("provider read error ignored");}catch(IOException expected){}
  break; }
 case "entry_limits": {
  String max=BASE.replace("[{\"id\":\"12\",\"name\":\"friend\"}]",rules(10000)).replace("\"stories\":[]","\"stories\":"+rules(10000));
  check(bytes(max).length<ContentPreferencesBackup.MAX_BYTES,"maximum supported maps fit byte budget");
  var doc=parse(max);check(doc.feed.size()==10000&&doc.stories.size()==10000,"both channel bounds independent");
  check(ContentPreferencesBackup.apply(c,"100",ContentPreferencesBackup.preview("100",s("100"),doc))==ScopedContentMutes.ReplaceResult.APPLIED,"maximum applies atomically");
  check(ContentPreferencesBackup.parse(ContentPreferencesBackup.export("100",s("100"))).accountCount()==10000,"maximum re-export");
  reject(BASE.replace("[{\"id\":\"12\",\"name\":\"friend\"}]",rules(10001)));
  reject(BASE.replace("\"stories\":[]","\"stories\":"+rules(10001)));break; }
 case "preview_apply": {
  original();int commits=c.commitCalls;
  var next=parse(BASE.replace("friend","renamed").replace("\"stories\":[]","\"stories\":[{\"id\":\"34\",\"name\":\"new_story\"}]"));
  var preview=ContentPreferencesBackup.preview("100",s("100"),next);
  check(preview.feedAdded==0&&preview.feedRemoved==0&&preview.feedRenamed==1,"feed rename distinct from hide change");
  check(preview.storyAdded==1&&preview.storyRemoved==1&&preview.storyRenamed==0&&preview.changed(),"story replacement diff");
  check(c.commitCalls==commits,"preview never applies");
  check(ContentPreferencesBackup.apply(c,"100",preview)==ScopedContentMutes.ReplaceResult.APPLIED,"reviewed replacement");
  check(c.commitCalls==commits+1,"both maps commit once");
  check(s("100").feed.equals(Map.of("12","renamed"))&&s("100").stories.equals(Map.of("34","new_story")),"exact replacement");
  check(s("200").feed.equals(Map.of("99","other_account"))&&s("200").stories.equals(Map.of("99","other_account")),"other account untouched");
  check(ScopedContentMutes.hidesStory("100","34")&&!ScopedContentMutes.hidesStory("100","56"),"story policy cache invalidated");
  var same=ContentPreferencesBackup.preview("100",s("100"),next);check(!same.changed(),"unchanged preview");
  check(ContentPreferencesBackup.apply(c,"100",same)==ScopedContentMutes.ReplaceResult.UNCHANGED&&c.commitCalls==commits+1,"no needless unchanged commit");
  var empty=parse(BASE.replace("[{\"id\":\"12\",\"name\":\"friend\"}]","[]"));
  var clear=ContentPreferencesBackup.preview("100",s("100"),empty);check(clear.feedRemoved==1&&clear.storyRemoved==1,"empty backup explicitly previews restoration");
  check(ContentPreferencesBackup.apply(c,"100",clear)==ScopedContentMutes.ReplaceResult.APPLIED,"empty replacement allowed after preview");
  check(s("100").feed.isEmpty()&&s("100").stories.isEmpty(),"empty backup clears only selected account");break; }
 case "stale_owner": {
  original();var doc=incoming();var preview=ContentPreferencesBackup.preview("100",s("100"),doc);int commits=c.commitCalls;
  for(String owner:new String[]{null,"200","0100"}){
   try{ContentPreferencesBackup.preview(owner,s("100"),doc);throw new AssertionError("cross-owner preview");}catch(IllegalArgumentException expected){}
   check(ContentPreferencesBackup.apply(c,owner,preview)==ScopedContentMutes.ReplaceResult.INVALID,"cross-owner apply denied");
  }
  try{ContentPreferencesBackup.preview("100",s("200"),doc);throw new AssertionError("another owner's identical baseline allowed");}catch(IllegalArgumentException expected){}
  check(c.commitCalls==commits,"owner mismatch never writes");
  set("100","78","later_choice",ScopedContentMutes.Target.STORY);commits=c.commitCalls;
  check(ContentPreferencesBackup.apply(c,"100",preview)==ScopedContentMutes.ReplaceResult.STALE,"stale preview cannot overwrite new local choice");
  check(c.commitCalls==commits&&s("100").stories.containsKey("78"),"stale data preserved");
  var refreshed=ContentPreferencesBackup.preview("100",s("100"),doc);
  check(ContentPreferencesBackup.apply(c,"100",refreshed)==ScopedContentMutes.ReplaceResult.APPLIED,"explicit fresh preview can apply");break; }
 case "commit_false": case "commit_throw": {
  original();var preview=ContentPreferencesBackup.preview("100",s("100"),incoming());int commits=c.commitCalls;
  if(args[0].equals("commit_throw"))c.throwCommits=1;else c.failCommits=1;
  check(ContentPreferencesBackup.apply(c,"100",preview)==ScopedContentMutes.ReplaceResult.STORAGE_FAILED,"failed commit never reports success");
  check(c.commitCalls==commits+2,"one failed transaction plus confirmed rollback");originalUnchanged();
  check(!ScopedContentMutes.restartRequired("100"),"confirmed rollback remains usable");break; }
 case "restart_rollback": {originalUnchanged();break;}
 case "quarantine_false": case "quarantine_throw": {
  original();var preview=ContentPreferencesBackup.preview("100",s("100"),incoming());
  if(args[0].equals("quarantine_throw"))c.throwCommits=2;else c.failCommits=2;
  check(ContentPreferencesBackup.apply(c,"100",preview)==ScopedContentMutes.ReplaceResult.RESTART_REQUIRED,"unconfirmed rollback quarantines account");
  check(!s("100").valid&&ScopedContentMutes.restartRequired("100"),"invalid after ambiguous disk state");
  check(ScopedContentMutes.hidesFeed("100","12")&&!ScopedContentMutes.hidesFeed("100","34"),"only last confirmed feed policy survives");
  check(ScopedContentMutes.hidesStory("100","34"),"stories fail closed during quarantine");
  int commits=c.commitCalls;
  check(ContentPreferencesBackup.apply(c,"100",preview)==ScopedContentMutes.ReplaceResult.RESTART_REQUIRED&&c.commitCalls==commits,"quarantine forbids further transactions");
  check(!ScopedContentMutes.set(c,"100","78","late",ScopedContentMutes.Target.BOTH,true),"ordinary edits cannot bypass quarantine");
  set("200","99","other_account",ScopedContentMutes.Target.BOTH);check(s("200").valid,"quarantine account isolation");
  try{ContentPreferencesBackup.export("100",s("100"));throw new AssertionError("quarantine export");}catch(IllegalArgumentException expected){}
  break; }
 case "storage_errors": {
  original();var preview=ContentPreferencesBackup.preview("100",s("100"),incoming());int commits=c.commitCalls;
  c.failReads=true;check(ContentPreferencesBackup.apply(c,"100",preview)==ScopedContentMutes.ReplaceResult.STORAGE_FAILED,"failed read denies write");
  check(c.commitCalls==commits,"unreadable store not overwritten");c.failReads=false;originalUnchanged();
  check(c.getSharedPreferences(FILE,0).edit().putStringSet("story_hidden_100",Set.of("12|name","12|other")).commit(),"corrupt synthetic store");commits=c.commitCalls;
  check(ContentPreferencesBackup.apply(c,"100",preview)==ScopedContentMutes.ReplaceResult.STORAGE_FAILED&&c.commitCalls==commits,"corrupt map not overwritten by backup");break; }
 default:throw new AssertionError(args[0]);
 }}
}'''


class ContentBackupTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.compiled = tempfile.TemporaryDirectory()
        paths = []
        for name, text in STUBS.items():
            path = Path(cls.compiled.name) / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(text)
            paths.append(str(path))
        paths.extend(str(SRC / name) for name in ('ContentPreferencesBackup.java', 'ScopedContentMutes.java', 'FeedMuteRules.java'))
        subprocess.run(['javac', '-encoding', 'UTF-8', '-d', cls.compiled.name, *paths], check=True)

    @classmethod
    def tearDownClass(cls):
        cls.compiled.cleanup()

    def run_cases(self, *cases):
        with tempfile.TemporaryDirectory() as store:
            for case in cases:
                result = subprocess.run(['java', '-Dtest.store=' + store, '-cp', self.compiled.name,
                                         'com.feurstagram.extension.BackupHarness', case], capture_output=True, text=True)
                self.assertEqual(result.returncode, 0, case + '\n' + result.stdout + result.stderr)

    def test_export_round_trip_and_immutable_owner_bound_data(self):
        self.run_cases('roundtrip')

    def test_unknown_duplicate_or_malformed_schema_rejected(self):
        self.run_cases('strict_schema')

    def test_no_implicit_identity_or_handle_normalization(self):
        self.run_cases('canonical_identity')

    def test_utf8_byte_limit_and_bounded_stream_reading(self):
        self.run_cases('byte_boundaries')

    def test_exact_channel_limits_and_maximum_round_trip(self):
        self.run_cases('entry_limits')

    def test_preview_diff_atomic_replace_and_empty_backup(self):
        self.run_cases('preview_apply')

    def test_owner_and_stale_preview_rejected_without_writes(self):
        self.run_cases('stale_owner')

    def test_failed_commit_rolls_back_memory_and_survives_process_restart(self):
        self.run_cases('commit_false', 'restart_rollback')

    def test_thrown_commit_rolls_back_memory_and_survives_process_restart(self):
        self.run_cases('commit_throw', 'restart_rollback')

    def test_failed_rollback_quarantines_only_affected_account(self):
        self.run_cases('quarantine_false', 'restart_rollback')

    def test_thrown_rollback_quarantines_only_affected_account(self):
        self.run_cases('quarantine_throw', 'restart_rollback')

    def test_unreadable_or_corrupt_store_cannot_be_overwritten(self):
        self.run_cases('storage_errors')


if __name__ == '__main__':
    unittest.main()
