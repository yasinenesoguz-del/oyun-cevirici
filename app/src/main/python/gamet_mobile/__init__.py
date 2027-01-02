"""Small offline GameT model for verified English → Turkish game phrases."""
import hashlib
import json
from pathlib import Path
import re


def _digest(text):
    return hashlib.sha256(text.encode("utf8")).hexdigest()


class GameT:
    def __init__(self):
        self.sessions = []
        self.options = None
        self.disabled = False
        self.hits = 0
        self.verified = None

    def _infer(self, ids):
        if not self.sessions:
            from java import jclass
            self.env = jclass("ai.onnxruntime.OrtEnvironment").getEnvironment()
            self.greedy = jclass("com.ceviri.oyun.OnnxGreedy")
            self.options = jclass("ai.onnxruntime.OrtSession$SessionOptions")()
            self.options.setIntraOpNumThreads(1)
            for name in ("encoder.onnx", "decoder.onnx"):
                path = Path(__file__).with_name(name)
                self.sessions.append(self.env.createSession(str(path), self.options))
        return self.greedy.run(self.env, *self.sessions, ids, 1, 2, 40)

    def try_translate(self, text):
        if self.disabled or not text or re.search(r'[<>\[\]{}%]', text):
            return None
        try:
            if self.verified is None:
                data = json.loads(Path(__file__).with_name("vocab.json").read_text(encoding="utf8"))
                self.vocab = data["vocab"]
                self.ids = {token: i for i, token in enumerate(self.vocab)}
                self.verified = data["verified"]
            expected = self.verified.get(_digest(text))
            if not expected:
                return None
            tokens = re.findall(r"\w+|[^\w\s]", text)
            if len(tokens) > 62 or any(t not in self.ids for t in tokens):
                return None
            output = self._infer([1] + [self.ids[t] for t in tokens] + [2])
            if not len(output) or output[0] != 1:
                return None
            translated = re.sub(r' ([.,?!])', r'\1', ' '.join(self.vocab[i] for i in output[1:]))
            if _digest(translated) == expected:
                self.hits += 1
                return translated
        except Exception:
            # The bundled Töz model remains usable if GameT fails to load or run.
            self.disabled = True
            self.close()
        return None

    def close(self):
        for resource in self.sessions + [self.options]:
            if resource is not None:
                try:
                    resource.close()
                except Exception:
                    pass
        self.sessions = []
        self.options = None
