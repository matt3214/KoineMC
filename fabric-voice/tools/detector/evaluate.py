import sys, json, random, torch, numpy as np, soundfile as sf
sys.path.insert(0, '/tmp/det')
from model import Encoder, Head, Mel
from data import example
torch.set_num_threads(4)
ck = torch.load(sys.argv[1]); mel, enc, head = Mel(), Encoder().eval(), Head().eval()
head.load_state_dict(ck['head'])
if ck.get('enc'): enc.load_state_dict(ck['enc'])
def score(a):
    with torch.no_grad(): p = torch.sigmoid(head(enc(mel(torch.tensor(a)[None]))))[0].numpy()
    if len(p) >= 5: p = np.convolve(p, np.ones(5) / 5, 'valid')
    return float(p.max())
def report(name, pos, neg):
    out = [name]
    for t in (0.3, 0.5, 0.7, 0.8, 0.9):
        out.append(f"t{t}: {sum(s >= t for s in pos)}/{len(pos)} caught, {sum(s >= t for s in neg)}/{len(neg)} greek flagged")
    print(' | '.join(out), flush=True)
h = json.load(open('/tmp/det/heldout.json')); random.seed(123)
pos, neg = [], []
for i in range(150):
    a, y, has = example(h['en_te'], h['gr_te'] if i % 3 else h['ac_te'])
    (pos if has else neg).append(score(a))
report('held-out (your voice + acro)', pos, neg)
meta = json.load(open('/tmp/mix/meta.json'))
pos = [score(sf.read(f"/tmp/mix/{m['n']}.wav", dtype='float32')[0]) for m in meta if m['n'].startswith('m')]
neg = [score(sf.read(f"/tmp/mix/g{i:02d}.wav", dtype='float32')[0]) for i in range(50)]
report('librivox splice set (other speakers)', pos, neg)
