"""Run the shipped Story stream filter and request owner capture with JVM doubles."""
import base64
import json
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "extensions/extension/src/main/java/com/feurstagram/extension"

HARNESS = r'''
package com.feurstagram.extension;
import java.io.*;import java.net.*;import java.nio.*;import java.nio.charset.StandardCharsets;import java.util.*;
public class StoryHarness {
 static class Request {URI uri;String owner;Request(String u,String o){uri=URI.create(u);owner=o;}}
 static class Response {int status;Response(int s){status=s;}}
 static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
 static String feed="{\"tray\":[{\"user\":{\"pk\":12}},{\"user\":{\"pk\":50}}],\"next_max_id\":\"keep\"}";
 static String filtered(Object dispatcher,Request request,String json){ByteBuffer b=ByteBuffer.wrap(json.getBytes(StandardCharsets.UTF_8));ByteBuffer out=ResponseFilter.onBody(dispatcher,request,b);byte[] result=new byte[out.remaining()];out.get(result);return new String(result,StandardCharsets.UTF_8);}
 static void lifecycle()throws Exception {
  String story="https://i.instagram.com/api/v1/feed/reels_tray/";
  String a="{\"tray\":[{\"user\":{\"pk\":50}}],\"next_max_id\":\"keep\"}";
  String b="{\"tray\":[{\"user\":{\"pk\":12}}],\"next_max_id\":\"keep\"}";
  for(int status:new int[]{200,400,401,403,429,500}) {
   Object d=new Object();Request r=new Request(story,"100");ResponseFilter.captureOwner(r);ResponseFilter.onResponse(d,new Response(status),r);
   check(filtered(d,r,feed).equals(status==200?a:feed),"HTTP status "+status);ResponseFilter.onComplete(d);
   check(filtered(d,r,feed).equals(feed),"completion cleanup");
  }
  for(int scenario=0;scenario<4;scenario++) {
   Object d=new Object();Request r=new Request(story,scenario==1?null:"100");
   if(scenario!=2)ResponseFilter.captureOwner(r);
   r.owner="200";if(scenario==3)ResponseFilter.captureOwner(r);
   ResponseFilter.onResponse(d,new Response(200),r);
   check(filtered(d,r,feed).equals(scenario==0?a:feed),"late owner scenario "+scenario);ResponseFilter.onError(d);
  }
  Object d1=new Object(),d2=new Object();Request r1=new Request(story,"100"),r2=new Request(story,"200");
  ResponseFilter.captureOwner(r1);ResponseFilter.captureOwner(r2);
  ResponseFilter.onResponse(d1,new Response(200),r1);ResponseFilter.onResponse(d2,new Response(200),r2);
  int half=feed.length()/2;
  String a1=filtered(d1,r1,feed.substring(0,half)),b1=filtered(d2,r2,feed.substring(0,half));
  check((a1+filtered(d1,r1,feed.substring(half))).equals(a),"interleaved first account");
  check((b1+filtered(d2,r2,feed.substring(half))).equals(b),"interleaved second account");
  ResponseFilter.onComplete(d1);ResponseFilter.onComplete(d2);
  Object reused=new Object();Request r=new Request(story,"100");ResponseFilter.captureOwner(r);ResponseFilter.onResponse(reused,new Response(200),r);
  filtered(reused,r,"{\"tray\":[{\"user\":");
  ResponseFilter.onResponse(reused,new Response(403),r);
  check(filtered(reused,r,feed).equals(feed),"reused dispatcher drops prior filter");ResponseFilter.onComplete(reused);
  for(String field:new String[]{"STORIES","FOLLOWING","RESPONSES","OWNERS"}) {
   java.lang.reflect.Field f=ResponseFilter.class.getDeclaredField(field);f.setAccessible(true);check(((Map<?,?>)f.get(null)).isEmpty(),"state leaked "+field);
  }
  for(String path:new String[]{"/feed/reels_tray/","/feed/reels_tray","/feed/reels_media/","/feed/reels_media_stream/","/feed/user/12/reel_media/","/feed/user/12/reel_media"})
   check(RequestPolicy.isStoryDelivery(URI.create("https://i.instagram.com/api/v1"+path)),"story path missing "+path);
  for(String url:new String[]{"https://example.com/api/v1/feed/reels_tray/","https://instagram.com.evil.test/api/v1/feed/reels_media/",
    "https://i.instagram.com/api/v1/feed/reels_tray_extra/","https://i.instagram.com/api/v1/feed/reels_media/seen/",
    "https://i.instagram.com/api/v1/feed/user/12/reel_media/seen/","https://i.instagram.com/api/v1/feed/user/12/",
    "https://i.instagram.com/api/v1/feed/user/highlight:12/reel_media/","https://i.instagram.com/api/v1/feed/user/12/34/reel_media/",
    "https://i.instagram.com/api/v1/direct_v2/threads/1/?reels_media=12","https://i.instagram.com/api/v1/media/seen/",
    "https://i.instagram.com/api/v1/clips/items/","https://i.instagram.com/api/v1/accounts/login/"})
   check(!RequestPolicy.isStoryDelivery(URI.create(url)),"unrelated request classified "+url);
  System.out.println("owner snapshots, concurrent streams, errors, cleanup and exact paths: OK");
 }
 public static void main(String[] args)throws Exception {
  if(args.length>0){lifecycle();return;}
  BufferedReader reader=new BufferedReader(new InputStreamReader(System.in));String line;
  while((line=reader.readLine())!=null){String[] fields=line.split(" ",4);int size=Integer.parseInt(fields[0]);String owner=fields[1],url=fields[2];
   byte[] bytes=Base64.getDecoder().decode(fields[3]);Object dispatcher=new Object();Request request=new Request(url,owner);
   ResponseFilter.captureOwner(request);ResponseFilter.onResponse(dispatcher,new Response(200),request);ByteArrayOutputStream out=new ByteArrayOutputStream();
   for(int off=0;off<bytes.length;off+=size){int n=Math.min(size,bytes.length-off);ByteBuffer chunk=ByteBuffer.allocateDirect(n+4);chunk.position(2);chunk.put(bytes,off,n);chunk.flip();chunk.position(2);ByteBuffer input=chunk.asReadOnlyBuffer();int position=input.position(),limit=input.limit();
    ByteBuffer result=ResponseFilter.onBody(dispatcher,request,input);check(input.position()==position&&input.limit()==limit,"input buffer mutated");while(result.hasRemaining())out.write(result.get());}
   ResponseFilter.onComplete(dispatcher);System.out.println(Base64.getEncoder().encodeToString(out.toByteArray()));
  }
 }
}
'''


class StoryMuteTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.build = Path(cls.tmp.name)
        for name in ("StoryMuteFilter.java", "ResponseFilter.java", "RequestPolicy.java", "FeedAuthor.java", "FeedMuteRules.java", "FeedPostKey.java"):
            text = (SRC / name).read_text()
            text = text.replace("static URI requestUri(Object request) { return null; }", "static URI requestUri(Object request) { return ((StoryHarness.Request)request).uri; }")
            text = text.replace("static String requestOwner(Object request) { return null; }", "static String requestOwner(Object request) { return ((StoryHarness.Request)request).owner; }")
            text = text.replace("static int responseStatus(Object response) { return 0; }", "static int responseStatus(Object response) { return ((StoryHarness.Response)response).status; }")
            (cls.build / name).write_text(text)
        (cls.build / "StoryHarness.java").write_text(HARNESS)
        (cls.build / "Block.java").write_text("package com.feurstagram.extension; class Block {static boolean hidesResponse(java.net.URI u){return false;}}")
        (cls.build / "FollowingMuteFilter.java").write_text("package com.feurstagram.extension; class FollowingMuteFilter {FollowingMuteFilter(String owner){}java.nio.ByteBuffer filter(java.nio.ByteBuffer b){return b;}}")
        (cls.build / "JsonContentFilter.java").write_text("package com.feurstagram.extension; class JsonContentFilter {JsonContentFilter(boolean ads){}java.nio.ByteBuffer filter(java.nio.ByteBuffer b){return b;}}")
        (cls.build / "ScopedContentMutes.java").write_text('''package com.feurstagram.extension;import java.util.*;
class ScopedContentMutes {static class Snapshot {boolean valid=true;Map<String,String> stories=new HashMap<>();}
static Snapshot snapshot(Object context,String owner){Snapshot s=new Snapshot();if("100".equals(owner)){s.stories.put("12","hidden");s.stories.put("88","other");}if("200".equals(owner))s.stories.put("50","second_account");if("300".equals(owner))s.valid=false;return s;}}''')
        subprocess.run(["javac", "-encoding", "UTF-8", "-d", str(cls.build), *map(str, cls.build.glob("*.java"))], check=True)

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def run_cases(self, cases):
        payload = "".join(f"{size} {owner} {url} {base64.b64encode(raw).decode()}\n" for size, owner, url, raw, _ in cases)
        result = subprocess.run(["java", "-cp", str(self.build), "com.feurstagram.extension.StoryHarness"], input=payload, text=True, capture_output=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        lines = result.stdout.splitlines()
        self.assertEqual(len(lines), len(cases))
        for index, (line, (_, _, _, _, expected)) in enumerate(zip(lines, cases)):
            self.assertEqual(json.loads(base64.b64decode(line)), expected, f"case {index}")

    def test_chunks_shapes_and_only_direct_story_owners(self):
        hidden = {"id": "12", "user": {"pk": 12, "username": "renamed"}, "items": [{"caption": "שלום 🌟 \\\"{}[]"}]}
        allowed = {"id": "50", "user": {"pk": "50", "username": "kept"}, "items": [{"user": {"pk": "12"}}]}
        mentioned = {"user": {"pk": "51"}, "caption": {"user": {"pk": "88"}}}
        inputs = []
        for key in ("tray", "reels_media"):
            for before, after in (([hidden, allowed, mentioned], [allowed, mentioned]), ([hidden, hidden], []), ([], []), ([1, None, "text", allowed], [1, None, "text", allowed])):
                payload = {key: before, "nested": {key: [hidden]}, "next_max_id": "cursor", "more_available": True, "status": "ok"}
                expected = dict(payload); expected[key] = after
                inputs.append((payload, expected))
        payload = {"reels": {"12": hidden, "50": allowed, "88": {"items": [1]}}, "tray": [hidden, allowed], "paging_info": {"has_more": True, "max_id": "same"}}
        inputs.append((payload, {"reels": {"50": allowed}, "tray": [allowed], "paging_info": payload["paging_info"]}))
        inputs.append(({"cached_reels": {"12": {"cache_key": "hidden"}, "50": {"cache_key": "kept"}}}, {"cached_reels": {"50": {"cache_key": "kept"}}}))
        inputs.append(({"reel": hidden, "status": "ok"}, {"reel": None, "status": "ok"}))
        inputs.append(({"reel": allowed, "status": "ok"}, {"reel": allowed, "status": "ok"}))
        cases = [(size, "100", "https://i.instagram.com/api/v1/feed/reels_media/", json.dumps(payload, ensure_ascii=False).encode(), expected)
                 for payload, expected in inputs for size in (1, 2, 3, 17, 4096)]
        cases.append((1, "100", "https://i.instagram.com/api/v1/feed/reels_tray/", b'{"tr\\u0061y":[{"user":{"p\\u006b":"12"}},{"user":{"pk_id":"50"}}]}', {"tray": [{"user": {"pk_id": "50"}}]}))
        cases.append((7, "100", "https://i.instagram.com/api/v1/feed/user/12/reel_media/", b'{"reel":{"items":[1]},"status":"ok"}', {"reel": None, "status": "ok"}))
        self.run_cases(cases)

    def test_account_isolation_and_unrelated_bodies(self):
        payload = {"tray": [{"user": {"pk": "12"}}, {"user": {"pk": "50"}}], "status": "ok"}
        raw = json.dumps(payload).encode()
        cases = []
        for owner, kept in (("100", "50"), ("200", "12")):
            cases.append((2, owner, "https://i.instagram.com/api/v1/feed/reels_tray/", raw, {"tray": [{"user": {"pk": kept}}], "status": "ok"}))
            cases.append((1, owner, "https://i.instagram.com/api/v1/feed/reels_media_stream/", raw, {"tray": [{"user": {"pk": kept}}], "status": "ok"}))
        for url in ("https://i.instagram.com/api/v1/direct_v2/threads/1/", "https://i.instagram.com/api/v1/feed/user/12/", "https://i.instagram.com/api/v1/accounts/login/", "https://example.com/api/v1/feed/reels_tray/", "https://i.instagram.com/api/v1/feed/reels_media/seen/"):
            cases.append((3, "100", url, raw, payload))
        cases.append((2, "400", "https://i.instagram.com/api/v1/feed/reels_tray/", raw, payload))
        cases.append((2, "300", "https://i.instagram.com/api/v1/feed/reels_tray/", raw, {"tray": [], "status": "ok"}))
        self.run_cases(cases)

    def test_bounds_and_ambiguous_items_fail_closed(self):
        huge = {"padding": "x" * (1024 * 1024 + 1), "user": {"pk": "12"}}
        cases = []
        for key in ("tray", "reels_media"):
            payload = {key: [huge, {"user": {"pk": "50"}}], "status": "ok"}
            cases.append((8192, "100", "https://i.instagram.com/api/v1/feed/reels_media/", json.dumps(payload).encode(), {key: [{"user": {"pk": "50"}}], "status": "ok"}))
        cases.append((7, "100", "https://i.instagram.com/api/v1/feed/reels_tray/", b'{"tray":[{"user":{"pk":"50"},"user":{"pk":"12"}},{"user":{"pk":"51"}}]}', {"tray": [{"user": {"pk": "51"}}]}))
        payload = {"reels": {"x" * 2048: {"user": {"pk": "50"}}, "50": {"user": {"pk": "50"}}}}
        cases.append((3, "100", "https://i.instagram.com/api/v1/feed/reels_media/", json.dumps(payload).encode(), {"reels": {"50": {"user": {"pk": "50"}}}}))
        self.run_cases(cases)

    def test_request_lifecycle_and_exact_endpoint_policy(self):
        result = subprocess.run(["java", "-cp", str(self.build), "com.feurstagram.extension.StoryHarness", "lifecycle"], text=True, capture_output=True)
        self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == "__main__":
    unittest.main()
