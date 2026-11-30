"""Exercise the shipped native Story guard with exact identity/session test doubles.

This verifies policy decisions. It does not execute generated smali or the native
Instagram pager; applying the patch and device acceptance are separate gates.
"""
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "extensions/extension/src/main/java/com/feurstagram/extension"

HARNESS = r'''
package com.feurstagram.extension;
import java.util.*;
class FollowingNative {
    static class Session {String owner; boolean ended; Session(String id){owner=id;}}
    static String owner(Object value){
        if(!(value instanceof Session))return null;
        Session session=(Session)value;return session.ended?null:session.owner;
    }
}
class ScopedContentMutes {
    static final Map<String,Set<String>> hidden=new HashMap<>();
    static final Set<String> unreadable=new HashSet<>();
    static boolean hidesStory(String owner,String author){
        return unreadable.contains(owner)||hidden.getOrDefault(owner,Collections.emptySet()).contains(author);
    }
}
public class StoryAccessHarness {
    static class Model {
        final String type,author;
        Model(String type,String author){this.type=type;this.author=author;}
    }
    static class Wrapper {final Object model;Wrapper(Object model){this.model=model;}}
    static String type(Object value){return value instanceof Model?((Model)value).type:null;}
    static String author(Object value){return value instanceof Model?((Model)value).author:null;}
    static Object model(Object value){return value instanceof Wrapper?((Wrapper)value).model:null;}
    static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    public static void main(String[] args){
        FollowingNative.Session a=new FollowingNative.Session("100"),b=new FollowingNative.Session("200");
        ScopedContentMutes.hidden.put("100",new HashSet<>(Arrays.asList("12","100")));
        ScopedContentMutes.hidden.put("200",new HashSet<>(Arrays.asList("34")));
        Model hidden=new Model("user_reel","12"),shown=new Model("user_reel","34");
        for(String type:new String[]{"user_reel","private_story","fan_club_story","expiring_story_reel","highlight_reel","highlight_rewind_reel"}){
            Model entry=new Model(type,"12");
            check(StoryAccess.hides(entry,a),"selected Story type leaked "+type);
            check(StoryAccess.hidesWrapper(new Wrapper(entry),a),"wrapper bypass "+type);
            check(!StoryAccess.hides(entry,b),"account A preferences leaked to B "+type);
        }
        check(!StoryAccess.hides(shown,a)&&StoryAccess.hides(shown,b),"independent owner rules");
        check(!StoryAccess.hides(new Model("user_reel","100"),a),"own Stories must remain available");
        for(String type:new String[]{"clips","feed","direct","archive_day_reel","archive_friend_reel","ads_reel","broadcast_reel","ar_effect_preview","group_reel","unknown",null}){
            check(!StoryAccess.hides(new Model(type,"12"),a),"unrelated surface hidden "+type);
        }
        for(Object value:new Object[]{null,new Object(),new Model(null,"12"),new Model("user_reel",null),new Model("user_reel","not-an-id")})
            check(!StoryAccess.hides(value,a),"unknown model attributed to selected author");
        check(!StoryAccess.hides(hidden,null)&&!StoryAccess.hides(hidden,new Object()),"unknown session borrowed account");
        b.owner="100";check(StoryAccess.hides(hidden,b),"passed session identity not re-read");
        b.ended=true;check(!StoryAccess.hides(hidden,b),"ended session borrowed previous owner");
        ScopedContentMutes.hidden.get("100").remove("12");
        check(!StoryAccess.hides(hidden,a),"cached model remained hidden after restore");
        ScopedContentMutes.hidden.get("100").add("12");
        check(StoryAccess.hides(hidden,a),"cached model visible after hide");
        ScopedContentMutes.unreadable.add("100");
        check(StoryAccess.hides(shown,a),"invalid preferences failed open on a known Story");
        check(!StoryAccess.hides(new Model("direct","34"),a),"invalid prefs blocked Direct");
        check(!StoryAccess.hides(new Model("user_reel","100"),a),"invalid prefs blocked own Story");
        check(!StoryAccess.hidesWrapper(new Object(),a),"unknown wrapper was classified as Story");
        System.out.println("Native Story policy identity, cached selection, types and failure boundaries: OK");
    }
}
'''


class StoryAccessTests(unittest.TestCase):
    def test_native_guard_uses_passed_session_and_current_story_policy(self):
        self.assertIsNotNone(shutil.which("javac"), "A JDK is required")
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp)
            text = (SRC / "StoryAccess.java").read_text()
            text = text.replace("static String nativeType(Object model) { return null; }",
                                "static String nativeType(Object model) { return StoryAccessHarness.type(model); }")
            text = text.replace("static String nativeAuthorId(Object model) { return null; }",
                                "static String nativeAuthorId(Object model) { return StoryAccessHarness.author(model); }")
            text = text.replace("static String nativeOwner(Object session) { return null; }",
                                "static String nativeOwner(Object session) { return FollowingNative.owner(session); }")
            text = text.replace("static Object nativeModel(Object wrapper) { return null; }",
                                "static Object nativeModel(Object wrapper) { return StoryAccessHarness.model(wrapper); }")
            (out / "StoryAccess.java").write_text(text)
            (out / "StoryAccessHarness.java").write_text(HARNESS)
            subprocess.run(["javac", "-encoding", "UTF-8", "-d", tmp,
                            str(SRC / "FeedMuteRules.java"), str(out / "StoryAccess.java"),
                            str(out / "StoryAccessHarness.java")], check=True)
            result = subprocess.run(["java", "-cp", tmp, "com.feurstagram.extension.StoryAccessHarness"],
                                    text=True, capture_output=True)
            self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == "__main__":
    unittest.main()
