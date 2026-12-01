#!/usr/bin/env python3
"""Verify the frozen original Instagram input and optionally build all patches unsigned.

No downloads, release keys, compatibility rewrites, dependency removal, signing,
installation, or live account actions. Static integration is distinct from ART
execution and owner-device acceptance. Run --help for the two explicit stages.
"""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import importlib.metadata
import json
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import zipfile

from release_checks import (
    ORIGINAL_PACKAGE, ORIGINAL_VERSION, check_application_manifest, check_badging,
    check_base_signers, check_dex, check_player_classes, check_player_manifest,
    check_report, same_digest, sha256, source_files,
)

ROOT = Path(__file__).resolve().parents[1]
PROFILE = Path(__file__).with_name("original_base_456.json")
VERIFIERS = ("verify_following_dex.py", "verify_feed_cache_dex.py",
             "verify_native_route_dex.py", "verify_reel_navigation_dex.py",
             "verify_required_bridges_dex.py", "verify_permission_prompts_dex.py")


def write_json(path: Path, value: dict) -> None:
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n")


def public_environment() -> dict[str, str]:
    # Even subprocesses performing public compilation do not receive signing inputs.
    return {key: value for key, value in os.environ.items()
            if not key.startswith("CABESSA_KEY") and key != "CABESSA_EXPECTED_SIGNER_SHA256"}


def run(command: list, log: Path) -> str:
    with log.open("w") as output:
        result = subprocess.run([str(part) for part in command], cwd=ROOT,
                                env=public_environment(), stdout=output, stderr=subprocess.STDOUT)
    if result.returncode:
        raise ValueError(f"Command failed with exit {result.returncode}; inspect {log.name}.")
    return log.read_text(errors="replace")


def load_profile() -> dict:
    profile = json.loads(PROFILE.read_text())
    evidence = json.loads((ROOT / profile["evidence"]).read_text())
    if (profile.get("schema_version") != 1 or profile.get("package_name") != ORIGINAL_PACKAGE
            or profile.get("version_name") != ORIGINAL_VERSION):
        raise ValueError("Unexpected original-base profile.")
    # Keep the new policy tied to the frozen successful original-input receipt.
    for current, previous in (("input_sha256", "input_sha256"),
                              ("merged_base_sha256", "patched_base_sha256"),
                              ("apkeditor_sha256", "apkeditor_sha256")):
        same_digest(profile[current], evidence[previous])
    recorded = {item["archive_entry"]: item["sha256"]
                for item in evidence["input_apk_signatures"]["verified_apks"]}
    if {name: item["sha256"] for name, item in profile["members"].items()} != recorded:
        raise ValueError("Original APK member hashes differ from the reviewed receipt.")
    return profile


def check_input(path: Path, profile: dict) -> str:
    if not path.is_file():
        raise ValueError(f"Original input is missing: provide {profile['input_file']} "
                         f"with SHA-256 {profile['input_sha256']}. A signed Cabessa clone is not a substitute.")
    digest = sha256(path)
    if digest != profile["input_sha256"]:
        raise ValueError("Input differs from the frozen original Instagram XAPK. "
                         "Clone APKs, bare merged APKs and other versions are not accepted.")
    return digest


def original_badging(text: str) -> dict:
    packages = re.findall(r"^package: (.*)$", text, re.M)
    if len(packages) != 1:
        raise ValueError("Exactly one original package declaration is required.")
    pairs = re.findall(r"([A-Za-z][A-Za-z0-9]*)='([^']*)'", packages[0])
    attrs = dict(pairs)
    if len(attrs) != len(pairs):
        raise ValueError("Duplicate original package metadata.")
    split = attrs.get("split", "")
    if (attrs.get("name") != ORIGINAL_PACKAGE or
            attrs.get("versionName") not in ((ORIGINAL_VERSION, "") if split else (ORIGINAL_VERSION,)) or
            not re.fullmatch(r"[1-9][0-9]*", attrs.get("versionCode", ""))):
        raise ValueError("Input package/version is not the supported original Instagram.")
    native = re.findall(r"^native-code:\s*(.*)$", text, re.M)
    abis = re.findall(r"'([^']+)'", native[0]) if len(native) == 1 else []
    return {"package_name": attrs["name"], "version_name": attrs["versionName"],
            "version_code": attrs["versionCode"], "split": split, "native_abis": sorted(abis),
            "uses_splits": re.findall(r"^uses-split:\s*name='([^']+)'", text, re.M)}


