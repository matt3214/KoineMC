"""Extract the constructions and style patterns of *Koine at a Glance* from
`pdftotext -layout` output into res/constructions/constructions.json.

    pdftotext -layout Koine_at_a_Glance.pdf kag.txt
    python tools/extract_constructions.py kag.txt

The PDF layout is lossy, so the "options" text is kept raw. If the book's
LaTeX source or corpus data is available, prefer building from that.
"""
import json
import re
import sys

GREEK = re.compile(r"[Ͱ-Ͽἀ-῿]")
HEAD = re.compile(r"^\s{0,6}(?:(\d{1,2})\s+)?(\S.*?)\s+★★★★\s+LIT\s+([\d,]+)\s+PAP\s+([\d,]+)\s+LXX\s+([\d,]+)\s+NT\s+([\d,]+)")
HEAD_TAIL = re.compile(r"^\s*★★★★\s+LIT\s+([\d,]+)\s+PAP\s+([\d,]+)\s+LXX\s+([\d,]+)\s+NT\s+([\d,]+)")
SRC = r"(LIT|PAP|LXX|NT)"
SHORT = re.compile(r"^\s*(\S.*?)\s+" + SRC + r"\s+(\S.*)$")
REF_TAIL = re.compile(r"^(.*?)\s{3,}((?:[0-9]\s)?[A-Z][A-Z.\-]+,?(?:\s[A-Z0-9.\-]+,?)*\s[\dA-Za-z.:\-,]+)\s*$")
PAGE_NOISE = re.compile(r"^\s*(\d{1,3}(–\d{1,3})?)\s*$")
SECTION_HINT = re.compile(r"^[A-Z][a-z].{2,40}$")


def num(s):
    return int(s.replace(",", ""))


def parse(lines):
    entries = []
    cur = None
    part = "I"
    section = None
    prev_nonblank = ""
    started = False
    for raw in lines:
        line = raw.rstrip("\n")
        if not started:
            started = line.strip() == "PART I · CONSTRUCTIONS"
            continue
        if "Appendix: the four parts" in line:
            break
        if line.strip() == "PART II":
            part = "II"
        m = HEAD.match(line)
        tail = HEAD_TAIL.match(line)
        if m or tail:
            if m:
                n, name, *f = m.groups()
            else:
                hm = re.match(r"^\s{0,6}(?:(\d{1,2})\s+)?(\S.*?)\s*$", prev_nonblank)
                n, name = hm.groups()
                f = tail.groups()
            cur = {
                "id": f"C{int(n)}" if n and part == "I" else None,
                "part": part,
                "section": section if part == "II" else None,
                "name": name.strip(),
                "per_100k": dict(zip(["LIT", "PAP", "LXX", "NT"], map(num, f))),
                "short_examples": [],
                "sentences": [],
                "options_raw": [],
            }
            entries.append(cur)
            mode = "short"
            pending = {"greek": [], "english": []}
            prev_nonblank = line
            continue
        if line.strip():
            stripped = line.strip()
            if part == "II" and cur is not None and SECTION_HINT.match(stripped) and not GREEK.search(stripped) \
                    and len(line) - len(line.lstrip()) == 0 and not stripped.startswith(("most", "together")):
                section = stripped
        if cur is None or PAGE_NOISE.match(line) or not line.strip():
            if line.strip():
                prev_nonblank = line
            continue
        prev_nonblank = line
        s = line.strip()
        if s.startswith("most common options"):
            mode = "options"
            continue
        if set(s) <= set(". "):
            mode = "sent"
            continue
        if mode == "options":
            cur["options_raw"].append(s)
            continue
        if mode == "short":
            sm = SHORT.match(line)
            if sm and GREEK.search(sm.group(1)) and len(cur["short_examples"]) < 3:
                cur["short_examples"].append({"greek": sm.group(1).strip(), "source": sm.group(2),
                                              "english": re.sub(r"\s{2,}", " ", sm.group(3)).strip()})
                continue
            if GREEK.search(s) and not cur["short_examples"]:
                continue
            mode = "sent"
        # sentences: Greek lines, then English lines, ending with a right-aligned reference
        rm = REF_TAIL.match(line)
        text, ref = (rm.group(1).strip(), rm.group(2).strip()) if rm else (s, None)
        if text:
            if GREEK.search(text) and not pending["english"]:
                pending["greek"].append(text)
            elif GREEK.search(text) and pending["english"] and not text.startswith("["):
                # a new Greek sentence without a ref on the last one
                cur["sentences"].append({"greek": " ".join(pending["greek"]),
                                         "english": " ".join(pending["english"]), "ref": None})
                pending = {"greek": [text], "english": []}
            else:
                pending["english"].append(text)
        if ref:
            cur["sentences"].append({"greek": " ".join(pending["greek"]),
                                     "english": " ".join(pending["english"]), "ref": ref})
            pending = {"greek": [], "english": []}
    n2 = 0
    for e in entries:
        if e["part"] == "II":
            n2 += 1
            e["id"] = f"S{n2}"
        e["options_raw"] = "\n".join(e["options_raw"])
        kept = []
        for snt in e["sentences"]:
            if not snt["ref"]:
                m = re.match(r"^(.*?)\s{3,}(\S.*)$", snt["english"])
                if m:
                    snt["english"], snt["ref"] = m.group(1).strip(), m.group(2).strip()
            # drop layout debris (running heads, option rows) and orphaned halves
            if snt["ref"] and snt["greek"] and snt["english"]:
                kept.append(snt)
        e["sentences"] = kept
    return entries


if __name__ == "__main__":
    src = sys.argv[1]
    dest = sys.argv[2] if len(sys.argv) > 2 else "res/constructions/constructions.json"
    entries = parse(open(src, encoding="utf-8").readlines())
    with open(dest, "w", encoding="utf-8") as f:
        json.dump(entries, f, ensure_ascii=False, indent=1)
    print(f"wrote {dest}: {sum(e['part']=='I' for e in entries)} constructions, "
          f"{sum(e['part']=='II' for e in entries)} style patterns")
