"""Exercise truncated adb transfers without rerunning or changing test results."""
import hashlib
import importlib.util
import io
import json
from pathlib import Path
import subprocess
import tarfile
import tempfile
import unittest
from unittest.mock import patch


ROOT = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location(
    "smoke_evidence_transport", ROOT / "validation/android-smoke/collect_results.py")
collector = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(collector)


def evidence_archive(result=b'{"status":"passed","framework_checks":["fixture"]}', extras=()):
    stream = io.BytesIO()
    with tarfile.open(fileobj=stream, mode="w") as archive:
        directory = tarfile.TarInfo("./")
        directory.type = tarfile.DIRTYPE
        archive.addfile(directory)
        for name, content in (("./smoke-result.json", result),
                              ("./fixture.png", b"synthetic-image" * 4000), *extras):
            entry = tarfile.TarInfo(name)
            entry.size = len(content)
            archive.addfile(entry, io.BytesIO(content))
    return stream.getvalue()


class FakeAdb:
    """The only allowed device operations concern the fixed disposable package."""
    def __init__(self, snapshot, transfers=None, hash_reply=None):
        self.snapshot = snapshot
        self.transfers = list(transfers if transfers is not None else [(snapshot, 0, b"")])
        self.hash_reply = hash_reply
        self.snapshot_count = 0
        self.transfer_paths = []
        self.commands = []
        self.remote = None
        self.removed = False

    def __call__(self, command, *, stdout, stderr, timeout, check):
        self.commands.append(command)
        assert command[:1] == ["fixture-adb"]
        assert command[1] in ("shell", "exec-out")
        assert command[2:4] == ["run-as", "com.dvircab.social.smoke"]
        assert timeout == collector.COMMAND_TIMEOUT and check is False
        operation = command[4:]
        data, status, error = b"", 0, b""
        if operation == ["pwd"]:
            data = b"/data/user/0/com.dvircab.social.smoke\n"
        elif operation[:2] == ["tar", "-cf"]:
            self.snapshot_count += 1
            self.remote = operation[2]
            assert self.remote.startswith("/data/user/0/com.dvircab.social.smoke/files/smoke-evidence-")
            assert operation[3:] == ["-C", "files/smoke-results", "."]
        elif operation == ["sha256sum", self.remote]:
            data = self.hash_reply if self.hash_reply is not None else (
                hashlib.sha256(self.snapshot).hexdigest() + "  " + self.remote + "\n").encode()
        elif operation == ["cat", self.remote]:
            self.transfer_paths.append(self.remote)
            index = min(len(self.transfer_paths) - 1, len(self.transfers) - 1)
            data, status, error = self.transfers[index]
            assert stdout != subprocess.PIPE
            stdout.write(data)
            data = None
        elif operation == ["rm", "-f", self.remote]:
            self.removed = True
        else:
            raise AssertionError("Unexpected device action (instrumentation must never be retried): " + repr(command))
        return subprocess.CompletedProcess(command, status, stdout=data, stderr=error)


