import os
import tempfile
import unittest

from classic_engines_handler import _safe_output_path


class ArchivePathSafetyTests(unittest.TestCase):
    def test_rejects_parent_and_absolute_paths(self):
        with tempfile.TemporaryDirectory() as root:
            self.assertIsNone(_safe_output_path(root, "../../outside.txt"))
            self.assertIsNone(_safe_output_path(root, "/tmp/outside.txt"))
            self.assertIsNone(_safe_output_path(root, "C:/outside.txt"))

    def test_accepts_safe_relative_path_inside_root(self):
        with tempfile.TemporaryDirectory() as root:
            target = _safe_output_path(root, "Data/Map001.rvdata2")
            self.assertEqual(
                os.path.commonpath((os.path.realpath(root), target)),
                os.path.realpath(root),
            )
            self.assertTrue(target.endswith(os.path.join("Data", "Map001.rvdata2")))


if __name__ == "__main__":
    unittest.main()
