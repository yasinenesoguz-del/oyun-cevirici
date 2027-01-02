import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import engine_bridge as bridge
from gamet_mobile import GameT


class MobileTests(unittest.TestCase):
    def setUp(self):
        self.model = GameT()
        self.addCleanup(self.model.close)

    def test_require_verified_input_and_output(self):
        with patch.object(self.model, "_infer", return_value=[1, 4]) as predict:
            for text in ("Empty slot [hero]", "Empty slot {w}", "Never seen this phrase."):
                self.assertIsNone(self.model.try_translate(text))
            predict.assert_not_called()
            self.assertIsNone(self.model.try_translate("Empty slot"))
            predict.assert_called_once()
            self.assertFalse(self.model.disabled)
            self.assertEqual(self.model.hits, 0)
            predict.return_value = [1, self.model.ids["Boş"], self.model.ids["yuva"]]
            self.assertEqual(self.model.try_translate("Empty slot"), "Boş yuva")
            self.assertEqual(self.model.hits, 1)

    def test_fallback_and_cache(self):
        with tempfile.TemporaryDirectory() as root:
            directory = str(Path(root) / "models")
            manager = bridge.OfflineModelManager(directory)
            self.addCleanup(manager.close)
            manager.encoder_path = "test"
            lines = ["Empty slot", "An unknown passage."]
            def translate():
                return bridge.translate_text_list(
                    lines, mode="offline", models_dir=directory, model_name="toz",
                    model_manager=manager, gamet=self.model)
            with patch.object(self.model, "_infer", side_effect=RuntimeError("unavailable")) as infer, \
                    patch.object(manager, "translate_lines", return_value=["Yedek çeviri."]) as toz:
                for _ in range(2):
                    self.assertEqual(translate(), ["Yedek çeviri."] * 2)
                self.assertTrue(self.model.disabled)
                infer.assert_called_once()
                self.assertEqual(toz.call_count, 2)
