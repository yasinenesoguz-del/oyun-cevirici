import tempfile
import unittest
from pathlib import Path
import torch
from train import TRAIN, TEST, IDS, tokens, fit


class Alpha(unittest.TestCase):
    def test_split(self):
        self.assertEqual(len(set(x for x, _ in TRAIN + TEST)), 96)
        self.assertEqual(len(TEST), 16)
        self.assertTrue(all(w in IDS for pair in TEST for s in pair for w in tokens(s)))

    def test_resume(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / 'checkpoint.pt'
            fit(p, 2)
            with self.assertRaises(FileExistsError):
                fit(p, 1)
            resumed = fit(p, 2, True)
            full = fit(Path(d) / 'full.pt', 4)
            for a, b in zip(resumed.parameters(), full.parameters()):
                torch.testing.assert_close(a, b, atol=0, rtol=0)


if __name__ == '__main__':
    unittest.main()
