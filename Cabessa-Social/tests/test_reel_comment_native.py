"""Run the reply-cursor boundary used by the emitted native parser bridge."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "extensions/extension/src/main/java/com/feurstagram/extension/ReelCommentNative.java"


class NativeCommentCursorTests(unittest.TestCase):
    def test_missing_metadata_cannot_become_a_finished_thread(self):
        harness = r'''
package com.feurstagram.extension;
public final class NativeCommentCursorHarness {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        check(!ReelCommentNative.cursorStateValid(false, false, null), "missing false flag");
        check(!ReelCommentNative.cursorStateValid(false, true, "native_cursor"), "missing true flag");
        check(ReelCommentNative.cursorStateValid(true, false, null), "explicit exhaustion");
        check(ReelCommentNative.cursorStateValid(true, true, "opaque/=:?&_-"), "preserve opaque cursor");
        for (String invalid : new String[] {null, "", "   ", "\t", "x\ny", "x\ry", "x\0y", "x\u007fy", "x".repeat(4097)}) {
            check(!ReelCommentNative.validCursor(invalid), "invalid cursor accepted");
            check(!ReelCommentNative.cursorStateValid(true, true, invalid), "hasMore without usable cursor");
        }
        check(ReelCommentNative.validCursor("x".repeat(4096)), "cursor at size bound");
        check(!ReelCommentNative.hasError(null), "no error");
        check(!ReelCommentNative.hasError(""), "empty error field");
        check(ReelCommentNative.hasError("comment_blocked"), "native error");
        check(ReelCommentNative.hasError(" "), "nonempty error must not be trimmed away");
    }
}
'''
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            main = directory / "NativeCommentCursorHarness.java"
            main.write_text(harness, encoding="utf-8")
            subprocess.run(["javac", "--release", "17", "-encoding", "UTF-8", "-d", temporary,
                            str(SOURCE), str(main)], check=True)
            subprocess.run(["java", "-cp", temporary,
                            "com.feurstagram.extension.NativeCommentCursorHarness"], check=True)


if __name__ == "__main__":
    unittest.main()
