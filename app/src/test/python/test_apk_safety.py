import os
import sys
import tempfile
import unittest
import zipfile
from unittest.mock import patch

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "../../main/python")))
import engine_bridge


class TranslatorSelectionTests(unittest.TestCase):
    def test_google_provider_receives_selected_language_pair(self):
        seen = {}

        class FakeGoogle:
            def __init__(self, source, target):
                seen["source"] = source
                seen["target"] = target

            def translate(self, text):
                seen["text"] = text
                return "übersetzt"

        with patch.object(engine_bridge, "GoogleTranslator", FakeGoogle):
            result = engine_bridge._translate_online_batch_resilient(
                [("hello", "hello")], "de", "tr", "google"
            )
        self.assertEqual(result["hello"], "übersetzt")
        self.assertEqual(seen["source"], "de")
        self.assertEqual(seen["target"], "tr")

    def test_mymemory_provider_receives_selected_language_pair(self):
        seen = {}

        class FakeMyMemory:
            def __init__(self, source, target):
                seen["source"] = source
                seen["target"] = target

            def translate(self, text):
                seen["text"] = text
                return "merhaba"

        with patch.object(engine_bridge, "MyMemoryTranslator", FakeMyMemory):
            result = engine_bridge._translate_online_batch_resilient(
                [("hello", "hello")], "en", "tr", "mymemory"
            )
        self.assertEqual(result["hello"], "merhaba")
        self.assertEqual(seen["source"], "en")
        self.assertEqual(seen["target"], "tr")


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
