import unittest
from tempfile import TemporaryDirectory
from pathlib import Path
import torch
from game import run
from engine import fast, load, b
from memory import read_memory

class FastTests(unittest.TestCase):
    def test_controls(self):
        lines = ['Hello [user]!', 'Take the sword.', 'Save %s', 'Take the sword.', '']
        out = list(run(lines))
        self.assertEqual(out[1], ('model', 'Kılıcı al.'))
        self.assertEqual(out[1], out[3])
        for i in (0, 2, 4):
            self.assertEqual(out[i], ('incele', lines[i]))

    def test_commands(self):
        torch.set_num_threads(1)
        lines, targets = zip(*b.GAME)
        output = fast(load(), lines)
        self.assertGreaterEqual(sum(x==y for x,y in zip(output,targets)),70)

    def test_tags(self):
        with TemporaryDirectory() as d:
            p = Path(d)/'data.tsv'
            p.write_text('Go {w}\tGit\tdemo', encoding='utf8')
            with self.assertRaises(ValueError):
                read_memory(p)
