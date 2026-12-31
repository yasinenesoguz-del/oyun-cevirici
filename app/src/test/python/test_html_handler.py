import json
import os
import tempfile
import unittest

from html_handler import process_html_game


class HtmlEngineTests(unittest.TestCase):
    def test_source_only_output_is_rejected_as_fake_translation(self):
        with tempfile.TemporaryDirectory() as root:
            with open(os.path.join(root, "index.html"), "w", encoding="utf-8") as f:
                f.write("<html><body><p>Hello there</p></body></html>")
            with self.assertRaisesRegex(ValueError, "Gerçek Türkçe çeviri"):
                process_html_game(root, lambda lines: list(lines))

    def test_plain_text_properties_and_csv_are_processed(self):
        with tempfile.TemporaryDirectory() as root:
            with open(os.path.join(root, "strings.properties"), "w", encoding="utf-8") as f:
                f.write("# locale strings\nstart=Start the game\n")
            with open(os.path.join(root, "dialogue.csv"), "w", encoding="utf-8", newline="") as f:
                f.write("key,text\nwelcome,Welcome to the castle\n")
            with open(os.path.join(root, "dialogue.txt"), "w", encoding="utf-8") as f:
                f.write("Welcome to the castle.\nassets/images/background.png\nversion_2\n")

            engine = process_html_game(
                root,
                lambda lines: ["TR:" + line for line in lines],
            )

            self.assertEqual(engine, "Unity / metin / CSV")
            with open(os.path.join(root, "strings.properties"), "r", encoding="utf-8") as f:
                self.assertIn("start=TR:Start the game", f.read())
            with open(os.path.join(root, "dialogue.csv"), "r", encoding="utf-8") as f:
                self.assertIn("TR:Welcome to the castle", f.read())
                f.seek(0)
                content = f.read()
                self.assertIn("key,text", content)
                self.assertIn("welcome,TR:Welcome to the castle", content)
            with open(os.path.join(root, "dialogue.txt"), "r", encoding="utf-8") as f:
                self.assertEqual(
                    f.read(),
                    "TR:Welcome to the castle.\nassets/images/background.png\nversion_2\n",
                )

    def test_po_only_translates_msgstr_values(self):
        with tempfile.TemporaryDirectory() as root:
            po_path = os.path.join(root, "game.po")
            with open(po_path, "w", encoding="utf-8") as f:
                f.write('msgid "Say \\"Welcome\\""\nmsgstr ""\n')

            translated = []
            process_html_game(
                root,
                lambda lines: (translated.extend(lines) or ["Türkçe çıktı"]),
            )

            with open(po_path, "r", encoding="utf-8") as f:
                content = f.read()
            self.assertEqual(translated, ['Say "Welcome"'])
            self.assertIn('msgid "Say \\"Welcome\\""', content)
            self.assertIn('msgstr "Türkçe çıktı"', content)

    def test_metadata_only_html_cannot_be_reported_as_translated(self):
        with tempfile.TemporaryDirectory() as root:
            with open(os.path.join(root, "index.html"), "w", encoding="utf-8") as f:
                f.write('<html><head><title>Game</title></head><body><script>var x=1;</script></body></html>')
            with self.assertRaisesRegex(ValueError, "çevrilebilir oyun metni çıkarılamadı"):
                process_html_game(root, lambda lines: lines)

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
            def translator(lines):
                translated_batches.extend(lines)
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


if __name__ == "__main__":
    unittest.main()
