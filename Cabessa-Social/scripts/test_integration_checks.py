"""Regression tests for original provenance, unsigned output and guard composition."""
from copy import deepcopy
import os
from pathlib import Path
import struct
import tempfile
import unittest
from unittest.mock import patch
import zipfile

from check_integration import (
    check_input, check_member_records, check_unsigned, load_profile, original_badging,
    patch_command, public_environment,
)
from release_checks import ORIGINAL_PACKAGE, ORIGINAL_VERSION, sha256
from verify_reel_navigation_dex import GATE, ROUTES, guard_prefix


BASE = f"package: name='{ORIGINAL_PACKAGE}' versionCode='386214574' versionName='{ORIGINAL_VERSION}'\nnative-code: 'arm64-v8a'\n"


class OriginalIntegrationTests(unittest.TestCase):
    def test_frozen_profile_matches_historical_original_receipt(self):
        self.assertEqual(set(load_profile()["members"]), {"com.instagram.android.apk", "config.mdpi.apk"})

    def test_input_gate_rejects_missing_clones_and_other_archives_before_execution(self):
        profile = load_profile()
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "clone.apk"
            with self.assertRaisesRegex(ValueError, "Original input is missing"):
                check_input(path, profile)
            path.write_bytes(b"different input, even if its filename is original")
            with self.assertRaisesRegex(ValueError, "frozen original"):
                check_input(path, profile)
            self.assertEqual(check_input(path, {**profile, "input_sha256": sha256(path)}), sha256(path))

    def test_original_identity_rejects_clones_versions_and_ambiguous_metadata(self):
        self.assertEqual(original_badging(BASE)["native_abis"], ["arm64-v8a"])
        for bad in (BASE.replace(ORIGINAL_PACKAGE, "com.dvircab.social"),
                    BASE.replace(ORIGINAL_VERSION, "456.0.0.53.79"),
                    BASE.replace("386214574", ""), BASE + BASE,
                    BASE.replace("versionCode=", "name='other' versionCode="),
                    BASE.replace(ORIGINAL_VERSION, "")):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                original_badging(bad)

    def test_split_metadata_may_omit_display_version_but_must_match_version_code(self):
        text = BASE.replace(f"versionName='{ORIGINAL_VERSION}'", "versionName='' split='config.mdpi'")
        self.assertEqual(original_badging(text)["split"], "config.mdpi")
        records, profile = self.member_fixture()
        check_member_records(records, profile)
        records[1]["identity"]["version_code"] = "386214575"
        with self.assertRaisesRegex(ValueError, "version codes"):
            check_member_records(records, profile)

    def member_fixture(self):
        profile = load_profile()
        records = [{"archive_entry": name, "sha256": member["sha256"],
                    "identity": {**original_badging(BASE), "split": member["split"]},
                    "signer_sha256": ["ab" * 32]}
                   for name, member in profile["members"].items()]
        return records, profile

    def test_bundle_rejects_missing_extra_duplicate_wrong_hash_role_and_signer(self):
        records, profile = self.member_fixture()
        variants = [records[:1], records + [deepcopy(records[0])]]
        for field, value in (("sha256", "00" * 32), ("archive_entry", "other.apk"),
                             ("signer_sha256", ["cd" * 32])):
            changed = deepcopy(records)
            changed[1][field] = value
            variants.append(changed)
        changed = deepcopy(records)
        changed[1]["identity"]["split"] = ""
        variants.append(changed)
        for variant in variants:
            with self.subTest(variant=variant), self.assertRaises(ValueError):
                check_member_records(variant, profile)

    def test_unsigned_gate_rejects_v1_and_apk_signing_blocks(self):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "fixture.apk"
            with zipfile.ZipFile(apk, "w") as archive:
                archive.writestr("AndroidManifest.xml", b"fixture")
            check_unsigned(apk)
            unsigned = apk.read_bytes()
            end = unsigned.rfind(b"PK\x05\x06")
            offset = struct.unpack_from("<I", unsigned, end + 16)[0]
            block = b"block-fixture" + b"APK Sig Block 42"
            changed = bytearray(unsigned[:offset] + block + unsigned[offset:])
            struct.pack_into("<I", changed, end + len(block) + 16, offset + len(block))
            apk.write_bytes(changed)
            with self.assertRaisesRegex(ValueError, "APK signing block"):
                check_unsigned(apk)
            apk.write_bytes(unsigned)
            with zipfile.ZipFile(apk, "a") as archive:
                archive.writestr("META-INF/RELEASE.RSA", b"certificate")
            with self.assertRaisesRegex(ValueError, "JAR signature"):
                check_unsigned(apk)

    def test_all_patch_command_is_full_validated_unsigned_and_has_no_exclusions(self):
        command = patch_command("java", Path("cli.jar"), Path("production.mpp"), Path("original.apk"),
                                Path("unsigned.apk"), Path("report.json"))
        for flag in ("--bytecode-mode=FULL", "--validate", "--unsigned"):
            self.assertIn(flag, command)
        for flag in ("--exclusive", "--mount", "--enable", "--disable", "-e", "-d"):
            self.assertNotIn(flag, command)
        self.assertEqual(command[-1], Path("original.apk"))

    def test_public_subprocesses_do_not_inherit_signing_environment(self):
        with patch.dict(os.environ, {"CABESSA_KEYSTORE": "/private/key", "CABESSA_KEYSTORE_PASS": "fixture",
                                     "CABESSA_KEY_ALIAS": "release", "CABESSA_EXPECTED_SIGNER_SHA256": "fixture",
                                     "MORPHE_CLI": "public.jar"}, clear=True):
            self.assertEqual(public_environment(), {"MORPHE_CLI": "public.jar"})


