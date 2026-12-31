import os
import pickle
import struct
import tempfile
import unittest
import zlib

import renpy_handler


class RenPyFilterTests(unittest.TestCase):
    def test_dialogue_filter_keeps_natural_text(self):
        self.assertTrue(renpy_handler._is_clean_dialogue("I cannot believe this happened."))
        self.assertTrue(renpy_handler._is_clean_dialogue("Please, wait for me!"))

    def test_dialogue_filter_rejects_code_and_symbols(self):
        for value in (
            "player_health", "renpy.store.player", "def start_game():",
            "config.language = 'english'", "assets/images/bg.png", "12345",
        ):
            with self.subTest(value=value):
                self.assertFalse(renpy_handler._is_clean_dialogue(value))

    def test_internal_paths_are_skipped(self):
        for value in (
            "common/00action_file.rpy", "renpy/display/core.rpy",
            "_compiled/script.rpyc", "x-common/00style.rpy",
        ):
            with self.subTest(value=value):
                self.assertTrue(renpy_handler._should_skip_rpy_path(value))
        self.assertFalse(renpy_handler._should_skip_rpy_path("game/chapter1.rpy"))

    def test_archive_path_traversal_is_rejected(self):
        self.assertIsNone(renpy_handler._safe_archive_member("../../outside.rpy"))
        self.assertIsNone(renpy_handler._safe_archive_member("/absolute/script.rpy"))
        self.assertEqual(
            renpy_handler._safe_archive_member("game/chapter1.rpy"),
            "game/chapter1.rpy",
        )

    def test_rpyc_stats_accept_partial_dictionary(self):
        stats = {}
        with tempfile.NamedTemporaryFile(delete=False, suffix=".rpyc") as handle:
            handle.write(b"not a valid RPYC")
            path = handle.name
        try:
            self.assertEqual(renpy_handler._extract_strings_from_rpyc(path, stats), [])
            self.assertEqual(stats["rpyc_opcodes"], 0)
            self.assertEqual(stats["rpyc_text_candidates"], 0)
            self.assertEqual(stats["rpyc_accepted"], 0)
        finally:
            os.unlink(path)

    def test_rpyc_uses_pickle_opcode_boundaries(self):
        payload = pickle.dumps(
            ["I cannot believe this happened.", "player_health", "Please wait."],
            protocol=4,
        )
        compressed = zlib.compress(payload)
        start = 34
        header = (
            b"RENPY RPC2"
            + struct.pack("<III", 1, start, len(compressed))
            + struct.pack("<III", 0, 0, 0)
        )
        with tempfile.NamedTemporaryFile(delete=False, suffix=".rpyc") as handle:
            handle.write(header + compressed)
            path = handle.name
        try:
            stats = {}
            values = renpy_handler._extract_strings_from_rpyc(path, stats)
            self.assertIn("I cannot believe this happened.", values)
            self.assertIn("Please wait.", values)
            self.assertNotIn("player_health", values)
            self.assertGreater(stats["rpyc_opcodes"], 0)
        finally:
            os.unlink(path)


    def test_code_and_asset_like_strings_are_rejected(self):
        for value in (
            "bizudgothic-regular.ttf",
            "H.who_args",
            "color",
            "player_health",
            "assets/images/background.png",
        ):
            with self.subTest(value=value):
                self.assertFalse(renpy_handler._is_clean_dialogue(value))

    def test_translator_receives_relative_source_file(self):
        with tempfile.TemporaryDirectory() as root:
            game_dir = os.path.join(root, "game")
            os.makedirs(os.path.join(game_dir, "chapter"))
            with open(os.path.join(game_dir, "chapter", "script.rpy"), "w", encoding="utf-8") as handle:
                handle.write('label start:\\n    "This is a real dialogue line."\\n')
            captured = []
            def translator(lines, source_file=""):
                captured.append(source_file)
                return ["Türkçe bir diyalog." for _ in lines]
            renpy_handler.process_renpy_game(game_dir, translator)
            self.assertEqual(captured, ["chapter/script.rpy"])

    def test_no_fake_translation_is_written_when_translator_returns_source(self):
        with tempfile.TemporaryDirectory() as root:
            game_dir = os.path.join(root, "game")
            os.makedirs(game_dir)
            with open(os.path.join(game_dir, "script.rpy"), "w", encoding="utf-8") as handle:
                handle.write('label start:\n    "This is a real dialogue line."\n')
            with self.assertRaisesRegex(ValueError, "gerçek Türkçe çeviri üretilemedi"):
                renpy_handler.process_renpy_game(game_dir, lambda lines: list(lines))
            generated = os.path.join(game_dir, "tl", "turkish", "00_auto_turkish.rpy")
            self.assertFalse(os.path.exists(generated))


if __name__ == "__main__":
    unittest.main()
