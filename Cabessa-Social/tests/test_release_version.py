"""Regression: the removed updater is not reintroduced by an old upstream test."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]


class ReleaseVersionTests(unittest.TestCase):
    def test_stability_candidate_update_identity_is_consistent(self):
        release, code = '0.2.0-beta.3', '386214584'
        source = ROOT / 'extensions/extension/src/main/java/com/feurstagram/extension'
        self.assertIn('RELEASE_VERSION = "' + release + '"', (source / 'Config.java').read_text())
        clone = ROOT / 'patches/src/main/kotlin/com/feurstagram/patches/clone/ClonePatch.kt'
        self.assertIn('manifest.setAttribute("android:versionCode", "' + code + '")', clone.read_text())
        bundle = (ROOT / 'scripts/build_bundle.py').read_text()
        self.assertIn('"Version": "' + release + '"', bundle)
        self.assertIn('cabessa-social-patches-' + release + '.mpp', bundle)
        self.assertIn("versionCode='" + code + "'", (ROOT / 'scripts/release_checks.py').read_text())
        self.assertGreater(int(code), 386214583)

    def test_external_updater_remains_removed(self):
        source = ROOT / 'extensions/extension/src/main/java/com/feurstagram/extension'
        self.assertFalse((source / 'UpdateChecker.java').exists())
        self.assertFalse(any('UpdateChecker' in file.read_text(encoding='utf-8')
                             for file in source.glob('*.java')))


if __name__ == '__main__':
    unittest.main()
