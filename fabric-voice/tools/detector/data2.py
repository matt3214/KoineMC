import random, numpy as np
from scipy.signal import lfilter, butter
from data import seg, chunk, fade, SR, HOP
def pick(pools):
    r = random.random(); acc = 0
    for p, w in pools:
        acc += w
        if r < acc: return random.choice(p)
    return random.choice(pools[-1][0])
def level(w, base): return w * (np.sqrt((base ** 2).mean() + 1e-9) / (np.sqrt((w ** 2).mean()) + 1e-9)) * random.uniform(0.7, 1.3)
def augment(a):
    if random.random() < 0.5:
        lo = random.uniform(60, 300); hi = random.uniform(3000, 7600)
        b, c = butter(2, [lo / (SR / 2), hi / (SR / 2)], 'band'); a = lfilter(b, c, a)
    if random.random() < 0.4: a = a + np.random.randn(len(a)) * random.uniform(0.001, 0.01)
    return (a * random.uniform(0.4, 1.6)).astype('float32')
def example(EN, GR, DEC, max_s=8.0, p_whole=0.1, p_clean=0.35):
    """EN/GR/DEC: lists of (records, weight). Inserted pieces are English (label 1) or Greek decoys (label 0)."""
    mode = random.random(); parts, labs = [], []
    if mode < p_whole:
        parts = [seg(pick(EN))[: int(max_s * SR)]]; labs = [1]
    else:
        base = seg(pick(GR))
        while len(base) < 3 * SR and random.random() < 0.7: base = np.concatenate([base, seg(pick(GR))])
        base = base[: int(max_s * SR)]
        k = random.choice([1, 1, 2, 2, 3])
        if not (mode >= p_whole + p_clean) and random.random() < 0.5: k = 0
        want_en = mode >= p_whole + p_clean
        kinds = [random.random() < 0.5 for _ in range(k)]
        if want_en and not any(kinds): kinds[random.randrange(k)] = True
        if not want_en: kinds = [False] * k
        cuts = sorted(random.sample(range(len(base)), k)) if k else []; p = 0
        for c, isen in zip(cuts, kinds):
            parts.append(base[p:c]); labs.append(0)
            w = fade(chunk(seg(pick(EN if isen else DEC)))) if random.random() < 0.7 else chunk(seg(pick(EN if isen else DEC)))
            if random.random() < 0.3: parts.append(np.zeros(int(random.uniform(0.05, 0.3) * SR), 'float32')); labs.append(0)
            parts.append(level(w, base).astype('float32')); labs.append(int(isen)); p = c
        parts.append(base[p:]); labs.append(0)
    a = np.concatenate(parts)[: int(max_s * SR)]
    y = np.zeros(len(a) // HOP, 'float32'); pos = 0
    for pt, lb in zip(parts, labs):
        s, t = pos // HOP, (pos + len(pt)) // HOP; pos += len(pt)
        if lb: y[s:t] = 1; y[max(0, s - 2):s + 2] = -1; y[max(0, t - 2):t + 2] = -1
    return augment(a), y[: len(a) // HOP], int(1 in labs)
