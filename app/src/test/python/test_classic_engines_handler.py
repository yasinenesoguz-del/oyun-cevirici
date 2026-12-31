import os
import tempfile
import unittest

from classic_engines_handler import _safe_output_path, _is_ruby_player_text


class ArchivePathSafetyTests(unittest.TestCase):
    def test_rejects_parent_and_absolute_paths(self):
        with tempfile.TemporaryDirectory() as root:
            self.assertIsNone(_safe_output_path(root, "../../outside.txt"))
            self.assertIsNone(_safe_output_path(root, "/tmp/outside.txt"))
            self.assertIsNone(_safe_output_path(root, "C:/outside.txt"))

    def test_ruby_filter_rejects_code_identifiers_and_resource_paths(self):
        for value in ("Game_Actor", "Graphics/Characters/Hero.png", "Window_Base", "$game_switches"):
            with self.subTest(value=value):
                self.assertFalse(_is_ruby_player_text(value))

    def test_ruby_filter_keeps_dialogue_and_known_menu_labels(self):
        self.assertTrue(_is_ruby_player_text("I will see you tomorrow."))
        self.assertTrue(_is_ruby_player_text("Continue"))
        self.assertFalse(_is_ruby_player_text("UnrecognizedIdentifier"))

    def test_accepts_safe_relative_path_inside_root(self):
        with tempfile.TemporaryDirectory() as root:
            target = _safe_output_path(root, "Data/Map001.rvdata2")
            self.assertEqual(
                os.path.commonpath((os.path.realpath(root), target)),
                os.path.realpath(root),
            )
            self.assertTrue(target.endswith(os.path.join("Data", "Map001.rvdata2")))


if __name__ == "__main__":
    unittest.main()