def check_member_records(records: list[dict], profile: dict) -> None:
    names = [item["archive_entry"] for item in records]
    if len(names) != len(set(names)) or set(names) != set(profile["members"]):
        raise ValueError("Input APK inventory differs from the reviewed original bundle.")
    versions, signers = set(), set()
    for item in records:
        expected = profile["members"][item["archive_entry"]]
        same_digest(item["sha256"], expected["sha256"])
        if item["identity"]["split"] != expected["split"]:
            raise ValueError("Original base/split role does not match the reviewed member.")
        versions.add(item["identity"]["version_code"])
        signers.add(tuple(item["signer_sha256"]))
    if len(versions) != 1 or len(signers) != 1 or not next(iter(signers), ()):
        raise ValueError("Original base/split version codes or signers differ.")


def executable(path: str | Path) -> str:
    result = shutil.which(str(path))
    if not result:
        raise ValueError(f"Required public tool is unavailable: {path}")
    return result


def preflight_tools(profile: dict) -> dict:
    java = executable(Path(os.environ["JAVA_HOME"]) / "bin/java" if os.environ.get("JAVA_HOME") else "java")
    version = subprocess.run([java, "-version"], env=public_environment(),
                             stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, check=True).stdout
    if not re.search(r'version "21(?:\.|\")', version):
        raise ValueError("The original-base integration route requires JDK 21.")
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk:
        raise ValueError("ANDROID_HOME must select the Android SDK.")
    directory = Path(sdk) / "build-tools" / "35.0.0"
    result = {"java": java, **{name: executable(directory / name) for name in ("aapt2", "apksigner", "zipalign")}}
    editor = Path(os.environ.get("APKEDITOR_JAR", ROOT / "tools/APKEditor-1.4.9.jar")).resolve()
    if not editor.is_file():
        raise ValueError("APKEDITOR_JAR must identify the reviewed APKEditor 1.4.9 JAR.")
    same_digest(sha256(editor), profile["apkeditor_sha256"])
    result["editor"] = str(editor)
    return result


def prepare_original(path: Path, work: Path, tools: dict, profile: dict) -> tuple[Path, dict]:
    records = []
    with zipfile.ZipFile(path) as archive, tempfile.TemporaryDirectory(prefix="original-", dir=work) as temporary:
        members = [entry for entry in archive.infolist() if entry.filename.lower().endswith(".apk") and not entry.is_dir()]
        names = [entry.filename for entry in members]
        if len(names) != len(set(names)) or set(names) != set(profile["members"]):
            raise ValueError("Original bundle must contain exactly the two reviewed APK members.")
        if sum(entry.file_size for entry in members) > 4 * 1024 ** 3:
            raise ValueError("Original APK members exceed the reviewed size bound.")
        for index, entry in enumerate(members):
            target = Path(temporary) / f"part-{index}.apk"
            with archive.open(entry) as source, target.open("wb") as destination:
                shutil.copyfileobj(source, destination)
            digest = sha256(target)
            same_digest(digest, profile["members"][entry.filename]["sha256"])
            signature = run([tools["apksigner"], "verify", "--verbose", "--print-certs", target],
                            work / f"input-{index}-signatures.txt")
            identity = original_badging(run([tools["aapt2"], "dump", "badging", target],
                                           work / f"input-{index}-badging.txt"))
            records.append({"archive_entry": entry.filename, "sha256": digest, "identity": identity,
                            "signer_sha256": sorted(check_base_signers(signature))})
    check_member_records(records, profile)
    merged = work / "original-merged.apk"
    run([tools["java"], "-Xmx4g", "-jar", tools["editor"], "m", "-f", "-i", path, "-o", merged], work / "merge.log")
    same_digest(sha256(merged), profile["merged_base_sha256"])
    identity = original_badging(run([tools["aapt2"], "dump", "badging", merged], work / "merged-badging.txt"))
    if (identity["split"] or identity["uses_splits"] or identity["native_abis"] != profile["native_abis"] or
            identity["version_code"] != records[0]["identity"]["version_code"]):
        raise ValueError("Merged input is not the reviewed standalone original arm64 base.")
    return merged, {"verified_apks": records, "merged_identity": identity,
                    "merged_base_sha256": sha256(merged)}


