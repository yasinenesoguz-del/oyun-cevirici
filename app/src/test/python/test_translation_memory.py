import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "../../main/python")))
from engine_bridge import TranslationMemoryDB


class TranslationMemoryBatchTests(unittest.TestCase):
    def test_bulk_lookup_handles_more_than_one_sql_batch(self):
        with tempfile.TemporaryDirectory() as root:
            db = TranslationMemoryDB(os.path.join(root, "memory.db"))
            try:
                pairs = {f"Dialogue line {i}": f"Çevrilmiş satır {i}" for i in range(1250)}
                db.save_many(pairs, scope="offline:opus_mt_en_tr:source=en:target=tr")
                found = db.get_many(
                    list(pairs) + ["not cached"],
                    scope="offline:opus_mt_en_tr:source=en:target=tr",
                )
                self.assertEqual(found, pairs)
            finally:
                db.close()

    def test_cache_isolated_by_model_and_language_scope(self):
        with tempfile.TemporaryDirectory() as root:
            db = TranslationMemoryDB(os.path.join(root, "memory.db"))
            try:
                db.save_many({"Hello": "Merhaba"}, scope="offline:opus_mt_en_tr:source=en:target=tr")
                self.assertEqual(
                    db.get_many(["Hello"], scope="offline:opus_mt_en_tr:source=en:target=tr"),
                    {"Hello": "Merhaba"},
                )
                self.assertEqual(
                    db.get_many(["Hello"], scope="offline:another_model:source=en:target=tr"),
                    {},
                )
            finally:
                db.close()

    def test_duplicate_inputs_are_returned_once(self):
        with tempfile.TemporaryDirectory() as root:
            db = TranslationMemoryDB(os.path.join(root, "memory.db"))
            try:
                db.save_many({"Same line": "Aynı satır"}, scope="test")
                self.assertEqual(db.get_many(["Same line", "Same line"], scope="test"), {"Same line": "Aynı satır"})
            finally:
                db.close()


if __name__ == "__main__":
    unittest.main()
