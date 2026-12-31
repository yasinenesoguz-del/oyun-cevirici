import unittest
from inference_limits import recover_line


class LimitTests(unittest.TestCase):
    def test_long_line_with_tag(self):
        def infer(s):
            if len(s) > 18:
                return None
            return s.replace("Hello", "Selam").replace("Come here", "Buraya gel")
        self.assertEqual(recover_line("Hello __XTAG0__. Come here!", infer),
                         ("Selam __XTAG0__. Buraya gel!", 1, False))

    def test_failed_half_keeps_original(self):
        source = "Hello. Loop"
        result = recover_line(source, lambda s: None if "Loop" in s else "Selam.")
        self.assertEqual(result, (source, 1, True))

    def test_no_infinite_recursion(self):
        calls = []
        src = "abc " * 100
        self.assertEqual(recover_line(src, lambda x: calls.append(x)), (src, 3, True))
        self.assertLessEqual(len(calls), 15)

    def test_real_errors_propagate(self):
        with self.assertRaises(RuntimeError):
            recover_line("Hello", lambda _: self.fail_model())

    def fail_model(self):
        raise RuntimeError("session unavailable")

    def test_limit_does_not_stop_next_sentence(self):
        import sys
        import tempfile
        from types import SimpleNamespace
        from unittest.mock import patch, Mock
        from engine_bridge import OfflineModelManager

        greedy = Mock()
        greedy.run.side_effect = [[], [1], [2], [], [3]]
        java = SimpleNamespace(jclass=lambda name: greedy)
        with tempfile.TemporaryDirectory() as work, patch.dict(sys.modules, java=java):
            manager = OfflineModelManager(work)
            manager._ort_env = manager._encoder_session = manager._decoder_session = Mock()
            manager._encode_text = lambda text: [42]
            manager._decode_ids = lambda ids: {1: "Merhaba.", 2: "Gel.", 3: "Son."}[ids[0]]
            self.assertEqual(manager._run_onnx_translate(["Hello. Come.", "Loop", "End."]),
                             ["Merhaba. Gel.", "Loop", "Son."])
            self.assertEqual((manager.limit_splits, manager.limit_skipped), (1, 1))
            manager.close()
