import json
import os
import tempfile
import unittest

from html_handler import process_html_game


class HtmlEngineTests(unittest.TestCase):
    def test_json_only_visual_novel_is_identified(self):
        with tempfile.TemporaryDirectory() as root:
            with open(os.path.join(root, "scene.json"), "w", encoding="utf-8") as f:
                json.dump(
                    {"message": "A new story begins.", "title": "The Last Journey"},
                    f,
                )
            engine = process_html_game(root, lambda lines: ["TR:" + line for line in lines])
            self.assertEqual(engine, "JSON tabanlı görsel roman")

    def test_html_json_and_tyrano_text_are_processed_with_stats(self):
        with tempfile.TemporaryDirectory() as root:
            os.makedirs(os.path.join(root, "node_modules"), exist_ok=True)
            with open(os.path.join(root, "index.html"), "w", encoding="utf-8") as f:
                f.write('<html><body><p>Hello there!</p><pre>const secret = 1;</pre><code>function runGame()</code><script>const secret = "not dialogue";</script></body></html>')
            with open(os.path.join(root, "data.json"), "w", encoding="utf-8") as f:
                json.dump(
                    [{"code": 401, "parameters": ["Welcome to the game."]},
                     {"code": 102, "parameters": [["Start", "Leave"]]}],
                    f,
                )
            with open(os.path.join(root, "scene.ks"), "w", encoding="utf-8") as f:
                f.write('Hello, traveler!\\n[glink text="Continue"]\\n')
            with open(os.path.join(root, "node_modules", "vendor.html"), "w", encoding="utf-8") as f:
                f.write("<p>Do not translate vendor files.</p>")

            translated_batches = []
            source_paths = []
            def translator(lines, source_file=""):
                translated_batches.extend(lines)
                source_paths.append(source_file)
                return ["TR:" + line for line in lines]

            captured = {}
            engine = process_html_game(root, translator, progress_cb=lambda stats: captured.update(stats))

            self.assertIn("TyranoScript", engine)
            self.assertIn("Hello there!", translated_batches)
            self.assertIn("Welcome to the game.", translated_batches)
            self.assertIn("Continue", translated_batches)
            self.assertNotIn("Do not translate vendor files.", translated_batches)
            self.assertNotIn("const secret = 1;", translated_batches)
            self.assertNotIn("function runGame()", translated_batches)
            self.assertEqual(captured["html_files"], 1)
            self.assertEqual(captured["json_files"], 1)
            self.assertEqual(captured["ks_files"], 1)
            self.assertEqual(captured["files_scanned"], 3)
            self.assertCountEqual(source_paths, ["index.html", "data.json", "scene.ks"])


if __name__ == "__main__":
    unittest.main()