class Instruction:
    def __init__(self, name, regs=(), reference=None, branch=None):
        self.name, self.regs, self.reference, self.branch = name, regs, reference, branch

    def get_name(self):
        return self.name

    def get_operands(self):
        return ([(0, value) for value in self.regs] + ([(0x100, 0, self.reference)] if self.reference else [])
                + ([(3, self.branch)] if self.branch is not None else []))

    def get_length(self):
        return 4 if self.name == "if-eqz" else 2


def global_prefix():
    return [Instruction("invoke-static", reference=GATE + "->blocksNativeViewer()Z"),
            Instruction("move-result", (0,)), Instruction("if-eqz", (0,), branch=3),
            Instruction("return-void"), Instruction("nop")]


def route_prefix(name):
    context = ([Instruction("invoke-virtual", (10,), "Landroidx/fragment/app/Fragment;->getContext()Landroid/content/Context;"),
                Instruction("move-result-object", (0,))] if name == "A0G" else
               [Instruction("move-object/from16", (0, {"A08": 20, "A0D": 10, "A0E": 8}[name]))])
    return context + [Instruction("invoke-static", (0,), ROUTES + "->blocksReelViewer(Landroid/content/Context;)Z"),
                      Instruction("move-result", (0,)), Instruction("if-eqz", (0,), branch=3),
                      Instruction("return-void"), Instruction("nop")]


class ComposedNavigationTests(unittest.TestCase):
    def test_both_exact_orders_preserve_both_guards_and_native_boundary(self):
        for name in ("A08", "A0D", "A0E", "A0G"):
            for prefixes in ((global_prefix(), route_prefix(name)), (route_prefix(name), global_prefix())):
                body = prefixes[0] + prefixes[1]
                with self.subTest(name=name, first=body[0].get_name()):
                    self.assertEqual(guard_prefix(body + [Instruction("const-string")], name, True), len(body))

    def test_integrated_mode_requires_each_guard_once_before_native_code(self):
        for body in (global_prefix(), route_prefix("A08"), global_prefix() + global_prefix(),
                     route_prefix("A08") + route_prefix("A08"),
                     [Instruction("const-string")] + global_prefix() + route_prefix("A08"),
                     global_prefix() + route_prefix("A08") + global_prefix()):
            with self.subTest(body=[item.name for item in body]), self.assertRaises(ValueError):
                guard_prefix(body, "A08", True)

    def test_wrong_context_register_or_bypass_of_other_guard_is_rejected(self):
        body = route_prefix("A0D") + global_prefix()
        body[0].regs = (0, 9)
        with self.assertRaises(ValueError):
            guard_prefix(body, "A0D", True)
        for index in (2, 8):
            body = global_prefix() + route_prefix("A08")
            body[index].branch = 9
            with self.subTest(branch=index), self.assertRaises(ValueError):
                guard_prefix(body, "A08", True)

    def test_isolated_and_deeplink_require_the_global_guard_without_relaxation(self):
        self.assertEqual(guard_prefix(global_prefix(), "A08"), 5)
        self.assertEqual(guard_prefix(global_prefix(), "A02", True), 5)
        with self.assertRaises(ValueError):
            guard_prefix(route_prefix("A08") + global_prefix(), "A08")


if __name__ == "__main__":
    unittest.main()
