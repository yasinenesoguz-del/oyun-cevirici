import json
import os
import tempfile
import unittest

from engine_bridge import (
    TagAndNameProtector,
    TranslationMemoryDB,
    translation_technical_sources_list_json,
)


class TechnicalSourceArchiveTests(unittest.TestCase):
    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        self.db_path = os.path.join(self.temp_dir.name, "translation_memory.db")

    def tearDown(self):
        self.temp_dir.cleanup()

    def test_technical_records_are_separate_from_translation_memory(self):
        db = TranslationMemoryDB(self.db_path)
        db.save_technical_sources([
            {
                "snippet": "H.who_args",
                "context": "H.who_args = who_args",
                "source_file": "game/script.rpy",
                "reason": "property_or_dotted_identifier",
            }
        ])
        self.assertEqual(db.get_many(["H.who_args"], scope="online:google:source=en:target=tr"), {})
        db.close()

        payload = json.loads(translation_technical_sources_list_json(self.db_path))
        self.assertEqual(payload["total"], 1)
        self.assertEqual(payload["entries"][0]["snippet"], "H.who_args")
        self.assertEqual(payload["entries"][0]["source_file"], "game/script.rpy")

    def test_technical_fragments_are_reusable_but_placeholders_are_not(self):
        db = TranslationMemoryDB(self.db_path)
        db.save_technical_sources([
            {"snippet": "H.who_args", "context": "H.who_args", "reason": "property_or_dotted_identifier"},
            {"snippet": "[player_name]", "context": "Hello [player_name]", "reason": "dynamic_placeholder"},
        ])
        fragments = db.get_technical_fragments()
        db.close()

        self.assertIn("H.who_args", fragments)
        self.assertNotIn("[player_name]", fragments)
        protector = TagAndNameProtector(protected_fragments=fragments)
        masked, tokens = protector.mask("Use H.who_args now.")
        self.assertNotIn("H.who_args", masked)
        self.assertIn("H.who_args", tokens)

    def test_technical_archive_searches_context_and_reason(self):
        db = TranslationMemoryDB(self.db_path)
        db.save_technical_sources([
            {
                "snippet": "[player_name]",
                "context": "Hello, [player_name]!",
                "source_file": "",
                "reason": "dynamic_placeholder",
            }
        ])
        db.close()

        payload = json.loads(
            translation_technical_sources_list_json(self.db_path, query="Hello")
        )
        self.assertEqual(len(payload["entries"]), 1)
        self.assertEqual(payload["entries"][0]["reason"], "dynamic_placeholder")


if __name__ == "__main__":
    unittest.main()
