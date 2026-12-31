import os
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "../../main/python")))
import engine_bridge


class SafeApkExtractionTests(unittest.TestCase):
    def test_extracts_valid_apk_and_reports_size(self):
        with tempfile.TemporaryDirectory() as temp:
            apk = os.path.join(temp, "game.apk")
            out = os.path.join(temp, "out")
            with zipfile.ZipFile(apk, "w") as archive:
                archive.writestr("AndroidManifest.xml", "manifest")
                archive.writestr("assets/game/script.rpy", "label start:")
            count, size = engine_bridge._safe_extract_apk(apk, out)
            self.assertEqual(count, 2)
            self.assertEqual(size, len("manifest") + len("label start:"))
            self.assertTrue(os.path.isfile(os.path.join(out, "AndroidManifest.xml")))

    def test_rejects_path_traversal(self):
        with tempfile.TemporaryDirectory() as temp:
            apk = os.path.join(temp, "bad.apk")
            out = os.path.join(temp, "out")
            with zipfile.ZipFile(apk, "w") as archive:
                archive.writestr("AndroidManifest.xml", "manifest")
                archive.writestr("../escaped.txt", "not allowed")
            with self.assertRaises(ValueError):
                engine_bridge._safe_extract_apk(apk, out)
            self.assertFalse(os.path.exists(os.path.join(temp, "escaped.txt")))

    def test_rejects_duplicate_paths(self):
        with tempfile.TemporaryDirectory() as temp:
            apk = os.path.join(temp, "duplicate.apk")
            out = os.path.join(temp, "out")
            with zipfile.ZipFile(apk, "w") as archive:
                archive.writestr("AndroidManifest.xml", "manifest")
                archive.writestr("assets/dialogue.txt", "first")
                archive.writestr("assets/dialogue.txt", "second")
            with self.assertRaises(ValueError):
                engine_bridge._safe_extract_apk(apk, out)


if __name__ == "__main__":
    unittest.main()
