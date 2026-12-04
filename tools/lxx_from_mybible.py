"""LXX lemma -> verse refs and verse texts from the MyBible export of LXX-Rahlfs-1935 (book, chapter, verse, tagged text).

Usage: python tools/lxx_from_mybible.py <lxx-rahlfs-1935 folder> <out dir>
Replaces the LXX half of corpus_freq.py, whose word-id to verse mapping was misaligned.
"""
import csv, os, re, sys, unicodedata
from collections import Counter, defaultdict
L = sys.argv[1]; OUT = sys.argv[2]
nfc = lambda s: unicodedata.normalize("NFC", s)
wid2lex = {}
for r in csv.reader(open(L + "/02_lexemes/Lex_LXXno.csv", encoding="utf-8"), delimiter="\t"):
    if len(r) >= 2 and r[0].isdigit(): wid2lex[int(r[0])] = r[1].strip()
lex2lemma = {}
for r in csv.reader(open(L + "/02_lexemes/OSSP_lexemes.csv", encoding="utf-8"), delimiter="\t"):
    if len(r) >= 2 and r[0].isdigit():
        lx = wid2lex.get(int(r[0]))
        if lx and lx not in lex2lemma: lex2lemma[lx] = nfc(r[1].strip())
B = L + "/11_end-users_files/MyBible/Bibles/"
books = {}
for r in csv.reader(open(B + "books_main.csv", encoding="utf-8"), delimiter="\t"):
    if len(r) >= 3: books[r[1]] = r[2]
cnt = Counter(); refs = defaultdict(list)
with open(OUT + "/lxx_verses.tsv", "w", encoding="utf-8") as vo:
    for r in csv.reader(open(B + "LXX_final_main.csv", encoding="utf-8"), delimiter="\t"):
        if len(r) < 4 or r[0] not in books: continue
        ref = f"{books[r[0]]}.{r[1]}.{r[2]}"
        words = []
        for m in re.finditer(r"([^\s<]+)((?:<[Sm]>[^<]*</[Sm]>)*)", r[3]):
            form, tags = m.group(1), m.group(2)
            words.append(form)
            s = re.search(r"<S>(\d+)</S>", tags)
            lemma = lex2lemma.get(s.group(1)) if s else None
            if lemma:
                cnt[lemma] += 1
                if (not refs[lemma] or refs[lemma][-1] != ref) and len(refs[lemma]) < 60: refs[lemma].append(ref)
        vo.write(ref + "\t" + " ".join(words) + "\n")
with open(OUT + "/lxx_lemmas.tsv", "w", encoding="utf-8") as f:
    for l, c in cnt.most_common(): f.write(f"{l}\t{c}\t{' '.join(refs[l])}\n")
print(len(cnt), "lemmas", len(lex2lemma))
