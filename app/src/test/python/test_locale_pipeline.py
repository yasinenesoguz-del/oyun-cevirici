import os
import pickle
import sys
import tempfile
import types
import unittest
import zipfile
import zlib
from pathlib import Path
from unittest.mock import patch

import engine_bridge as bridge
import renpy_handler
import renpy_locales
from apk_signer import repack_and_sign_apk


def fixture():
    # Build inert Ren'Py-like records with memoized classes and two Say nodes.
    module = types.ModuleType("renpy.ast")
    package = types.ModuleType("renpy")
    package.ast = module
    with patch.dict(sys.modules, {"renpy": package, "renpy.ast": module}):
        for kind in ("Say", "Translate", "TranslateString"):
            setattr(module, kind, type(kind, (), {"__module__": module.__name__}))
        block = module.Translate()
        block.identifier, block.language = "scene_01234567", "en_us"
        block.block = []
        for who, text in (("a", "You wake up."), (None, "Hello there.")):
            say = module.Say()
            say.who, say.what = who, text
            block.block.append(say)
        entry = module.TranslateString()
        entry.language, entry.old, entry.new = "en_us", "開始", "Start"
        return zlib.compress(pickle.dumps([block, entry], protocol=2))


class PipelineTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.game = self.root / "x-game"
        self.path = self.game / "x-tl/x-en_us/x-script.rpyc"
        self.path.parent.mkdir(parents=True)
        self.path.write_bytes(fixture())

    def test_say_order_and_original_keys(self):
        values = {"You wake up.": "Uyanıyorsun.", "Start": "Başla"}
        stats = renpy_handler.process_renpy_game(
            str(self.game), lambda lines: [values.get(s, s) for s in lines])
        self.assertEqual((stats["dialogue_changed"], stats["dialogue_total"]), (1, 2))
        script = (self.game / "x-tl/x-turkish/x-00_auto_turkish.rpy").read_text()
        self.assertIn('translate turkish scene_01234567:\n    a "Uyanıyorsun."\n    "Hello there."', script)
        self.assertIn('old "開始"\n    new "Başla"', script)

    def test_menu_only_and_injected_placeholders_are_rejected(self):
        for replacement in ("You   wake up.", "[unsafe]"):
            with self.assertRaisesRegex(ValueError, "senaryo"):
                renpy_handler.process_renpy_game(
                    str(self.game), lambda lines: [
                        {"Start": "Başla", "You wake up.": replacement}.get(x, x) for x in lines])

    def test_toz_dispatch_and_cache(self):
        manager = bridge.OfflineModelManager(str(self.root))
        manager.encoder_path, manager.decoder_path = "enc", "dec"
        manager._toz_tokenizer = object()
        with patch.object(manager, "_run_onnx_translate", return_value=["Uyanıyorsun."]) as run:
            for _ in range(2):
                result = bridge.translate_text_list(
                    ["You wake up."], mode="offline", model_name="toz",
                    models_dir=str(self.root / "models"), model_manager=manager)
                self.assertEqual(result, ["Uyanıyorsun."])
            run.assert_called_once_with(["You wake up."])
        manager._toz_tokenizer = None
        with self.assertRaises(RuntimeError):
            manager.translate_lines(["You wake up."])

    def test_no_spacing_only_cache_and_reject_code(self):
        db = bridge.TranslationMemoryDB(str(self.root / "test.db"))
        self.addCleanup(db.close)
        db.save_many({"Hello there": "Hello  there", "stop music fadeout 1.0": "Dur"})
        self.assertEqual(db.get_many(["Hello there", "stop music fadeout 1.0"]), {})

    def test_compression_marker(self):
        apk = self.root / "in.apk"
        with zipfile.ZipFile(apk, "w") as archive:
            archive.writestr("lib/a.so", b"a", zipfile.ZIP_DEFLATED)
            archive.writestr("lib/b.so", b"b", zipfile.ZIP_STORED)
        path = repack_and_sign_apk(str(self.game), str(self.root / "out.apk"), str(apk))
        self.assertEqual(Path(path).read_text().splitlines(), ["lib/b.so"])

    def test_locale_names(self):
        for lang in renpy_locales.LOCALES:
            self.assertFalse(renpy_handler._should_skip_rpy_path(f"x-tl/x-{lang}/x-script.rpyc"))

    def test_summary_and_provenance(self):
        apk = self.root / "example.apk"
        with zipfile.ZipFile(apk, "w") as archive:
            archive.writestr("AndroidManifest.xml", b"manifest")
            archive.write(self.path, "assets/x-game/x-tl/x-en_us/x-script.rpyc")
        with patch.object(bridge.OfflineModelManager, "load_active_model",
                          lambda obj, name: setattr(obj, "encoder_path", "enc")), patch.object(
                bridge.OfflineModelManager, "translate_lines",
                lambda obj, lines: ["Uyanıyorsun." if x == "You wake up." else "Merhaba." for x in lines]):
            summary = bridge.start_apk_translation(
                str(apk), str(self.root / "out.apk"), mode="offline",
                work_dir=str(self.root / "work"), models_dir=str(self.root / "models"))
        self.assertIn("Senaryo: 2/2", summary)
        self.assertIn("Hazır: 1", summary)
        payload = bridge.translation_library_list_json(
            str(self.root / "translation_memory.db"), query="example.apk")
        self.assertIn("x-tl/x-en_us/x-script.rpyc", payload)
        self.assertIn("You wake up.", payload)

    def test_activation_modes(self):
        for mode, redirect in (("auto", False), ("separate", False), ("redirect", True)):
            renpy_handler.process_renpy_game(
                str(self.game), lambda lines: ["Selam." for _ in lines], activation=mode)
            script = (self.game / "x-tl/x-turkish/x-00_auto_turkish.rpy").read_text()
            self.assertIn("config.language = 'turkish'", script)
            self.assertEqual("class GameTranslateLanguage" in script, redirect)

    def test_damaged_script_and_repetition(self):
        with self.assertRaises(ValueError):
            renpy_locales.validate("translate turkish wrong:\n", {"expected": []})
        self.assertFalse(bridge.meaningful_change("Hello [user]", "Merhaba [other]"))
        self.assertFalse(bridge.meaningful_change("Hello", "Merhaba " * 12))
        self.assertTrue(bridge.meaningful_change("Hello [user]", "Merhaba [user]"))

    def test_font_cmap(self):
        import renpy_fonts
        import struct
        cmap = struct.pack(">HHHHI", 0, 1, 3, 10, 12)
        cmap += struct.pack(">HHIIIIII", 12, 0, 28, 0, 1, 32, 255, 1)
        path = self.game / "x-pixel.ttf"
        path.write_bytes(struct.pack(">4xH6x4s4xII", 1, b"cmap", 28, len(cmap)) + cmap)
        self.assertEqual(set(renpy_fonts.missing(path)), set("ĞğİıŞş"))
        path.write_bytes(b"bad")
        self.assertIsNone(renpy_fonts.missing(path))

    def test_tag_cache_and_names(self):
        with patch.object(bridge.OfflineModelManager, "translate_lines",
                          lambda obj, lines: [s.replace("is here", "burada") for s in lines]):
            manager = bridge.OfflineModelManager(str(self.root))
            manager.encoder_path = "fake"
            result = bridge.translate_text_list(
                ["Mira is here."], mode="offline", model_name="test", character_names={"Mira"},
                models_dir=str(self.root / "models"), model_manager=manager)
            self.assertIn("Mira", result[0])
            self.assertIn("burada", result[0])
