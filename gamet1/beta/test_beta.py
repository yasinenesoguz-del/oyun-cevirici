from pathlib import Path
import tempfile
import unittest
from beta import TRAIN, GAME, REAL, fit, torch
from demo import preview


class BetaTests(unittest.TestCase):
    def test_partition(self):
        rows = TRAIN + GAME + REAL
        self.assertEqual(len({s.lower().rstrip('.?!') for s, _ in rows}), len(rows))
        self.assertEqual([len(x) for x in (TRAIN, GAME, REAL)], [1504, 72, 100])

    def test_fallback(self):
        for s in ('Hello {name}!', 'Save %s', 'Take the xyz.', '<b>Run!</b>',
                  'Find the [item].', 'Wait ' * 14, ''):
            self.assertEqual(preview(None, s)[0], s)

    def test_resume(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / 'train.pt'
            fit(p, 2)
            resumed = fit(p, 2, True)
            full = fit(Path(d) / 'full.pt', 4)
            for a, b in zip(resumed.parameters(), full.parameters()):
                torch.testing.assert_close(a, b, atol=0, rtol=0)


if __name__ == '__main__':
    unittest.main()
