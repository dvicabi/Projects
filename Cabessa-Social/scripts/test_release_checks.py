"""Regression tests for release rejection gates; no APK or Android device needed."""
import json
import tempfile
import unittest
import zipfile
from pathlib import Path

from release_checks import (
    FORBIDDEN_CLASSES, ORIGINAL_PACKAGE, ORIGINAL_VERSION, OWN_KEY_PATCH, REQUIRED_PATCHES,
    check_badging, check_base_signers, check_dex, check_report, normalize_digest, signer_digests,
    check_player_manifest, check_application_manifest,
)


def good_report():
    return {"success": True, "packageName": ORIGINAL_PACKAGE, "packageVersion": ORIGINAL_VERSION,
            "isMount": False, "appliedPatches": sorted(REQUIRED_PATCHES), "failedPatches": [],
            "stepResults": [{"step": "PATCHING", "success": True}, {"step": "REBUILDING", "success": True}]}


GOOD_BADGING = "package: name='com.dvircab.social' versionCode='386214584'\napplication-label:'Cabessa Social'\n"


class ReleaseGateTests(unittest.TestCase):
    def test_compiled_application_rejects_debug_test_and_unknown_flags(self):
        app = '  E: application (line=1)\n'
        check_application_manifest(app)
        for prefix in ('android:', 'http://schemas.android.com/apk/res/android:'):
            for flag in ('debuggable', 'testOnly'):
                for value in ('false', '(type 0x12)0x0'):
                    check_application_manifest(app + f'    A: {prefix}{flag}={value}\n')
                for value in ('true', '(type 0x12)0xffffffff', '@0x7f010001', 'unknown'):
                    with self.subTest(prefix=prefix, flag=flag, value=value), self.assertRaises(ValueError):
                        check_application_manifest(app + f'    A: {prefix}{flag}={value}\n')
        for malformed in ('', app + app):
            with self.subTest(malformed=malformed), self.assertRaises(ValueError):
                check_application_manifest(malformed)
        # A child Activity flag must not be misread as an application flag.
        check_application_manifest(app + '    E: activity (line=2)\n      A: android:debuggable=true\n')

    def test_player_manifest_rejects_missing_duplicate_exported_or_translucent_activity(self):
        activity = ('  E: activity (line=1)\n'
                    '    A: android:name(0x01010003)="com.feurstagram.extension.SingleReelActivity"\n'
                    '    A: android:exported(0x01010010)=(type 0x12)0x0\n'
                    f'    A: android:theme(0x01010000)=@0x{16974382:08x}\n')
        native_host = ('  E: activity (line=2)\n'
                       '    A: android:name(0x01010003)="com.instagram.urlhandlers.sharesheet.ShareSheetUrlHandlerActivity"\n'
                       '    A: android:exported(0x01010010)=(type 0x12)0x0\n')
        local_data = activity.replace('SingleReelActivity', 'LocalDataActivity')
        for host in ('', native_host.replace('(type 0x12)0x0', '(type 0x12)0xffffffff'),
                     native_host + native_host,
                     native_host + '    A: android:process(0x01010011)=":social"\n'):
            with self.subTest(host=host), self.assertRaises(ValueError):
                check_player_manifest(local_data + activity + host)
        # Put the player last so player-specific appended attributes stay on that Activity.
        activity = local_data + native_host + activity
        check_player_manifest(activity)
        # SDK 35 aapt2 prints expanded namespaces and decoded booleans; older
        # aapt dumps use the namespace prefix and a typed hexadecimal value.
        aapt2_activity = activity.replace('android:', 'http://schemas.android.com/apk/res/android:').replace('(type 0x12)0x0', 'false')
        check_player_manifest(aapt2_activity)
        for text in ('', activity + activity, activity.replace('(type 0x12)0x0', '(type 0x12)0xffffffff'),
                     aapt2_activity.replace('=false', '=true'),
                     activity.replace(f'@0x{16974382:08x}', '@0x01030010'),
                     activity + '    A: android:process(0x01010011)=":player"\n',
                     activity + '    A: android:noHistory(0x0101022d)=(type 0x12)0xffffffff\n'):
            with self.subTest(text=text), self.assertRaises(ValueError):
                check_player_manifest(text)

    def test_local_file_activity_cannot_be_exported_replayed_or_moved_to_another_process(self):
        template = ('  E: activity (line=1)\n'
                    '    A: android:name="com.feurstagram.extension.LocalDataActivity"\n'
                    '    A: android:exported=false\n'
                    f'    A: android:theme=@0x{16974382:08x}\n')
        player = template.replace('LocalDataActivity', 'SingleReelActivity')
        host = ('  E: activity (line=2)\n'
                '    A: android:name="com.instagram.urlhandlers.sharesheet.ShareSheetUrlHandlerActivity"\n'
                '    A: android:exported=false\n')
        check_player_manifest(player + host + template)
        for local in ('', template + template, template.replace('=false', '=true'),
                      template.replace('    A: android:exported=false\n', ''),
                      template.replace(f'@0x{16974382:08x}', '@0x01030010'),
                      template + '    A: android:process=":files"\n',
                      template + '    A: android:taskAffinity="other"\n',
                      template + '    A: android:noHistory=true\n',
                      template + '    A: android:launchMode=2\n',
                      template + '    A: android:documentLaunchMode=1\n'):
            with self.subTest(local=local), self.assertRaises(ValueError):
                check_player_manifest(player + host + local)

    def test_complete_report_passes(self):
        self.assertEqual(set(check_report(good_report(), False)), REQUIRED_PATCHES)

    def test_clone_or_different_original_version_cannot_pass_the_release_report_gate(self):
        for field, invalid in (("packageName", "com.dvircab.social"), ("packageName", None),
                               ("packageVersion", "456.0.0.53.79"), ("packageVersion", None),
                               ("isMount", True), ("isMount", None), ("isMount", 0)):
            report = good_report()
            report[field] = invalid
            with self.subTest(field=field, invalid=invalid), self.assertRaises(ValueError):
                check_report(report, False)

    def test_every_default_production_patch_is_required(self):
        self.assertEqual(len(REQUIRED_PATCHES), 23)
        for patch in REQUIRED_PATCHES:
            report = good_report()
            report["appliedPatches"].remove(patch)
            with self.subTest(patch=patch), self.assertRaisesRegex(ValueError, patch):
                check_report(report, False)

    def test_duplicate_and_unreviewed_applied_patches_are_rejected(self):
        for patch in ("Clone", "A new unreviewed patch", "Clone ", ""):
            report = good_report()
            report["appliedPatches"].append(patch)
            with self.subTest(patch=patch), self.assertRaises(ValueError):
                check_report(report, False)

    def test_full_report_requires_real_ordered_build_stages(self):
        stage = lambda name: {"step": name, "success": True}
        for stages in ([], [stage("APPLY_PATCHES")], [stage("PATCHING")], [stage("REBUILDING")],
                       [stage("REBUILDING"), stage("PATCHING")],
                       [stage("PATCHING"), stage("PATCHING"), stage("REBUILDING")],
                       [stage("PATCHING"), stage("REBUILDING"), stage("UNKNOWN")]):
            report = good_report()
            report["stepResults"] = stages
            with self.subTest(stages=stages), self.assertRaises(ValueError):
                check_report(report, False)

    def test_error_details_cannot_hide_behind_successful_stage_flags(self):
        for field in ("error", "exception", "failureReason", "failureDetail"):
            report = good_report()
            report["stepResults"][1][field] = "rebuild failed"
            with self.subTest(field=field), self.assertRaises(ValueError):
                check_report(report, False)

    def test_empty_failed_patch_list_may_be_omitted_by_pinned_serializer(self):
        report = good_report()
        del report["failedPatches"]
        self.assertEqual(set(check_report(report, False)), REQUIRED_PATCHES)

    def test_story_exclusion_patch_cannot_be_omitted_from_release(self):
        report = good_report()
        report["appliedPatches"].remove("Account-scoped Story exclusions")
        with self.assertRaisesRegex(ValueError, "Account-scoped Story exclusions"):
            check_report(report, False)

    def test_social_routes_and_comment_bridges_cannot_be_omitted(self):
        for patch in ("Isolated Reel comment actions", "Isolated Reel native social sheets"):
            report = good_report()
            report["appliedPatches"].remove(patch)
            with self.subTest(patch=patch), self.assertRaisesRegex(ValueError, patch):
                check_report(report, False)

    def test_incomplete_or_unknown_report_fails(self):
        for report in ({}, {"appliedPatches": []}, {"appliedPatches": [], "failedPatches": []}):
            with self.subTest(report=report), self.assertRaises(ValueError):
                check_report(report, False)

    def test_following_cache_and_reel_boundaries_cannot_be_omitted(self):
        for patch in ("Verified following directory pagination", "Account-scoped feed cache exclusions",
                      "Block native Reel navigation"):
            report = good_report()
            report["appliedPatches"].remove(patch)
            with self.subTest(patch=patch), self.assertRaisesRegex(ValueError, patch):
                check_report(report, False)

    def test_failed_patch_rejects_even_when_required_names_are_present(self):
        report = good_report()
        report["failedPatches"] = [{"name": "Other", "error": "Fingerprint no longer matches"}]
        with self.assertRaises(ValueError):
            check_report(report, False)

    def test_debug_or_updater_patch_rejected(self):
        for name in ("Debug bridge", "Install-packages permission", "Ghost mode", "Signature check bypass"):
            report = good_report()
            report["appliedPatches"].append(name)
            with self.subTest(name=name), self.assertRaises(ValueError):
                check_report(report, False)

    def test_signature_option_must_match_applied_patch(self):
        report = good_report()
        with self.assertRaises(ValueError):
            check_report(report, True)
        report["appliedPatches"].append(OWN_KEY_PATCH)
        with self.assertRaises(ValueError):
            check_report(report, False)
        self.assertIn(OWN_KEY_PATCH, check_report(report, True))

    def test_badging_rejects_wrong_identity_and_unsafe_flags(self):
        check_badging(GOOD_BADGING)
        rejected = (
            GOOD_BADGING.replace("com.dvircab.social", "com.instagram.android"),
            GOOD_BADGING.replace("Cabessa Social", "Instagram"),
            GOOD_BADGING.replace("386214584", "386214574"),
            GOOD_BADGING.replace("386214584", "386214582"),
            GOOD_BADGING.replace("386214584", "386214583"),
            GOOD_BADGING + "application-debuggable\n",
            GOOD_BADGING + "uses-permission: name='android.permission.REQUEST_INSTALL_PACKAGES'\n",
        )
        for text in rejected:
            with self.subTest(text=text), self.assertRaises(ValueError):
                check_badging(text)

    def test_removed_class_reference_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "fixture.apk"
            for marker in (b"ordinary-class", *FORBIDDEN_CLASSES):
                with zipfile.ZipFile(apk, "w") as archive:
                    archive.writestr("AndroidManifest.xml", b"manifest-fixture")
                    archive.writestr("classes.dex", marker)
                if marker == b"ordinary-class":
                    check_dex(apk)
                else:
                    with self.subTest(marker=marker), self.assertRaises(ValueError):
                        check_dex(apk)

    def test_certificate_digest_requires_full_verified_tool_record(self):
        expected = "ab" * 32
        self.assertEqual(signer_digests("Signer #1 certificate SHA-256 digest: " + expected), {expected})
        for text in ("SHA-256: " + expected, "Signer #1 certificate SHA-256 digest: abcd", ""):
            with self.subTest(text=text), self.assertRaises(ValueError):
                signer_digests(text)
        self.assertEqual(normalize_digest(":".join(["AB"] * 32)), expected)

    def test_rotated_official_signers_exclude_source_stamp(self):
        first = "3a10c50c18ba937506c2875e9047be74f8fd8b86fae2ff9feaa50a81fcb4c014"
        second = "5f3e50f435583c9ae626302a71f7340044087a7e2c60adacfc254205a993e305"
        output = (f"Signer (minSdkVersion=33, maxSdkVersion=2147483647) certificate SHA-256 digest: {first}\n"
                  f"Signer (minSdkVersion=24, maxSdkVersion=32) certificate SHA-256 digest: {second}\n"
                  f"Source Stamp Signer certificate SHA-256 digest: {'ab' * 32}\n")
        self.assertEqual(check_base_signers(output), {first, second})
        with self.assertRaises(ValueError):
            check_base_signers(output.replace(first, "cd" * 32))

    def test_failed_step_is_not_hidden_by_top_level_success(self):
        report = good_report()
        report["stepResults"].append({"step": "WRITE_APK", "success": False, "error": "failed"})
        with self.assertRaises(ValueError):
            check_report(report, False)


if __name__ == "__main__":
    unittest.main()
