"""Select short dialogue from ManyThings Turkish-English (2026-02-13)."""
import re
import hashlib
import zipfile
import sys
from pathlib import Path

archive = Path(sys.argv[1])
assert hashlib.sha256(archive.read_bytes()).hexdigest() == 'ba3f28044f920aa8cd8239f7cced0d5eb7c326071185ad1343cb3be15d05306b'
seen = set()
keywords = set('help ready run wait go stop come stay look careful afraid safe here there now hurry way key door open close find found lost hide leave follow need save move turn back home inside outside time trust quick late right left sure thanks sorry hello where what who why can locked alone together again fine okay wrong behind watch listen hear see know understand worry tired hungry water food'.split())
with zipfile.ZipFile(archive).open('tur.txt') as src, open('dialogue.tsv','w',encoding='utf8') as out:
    for row in src:
        en,tr,credit = row.decode().strip().split('\t')
        key = en.lower().rstrip('.?!')
        if len(en.split()) > 5 or len(tr.split()) > 6 or key in seen:
            continue
        if not keywords.intersection(key.split()) or not re.fullmatch("[A-Za-z' ]+[.!?]",en):
            continue
        if re.search(r'\b(tom|mary|john|boston|tom.s|jack|bill|bob|die|dead|kill|gun|beer|drunk|sex|wine)\b',key):
            continue
        seen.add(key)
        print(en,tr,credit,sep='\t',file=out)
        if len(seen)==1100:
            break
