"""Bounded recovery for sentences which don't reach EOS."""
import re


def recover_line(source, infer, max_depth=3):
    """None means no complete decoding. Never splice in a partial model prefix."""
    split_count = 0

    def visit(text, depth):
        nonlocal split_count
        result = infer(text)
        if result is not None:
            return result
        if depth >= max_depth:
            return None
        # The caller already protects substitutions as single __XTAGn__ words.
        spaces = [m for m in re.finditer(r"\s+", text) if m.start() and m.end() < len(text)]
        if not spaces:
            return None
        mid = len(text) / 2
        punctuation = [m for m in spaces if text[m.start()-1] in ".!?,;:" and abs(m.start()-mid) <= mid*.6]
        cut = min(punctuation or spaces, key=lambda m: abs(m.start()-mid))
        split_count += 1
        left = visit(text[:cut.start()], depth + 1)
        if not left:
            return None
        right = visit(text[cut.end():], depth + 1)
        if not right:
            return None
        return left.rstrip() + cut.group() + right.lstrip()

    result = visit(source, 0)
    return result or source, split_count, not result
