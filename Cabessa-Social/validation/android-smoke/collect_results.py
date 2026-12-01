#!/usr/bin/env python3
"""Copy one immutable evidence snapshot from the disposable smoke app.

Retries transport only. Instrumentation is neither invoked nor interpreted by
this collector; its result JSON is preserved byte-for-byte for run.sh to check.
"""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys
import tarfile
import tempfile
import uuid


PACKAGE = "com.dvircab.social.smoke"
ATTEMPTS = 3
COMMAND_TIMEOUT = 120


def digest(path: Path) -> str:
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def execute(adb: str, args: list[str], output=None) -> subprocess.CompletedProcess:
    return subprocess.run([adb, *args], stdout=output if output is not None else subprocess.PIPE,
                          stderr=subprocess.PIPE, timeout=COMMAND_TIMEOUT, check=False)


def control(adb: str, args: list[str], label: str) -> str:
    result = execute(adb, args)
    if result.returncode:
        raise ValueError(f"{label} failed ({result.returncode}): "
                         + result.stderr.decode(errors="replace")[-4096:])
    return result.stdout.decode("utf-8").strip()


def extract_staged(archive_path: Path, destination: Path) -> int:
    """Publish only a fully extracted archive, never a partially copied result."""
    with tempfile.TemporaryDirectory(prefix="." + destination.name + "-extract-",
                                     dir=destination.parent) as temporary:
        stage = Path(temporary) / "results"
        stage.mkdir()
        with tarfile.open(archive_path, "r:") as archive:
            members = archive.getmembers()
            names = set()
            for member in members:
                path = PurePosixPath(member.name)
                if path.is_absolute() or ".." in path.parts or not (member.isfile() or member.isdir()):
                    raise ValueError("Evidence archive contains an unsafe or non-regular member: " + member.name)
                normalized = path.as_posix()
                if normalized in names:
                    raise ValueError("Evidence archive repeats a member: " + member.name)
                names.add(normalized)
            archive.extractall(stage, members=members, filter="data")
        # The caller requires a fresh output directory. rename/replace occurs
        # on the same filesystem only after every member has been read safely.
        stage.replace(destination)
        return sum(member.isfile() for member in members)


def collect(adb: str, destination: Path) -> dict:
    destination = destination.resolve()
    destination.parent.mkdir(parents=True, exist_ok=True)
    archive_path = destination.with_name(destination.name + ".tar")
    receipt_path = destination.with_name(destination.name + "-transport.json")
    if any(path.exists() for path in (destination, archive_path, receipt_path)):
        raise ValueError("Evidence collection requires fresh output paths; previous results are retained.")
    report = {"schema_version": 1, "package": PACKAGE, "transport_status": "started",
              "phase": "snapshot", "attempts": [], "instrumentation_retried": False,
              "instrumentation_result_modified": False}
    remote = None
    try:
        private_dir = control(adb, ["exec-out", "run-as", PACKAGE, "pwd"], "Private directory lookup")
        if not re.fullmatch(r"/data/(?:data|user(?:_de)?/[0-9]+)/" + re.escape(PACKAGE), private_dir):
            raise ValueError("run-as did not select the disposable smoke application's private directory.")
        # Outside smoke-results so the snapshot never includes itself. The
        # absolute path also makes tar's -C/output-file ordering unambiguous.
        remote = private_dir + "/files/smoke-evidence-" + uuid.uuid4().hex + ".tar"
        report["remote_snapshot"] = remote
        control(adb, ["shell", "run-as", PACKAGE, "tar", "-cf", remote,
                      "-C", "files/smoke-results", "."], "Private evidence snapshot")
        report["phase"] = "snapshot_hash"
        hash_line = control(adb, ["exec-out", "run-as", PACKAGE, "sha256sum", remote], "Snapshot hash")
        match = re.fullmatch(r"([0-9a-fA-F]{64})\s+" + re.escape(remote), hash_line)
        if not match:
            raise ValueError("Snapshot hash did not identify the exact private archive.")
        expected = match[1].lower()
        report["snapshot_sha256"] = expected
        report["phase"] = "transfer"
        with tempfile.TemporaryDirectory(prefix="." + destination.name + "-transfer-",
                                         dir=destination.parent) as temporary:
            candidate = Path(temporary) / "snapshot.tar"
            for number in range(1, ATTEMPTS + 1):
                attempt = {"number": number}
                try:
                    with candidate.open("wb") as stream:
                        result = execute(adb, ["exec-out", "run-as", PACKAGE, "cat", remote], stream)
                    attempt["returncode"] = result.returncode
                    if result.stderr:
                        attempt["stderr"] = result.stderr.decode(errors="replace")[-4096:]
                except (OSError, subprocess.TimeoutExpired) as error:
                    attempt["returncode"] = None
                    attempt["error"] = str(error)
                attempt["bytes"] = candidate.stat().st_size if candidate.exists() else 0
                attempt["sha256"] = digest(candidate) if candidate.exists() else None
                attempt["matches_snapshot"] = attempt["sha256"] == expected
                report["attempts"].append(attempt)
                if attempt["returncode"] == 0 and attempt["matches_snapshot"]:
                    candidate.replace(archive_path)
                    break
            else:
                raise ValueError(f"Evidence transfer failed after {ATTEMPTS} attempts; "
                                 "no complete snapshot matched the remote SHA-256.")
        report["phase"] = "extract"
        report["archive_file"] = archive_path.name
        report["extracted_files"] = extract_staged(archive_path, destination)
        report["transport_status"] = "verified"
        report["phase"] = "complete"
        return report
    except Exception as error:
        report["transport_status"] = "failed"
        report["error"] = str(error)
        raise
    finally:
        if remote is not None:
            try:
                result = execute(adb, ["shell", "run-as", PACKAGE, "rm", "-f", remote])
                report["private_snapshot_removed"] = result.returncode == 0
                if result.returncode:
                    report["cleanup_error"] = result.stderr.decode(errors="replace")[-4096:]
            except (OSError, subprocess.TimeoutExpired) as error:
                report["private_snapshot_removed"] = False
                report["cleanup_error"] = str(error)
        receipt_path.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("adb", help="Android SDK adb executable")
    parser.add_argument("destination", type=Path, help="Fresh local evidence directory")
    args = parser.parse_args()
    try:
        report = collect(args.adb, args.destination)
    except (OSError, ValueError, tarfile.TarError, subprocess.SubprocessError) as error:
        print("Smoke evidence collection failed: " + str(error), file=sys.stderr)
        return 1
    print(f"Verified smoke evidence: {report['snapshot_sha256']} "
          f"after {len(report['attempts'])} transfer attempt(s).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
