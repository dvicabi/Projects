"""Reject emitted icon regressions, independently of source-file branding checks."""
from copy import deepcopy
from pathlib import Path
import tempfile
import unittest
import warnings
import zipfile

from verify_branding import check_branding, verify, xml_tree


RESOURCES = """Binary APK
Package name=com.instagram.android id=7f
  type color id=01 entryCount=1
    resource 0x7f010000 color/cabessa_social_background
      () #ff4a5df9
  type drawable id=02 entryCount=1
    resource 0x7f020000 drawable/cabessa_social_foreground
      () (file) res/drawable/cabessa_social_foreground.xml type=XML
  type mipmap id=03 entryCount=1
    resource 0x7f030000 mipmap/cabessa_social_launcher
      (anydpi) (file) res/mipmap-anydpi-v21/cabessa_social_launcher.xml type=XML
      (anydpi-v26) (file) res/mipmap-anydpi-v26/cabessa_social_launcher.xml type=XML
      (anydpi-v33) (file) res/mipmap-anydpi-v33/cabessa_social_launcher.xml type=XML
"""

MANIFEST = """N: android=http://schemas.android.com/apk/res/android (line=1)
  E: manifest (line=1)
    A: package="com.dvircab.social" (Raw: "com.dvircab.social")
      E: uses-sdk (line=0)
        A: android:minSdkVersion(0x0101020c)=28
      E: application (line=1)
        A: android:label(0x01010001)="Cabessa Social" (Raw: "Cabessa Social")
        A: android:icon(0x01010002)=@0x7f030000
        A: android:roundIcon(0x0101052c)=@0x7f030000
          E: activity (line=1)
            A: android:name(0x01010003)="com.instagram.MainActivity"
            A: android:label(0x01010001)="Cabessa Social"
            A: android:icon(0x01010002)=@0x7f030000
            A: android:roundIcon(0x0101052c)=@0x7f030000
              E: intent-filter (line=1)
                  E: action (line=1)
                    A: android:name(0x01010003)="android.intent.action.MAIN"
                  E: category (line=1)
                    A: android:name(0x01010003)="android.intent.category.LAUNCHER"
          E: activity-alias (line=1)
            A: android:name(0x01010003)="com.instagram.AlternativeLauncher"
            A: android:label(0x01010001)="Cabessa Social"
            A: android:icon(0x01010002)=@0x7f030000
            A: android:roundIcon(0x0101052c)=@0x7f030000
              E: intent-filter (line=1)
                  E: category (line=1)
                    A: android:name(0x01010003)="android.intent.category.LAUNCHER"
"""

FOREGROUND = """  E: vector (line=2)
    A: android:height(0x01010155)=108.000000dp
    A: android:width(0x01010159)=108.000000dp
    A: android:viewportWidth(0x01010402)=108
    A: android:viewportHeight(0x01010403)=108
      E: path (line=5)
        A: android:fillColor(0x01010404)=#00000000
        A: android:pathData(0x01010405)="M66.276,67.164 A18,18 0,1 1,66.276 40.836"
        A: android:strokeColor(0x01010406)=#ffffffff
        A: android:strokeWidth(0x01010407)=6.3
        A: android:strokeLineCap(0x0101040b)=1
"""

LEGACY = """  E: vector (line=2)
    A: android:height(0x01010155)=48.000000dp
    A: android:width(0x01010159)=48.000000dp
    A: android:viewportWidth(0x01010402)=40
    A: android:viewportHeight(0x01010403)=40
      E: path (line=5)
        A: android:fillColor(0x01010404)=@0x7f010000
        A: android:pathData(0x01010405)="M12,0 H28 A12,12 0,0 1,40 12 V28 A12,12 0,0 1,28 40 H12 A12,12 0,0 1,0 28 V12 A12,12 0,0 1,12 0 Z"
      E: path (line=7)
        A: android:fillColor(0x01010404)=#00000000
        A: android:pathData(0x01010405)="M26.979,27.314 A9.5,10 0,1 1,26.979 12.686"
        A: android:strokeColor(0x01010406)=#ffffffff
        A: android:strokeWidth(0x01010407)=3.5
        A: android:strokeLineCap(0x0101040b)=1
"""

