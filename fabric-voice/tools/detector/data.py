import json, random, re, numpy as np, soundfile as sf
SR = 16000; FPS = 50; HOP = SR // FPS
EN_COMMON = set("the a an and i you it is to of that this what so we in on oh yeah okay ok think just like know gonna was be have do not but my me with for are can it's i'm don't right well".split())
_cache = {}
def wav(f):
    if f not in _cache: _cache[f] = sf.read(f, dtype='float32')[0]
    return _cache[f]
def seg(r): a = wav(r['f']); s = int(r['s'] * SR); return a[s:s + int(r['secs'] * SR)]

def load(paths, en_min=0.8, gr_max=0.15):
    en, gr = [], []
    for p in paths:
        for l in open(p):
            r = json.loads(l)
            if r['secs'] < 0.8: continue
            words = set(re.sub(r"[^a-z' ]", ' ', r['text'].lower()).split())
            if r['pen'] >= en_min: en.append(r)
            elif r['pen'] < gr_max and len(words & EN_COMMON) == 0: gr.append(r)
    return en, gr

def split(rs, frac=0.2):
    """Hold out the last part of every file (by start time)."""
    by = {}
    for r in rs: by.setdefault(r['f'], []).append(r)
    tr, te = [], []
    for f, v in by.items():
        v.sort(key=lambda r: r['s']); k = int(len(v) * (1 - frac))
        tr += v[:k]; te += v[k:]
    return tr, te

def chunk(a, lo=0.3, hi=1.4):
    """A word-ish piece of English: cut at quiet points, must be loud."""
    n = len(a); L = int(random.uniform(lo, hi) * SR)
    if n <= L: return a
    e = np.convolve(a * a, np.ones(320) / 320, 'same')
    for _ in range(8):
        s = random.randrange(0, n - L)
        w = 1600
        s = max(0, s - w + int(np.argmin(e[max(0, s - w):s + w]))) if s > w else s
        t = min(n, s + L); t = max(s + int(lo * SR), t - w + int(np.argmin(e[max(s, t - w):min(n, t + w)])))
        c = a[s:t]
        if len(c) > lo * SR and np.sqrt((c ** 2).mean()) > 0.5 * np.sqrt((a ** 2).mean()): return c
    return a[s:t]

def fade(c, m=160):
    c = c.copy(); r = np.linspace(0, 1, min(m, len(c) // 2)); c[:len(r)] *= r; c[len(c) - len(r):] *= r[::-1]; return c

def example(en, gr, max_s=8.0):
    """Greek with spliced English words; per-frame labels (1 English, 0 Greek, -1 ignore)."""
    mode = random.random()
    parts, labs = [], []
    if mode < 0.12:  # a whole English sentence
        a = seg(random.choice(en))[: int(max_s * SR)]; parts = [a]; labs = [1]
    else:
        base = seg(random.choice(gr))
        while len(base) < 3 * SR and random.random() < 0.7: base = np.concatenate([base, seg(random.choice(gr))])
        base = base[: int(max_s * SR)]
        k = 0 if mode < 0.35 else random.choice([1, 1, 1, 2, 3])
        cuts = sorted(random.sample(range(len(base)), k)) if k else []
        p = 0
        for c in cuts:
            parts.append(base[p:c]); labs.append(0)
            w = fade(chunk(seg(random.choice(en))))
            w = w * (np.sqrt((base ** 2).mean() + 1e-9) / (np.sqrt((w ** 2).mean()) + 1e-9)) * random.uniform(0.7, 1.3)
            if random.random() < 0.3: parts.append(np.zeros(int(random.uniform(0.05, 0.3) * SR), 'float32')); labs.append(0)
            parts.append(w.astype('float32')); labs.append(1)
            p = c
        parts.append(base[p:]); labs.append(0)
    a = np.concatenate(parts); a = a[: int(max_s * SR)]
    y = np.zeros(len(a) // HOP, 'float32'); pos = 0
    for pt, lb in zip(parts, labs):
        s, t = pos // HOP, (pos + len(pt)) // HOP; pos += len(pt)
        if lb: y[s:t] = 1; y[max(0, s - 2):s + 2] = -1; y[max(0, t - 2):t + 2] = -1
    a = a * random.uniform(0.5, 1.5)
    return a.astype('float32'), y[: len(a) // HOP], int(1 in labs)
