from pathlib import Path
import re,sys,torch
import fast_train as b
ROOT=Path(__file__).resolve().parent

def load(path=ROOT/'model.pt'):
    state=torch.load(path,map_location='cpu',weights_only=True)
    model=b.GameT(len(state["vocab"]))
    model.vocab=state["vocab"]
    model.ids={w:i for i,w in enumerate(model.vocab)}
    model.load_state_dict(state['model'])
    model.net.encoder.use_nested_tensor=False
    return model.eval()

@torch.inference_mode()
def fast(model, lines):
    if not lines:
        return []
    src=b.batch(lines,"cpu",model.ids)
    if src.size(1)>64:
        raise ValueError('En fazla 62 girdi tokenı')
    mask=src.eq(0)
    enc=model.net.encoder(model.embed(src),src_key_padding_mask=mask)
    out=src[:,:1]
    causal=torch.ones(40,40,dtype=torch.bool).triu(1)
    for i in range(1,41):
        h=model.net.decoder(model.embed(out),enc,tgt_mask=causal[:i,:i],
                            tgt_is_causal=True,memory_key_padding_mask=mask,
                            tgt_key_padding_mask=out.eq(0))
        pred=model.head(h[:,-1]).argmax(-1,keepdim=True)
        out=torch.cat((out,pred),1)
        if out.eq(2).any(1).all():
            break
    return [re.sub(r' ([.,?!])',r'\1',' '.join(model.vocab[k] for k in row[1:row.index(2)]))
            if 2 in row else '[eksik]' for row in out.tolist()]

def translate(lines):
    results={}
    model=load()
    todo=[]
    for x in dict.fromkeys(lines):
        s=x.strip()
        if not s or len(b.tokens(s))>62 or any(w not in model.ids for w in b.tokens(s)) or re.search(r'[{}\[\]%]',s):
            results[x]=('incele',x)
        else:
            todo.append(x)
    if todo:
        todo.sort(key=lambda x:len(b.tokens(x)))
        for start in range(0,len(todo),16):
            chunk=todo[start:start+16]
            for x,y in zip(chunk,fast(model,chunk)):
                results[x]=('incele',x) if not y or re.search(r'[<>\[\]{}%]',y) else ('model',y)
    return [results[x] for x in lines]
