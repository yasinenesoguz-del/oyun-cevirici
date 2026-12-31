import json
import os
import tempfile
import unittest

from engine_bridge import (
    TranslationMemoryDB,
    TagAndNameProtector,
    translation_glossary_delete,
    translation_glossary_get_approved,
    translation_glossary_list_json,
    translation_glossary_upsert,
    translation_glossary_learn_preserved_names,
)


class TranslationGlossaryTests(unittest.TestCase):
    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        self.db_path = os.path.join(self.temp_dir.name, "translation_memory.db")

    def tearDown(self):
        self.temp_dir.cleanup()

    def test_approved_fixed_term_is_retrieved_but_machine_term_is_not(self):
        translation_glossary_upsert(
            self.db_path, "Moonlight", "Ay Işığı", category="fixed", approved=False
        )
        self.assertEqual(
            translation_glossary_get_approved(self.db_path), []
        )
        translation_glossary_upsert(
            self.db_path, "Moonlight", "Ay Işığı", category="fixed", approved=True
        )
        terms = translation_glossary_get_approved(self.db_path)
        self.assertEqual(len(terms), 1)
        self.assertEqual(terms[0]["dst_term"], "Ay Işığı")

    def test_glossary_masks_whole_terms_without_replacing_substrings(self):
        terms = [{
            "src_term": "Moonlight",
            "dst_term": "Ay Işığı",
            "category": "fixed",
            "case_sensitive": False,
        }]
        protector = TagAndNameProtector(glossary_terms=terms)
        masked, tokens = protector.mask("Moonlight is calm. The moonlighter is a title.")
        self.assertNotIn("Moonlight", masked)
        self.assertIn("moonlighter", masked)
        self.assertIn("Ay Işığı", tokens)
        restored = protector.unmask(masked, tokens, original="Moonlight is calm. Moonlighter is a title.")
        self.assertIn("Ay Işığı", restored)
        self.assertIn("moonlighter", restored)

    def test_contextual_words_are_not_forced_into_one_translation(self):
        translation_glossary_upsert(
            self.db_path, "charge", "saldırı", category="contextual", approved=True,
            context="Combat context"
        )
        terms = translation_glossary_get_approved(self.db_path)
        protector = TagAndNameProtector(glossary_terms=terms)
        masked, tokens = protector.mask("The charge is expensive.")
        self.assertEqual(masked, "The charge is expensive.")
        self.assertEqual(tokens, [])

    def test_search_filter_and_bounded_result_count(self):
        for index in range(12):
            translation_glossary_upsert(
                self.db_path, f"Term{index}", f"Terim{index}",
                category="fixed", approved=(index % 2 == 0)
            )
        payload = json.loads(
            translation_glossary_list_json(
                self.db_path, query="Term", status_filter="approved", limit=3
            )
        )
        self.assertEqual(len(payload["entries"]), 3)
        self.assertEqual(payload["total"], 12)
        self.assertEqual(payload["approved"], 6)
        self.assertTrue(all(row["status"] == "approved" for row in payload["entries"]))

    def test_delete_removes_glossary_entry(self):
        term_id = translation_glossary_upsert(
            self.db_path, "Save Point", "Kayıt Noktası", category="fixed", approved=True
        )
        self.assertTrue(translation_glossary_delete(self.db_path, term_id))
        self.assertEqual(translation_glossary_get_approved(self.db_path), [])

    def test_declared_character_names_are_learned_automatically(self):
        learned = translation_glossary_learn_preserved_names(
            self.db_path, {"Ari", "Mira", "Thanks", "lowercase"}
        )
        self.assertEqual(learned, 2)
        terms = translation_glossary_get_approved(self.db_path)
        names = {item["src_term"] for item in terms}
        self.assertEqual(names, {"Ari", "Mira"})

    def test_curated_common_terms_are_reusable_without_manual_approval(self):
        db = TranslationMemoryDB(self.db_path)
        try:
            db.save_approved_many({"Continue": "Devam Et"}, "en", "tr")
        finally:
            db.close()
        global_scope = "library:global:source=en:target=tr"
        db = TranslationMemoryDB(self.db_path)
        try:
            found = db.get_many(["Continue"], scope=global_scope)
        finally:
            db.close()
        self.assertEqual(found.get("Continue"), "Devam Et")

    def test_auto_name_learning_does_not_overwrite_existing_translation(self):
        translation_glossary_upsert(
            self.db_path, "Ari", "Ari Bey", category="name", approved=True
        )
        translation_glossary_learn_preserved_names(self.db_path, {"Ari"})
        terms = translation_glossary_get_approved(self.db_path)
        self.assertEqual(terms[0]["dst_term"], "Ari Bey")


if __name__ == "__main__":
    unittest.main()
