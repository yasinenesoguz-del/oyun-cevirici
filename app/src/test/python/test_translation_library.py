import json
import os
import tempfile
import unittest

from engine_bridge import TranslationMemoryDB, translation_library_delete, translation_library_list_json, translation_library_update


class TranslationLibraryTests(unittest.TestCase):
    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        self.db_path = os.path.join(self.temp_dir.name, "translation_memory.db")

    def tearDown(self):
        self.temp_dir.cleanup()

    def test_machine_entry_is_scoped_until_user_approves_it(self):
        db = TranslationMemoryDB(self.db_path)
        scope_a = "offline:opus:source=en:target=tr"
        scope_b = "offline:other-model:source=en:target=tr"
        db.save_many({"Good morning": "Günaydın"}, scope=scope_a)
        self.assertEqual(
            db.get_many(["Good morning"], scope=scope_a)["Good morning"],
            "Günaydın"
        )
        self.assertNotIn("Good morning", db.get_many(["Good morning"], scope=scope_b))
        entry_hash = db._hash("Good morning", scope_a)
        db.close()

        self.assertTrue(
            translation_library_update(
                self.db_path, entry_hash, "Günaydın!", approved=True
            )
        )
        db = TranslationMemoryDB(self.db_path)
        self.assertEqual(
            db.get_many(["Good morning"], scope=scope_b)["Good morning"],
            "Günaydın!"
        )
        db.close()

    def test_library_search_and_status_counts(self):
        db = TranslationMemoryDB(self.db_path)
        db.save_many({
            "Hello there": "Merhaba",
            "Open the door": "Kapıyı aç"
        }, scope="online:google:source=en:target=tr")
        entry_hash = db._hash("Hello there", "online:google:source=en:target=tr")
        db.close()
        translation_library_update(self.db_path, entry_hash, "Selam", approved=True)

        payload = json.loads(
            translation_library_list_json(self.db_path, query="Selam", status_filter="approved")
        )
        self.assertEqual(len(payload["entries"]), 1)
        self.assertEqual(payload["entries"][0]["translation"], "Selam")
        self.assertEqual(payload["approved"], 1)

    def test_legacy_entry_cannot_be_promoted_without_language_scope(self):
        db = TranslationMemoryDB(self.db_path)
        db.conn.execute(
            "INSERT INTO translations (src_hash, src, dst) VALUES (?, ?, ?)",
            ("legacy-hash", "Right", "Doğru")
        )
        db.conn.commit()
        db.close()

        self.assertTrue(
            translation_library_update(self.db_path, "legacy-hash", "Sağ", approved=True)
        )
        payload = json.loads(translation_library_list_json(self.db_path))
        self.assertEqual(payload["approved"], 0)
        self.assertEqual(payload["legacy"], 1)

    def test_delete_removes_entry(self):
        db = TranslationMemoryDB(self.db_path)
        scope = "online:google:source=en:target=tr"
        db.save_many({"Thanks": "Teşekkürler"}, scope=scope)
        entry_hash = db._hash("Thanks", scope)
        db.close()
        self.assertTrue(translation_library_delete(self.db_path, entry_hash))
        payload = json.loads(translation_library_list_json(self.db_path))
        self.assertEqual(payload["total"], 0)

    def test_deleting_approved_entry_removes_global_reuse(self):
        db = TranslationMemoryDB(self.db_path)
        scope_a = "offline:opus:source=en:target=tr"
        scope_b = "online:google:source=en:target=tr"
        db.save_many({"See you": "Görüşürüz"}, scope=scope_a)
        entry_hash = db._hash("See you", scope_a)
        db.close()
        translation_library_update(self.db_path, entry_hash, "Hoşça kal", approved=True)

        db = TranslationMemoryDB(self.db_path)
        self.assertEqual(db.get_many(["See you"], scope=scope_b)["See you"], "Hoşça kal")
        db.close()
        self.assertTrue(translation_library_delete(self.db_path, entry_hash))
        db = TranslationMemoryDB(self.db_path)
        self.assertNotIn("See you", db.get_many(["See you"], scope=scope_b))
        db.close()


if __name__ == "__main__":
    unittest.main()
