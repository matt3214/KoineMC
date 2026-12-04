"""Build lemma frequency tables from a local LXX (Rahlfs, eliranwong) and GLAUx checkout.

Usage: python tools/corpus_freq.py <corpus root> <out dir> lxx | glaux:<first file>:<last file>
Outputs lxx_lemmas.tsv, lxx_verses.tsv and glaux_<n>.tsv (lemma, count, Koine-era count).
Used to fill the source column of res/curriculum/phase2.csv.
"""
import csv, glob, os, sys, unicodedata, xml.etree.ElementTree as ET
from collections import Counter, defaultdict
ROOT = sys.argv[1]; OUT = sys.argv[2]; os.makedirs(OUT, exist_ok=True)
nfc = lambda s: unicodedata.normalize("NFC", s)
which = sys.argv[3] if len(sys.argv) > 3 else "both"
if which in ("both", "lxx"):
    L = os.path.join(ROOT, "eliranwong/lxx-rahlfs-1935")
    forms = {}
    for r in csv.reader(open(L + "/01_wordlist_unicode/text_accented.csv", encoding="utf-8"), delimiter="\t"):
        if len(r) >= 3 and r[0].isdigit(): forms[int(r[0])] = r[2]
    lem = {}
    for r in csv.reader(open(L + "/02_lexemes/OSSP_lexemes.csv", encoding="utf-8"), delimiter="\t"):
        if len(r) >= 2 and r[0].isdigit(): lem[int(r[0])] = nfc(r[1])
    starts = []
    for r in csv.reader(open(L + "/08_versification/001_verse_c_modified_KEEP.csv", encoding="utf-8"), delimiter="\t"):
        if len(r) >= 2 and r[1].isdigit(): starts.append((int(r[1]), r[0]))
    starts.sort()
    verse_of = {}; text = defaultdict(list)
    bi = 0
    for wid in sorted(forms):
        while bi + 1 < len(starts) and starts[bi + 1][0] <= wid: bi += 1
        ref = starts[bi][1]; verse_of[wid] = ref; text[ref].append(forms[wid])
    cnt = Counter(); refs = defaultdict(list)
    for wid, l in lem.items():
        cnt[l] += 1
        ref = verse_of.get(wid)
        if ref and (not refs[l] or refs[l][-1] != ref) and len(refs[l]) < 40: refs[l].append(ref)
    with open(OUT + "/lxx_lemmas.tsv", "w", encoding="utf-8") as f:
        for l, c in cnt.most_common(): f.write(f"{l}\t{c}\t{' '.join(refs[l])}\n")
    with open(OUT + "/lxx_verses.tsv", "w", encoding="utf-8") as f:
        for ref, ws in text.items(): f.write(f"{ref}\t{' '.join(ws)}\n")
    print("lxx", len(cnt))
if which.startswith("glaux"):
    a, b = (int(x) for x in which.split(":")[1:3])
    G = os.path.join(ROOT, "alekkeersmaekers/glaux")
    meta = {}
    for r in csv.DictReader(open(G + "/metadata.txt", encoding="utf-8"), delimiter="\t"):
        try: meta[r["GLAUX_TEXT_ID"].zfill(4)] = (int(r["STARTDATE"]), int(r["ENDDATE"]), r["AUTHOR_STANDARD"], r["TITLE_STANDARD"])
        except Exception: pass
    tot = Counter(); koine = Counter(); ex = {}
    for path in sorted(glob.glob(G + "/xml/*.xml"))[a:b]:
        tid = os.path.basename(path).split("-")[0]
        m = meta.get(tid, (0, 0, "?", "?")); isk = -330 <= m[0] <= 400
        for _, el in ET.iterparse(path):
            if el.tag == "word":
                l = el.get("lemma")
                if l and el.get("postag", "u")[0] != "u":
                    l = nfc(l); tot[l] += 1
                    if isk:
                        koine[l] += 1
                        if l not in ex: ex[l] = f"{m[2]}, {m[3]}"
            el.clear()
    with open(OUT + f"/glaux_{a:04d}.tsv", "w", encoding="utf-8") as f:
        for l, c in tot.most_common(): f.write(f"{l}\t{c}\t{koine[l]}\t{ex.get(l,'')}\n")
    print("glaux", len(tot))
