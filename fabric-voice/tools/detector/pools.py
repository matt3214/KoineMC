import json, random, soundfile as sf
random.seed(2)
def windows(f, start, end, tag):
    n = min(end, sf.info(f).duration); t = start; out = []
    while t < n - 3:
        L = random.uniform(2, 6); out.append({'f': f, 's': t, 'secs': L, 'pen': 0.0, 'text': '', 'src': tag}); t += L + 0.3
    return out
import glob
lv_en = sum([windows(f, 70, 999, 'lv_en') for f in sorted(glob.glob('/tmp/cal/en/*.wav'))], [])
od = windows('/tmp/cal/real/odyssey6_01_homer.wav', 30, 999, 'odyssey')
json.dump({'lv_en': lv_en, 'odyssey': od}, open('/tmp/det/pools.json', 'w'))
print(len(lv_en), len(od))