ADAPTIVE = """  E: adaptive-icon (line=2)
      E: background (line=3)
        A: android:drawable(0x01010199)=@0x7f010000
      E: foreground (line=4)
        A: android:drawable(0x01010199)=@0x7f020000
"""
MONOCHROME = ADAPTIVE + """      E: monochrome (line=5)
        A: android:drawable(0x01010199)=@0x7f020000
"""

FILES = {
    "res/drawable/cabessa_social_foreground.xml": FOREGROUND,
    "res/mipmap-anydpi-v21/cabessa_social_launcher.xml": LEGACY,
    "res/mipmap-anydpi-v26/cabessa_social_launcher.xml": ADAPTIVE,
    "res/mipmap-anydpi-v33/cabessa_social_launcher.xml": MONOCHROME,
}


def check(resources=RESOURCES, manifest=MANIFEST, files=None):
    return check_branding(resources, manifest, (FILES if files is None else files).__getitem__)


class BrandingChecks(unittest.TestCase):
    def test_all_actual_compiled_launcher_variants_and_components(self):
        result = check()
        self.assertTrue(result["passed"])
        self.assertTrue(result["legacy_fallback_emitted"])
        self.assertEqual(result["launcher_component_count"], 2)
        self.assertEqual(len(result["components"]), 3)
        self.assertEqual(result["resource_ids"]["mipmap/cabessa_social_launcher"], "0x7f030000")
        # Current SDK expands namespaces; resource IDs are deliberately unrelated
        # to the IDs of a real large Instagram table.
        self.assertTrue(check(manifest=MANIFEST.replace("android:", "http://schemas.android.com/apk/res/android:"))["passed"])

    def test_minimum_sdk_optimized_fallback_is_checked_not_assumed(self):
        optimized = RESOURCES.replace("      (anydpi) (file) res/mipmap-anydpi-v21/cabessa_social_launcher.xml type=XML\n", "").replace("(anydpi-v26)", "(anydpi)")
        self.assertFalse(check(resources=optimized)["legacy_fallback_emitted"])
        with self.assertRaises(ValueError):
            check(resources=optimized, manifest=MANIFEST.replace("=28", "=21"))
        # Unnormalized v26 is also a valid minimum-26-only emitted configuration.
        unnormalized = optimized.replace("(anydpi)", "(anydpi-v26)")
        self.assertTrue(check(resources=unnormalized)["passed"])

    def test_manifest_old_icon_missing_round_icon_or_changed_label_is_rejected(self):
        for changed in (
            MANIFEST.replace("android:icon(0x01010002)=@0x7f030000", "android:icon(0x01010002)=@0x7f020000", 1),
            MANIFEST.replace("            A: android:roundIcon(0x0101052c)=@0x7f030000\n", "", 1),
            MANIFEST.replace('android:label(0x01010001)="Cabessa Social"', 'android:label(0x01010001)="Instagram"', 1),
            MANIFEST.replace("com.instagram.AlternativeLauncher", "com.instagram.MainActivity"),
            MANIFEST.replace("android.intent.category.LAUNCHER", "android.intent.category.DEFAULT"),
            MANIFEST.replace('package="com.dvircab.social"', 'package="com.instagram.android"'),
            MANIFEST + "      E: application (line=2)\n",
        ):
            with self.subTest(changed=changed), self.assertRaises(ValueError):
                check(manifest=changed)

    def test_resource_name_id_and_configuration_duplicates_are_rejected(self):
        for changed in (
            RESOURCES.replace("drawable/cabessa_social_foreground", "drawable/original_icon"),
            RESOURCES + "    resource 0x7f030001 mipmap/cabessa_social_launcher\n      () @0x7f030000\n",
            RESOURCES + "    resource 0x7f030000 mipmap/other_icon\n      () @0x7f030000\n",
            RESOURCES.replace("      () #ff4a5df9", "      () #ff4a5df9\n      () #ff4a5df9"),
            RESOURCES.replace("0x7f020000", "0x01020000"),
            RESOURCES.replace("      () #ff4a5df9", "      () #ff4a5df9\n      (night) #ff4a5df9"),
        ):
            with self.subTest(changed=changed), self.assertRaises(ValueError):
                check(resources=changed)

    def test_missing_or_overriding_launcher_configuration_is_rejected(self):
        for changed in (
            RESOURCES.replace("      (anydpi-v33) (file) res/mipmap-anydpi-v33/cabessa_social_launcher.xml type=XML\n", ""),
            RESOURCES.replace("      (anydpi-v26) (file) res/mipmap-anydpi-v26/cabessa_social_launcher.xml type=XML\n", ""),
            RESOURCES.replace("(anydpi-v33)", "(he-anydpi-v33)"),
            RESOURCES.replace("(anydpi-v33)", "(anydpi-v26)"),
            RESOURCES.replace("res/mipmap-anydpi-v33/cabessa_social_launcher.xml", "res/mipmap-anydpi-v26/cabessa_social_launcher.xml"),
            RESOURCES.replace("res/mipmap-anydpi-v33/cabessa_social_launcher.xml type=XML", "res/mipmap-anydpi-v33/cabessa_social_launcher.png type=PNG"),
            RESOURCES.replace("res/mipmap-anydpi-v33/", "res/../"),
        ):
            with self.subTest(changed=changed), self.assertRaises(ValueError):
                check(resources=changed)

    def test_changed_vector_geometry_stroke_color_or_transformation_is_rejected(self):
        for changed in (
            FOREGROUND.replace("M66.276", "M66.277"),
            FOREGROUND.replace("=6.3", "=6.4"),
            FOREGROUND.replace("#ffffffff", "#ff000000"),
            FOREGROUND.replace("#00000000", "#ffffffff"),
            FOREGROUND.replace("108.000000dp", "109.000000dp"),
            FOREGROUND.replace("strokeLineCap(0x0101040b)=1", "strokeLineCap(0x0101040b)=0"),
            FOREGROUND.replace("      E: path", "    A: android:alpha=0.5\n      E: path"),
            FOREGROUND + "      E: path (line=10)\n",
        ):
            files = deepcopy(FILES)
            files["res/drawable/cabessa_social_foreground.xml"] = changed
            with self.subTest(changed=changed), self.assertRaises(ValueError):
                check(files=files)
        files = deepcopy(FILES)
        files["res/mipmap-anydpi-v21/cabessa_social_launcher.xml"] = LEGACY.replace("M12,0", "M13,0")
        with self.assertRaises(ValueError):
            check(files=files)

    def test_blue_and_adaptive_layers_must_resolve_to_the_reviewed_assets(self):
        with self.assertRaises(ValueError):
            check(resources=RESOURCES.replace("#ff4a5df9", "#ff405de6"))
        for changed in (
            MONOCHROME.replace("E: monochrome", "E: foreground"),
            ADAPTIVE,
            MONOCHROME.replace("@0x7f010000", "@0x7f020000"),
            MONOCHROME.replace("@0x7f020000", "@0x7f030000"),
            MONOCHROME + "      E: foreground (line=9)\n        A: android:drawable=@0x7f020000\n",
        ):
            files = deepcopy(FILES)
            files["res/mipmap-anydpi-v33/cabessa_social_launcher.xml"] = changed
            with self.subTest(changed=changed), self.assertRaises(ValueError):
                check(files=files)

    def test_only_equivalent_numeric_and_path_formatting_is_accepted(self):
        files = deepcopy(FILES)
        files["res/drawable/cabessa_social_foreground.xml"] = FOREGROUND.replace(
            "M66.276,67.164 A18,18 0,1 1,66.276 40.836",
            "M 66.2760 67.1640 A 18.0 18.0 0 1 1 66.276 40.8360").replace("=6.3", "=6.30000")
        self.assertTrue(check(files=files)["passed"])

    def test_duplicate_xml_attributes_and_duplicate_zip_entries_fail(self):
        with self.assertRaises(ValueError):
            xml_tree('E: vector\n  A: android:width=1dp\n  A: android:width=108dp\n')
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            tool = root / "aapt2"
            tool.write_text("#!/bin/sh\nexit 99\n")
            tool.chmod(0o755)
            apk = root / "duplicate.apk"
            with warnings.catch_warnings():
                warnings.simplefilter("ignore", UserWarning)
                with zipfile.ZipFile(apk, "w") as archive:
                    archive.writestr("AndroidManifest.xml", b"first")
                    archive.writestr("resources.arsc", b"table")
                    archive.writestr("AndroidManifest.xml", b"second")
            with self.assertRaisesRegex(ValueError, "duplicate ZIP"):
                verify(apk, tool)


if __name__ == "__main__":
    unittest.main()
