"""Export inference weights and score the reloaded FP16 archive."""
from beta import ROOT, SIGNATURE, torch, evaluate
from demo import load, preview

state = torch.load(ROOT / 'beta.pt', map_location='cpu', weights_only=True)
assert state['signature'] == SIGNATURE
torch.save(dict(signature=SIGNATURE, step=state['step'],
                model={k: v.half() for k, v in state['model'].items()}), ROOT / 'preview.pt')
model = load()
evaluate(model)
for s in ('Wait here.', 'Take the sword.', 'Who took the map?', 'Follow me.',
          'Can you find the key?', 'Are you ready?', 'Hello {name}!'):
    print(s, preview(model, s))
