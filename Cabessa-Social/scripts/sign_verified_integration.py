#!/usr/bin/env python3
"""Sign the exact strict-verified integration output with the existing owner key.

No APK modification, dependency download, key generation, installation or live
account action. Signing inputs stay in environment variables and private paths.
"""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import importlib.metadata
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile

from check_integration import (
    ROOT, VERIFIERS, check_unsigned, load_profile, preflight_tools, public_environment,
)
from release_checks import (
    PACKAGE, REQUIRED_PATCHES, check_application_manifest, check_badging, check_dex,
    check_player_classes, check_player_manifest, same_digest, sha256, signer_digests, source_files,
)

SIGNATURE_ENTRY = re.compile(r"META-INF/(?:MANIFEST\.MF|[^/]+\.(?:SF|RSA|DSA|EC))", re.I)
SOURCE_STAMP_ENTRY = "stamp-cert-sha256"


def payload_hashes(apk: Path) -> dict[str, str]:
    result = {}
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
        if len(names) != len(set(names)):
            raise ValueError("Duplicate APK entries are not a verified payload.")
        for entry in archive.infolist():
            if entry.is_dir() or SIGNATURE_ENTRY.fullmatch(entry.filename):
                continue
            if entry.filename == SOURCE_STAMP_ENTRY and entry.file_size != 32:
                raise ValueError("Original SourceStamp metadata must be exactly one SHA-256 digest.")
            with archive.open(entry) as stream:
                result[entry.filename] = hashlib.file_digest(stream, "sha256").hexdigest()
    if "AndroidManifest.xml" not in result or "classes.dex" not in result:
        raise ValueError("Expected a complete application payload.")
    return result


def check_payload_preserved(before: dict[str, str], signed: Path) -> str:
    after = payload_hashes(signed)
    # AOSP ApkSigner removes the old SourceStamp certificate digest unless a
    # new stamp is configured. This owner route creates no SourceStamp. Require
    # its removal, not replacement or retention; every application entry must
    # remain identical. The exact root entry is size-checked above, never a
    # wildcard exclusion for similarly named assets or arbitrary metadata.
    # https://android.googlesource.com/platform/tools/apksig/+/88f873c6c769eed5090e15789ec685fe886e1379/src/main/java/com/android/apksig/ApkSigner.java
    expected = before.copy()
    expected.pop(SOURCE_STAMP_ENTRY, None)
    if expected != after:
        raise ValueError("Signing changed, removed or added application payload entries.")
    return hashlib.sha256(json.dumps(expected, sort_keys=True, separators=(",", ":")).encode()).hexdigest()


def publish_verified_files(work: Path, output: Path, names: list[str]) -> None:
    """An interrupted copy never exposes the final release directory."""
    if output.exists():
        raise ValueError("Release output already exists; it will not be overwritten.")
    output.parent.mkdir(parents=True, exist_ok=True)
    staging = Path(tempfile.mkdtemp(prefix=".cabessa-release-", dir=output.parent))
    try:
        for name in names:
            shutil.copyfile(work / name, staging / name)
            same_digest(sha256(staging / name), sha256(work / name))
        if output.exists():
            raise ValueError("Release output appeared while staging; it will not be overwritten.")
        os.rename(staging, output)
    finally:
        if staging.exists():
            shutil.rmtree(staging)


def check_receipt(receipt: dict, current_source: dict, apk_hash: str, profile: dict) -> None:
    if receipt.get("schema_version") != 1 or receipt.get("signed_release") is not False:
        raise ValueError("A successful unsigned integration receipt is required.")
    if receipt.get("source_files_sha256") != current_source:
        raise ValueError("Source differs from the strict-verified integration snapshot.")
    same_digest(receipt["input_sha256"], profile["input_sha256"])
    same_digest(receipt["original_verification"]["merged_base_sha256"], profile["merged_base_sha256"])
    integration = receipt["integration"]
    same_digest(integration["apk_sha256"], apk_hash)
    if (integration.get("output_file") != "integration-unsigned.apk"
            or integration.get("signed_release") is not False
            or integration.get("patch_flags") != ["--bytecode-mode=FULL", "--validate", "--unsigned"]):
        raise ValueError("The strict full-application output and flags are required.")
    applied = integration.get("applied_patches", [])
    if len(applied) != len(set(applied)) or set(applied) != REQUIRED_PATCHES:
        raise ValueError("Only the complete reviewed production patch set may be signed.")
    checks = integration.get("emitted_dex_checks", {})
    if set(checks) != set(VERIFIERS):
        raise ValueError("A required same-output DEX verification is missing.")
    for check in checks.values():
        same_digest(check["apk_sha256"], apk_hash)
    branding = integration["launcher_branding"]
    if branding.get("passed") is not True:
        raise ValueError("Compiled branding verification did not pass.")
    same_digest(branding["apk_sha256"], apk_hash)