def check_unsigned(apk: Path) -> None:
    with zipfile.ZipFile(apk) as archive:
        if any(re.fullmatch(r"META-INF/[^/]+\.(RSA|DSA|EC|SF)", name, re.I) for name in archive.namelist()):
            raise ValueError("Unsigned integration output contains JAR signature material.")
    # Signing v2/v3 uses a block before the central directory, outside ZIP entries.
    with apk.open("rb") as stream:
        stream.seek(0, 2)
        size = stream.tell()
        stream.seek(max(0, size - 65557))
        tail = stream.read()
        end = tail.rfind(b"PK\x05\x06")
        if end < 0 or end + 22 > len(tail) or end + 22 + struct.unpack_from("<H", tail, end + 20)[0] != len(tail):
            raise ValueError("Invalid APK ZIP directory record.")
        directory = struct.unpack_from("<I", tail, end + 16)[0]
        if directory == 0xffffffff:
            raise ValueError("ZIP64 integration APKs are not supported.")
        if directory >= 16:
            stream.seek(directory - 16)
            if stream.read(16) == b"APK Sig Block 42":
                raise ValueError("Unsigned integration output contains an APK signing block.")


def patch_command(java: str, cli: Path, bundle: Path, original: Path, output: Path, report: Path) -> list:
    # No --exclusive, patch exclusions, mounts, clone compatibility or diagnostic
    # dependency edits. Every default production patch and dependency is retained.
    return [java, "-Xmx4g", "-jar", cli, "patch", "--bytecode-mode=FULL", "--validate", "--unsigned",
            "-p", bundle, "-o", output, "-r", report, original]


