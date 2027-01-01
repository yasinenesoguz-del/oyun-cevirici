"""Translate UTF-8 lines without loading PyTorch on memory hits."""
import sys
from memory import memory

def run(lines):
    pending=list(dict.fromkeys(x for x in lines if x.strip() not in memory))
    miss={}
    if pending:
        import engine
        engine.torch.set_num_threads(1)
        miss=dict(zip(pending,engine.translate(pending)))
    for x in lines:
        if x in miss:
            yield miss[x]
        else:
            yield 'bellek',x[:len(x)-len(x.lstrip())]+memory[x.strip()]+x[len(x.rstrip()):]

if __name__=='__main__':
    for label,value in run(sys.argv[1:] or [x.rstrip('\r\n') for x in sys.stdin]):
        print(label,value,sep='\t')