class SmokeEvidenceTransportTests(unittest.TestCase):
    def collect(self, directory, fake):
        destination = Path(directory) / "device-results"
        with patch.object(collector.subprocess, "run", side_effect=fake):
            report = collector.collect("fixture-adb", destination)
        return destination, report

    def receipt(self, directory):
        return json.loads((Path(directory) / "device-results-transport.json").read_text())

    def test_truncated_then_nonzero_transfer_recovers_same_snapshot_and_retains_attempts(self):
        snapshot = evidence_archive()
        fake = FakeAdb(snapshot, [(snapshot[:4096], 0, b""),
                                  (snapshot[:8192], 1, b"adb connection interrupted"),
                                  (snapshot, 0, b"")])
        with tempfile.TemporaryDirectory() as directory:
            destination, report = self.collect(directory, fake)
            self.assertEqual(report["transport_status"], "verified")
            self.assertEqual(fake.snapshot_count, 1)
            self.assertEqual(len(fake.transfer_paths), 3)
            self.assertEqual(len(set(fake.transfer_paths)), 1)
            self.assertEqual((destination / "fixture.png").read_bytes(), b"synthetic-image" * 4000)
            self.assertEqual((Path(directory) / "device-results.tar").read_bytes(), snapshot)
            recorded = self.receipt(directory)
            self.assertEqual([attempt["matches_snapshot"] for attempt in recorded["attempts"]], [False, False, True])
            self.assertIn("interrupted", recorded["attempts"][1]["stderr"])
            self.assertFalse(recorded["instrumentation_retried"])
            self.assertTrue(recorded["private_snapshot_removed"])

    def test_all_hash_mismatches_fail_without_publishing_even_a_valid_json_member(self):
        snapshot = evidence_archive()
        wrong = bytearray(snapshot)
        wrong[10000] ^= 1  # Full length, still a readable tar; SHA mismatch must reject it.
        fake = FakeAdb(snapshot, [(snapshot[:4096], 0, b""), (bytes(wrong), 0, b"")])
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(ValueError, "after 3 attempts"):
                self.collect(directory, fake)
            self.assertFalse((Path(directory) / "device-results").exists())
            self.assertFalse((Path(directory) / "device-results.tar").exists())
            report = self.receipt(directory)
            self.assertEqual(report["transport_status"], "failed")
            self.assertEqual(len(report["attempts"]), 3)
            self.assertTrue(all(not entry["matches_snapshot"] for entry in report["attempts"]))
            self.assertTrue(fake.removed)

    def test_complete_bytes_from_failed_adb_command_are_not_accepted(self):
        snapshot = evidence_archive()
        fake = FakeAdb(snapshot, [(snapshot, 1, b"transport failed")])
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(ValueError, "after 3 attempts"):
                self.collect(directory, fake)
            report = self.receipt(directory)
            self.assertTrue(all(entry["matches_snapshot"] for entry in report["attempts"]))
            self.assertEqual(report["transport_status"], "failed")
            self.assertFalse((Path(directory) / "device-results").exists())

    def test_matching_hash_of_truncated_remote_tar_fails_extraction_without_transport_retries(self):
        snapshot = evidence_archive()[:4096]
        fake = FakeAdb(snapshot)
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaises(tarfile.TarError):
                self.collect(directory, fake)
            self.assertEqual(len(fake.transfer_paths), 1)
            self.assertFalse((Path(directory) / "device-results").exists())
            self.assertEqual((Path(directory) / "device-results.tar").read_bytes(), snapshot)
            report = self.receipt(directory)
            self.assertEqual((report["transport_status"], report["phase"]), ("failed", "extract"))
            self.assertIn("unexpected end", report["error"])

    def test_unsafe_members_and_duplicate_results_cannot_replace_output(self):
        for name in ("../escaped.json", "/absolute.json", "smoke-result.json"):
            with self.subTest(member=name), tempfile.TemporaryDirectory() as directory:
                fake = FakeAdb(evidence_archive(extras=((name, b"unsafe"),)))
                with self.assertRaisesRegex(ValueError, "unsafe|repeats"):
                    self.collect(directory, fake)
                self.assertFalse((Path(directory) / "device-results").exists())
                self.assertFalse((Path(directory) / "escaped.json").exists())

    def test_links_are_rejected_before_any_evidence_is_published(self):
        stream = io.BytesIO()
        with tarfile.open(fileobj=stream, mode="w") as archive:
            entry = tarfile.TarInfo("smoke-result.json")
            entry.type, entry.linkname = tarfile.SYMTYPE, "../other-result.json"
            archive.addfile(entry)
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(ValueError, "non-regular"):
                self.collect(directory, FakeAdb(stream.getvalue()))
            self.assertFalse((Path(directory) / "device-results").exists())

    def test_failed_instrumentation_result_is_preserved_byte_for_byte(self):
        failed = b'{"status":"failed","error":"original assertion failed"}\n'
        with tempfile.TemporaryDirectory() as directory:
            destination, report = self.collect(directory, FakeAdb(evidence_archive(failed)))
            self.assertEqual(report["transport_status"], "verified")
            self.assertEqual((destination / "smoke-result.json").read_bytes(), failed)
            self.assertFalse(report["instrumentation_result_modified"])

    def test_malformed_remote_hash_cannot_start_transfers(self):
        fake = FakeAdb(evidence_archive(), hash_reply=b"00 wrong-file\n")
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(ValueError, "exact private archive"):
                self.collect(directory, fake)
            self.assertEqual(fake.transfer_paths, [])
            self.assertFalse((Path(directory) / "device-results").exists())

    def test_existing_results_are_retained_and_never_reused_as_a_new_collection(self):
        fake = FakeAdb(evidence_archive())
        with tempfile.TemporaryDirectory() as directory:
            old = Path(directory) / "device-results"
            old.mkdir()
            (old / "smoke-result.json").write_bytes(b"old evidence")
            with self.assertRaisesRegex(ValueError, "fresh output paths"):
                self.collect(directory, fake)
            self.assertEqual(fake.commands, [])
            self.assertEqual((old / "smoke-result.json").read_bytes(), b"old evidence")


if __name__ == "__main__":
    unittest.main()