def run(command: list, log: Path, *, signing=False) -> str:
    with log.open("w") as output:
        completed = subprocess.run([str(value) for value in command], cwd=ROOT,
                                   env=os.environ.copy() if signing else public_environment(),
                                   stdout=output, stderr=subprocess.STDOUT)
    if completed.returncode:
        raise ValueError(f"Release command failed; inspect private build log {log.name}.")
    return log.read_text(errors="replace")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("integration_directory", type=Path)
    parser.add_argument("--output-dir", type=Path, required=True, help="A new output directory.")
    args = parser.parse_args()
    os.umask(0o077)
    original = args.integration_directory.resolve()
    output = args.output_dir.resolve()
    if output.exists():
        raise ValueError("Output directory already exists; choose a new release directory.")
    record_path = original / "integration-receipt.json"
    unsigned = original / "integration-unsigned.apk"
    record = json.loads(record_path.read_text())
    source = source_files(ROOT)
    profile = load_profile()
    unsigned_hash = sha256(unsigned)
    check_unsigned(unsigned)
    check_receipt(record, source, unsigned_hash, profile)
    if importlib.metadata.version("androguard") != "4.1.3":
        raise ValueError("The reviewed Androguard 4.1.3 verifier environment is required.")
    tools = preflight_tools(profile)
    previous = json.loads((ROOT / "release/0.2.0-beta.1/build-receipt.json").read_text())
    original_owner = json.loads((ROOT / "release/0.1.6/build-receipt.json").read_text())
    expected_signer = previous["signer_certificate_sha256"]
    if (previous["package"] != PACKAGE or original_owner["package"] != PACKAGE
            or original_owner["signer_certificate_sha256"] != expected_signer
            or previous.get("signed_release") is not True
            or previous.get("apk_signature_verified") is not True):
        raise ValueError("Owner update identity does not match both previous signed releases.")
    keystore_value = os.environ.get("CABESSA_KEYSTORE", "")
    alias = os.environ.get("CABESSA_KEY_ALIAS", "")
    if not keystore_value or not alias or not os.environ.get("CABESSA_KEYSTORE_PASS"):
        raise ValueError("The existing owner's private signing inputs are required; no key will be created.")
    keystore = Path(keystore_value).resolve()
    if not keystore.is_file() or keystore == ROOT or ROOT in keystore.parents:
        raise ValueError("The existing owner keystore must be outside the source repository.")
    os.environ.setdefault("CABESSA_KEY_PASS", os.environ["CABESSA_KEYSTORE_PASS"])
    keytool = Path(tools["java"]).parent / "keytool"
    if not keytool.is_file():
        raise ValueError("The selected JDK keytool is unavailable.")
    release = record["integration"]["bundle_build"]["release_version"]
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+(?:-[A-Za-z0-9.]+)?", release):
        raise ValueError("Unexpected release identity.")
    config = (ROOT / "extensions/extension/src/main/java/com/feurstagram/extension/Config.java").read_text()
    if f'RELEASE_VERSION = "{release}"' not in config:
        raise ValueError("Bundle and application release identity differ.")
    (ROOT / "build").mkdir(exist_ok=True)
    work = Path(tempfile.mkdtemp(prefix="owner-sign-", dir=ROOT / "build"))
    signed = work / f"cabessa-social-{release}.apk"
    try:
        certificate = work / "release-certificate.der"
        run([keytool, "-exportcert", "-alias", alias, "-keystore", keystore,
             "-storepass:env", "CABESSA_KEYSTORE_PASS", "-file", certificate],
            work / "certificate-export.log", signing=True)
        same_digest(sha256(certificate), expected_signer)
        before = payload_hashes(unsigned)
        run([tools["zipalign"], "-c", "-P", "16", "4", unsigned], work / "unsigned-alignment.txt")
        run([tools["apksigner"], "sign", "--ks", keystore, "--ks-key-alias", alias,
             "--ks-pass", "env:CABESSA_KEYSTORE_PASS", "--key-pass", "env:CABESSA_KEY_PASS",
             "--v1-signing-enabled", "true", "--v2-signing-enabled", "true",
             "--v3-signing-enabled", "true", "--v4-signing-enabled", "false",
             "--out", signed, unsigned], work / "sign.log", signing=True)
        signature = run([tools["apksigner"], "verify", "--verbose", "--print-certs", signed],
                        work / "release-signature.txt")
        if signer_digests(signature) != {expected_signer}:
            raise ValueError("Signed APK does not preserve the existing owner certificate.")
        payload_digest = check_payload_preserved(before, signed)
        run([tools["zipalign"], "-c", "-P", "16", "4", signed], work / "release-alignment.txt")
        badging = run([tools["aapt2"], "dump", "badging", signed], work / "release-badging.txt")
        manifest = run([tools["aapt2"], "dump", "xmltree", "--file", "AndroidManifest.xml", signed],
                       work / "release-manifest.txt")
        check_badging(badging)
        check_application_manifest(manifest)
        check_player_manifest(manifest)
        check_dex(signed)
        check_player_classes(signed)
        signed_hash, checks = sha256(signed), {}
        for verifier in VERIFIERS:
            result_path = work / (Path(verifier).stem + ".json")
            command = [sys.executable, ROOT / "scripts" / verifier, signed, "--output", result_path]
            if verifier == "verify_reel_navigation_dex.py":
                command.append("--integrated")
            run(command, work / (Path(verifier).stem + ".log"))
            result = json.loads(result_path.read_text())
            same_digest(result["apk_sha256"], signed_hash)
            checks[verifier] = result
        branding_path = work / "branding-verification.json"
        run([sys.executable, ROOT / "scripts/verify_branding.py", signed,
             "--aapt2", tools["aapt2"], "--output", branding_path], work / "branding-verification.log")
        branding = json.loads(branding_path.read_text())
        if branding.get("passed") is not True:
            raise ValueError("Signed branding verification failed.")
        same_digest(branding["apk_sha256"], signed_hash)
        same_digest(sha256(unsigned), unsigned_hash)
        same_digest(sha256(signed), signed_hash)
        if source_files(ROOT) != source:
            raise ValueError("Source changed during owner signing.")
        result = {
            "schema_version": 1, "created_utc": datetime.now(timezone.utc).isoformat(),
            "release_version": release, "version_code": 386214584,
            "package": PACKAGE, "apk_file": signed.name,
            "apk_sha256": signed_hash, "signer_certificate_sha256": expected_signer,
            "previous_owner_version": previous["release_version"], "same_owner_signer": True,
            "strict_integration_receipt_sha256": sha256(record_path),
            "strict_unsigned_apk_sha256": unsigned_hash,
            "application_payload_preserved": True,
            "application_payload_entries": len(before) - int(SOURCE_STAMP_ENTRY in before),
            "payload_hash_map_sha256": payload_digest,
            "removed_signing_metadata": ([{"entry": SOURCE_STAMP_ENTRY, "bytes": 32,
                                           "sha256": before[SOURCE_STAMP_ENTRY]}]
                                         if SOURCE_STAMP_ENTRY in before else []),
            "new_source_stamp_generated": False,
            "source_files_sha256": source, "applied_patches": record["integration"]["applied_patches"],
            "emitted_dex_checks": checks, "launcher_branding": branding,
            "apk_signature_verified": True, "zip_alignment_verified": True,
            "signed_release": True, "owner_beta": True,
            "installed_device_acceptance": "pending_owner", "live_instagram_acceptance": "pending_owner",
            "contains_signing_key_or_password": False,
        }
        (work / "build-receipt.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
        public = [signed.name, "build-receipt.json", "release-signature.txt", "release-certificate.der",
                  "release-badging.txt", "release-manifest.txt", "release-alignment.txt", "branding-verification.json"]
        public += [Path(name).stem + ".json" for name in VERIFIERS]
        (work / "SHA256SUMS.txt").write_text("".join(f"{sha256(work / name)}  {name}\n" for name in public))
        publish_verified_files(work, output, public + ["SHA256SUMS.txt"])
        print(f"Verified same-owner signed beta: {output / signed.name}")
        print("Actual owner-device and live-account acceptance remain pending.")
    except Exception:
        signed.unlink(missing_ok=True)
        raise


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, KeyError, json.JSONDecodeError, zipfile.BadZipFile,
            subprocess.SubprocessError, importlib.metadata.PackageNotFoundError) as error:
        print(f"Owner signing failed: {error}", file=sys.stderr)
        sys.exit(1)
