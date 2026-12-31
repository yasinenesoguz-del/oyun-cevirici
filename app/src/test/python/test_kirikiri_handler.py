import os
import tempfile
import unittest

from kirikiri_handler import (
    XP3FormatError,
    _build_xp3,
    _parse_file_chunks,
    _read_entry,
    _read_index,
    _translate_kag_script_text,
    process_kirikiri_archives,
)


def read_xp3_member(path, wanted):
    size = os.path.getsize(path)
    with open(path, "rb") as stream:
        table = _read_index(stream, size)
        for entry in _parse_file_chunks(table):
            if entry["info"]["name"] == wanted:
                return _read_entry(stream, size, entry)
    raise AssertionError("XP3 member not found: " + wanted)


class KagScriptTests(unittest.TestCase):
    def test_inline_tags_and_line_endings_are_preserved(self):
        source = "[p]Hello [r]world!\r\n*start\r\n@wait time=1\r\n; comment\r\n"
        translated = _translate_kag_script_text(
            source, lambda values: ["TR:" + value for value in values]
        )
        self.assertEqual(
            translated,
            "[p]TR:Hello [r]TR:world!\r\n*start\r\n@wait time=1\r\n; comment\r\n",
        )

    def test_command_and_label_lines_are_not_sent_to_translator(self):
        seen = []
        source = "*start\n@ch name=hero\n[p]\nA visible line.\n"
        translated = _translate_kag_script_text(
            source,
            lambda values: (seen.extend(values) or ["TR:" + value for value in values]),
        )
        self.assertEqual(seen, ["A visible line."])
        self.assertEqual(translated, "*start\n@ch name=hero\n[p]\nTR:A visible line.\n")


class XP3ArchiveTests(unittest.TestCase):
    def test_standard_xp3_archive_creates_loadable_patch_and_keeps_source(self):
        script = "[p]Hello [r]world!\r\n*start\r\n@wait time=1\r\n"
        original = _build_xp3({"scenario/start.ks": script.encode("utf-8")})

        with tempfile.TemporaryDirectory() as root:
            source_path = os.path.join(root, "data.xp3")
            with open(source_path, "wb") as stream:
                stream.write(original)

            result = process_kirikiri_archives(
                [source_path],
                lambda values: ["TR:" + value for value in values],
            )

            self.assertEqual(result, "Kirikiri2 (.xp3)")
            with open(source_path, "rb") as stream:
                self.assertEqual(stream.read(), original)
            patch_path = os.path.join(root, "patch.xp3")
            self.assertTrue(os.path.isfile(patch_path))
            patched = read_xp3_member(patch_path, "scenario/start.ks").decode("utf-8")
            self.assertEqual(patched, "[p]TR:Hello [r]TR:world!\r\n*start\r\n@wait time=1\r\n")

    def test_raw_index_archive_is_supported(self):
        original = _build_xp3(
            {"scenario/start.ks": b"*start\\nRaw index dialogue.\\n"},
            compress_index=False,
        )
        with tempfile.TemporaryDirectory() as root:
            source_path = os.path.join(root, "data.xp3")
            with open(source_path, "wb") as stream:
                stream.write(original)
            process_kirikiri_archives(
                [source_path], lambda values: ["TR:" + value for value in values]
            )
            patched = read_xp3_member(
                os.path.join(root, "patch.xp3"), "scenario/start.ks"
            ).decode("utf-8")
            self.assertEqual(patched, "*start\\nTR:Raw index dialogue.\\n")

    def test_continued_index_chain_reads_all_script_entries(self):
        original = _build_xp3(
            {
                "scenario/one.ks": b"*one\\nFirst scene.\\n",
                "scenario/two.ks": b"*two\\nSecond scene.\\n",
            },
            split_index=True,
        )
        with tempfile.TemporaryDirectory() as root:
            source_path = os.path.join(root, "data.xp3")
            with open(source_path, "wb") as stream:
                stream.write(original)
            process_kirikiri_archives(
                [source_path], lambda values: ["TR:" + value for value in values]
            )
            patch_path = os.path.join(root, "patch.xp3")
            self.assertEqual(
                read_xp3_member(patch_path, "scenario/one.ks").decode("utf-8"),
                "*one\\nTR:First scene.\\n",
            )
            self.assertEqual(
                read_xp3_member(patch_path, "scenario/two.ks").decode("utf-8"),
                "*two\\nTR:Second scene.\\n",
            )

    def test_existing_patch_is_never_overwritten(self):
        original = _build_xp3({"scenario/start.ks": b"Hello world."})
        with tempfile.TemporaryDirectory() as root:
            source_path = os.path.join(root, "data.xp3")
            patch_path = os.path.join(root, "patch.xp3")
            with open(source_path, "wb") as stream:
                stream.write(original)
            sentinel = b"keep existing patch"
            with open(patch_path, "wb") as stream:
                stream.write(sentinel)

            with self.assertRaises(XP3FormatError):
                process_kirikiri_archives([source_path], lambda values: ["TR:" + v for v in values])
            with open(patch_path, "rb") as stream:
                self.assertEqual(stream.read(), sentinel)
            with open(source_path, "rb") as stream:
                self.assertEqual(stream.read(), original)

    def test_non_kag_text_blob_is_not_translated(self):
        original = _build_xp3({"scenario/start.ks": b"random encrypted-looking bytes"})
        with tempfile.TemporaryDirectory() as root:
            source_path = os.path.join(root, "data.xp3")
            with open(source_path, "wb") as stream:
                stream.write(original)
            with self.assertRaisesRegex(XP3FormatError, "çevrilebilir"):
                process_kirikiri_archives(
                    [source_path], lambda values: ["SHOULD NOT RUN" for _ in values]
                )

    def test_archive_without_translatable_ks_fails_clearly(self):
        original = _build_xp3({"scenario/start.ks": b"*start\n@wait time=1\n"})
        with tempfile.TemporaryDirectory() as root:
            source_path = os.path.join(root, "data.xp3")
            with open(source_path, "wb") as stream:
                stream.write(original)
            with self.assertRaisesRegex(XP3FormatError, "çevrilebilir"):
                process_kirikiri_archives([source_path], lambda values: values)

    def test_rejects_unsafe_archive_member_names_when_building_patch(self):
        with self.assertRaises(XP3FormatError):
            _build_xp3({"../outside.ks": b"Hello."})


if __name__ == "__main__":
    unittest.main()