def integrate(original: Path, work: Path, tools: dict) -> dict:
    if importlib.metadata.version("androguard") != "4.1.3":
        raise ValueError("Static DEX verifiers require the reviewed Androguard 4.1.3.")
    from build_bundle import resolve_tools
    compiler = resolve_tools()
    output = run([sys.executable, ROOT / "scripts/build_bundle.py"], work / "bundle-build.log")
    bundle = Path(output.strip().splitlines()[-1]).resolve()
    if bundle.parent != (ROOT / "patches/build/libs").resolve() or bundle.suffix != ".mpp" or not bundle.is_file():
        raise ValueError("Source build did not return its production patch bundle.")
    bundle_receipt = json.loads((bundle.parent / "bundle-build-receipt.json").read_text())
    same_digest(sha256(bundle), bundle_receipt["bundle_sha256"])
    bundle_hash = sha256(bundle)
    raw, aligned, report_path = (work / name for name in ("raw-unsigned.apk", "integration-unsigned.apk", "patch-report.json"))
    command = patch_command(tools["java"], compiler["cli"], bundle, original, raw, report_path)
    run(command, work / "patch.log")
    report = json.loads(report_path.read_text())
    patches = check_report(report, False)
    if not isinstance(report.get("outputPath"), str) or Path(report["outputPath"]).resolve() != raw.resolve():
        raise ValueError("Patch report identifies a different output artifact.")
    run([tools["zipalign"], "-P", "16", "-f", "4", raw, aligned], work / "align.log")
    run([tools["zipalign"], "-c", "-P", "16", "4", aligned], work / "alignment-verification.txt")
    check_unsigned(aligned)
    badging = run([tools["aapt2"], "dump", "badging", aligned], work / "integrated-badging.txt")
    manifest = run([tools["aapt2"], "dump", "xmltree", "--file", "AndroidManifest.xml", aligned], work / "integrated-manifest.txt")
    check_badging(badging)
    check_application_manifest(manifest)
    check_player_manifest(manifest)
    check_dex(aligned)
    check_player_classes(aligned)
    apk_hash, checks = sha256(aligned), {}
    for verifier in VERIFIERS:
        path = work / (Path(verifier).stem + ".json")
        # Feed-cache verifier stays in its strict default mode; no omitted bridges.
        command = [sys.executable, ROOT / "scripts" / verifier, aligned, "--output", path]
        if verifier == "verify_reel_navigation_dex.py":
            command.append("--integrated")
        run(command, work / (Path(verifier).stem + ".log"))
        result = json.loads(path.read_text())
        same_digest(result["apk_sha256"], apk_hash)
        checks[verifier] = result
    branding_path = work / "branding-verification.json"
    run([sys.executable, ROOT / "scripts/verify_branding.py", aligned,
         "--aapt2", tools["aapt2"], "--output", branding_path], work / "branding-verification.log")
    branding = json.loads(branding_path.read_text())
    same_digest(branding["apk_sha256"], apk_hash)
    if branding.get("passed") is not True:
        raise ValueError("Independent launcher branding was not verified on the integration output.")
    same_digest(sha256(bundle), bundle_hash)
    same_digest(sha256(aligned), apk_hash)
    raw.unlink()
    return {"output_file": aligned.name, "apk_sha256": apk_hash, "applied_patches": patches,
            "patch_report_sha256": sha256(report_path), "bundle_build": bundle_receipt,
            "patch_bundle_sha256": bundle_hash, "patch_flags": ["--bytecode-mode=FULL", "--validate", "--unsigned"],
            "emitted_dex_checks": checks, "signed_release": False, "art_execution": False,
            "launcher_branding": branding,
            "device_installation": False, "live_instagram_actions": False,
            "scope": "All production patches on the frozen original base; static integration only."}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("preflight", "run"), help="Preflight checks original input and merge; run also builds and verifies all patches.")
    parser.add_argument("input", type=Path, help="Exact reviewed original XAPK; not a Cabessa APK or bare merged APK.")
    parser.add_argument("--output-dir", type=Path, help="New diagnostics directory; defaults to build/integration-<random>.")
    args = parser.parse_args()
    profile = load_profile()
    source = args.input.resolve()
    input_hash = check_input(source, profile)
    tools = preflight_tools(profile)
    if args.output_dir:
        work = args.output_dir.resolve()
        if any(directory == work or directory in work.parents for directory in (ROOT / "dist", ROOT / "release")):
            raise ValueError("Unsigned integration work must stay outside dist/ and release/.")
        work.mkdir(parents=True, exist_ok=False)
    else:
        (ROOT / "build").mkdir(exist_ok=True)
        work = Path(tempfile.mkdtemp(prefix="integration-", dir=ROOT / "build"))
    before = source_files(ROOT)
    write_json(work / "source-before-build.json", before)
    stage = "original_preflight"
    print(f"Checking original-base integration; diagnostics: {work}", flush=True)
    try:
        original, verification = prepare_original(source, work, tools, profile)
        record = {"schema_version": 1, "created_utc": datetime.now(timezone.utc).isoformat(),
                  "input_file": source.name, "input_sha256": input_hash, "original_verification": verification,
                  "profile_sha256": sha256(PROFILE), "public_tool_sha256": {name: sha256(path) for name, path in tools.items()},
                  "source_files_sha256": before, "signed_release": False, "art_execution": False}
        same_digest(sha256(source), input_hash)
        write_json(work / "preflight.json", {**record, "scope": "Original identity, signatures and merged base only; patches not yet applied."})
        if args.mode == "run":
            stage = "full_unsigned_integration"
            print("Applying all production patches with FULL rebuilding and bytecode validation.", flush=True)
            record["integration"] = integrate(original, work, tools)
        same_digest(sha256(source), input_hash)
        same_digest(sha256(original), profile["merged_base_sha256"])
        if source_files(ROOT) != before:
            raise ValueError("Production source changed during the integration check.")
        for name, digest in record["public_tool_sha256"].items():
            same_digest(sha256(tools[name]), digest)
        if args.mode == "run":
            write_json(work / "integration-receipt.json", record)
            print("Static full integration passed. APK remains unsigned; ART and owner-device acceptance are pending.")
        else:
            print("Original-base preflight passed. Compilation, all-patch integration and ART have not run.")
    except Exception as error:
        for name in ("raw-unsigned.apk", "integration-unsigned.apk"):
            (work / name).unlink(missing_ok=True)
        write_json(work / "failure.json", {"stage": stage, "error": str(error), "successful_integration": False})
        raise


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, KeyError, IndexError, json.JSONDecodeError, zipfile.BadZipFile,
            subprocess.SubprocessError, importlib.metadata.PackageNotFoundError) as error:
        print(f"Original-base integration failed: {error}", file=sys.stderr)
        sys.exit(1)
