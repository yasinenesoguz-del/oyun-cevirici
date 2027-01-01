from pathlib import Path
import re

def read_memory(path):
    entries = {}
    if not path.exists():
        return entries
    for i, line in enumerate(path.read_text(encoding='utf8').splitlines(), 1):
        en, tr, _ = line.split('\t')
        markers = r'\{[^}]*\}|\[[^]]*\]|%\w|<[^>]*>'
        if (not en.strip() or not tr.strip() or en.strip() in entries or
                re.findall(markers, en) != re.findall(markers, tr)):
            raise ValueError(f'Geçersiz çeviri satırı {i}')
        entries[en.strip()] = tr.strip()
    return entries

memory = read_memory(Path(__file__).with_name('renpy.tsv'))
