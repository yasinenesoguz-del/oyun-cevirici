import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "../../main/python")))
from translation_safety import audit_tree_changes, snapshot_tree, restore_protected_tokens


class TranslationIntegrityTests(unittest.TestCase):
    def test_rejects_changes_to_code_and_manifest(self):
        with tempfile.TemporaryDirectory() as root:
            os.makedirs(os.path.join(root, "assets", "game", "tl", "turkish"))
            for path, value in (
                ("AndroidManifest.xml", b"manifest"),
                ("assets/game/script.py", b"print('hello')"),
                ("assets/game/tl/turkish/old.rpy", b"old"),
            ):
                full = os.path.join(root, path)
                os.makedirs(os.path.dirname(full), exist_ok=True)
                with open(full, "wb") as f:
                    f.write(value)
            baseline = snapshot_tree(root)
            with open(os.path.join(root, "assets/game/script.py"), "wb") as f:
                f.write(b"print('changed')")
            with self.assertRaises(ValueError):
                audit_tree_changes(root, baseline, "Ren'Py", "assets/game")

    def test_allows_only_generated_renpy_translation_files(self):
        with tempfile.TemporaryDirectory() as root:
            os.makedirs(os.path.join(root, "assets", "game"))
            with open(os.path.join(root, "assets/game/script.rpy"), "w") as f:
                f.write('e "Hello"')
            baseline = snapshot_tree(root)
            target = os.path.join(root, "assets/game/tl/turkish/00_auto.rpy")
            os.makedirs(os.path.dirname(target))
            with open(target, "w") as f:
                f.write('translate turkish strings:')
            result = audit_tree_changes(root, baseline, "Ren'Py", "assets/game")
            self.assertIn("assets/game/tl/turkish/00_auto.rpy", result["added"])

    def test_rejects_deleted_original_file(self):
        with tempfile.TemporaryDirectory() as root:
            path = os.path.join(root, "assets", "game", "scene.json")
            os.makedirs(os.path.dirname(path))
            with open(path, "w") as f:
                f.write("{}")
            baseline = snapshot_tree(root)
            os.remove(path)
            with self.assertRaises(ValueError):
                audit_tree_changes(root, baseline, "JSON tabanlı görsel roman", "assets/game")

    def test_missing_or_duplicated_placeholders_fall_back_to_original(self):
        original = "Hello [player_name], %s!"
        tokens = ["[player_name]", "%s"]
        self.assertEqual(
            restore_protected_tokens("Hallo __XTAG0__!", original, tokens),
            original,
        )
        self.assertEqual(
            restore_protected_tokens("Hallo __XTAG0__ __XTAG0__ __XTAG1__", original, tokens),
            original,
        )

    def test_valid_placeholders_are_restored(self):
        self.assertEqual(
            restore_protected_tokens("Hallo __XTAG0__ __XTAG1__!", "Hello", ["[name]", "%s"]),
            "Hallo [name] %s!",
        )


if __name__ == "__main__":
    unittest.main()
