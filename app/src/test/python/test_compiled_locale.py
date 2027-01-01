import struct
import tempfile
import unittest
import zlib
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

    def test_separate_preserves_original(self):
        self.apply("separate")
        self.assertEqual(self.raw, self.path.read_bytes())

    def test_source_has_priority(self):
        self.path.with_suffix(".rpy").write_text("# source file")
        self.apply("redirect")
        self.assertEqual(self.raw, self.path.read_bytes())
