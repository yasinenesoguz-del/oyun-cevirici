import struct
import tempfile
import unittest
import zlib
import zipfile
from unittest.mock import patch

import engine_bridge as bridge
from translation_safety import snapshot_tree, audit_tree_changes
from pathlib import Path

import renpy_handler
import renpy_locales
from test_locale_pipeline import fixture


class CompiledLocaleTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name) / "x-game"
        self.path = self.root / "x-tl/x-en_us/x-script.rpyc"
        self.path.parent.mkdir(parents=True)
        slot = fixture()
        self.raw = (b"RENPY RPC2" + struct.pack("<6I", 1, 46, len(slot), 2,
                    46 + len(slot), len(slot)) + bytes(12) + slot + slot + bytes(range(16)))
        self.path.write_bytes(self.raw)

    def apply(self, mode):
        mapping = {"Start": "Başla", "You wake up.": "Uyanıyorsun.", "Hello there.": "[bad]"}
        return renpy_handler.process_renpy_game(
            str(self.root), lambda lines: [mapping.get(x, x) for x in lines], activation=mode)

    def test_both_slots_preserve_keys_tags_and_digest(self):
        self.apply("redirect")
        raw = self.path.read_bytes()
        self.assertEqual(raw[-16:], self.raw[-16:])
        for off in (10, 22):
            _, start, size = struct.unpack_from("<III", raw, off)
            objects = renpy_locales.nodes(zlib.decompress(raw[start:start+size]))
            self.assertEqual([o.fields["what"] for o in objects if "what" in o.fields],
                             ["Uyanıyorsun.", "Hello there."])
            self.assertEqual(objects[-1].fields["old"], "開始")
            self.assertEqual(objects[-1].fields["new"], "Başla")

    def test_auto_compiled_apk_reaches_signing(self):
        folder = self.root.parent
        source = folder / "test.apk"
        with zipfile.ZipFile(source, "w") as archive:
            archive.writestr("AndroidManifest.xml", b"manifest")
            archive.write(self.path, "assets/x-game/x-tl/x-en_us/x-script.rpyc")
        with patch.object(bridge.OfflineModelManager, "load_active_model",
                          lambda obj, name: setattr(obj, "encoder_path", "enc")), patch.object(
                bridge.OfflineModelManager, "translate_lines",
                lambda obj, lines: ["Uyanıyorsun." if x == "You wake up." else "Merhaba." for x in lines]):
            summary = bridge.start_apk_translation(
                str(source), str(folder / "out.apk"), mode="offline",
                work_dir=str(folder / "work"), models_dir=str(folder / "models"))
        self.assertIn("Senaryo: 2/2", summary)
        self.assertIn("1 derlenmiş dil dosyası", summary)
        self.assertTrue((folder / "out.apk.stored.txt").exists())
        root = folder / "work/assets/x-game/x-tl"
        self.assertNotEqual((root / "x-en_us/x-script.rpyc").read_bytes(), self.raw)
        config = (root / "x-turkish/x-00_auto_turkish.rpy").read_text()
        self.assertIn("config.language = 'en_us'", config)
        self.assertNotIn("GameTranslateLanguage", config)

    def test_only_exact_verified_existing_files_pass(self):
        folder = self.root.parent
        baseline = snapshot_tree(folder)
        verified = self.apply("auto")["verified_compiled"]
        args = (folder, baseline, "Ren'Py", "x-game")
        self.assertEqual(len(audit_tree_changes(*args, verified)["changed"]), 1)
        with self.assertRaises(ValueError):
            audit_tree_changes(*args)
        with self.assertRaises(ValueError):
            audit_tree_changes(*args, {"x-script.rpyc": next(iter(verified.values()))})
        with self.assertRaises(ValueError):
            audit_tree_changes(folder, {}, "Ren'Py", "x-game", verified)
        self.path.write_bytes(self.path.read_bytes() + b"tampered")
        with self.assertRaises(ValueError):
            audit_tree_changes(*args, verified)

    def test_separate_preserves_original(self):
        self.apply("separate")
        self.assertEqual(self.raw, self.path.read_bytes())

    def test_source_has_priority(self):
        self.path.with_suffix(".rpy").write_text("# source file")
        self.apply("redirect")
        self.assertEqual(self.raw, self.path.read_bytes())

    def test_font_fallback_keeps_game_font_and_outputs_plain_text(self):
        font = self.root / "x-pixel.ttf"
        font.write_bytes(b"unknown font format")
        stats = self.apply("redirect")
        self.assertTrue(stats["plain_turkish"])
        script = (self.root / "x-tl/x-turkish/x-00_auto_turkish.rpy").read_text()
        self.assertIn('a "Uyaniyorsun."', script)
        self.assertIn('new "Basla"', script)
        self.assertNotIn("font_replacement_map", script)
        self.assertEqual(font.read_bytes(), b"unknown font format")
        raw = self.path.read_bytes()
        for off in (10, 22):
            _, start, size = struct.unpack_from("<III", raw, off)
            objects = renpy_locales.nodes(zlib.decompress(raw[start:start+size]))
            self.assertEqual([o.fields["what"] for o in objects if "what" in o.fields],
                             ["Uyaniyorsun.", "Hello there."])
            self.assertEqual(objects[-1].fields["new"], "Basla")


class FontCompatibilityTests(unittest.TestCase):
    def test_protected_fields(self):
        import renpy_fonts
        text = "ÇçĞğİıÖöŞşÜü ÂâÎîÛû [kişi[öğe]] {font=Üç.ttf}Çığ{/font} %(ürün)s"
        expected = "CcGgIiOoSsUu AaIiUu [kişi[öğe]] {font=Üç.ttf}Cig{/font} %(ürün)s"
        self.assertEqual(renpy_fonts.plain_text(text), expected)

    def test_legacy_script_fallback_and_no_cache_mutation(self):
        from unittest.mock import patch
        with tempfile.TemporaryDirectory() as root:
            script = Path(root) / "script.rpy"
            script.write_text('label start:\n    "This is a real dialogue line."\n')
            (Path(root) / "menu.ttf").touch()
            translations = ["Işığı aç."]
            for absent, expected in (("", "Işığı aç."), ("ı", "Isigi ac.")):
                with patch("renpy_fonts.missing", return_value=absent):
                    renpy_handler.process_renpy_game(root, lambda lines: translations)
                output = (Path(root) / "tl/turkish/00_auto_turkish.rpy").read_text()
                self.assertIn(f'new "{expected}"', output)
                self.assertEqual(translations, ["Işığı aç."])
                self.assertNotIn("font_replacement_map", output)
