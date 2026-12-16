import json, random, soundfile as sf
random.seed(1); out = open('/tmp/det/acro.jsonl', 'w')
for i in range(1, 6):
    f = f'/tmp/acro/a{i}.wav'; n = sf.info(f).duration; t = 60.0
    while t < n - 10:
        L = random.uniform(2, 7); out.write(json.dumps({'f': f, 's': t, 'secs': L, 'pen': 0.0, 'text': ''}) + '\n'); t += L + 0.5
