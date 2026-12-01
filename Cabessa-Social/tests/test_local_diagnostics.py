"""An explicit local report must stay useful without carrying account/content identity.

The DTO doubles deliberately accept hostile strings which production snapshots
normally reject. This checks the reporting boundary independently of storage.
"""
import json
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'extensions/extension/src/main/java/com/feurstagram/extension'
STUBS = {
    'Config.java': '''package com.feurstagram.extension;
final class Config {static String RELEASE_VERSION="0.1.9";}''',
    'ScopedContentMutes.java': '''package com.feurstagram.extension;
import java.util.*;
final class ScopedContentMutes {
 static final class Snapshot {
  final boolean valid;final Map<String,String> feed,stories;
  Snapshot(boolean valid,Map<String,String> feed,Map<String,String> stories){
   this.valid=valid;this.feed=feed;this.stories=stories;
  }
 }
}''',
    'FeedPostState.java': '''package com.feurstagram.extension;
import java.util.*;
final class FeedPostState {
 static final class Snapshot {
  final boolean valid,hideViewed,confirmed;final Set<String> viewed;
  Snapshot(boolean valid,boolean hideViewed,Set<String> viewed,boolean confirmed){
   this.valid=valid;this.hideViewed=hideViewed;this.viewed=viewed;this.confirmed=confirmed;
  }
 }
}''',
}
HARNESS = r'''package com.feurstagram.extension;
import java.util.*;import java.nio.charset.StandardCharsets;
public final class DiagnosticHarness {
 static final String SECRET="SYNTHETIC_PRIVATE_CANARY";
 static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
 static ScopedContentMutes.Snapshot content(){
  Map<String,String> feed=new LinkedHashMap<>(),stories=new LinkedHashMap<>();
  feed.put("937680146203",SECRET+"_handle");feed.put(SECRET+"_owner",SECRET+"_name");
  stories.put("937680146203",SECRET+"_renamed");stories.put(SECRET+"_story",SECRET+"_story_name");
  return new ScopedContentMutes.Snapshot(true,feed,stories);
 }
 static FeedPostState.Snapshot viewed(){return new FeedPostState.Snapshot(true,true,
  new HashSet<>(Set.of("https://private.invalid/"+SECRET,SECRET+"_media",SECRET+"_token")),true);}
 static LocalDiagnostics.Report make(boolean account,ScopedContentMutes.Snapshot content,boolean restart,
                                     FeedPostState.Snapshot viewed,boolean viewedRestart){
  return LocalDiagnostics.create(35,"he",true,account,content,restart,viewed,viewedRestart);
 }
 static void privacy(LocalDiagnostics.Report report){
  for(String text:new String[]{report.text(),report.summary(false),report.summary(true),
    new String(report.bytes(),StandardCharsets.UTF_8)}){
   check(!text.contains(SECRET)&&!text.contains("937680146203")&&!text.contains("https://"),"private identity escaped");
  }
  check(report.bytes().length<=LocalDiagnostics.MAX_REPORT_BYTES,"bounded bytes");
 }
 public static void main(String[] args){
  LocalDiagnostics.Report report;
  switch(args[0]){
   case "normal":report=make(true,content(),false,viewed(),false);break;
   case "unavailable":report=make(false,content(),true,viewed(),true);break;
   case "empty":report=make(true,new ScopedContentMutes.Snapshot(true,new HashMap<>(),new HashMap<>()),false,
    new FeedPostState.Snapshot(true,false,Set.of(),true),false);break;
   case "bad_store":report=make(true,new ScopedContentMutes.Snapshot(false,content().feed,content().stories),false,
    new FeedPostState.Snapshot(true,true,viewed().viewed,false),false);break;
   case "quarantined":report=make(true,content(),true,viewed(),true);break;
   case "missing":report=make(true,null,false,null,false);break;
   case "capacity":{
    int count=Integer.parseInt(args[1]);Map<String,String> map=new HashMap<>();Set<String> posts=new HashSet<>();
    for(int i=0;i<count;i++){map.put(SECRET+i,SECRET+i);posts.add(SECRET+i);}
    report=make(true,new ScopedContentMutes.Snapshot(true,map,map),false,
      new FeedPostState.Snapshot(true,true,posts,true),false);break;
   }
   case "metadata":report=LocalDiagnostics.create(Integer.parseInt(args[1]),args[2],false,true,
     content(),false,viewed(),false);break;
   case "bad_release":Config.RELEASE_VERSION=args[1];report=make(true,content(),false,viewed(),false);break;
   case "immutable":{
    ScopedContentMutes.Snapshot c=content();FeedPostState.Snapshot v=viewed();report=make(true,c,false,v,false);
    String original=report.text(),english=report.summary(false),hebrew=report.summary(true);
    byte[] bytes=report.bytes();Arrays.fill(bytes,(byte)'x');c.feed.clear();c.stories.clear();v.viewed.clear();
    check(original.equals(report.text())&&original.equals(new String(report.bytes(),StandardCharsets.UTF_8)),"report bytes immutable");
    check(english.equals(report.summary(false))&&hebrew.equals(report.summary(true)),"snapshot values retained, not source objects");
    break;
   }
   case "summary":report=make(true,content(),false,viewed(),false);privacy(report);
    System.out.print(report.summary("he".equals(args[1])));return;
   case "deterministic":report=make(true,content(),false,viewed(),false);
    for(int i=0;i<1000;i++)check(report.text().equals(make(true,content(),false,viewed(),false).text()),"report differs without input change");
    break;
   default:throw new AssertionError(args[0]);
  }
  privacy(report);System.out.print(report.text());
 }
}'''


class LocalDiagnosticsTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        paths = []
        for name, text in STUBS.items():
            path = Path(cls.tmp.name) / name
            path.write_text(text, encoding='utf-8')
            paths.append(str(path))
        harness = Path(cls.tmp.name) / 'DiagnosticHarness.java'
        harness.write_text(HARNESS, encoding='utf-8')
        subprocess.run(['javac', '-encoding', 'UTF-8', '-d', cls.tmp.name,
                        *paths, str(SRC / 'LocalDiagnostics.java'), str(harness)], check=True)

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def output(self, *args):
        result = subprocess.run(['java', '-cp', self.tmp.name,
                                 'com.feurstagram.extension.DiagnosticHarness', *args],
                                text=True, capture_output=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        return result.stdout

    def report(self, *args):
        return json.loads(self.output(*args))

    def test_exported_schema_is_an_exact_allowlist_with_real_counts(self):
        data = self.report('normal')
        self.assertEqual(set(data), {'format', 'schema_version', 'scope', 'release', 'android_api',
                                     'language', 'theme', 'account_context', 'content_preferences',
                                     'viewed_preferences', 'network_checks'})
        self.assertEqual(data['format'], 'cabessa-local-diagnostics')
        self.assertEqual(data['schema_version'], 1)
        self.assertEqual(data['content_preferences'], {'state': 'ready', 'feed_hidden_count': 2,
                         'story_hidden_count': 2, 'both_hidden_count': 1})
        self.assertEqual(data['viewed_preferences'], {'state': 'ready', 'manual_mark_count': 3,
                                                     'hide_viewed': True})
        self.assertEqual(data['scope'], 'local_snapshot_only')
        self.assertEqual(data['network_checks'], 'not_run')

    def test_unavailable_account_does_not_reuse_a_previous_accounts_counts(self):
        data = self.report('unavailable')
        self.assertEqual(data['account_context'], 'unavailable')
        self.assertEqual(data['content_preferences'], {'state': 'unavailable', 'feed_hidden_count': None,
                         'story_hidden_count': None, 'both_hidden_count': None})
        self.assertEqual(data['viewed_preferences'], {'state': 'unavailable', 'manual_mark_count': None,
                                                     'hide_viewed': None})

    def test_read_failure_missing_and_unconfirmed_state_are_not_empty_preferences(self):
        empty = self.report('empty')
        self.assertEqual(empty['content_preferences']['feed_hidden_count'], 0)
        self.assertIs(empty['viewed_preferences']['hide_viewed'], False)
        for mode in ('bad_store', 'missing'):
            with self.subTest(mode=mode):
                data = self.report(mode)
                self.assertEqual(data['content_preferences']['state'], 'unavailable')
                self.assertIsNone(data['content_preferences']['feed_hidden_count'])
                self.assertEqual(data['viewed_preferences']['state'], 'unavailable')
                self.assertIsNone(data['viewed_preferences']['manual_mark_count'])

    def test_failed_rollback_is_distinguished_and_unconfirmed_values_are_omitted(self):
        data = self.report('quarantined')
        self.assertEqual(data['content_preferences']['state'], 'restart_required')
        self.assertIsNone(data['content_preferences']['both_hidden_count'])
        self.assertEqual(data['viewed_preferences']['state'], 'restart_required')
        self.assertIsNone(data['viewed_preferences']['hide_viewed'])

    def test_capacity_bound_preserves_counts_without_serializing_entries(self):
        full = self.output('capacity', '10000')
        self.assertLess(len(full.encode()), 1024)
        data = json.loads(full)
        self.assertEqual(data['content_preferences']['both_hidden_count'], 10000)
        self.assertEqual(data['viewed_preferences']['manual_mark_count'], 10000)
        excess = self.report('capacity', '10001')
        self.assertEqual(excess['content_preferences']['state'], 'unavailable')
        self.assertIsNone(excess['viewed_preferences']['manual_mark_count'])

    def test_untrusted_metadata_is_normalized_without_string_passthrough(self):
        for language, expected in [('iw', 'he'), ('HE', 'he'), ('en', 'en'), ('EN', 'en'),
                                   ('he-IL', 'other'), ('fr', 'other'),
                                   ('he\nSYNTHETIC_PRIVATE_CANARY', 'other')]:
            with self.subTest(language=language):
                self.assertEqual(self.report('metadata', '35', language)['language'], expected)
        for api in ('0', '-1', '1001', '2147483647'):
            with self.subTest(api=api):
                self.assertIsNone(self.report('metadata', api, 'en')['android_api'])
        self.assertEqual(self.report('metadata', '35', 'en')['android_api'], 35)

    def test_build_metadata_cannot_add_unreviewed_or_secret_fields(self):
        for release in ('SYNTHETIC_PRIVATE_CANARY', '0.1.9\"\nsecret', '1.' * 40, '',
                        '0.2.0-private_secret.1', '0.2.0-beta.secret', '0.2.0-beta.1\nsecret'):
            with self.subTest(release=release):
                self.assertEqual(self.report('bad_release', release)['release'], 'unknown')

    def test_reviewed_prerelease_identity_is_preserved(self):
        for release in ('0.2.0-beta.1', '0.2.0-rc.2', '0.2.0-alpha.1', '0.2.0'):
            with self.subTest(release=release):
                self.assertEqual(self.report('bad_release', release)['release'], release)

    def test_report_owns_only_reduced_values_and_returns_fresh_bytes(self):
        self.assertEqual(self.report('immutable'), self.report('normal'))
        self.assertEqual(self.output('deterministic'), self.output('normal'))

    def test_readable_preview_covers_exported_values_in_both_languages(self):
        english = self.output('summary', 'en')
        hebrew = self.output('summary', 'he')
        for preview in (english, hebrew):
            self.assertIn('cabessa-local-diagnostics · 1', preview)
            self.assertIn('0.1.9', preview)
            self.assertIn('Android API: 35', preview)
        for value in ('Hebrew', 'Dark', 'Hidden in feed: 2', 'Hidden in Stories: 2',
                      'Hidden in both: 1', 'Manual marks: 3', 'Hide marked posts: Enabled',
                      'Network and server checks were not run'):
            self.assertIn(value, english)
        for value in ('עברית', 'כהה', 'הסתרה בפיד: 2', 'הסתרה בסטורי: 2', 'הסתרה בשניהם: 1',
                      'מספר סימונים ידניים: 3', 'הסתרת פוסטים שסומנו: פעילה', 'בדיקות רשת ושרת לא בוצעו'):
            self.assertIn(value, hebrew)


if __name__ == '__main__':
    unittest.main()
