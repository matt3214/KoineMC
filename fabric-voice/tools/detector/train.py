import sys, random, time, json, torch, numpy as np, torch.nn as nn
sys.path.insert(0, '/tmp/det')
from model import Encoder, Head, Mel
from data import load, split
from data2 import example
torch.set_num_threads(4); random.seed(0); torch.manual_seed(0)
en, gr = load(['/tmp/cal/h_md.jsonl'])
en_tr, en_te = split(en); gr_tr, gr_te = split(gr)
acro = [json.loads(l) for l in open('/tmp/det/acro.jsonl')]; random.shuffle(acro)
ac_tr, ac_te = acro[:int(.85 * len(acro))], acro[int(.85 * len(acro)):]
print('english', len(en_tr), len(en_te), 'greek', len(gr_tr), len(gr_te), 'acro', len(ac_tr), flush=True)
pools = json.load(open('/tmp/det/pools.json'))
EN = [(en_tr, 0.6), (pools['lv_en'], 0.4)]
GR = [(gr_tr, 0.7), (ac_tr, 0.2), (pools['odyssey'], 0.1)]
DEC = [(gr_tr, 0.4), (ac_tr, 0.4), (pools['odyssey'], 0.2)]
json.dump({'en_te': en_te, 'gr_te': gr_te, 'ac_te': ac_te}, open('/tmp/det/heldout.json', 'w'))
mel, enc, head = Mel(), Encoder().eval(), Head()
UNFREEZE = int(sys.argv[2]) if len(sys.argv) > 2 else 0
for p in enc.parameters(): p.requires_grad = False
tune = [p for l in enc.layers[len(enc.layers) - UNFREEZE:] for p in l.parameters()] + (list(enc.ln.parameters()) if UNFREEZE else [])
for p in tune: p.requires_grad = True
opt = torch.optim.AdamW([{'params': head.parameters(), 'lr': 1e-3}, {'params': tune, 'lr': 2e-5}], weight_decay=1e-2)
def batch(n):
    xs = []
    for _ in range(n):
        xs.append(example(EN, GR, DEC))
    N = max(len(a) for a, _, _ in xs); N = N - N % 320 + 320
    A = torch.zeros(n, N); Y = torch.full((n, N // 320), -1.0)
    for i, (a, y, _) in enumerate(xs): A[i, :len(a)] = torch.tensor(a); Y[i, :len(y)] = torch.tensor(y)
    return A, Y
steps = int(sys.argv[1]) if len(sys.argv) > 1 else 600; t0 = time.time(); run = 0
for s in range(steps):
    A, Y = batch(8)
    with torch.set_grad_enabled(bool(UNFREEZE)):
        m = mel(A)
    if UNFREEZE: f = enc(m)
    else:
        with torch.no_grad(): f = enc(m)
    lg = head(f)[:, : Y.shape[1]]; Y = Y[:, : lg.shape[1]]
    w = (Y >= 0).float() 
    loss = (nn.functional.binary_cross_entropy_with_logits(lg, Y.clamp(min=0), reduction='none') * w).sum() / w.sum()
    opt.zero_grad(); loss.backward(); opt.step(); run = 0.98 * run + 0.02 * loss.item() if s else loss.item()
    if s % 50 == 0: print(s, round(run, 4), round(time.time() - t0), flush=True)
torch.save({'head': head.state_dict(), 'enc': {k: v for k, v in enc.state_dict().items()} if UNFREEZE else None, 'unfreeze': UNFREEZE}, f'/tmp/det/det3_u{UNFREEZE}.pt')
print('saved')
