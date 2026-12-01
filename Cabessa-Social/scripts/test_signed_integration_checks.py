"""A stale receipt, weaker build or changed APK must never become a signed beta."""
from pathlib import Path
import shutil
import tempfile
import unittest
from unittest.mock import patch
import warnings
import zipfile

from check_integration import VERIFIERS
from release_checks import REQUIRED_PATCHES
from sign_verified_integration import check_payload_preserved, check_receipt, payload_hashes, publish_verified_files

HASH = "a" * 64
SOURCE = {"extension.java": "b" * 64}
PROFILE = {"input_sha256": "c" * 64, "merged_base_sha256": "d" * 64}


def receipt():
    return {
        "schema_version": 1, "signed_release": False, "source_files_sha256": SOURCE.copy(),
        "input_sha256": PROFILE["input_sha256"],
        "original_verification": {"merged_base_sha256": PROFILE["merged_base_sha256"]},
        "integration": {
            "output_file": "integration-unsigned.apk", "apk_sha256": HASH, "signed_release": False,
            "patch_flags": ["--bytecode-mode=FULL", "--validate", "--unsigned"],
            "applied_patches": sorted(REQUIRED_PATCHES),
            "emitted_dex_checks": {name: {"apk_sha256": HASH} for name in VERIFIERS},
            "launcher_branding": {"passed": True, "apk_sha256": HASH},
        },
    }


class VerifiedSigningTests(unittest.TestCase):
    def test_complete_strict_receipt_is_accepted(self):
        check_receipt(receipt(), SOURCE, HASH, PROFILE)

    def test_stale_source_or_different_output_is_rejected(self):
        for source, digest in [({"extension.java": "0" * 64}, HASH), (SOURCE, "0" * 64)]:
            with self.subTest(source=source, digest=digest), self.assertRaises(ValueError):
                check_receipt(receipt(), source, digest, PROFILE)

    def test_weaker_or_signed_build_is_rejected(self):
        for mutate in [
            lambda r: r.update(signed_release=True),
            lambda r: r["integration"].update(signed_release=True),
            lambda r: r["integration"].update(patch_flags=["--unsigned"]),
            lambda r: r["integration"].update(output_file="../other.apk"),
            lambda r: r.update(input_sha256="0" * 64),
        ]:
            r = receipt()
            mutate(r)
            with self.assertRaises(ValueError):
                check_receipt(r, SOURCE, HASH, PROFILE)

    def test_missing_extra_or_duplicate_patch_is_rejected(self):
        for patches in [sorted(REQUIRED_PATCHES)[1:], sorted(REQUIRED_PATCHES) + ["Debug bridge"],
                        sorted(REQUIRED_PATCHES) + [sorted(REQUIRED_PATCHES)[0]]]:
            r = receipt()
            r["integration"]["applied_patches"] = patches
            with self.assertRaises(ValueError):
                check_receipt(r, SOURCE, HASH, PROFILE)

    def test_missing_or_other_output_verifier_is_rejected(self):
        r = receipt()
        r["integration"]["emitted_dex_checks"].pop(VERIFIERS[0])
        with self.assertRaises(ValueError):
            check_receipt(r, SOURCE, HASH, PROFILE)
        r = receipt()
        r["integration"]["emitted_dex_checks"][VERIFIERS[0]]["apk_sha256"] = "0" * 64
        with self.assertRaises(ValueError):
            check_receipt(r, SOURCE, HASH, PROFILE)

    def test_failed_or_other_output_branding_is_rejected(self):
        for change in [{"passed": False}, {"apk_sha256": "0" * 64}]:
            r = receipt()
            r["integration"]["launcher_branding"].update(change)
            with self.assertRaises(ValueError):
                check_receipt(r, SOURCE, HASH, PROFILE)

    def test_only_signature_metadata_can_be_added(self):
        with tempfile.TemporaryDirectory() as directory:
            original = Path(directory) / "unsigned.apk"
            signed = Path(directory) / "signed.apk"
            payload = {"AndroidManifest.xml": b"manifest", "classes.dex": b"dex",
                       "assets/config.json": b"data", "META-INF/services/example": b"service"}
            self.write(original, payload)
            self.write(signed, {**payload, "META-INF/MANIFEST.MF": b"signatures",
                                "META-INF/OWNER.SF": b"signature", "META-INF/OWNER.RSA": b"certificate"})
            self.assertEqual(len(check_payload_preserved(payload_hashes(original), signed)), 64)
            for altered in [{**payload, "classes.dex": b"changed"},
                            {**payload, "assets/added": b"extra"},
                            {**payload, "META-INF/services/example": b"changed"},
                            {key: value for key, value in payload.items() if key != "assets/config.json"}]:
                self.write(signed, altered)
                with self.assertRaises(ValueError):
                    check_payload_preserved(payload_hashes(original), signed)

    def test_duplicate_entries_or_incomplete_payload_are_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "duplicate.apk"
            self.write(apk, {"AndroidManifest.xml": b"manifest", "classes.dex": b"dex"})
            with warnings.catch_warnings():
                warnings.simplefilter("ignore", UserWarning)
                with zipfile.ZipFile(apk, "a") as archive:
                    archive.writestr("classes.dex", b"shadowed")
            with self.assertRaises(ValueError):
                payload_hashes(apk)
            self.write(apk, {"AndroidManifest.xml": b"manifest"})
            with self.assertRaises(ValueError):
                payload_hashes(apk)

    def test_only_reviewed_original_source_stamp_removal_is_allowed(self):
        with tempfile.TemporaryDirectory() as directory:
            original, signed = Path(directory) / "original.apk", Path(directory) / "signed.apk"
            payload = {"AndroidManifest.xml": b"manifest", "classes.dex": b"dex",
                       "assets/stamp-cert-sha256": b"application asset"}
            self.write(original, {**payload, "stamp-cert-sha256": b"a" * 32})
            before = payload_hashes(original)
            self.write(signed, payload)
            self.assertEqual(len(check_payload_preserved(before, signed)), 64)
            for invalid in [
                {**payload, "stamp-cert-sha256": b"a" * 32},
                {**payload, "stamp-cert-sha256": b"b" * 32},
                {**payload, "classes.dex": b"changed"},
                {name: value for name, value in payload.items() if name != "assets/stamp-cert-sha256"},
            ]:
                self.write(signed, invalid)
                with self.assertRaises(ValueError):
                    check_payload_preserved(before, signed)
            self.write(original, payload)
            self.write(signed, {**payload, "stamp-cert-sha256": b"a" * 32})
            with self.assertRaises(ValueError):
                check_payload_preserved(payload_hashes(original), signed)

    def test_malformed_source_stamp_is_not_an_ignored_payload(self):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "malformed.apk"
            for size in (0, 31, 33, 1024):
                self.write(apk, {"AndroidManifest.xml": b"manifest", "classes.dex": b"dex",
                                 "stamp-cert-sha256": b"x" * size})
                with self.subTest(size=size), self.assertRaisesRegex(ValueError, "SourceStamp"):
                    payload_hashes(apk)

    def test_interrupted_publication_never_exposes_partial_release(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            work, output = root / "work", root / "release"
            work.mkdir()
            (work / "app.apk").write_bytes(b"verified app")
            (work / "receipt.json").write_bytes(b"verified receipt")
            original_copy = shutil.copyfile
            def interrupt(source, destination):
                if Path(source).name == "receipt.json":
                    Path(destination).write_bytes(b"partial")
                    raise OSError("Synthetic interrupted disk copy")
                return original_copy(source, destination)
            with patch("sign_verified_integration.shutil.copyfile", side_effect=interrupt):
                with self.assertRaises(OSError):
                    publish_verified_files(work, output, ["app.apk", "receipt.json"])
            self.assertFalse(output.exists())
            self.assertEqual(list(root.glob(".cabessa-release-*")), [])
            self.assertEqual((work / "app.apk").read_bytes(), b"verified app")

    def test_complete_publication_preserves_bytes_and_existing_output(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            work, output = root / "work", root / "release"
            work.mkdir()
            (work / "app.apk").write_bytes(b"verified app")
            publish_verified_files(work, output, ["app.apk"])
            self.assertEqual((output / "app.apk").read_bytes(), b"verified app")
            (work / "app.apk").write_bytes(b"different app")
            with self.assertRaises(ValueError):
                publish_verified_files(work, output, ["app.apk"])
            self.assertEqual((output / "app.apk").read_bytes(), b"verified app")

    @staticmethod
    def write(path, entries):
        with zipfile.ZipFile(path, "w") as archive:
            for name, data in entries.items():
                archive.writestr(name, data)


if __name__ == "__main__":
    unittest.main()
