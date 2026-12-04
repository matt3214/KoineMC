"""Side-by-side English / Greek review sheet (HTML to read, CSV to correct)."""
import csv
import html
from collections import Counter, OrderedDict
from datetime import date
from pathlib import Path

from .common import (GREEK_WORD_RE, category, latin_words, missing_breathing,
                     placeholders)
from .overrides import apply_key_overrides, locked_term_misses

FLAG_LABELS = OrderedDict([
    ("missing", "No translation"),
    ("untranslated", "Same as English"),
    ("placeholders", "Placeholders differ"),
    ("breathing", "Missing breathing mark"),
    ("latin", "Latin letters"),
    ("locked-term", "Ignores a locked term"),
])


def build_rows(english, greek, ov):
    """One row per English key, in lang-file order, with review flags."""
    greek = apply_key_overrides(greek, ov, keys=english)
    rows = []
    for key, en in english.items():
        if not isinstance(en, str):
            continue
        gr = greek.get(key)
        flags, detail = [], []
        if not gr:
            flags.append("missing")
        else:
            if gr.strip() == en.strip() and GREEK_WORD_RE.search(en) is None and latin_words(en):
                flags.append("untranslated")
            if placeholders(en) != placeholders(gr):
                flags.append("placeholders")
                detail.append(f"English {' '.join(placeholders(en)) or 'none'}; "
                              f"Greek {' '.join(placeholders(gr)) or 'none'}")
            bare = [w for w in GREEK_WORD_RE.findall(gr) if missing_breathing(w)]
            if bare:
                flags.append("breathing")
                detail.append("no breathing: " + ", ".join(dict.fromkeys(bare)))
            if "untranslated" not in flags and latin_words(gr):
                flags.append("latin")
            misses = locked_term_misses(en, gr, ov)
            if misses:
                flags.append("locked-term")
                detail.append("expected " + "; ".join(
                    f"{t} → {ov.term_lemma(t)}" for t in misses))
        rows.append({
            "key": key, "english": en, "greek": gr or "", "category": category(key),
            "locked": key in ov.keys, "flags": flags, "detail": "; ".join(detail),
        })
    return rows


def write_csv(rows, path):
    """CSV for corrections: fill the 'correction' column, then import it."""
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    with open(path, "w", encoding="utf-8-sig", newline="") as fh:
        w = csv.writer(fh)
        w.writerow(["key", "english", "greek", "locked", "flags", "detail", "correction"])
        for r in rows:
            w.writerow([r["key"], r["english"], r["greek"], "yes" if r["locked"] else "",
                        " ".join(r["flags"]), r["detail"], ""])


CSS = """
:root{--bg:#fbfaf7;--fg:#1d1b18;--muted:#6b665e;--line:#e4e0d8;--card:#fff;
--accent:#7a3e1d;--flag:#a3401f;--flagbg:#fbe9e2;--lock:#25603a;--lockbg:#e3f1e6}
@media (prefers-color-scheme:dark){:root:not([data-theme=light]){--bg:#171614;--fg:#ece8e1;
--muted:#a39d93;--line:#34312c;--card:#1f1d1a;--accent:#e2a072;--flag:#f0a184;
--flagbg:#3a2219;--lock:#8fd3a3;--lockbg:#1d3324}}
:root[data-theme=dark]{--bg:#171614;--fg:#ece8e1;--muted:#a39d93;--line:#34312c;
--card:#1f1d1a;--accent:#e2a072;--flag:#f0a184;--flagbg:#3a2219;--lock:#8fd3a3;--lockbg:#1d3324}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--fg);
font:15px/1.5 system-ui,-apple-system,"Segoe UI",sans-serif}
main{max-width:1100px;margin:0 auto;padding:24px 16px 64px}
h1{font-size:1.6rem;margin:0 0 4px}h2{font-size:1.1rem;margin:32px 0 8px;color:var(--accent);
text-transform:capitalize}.sub{color:var(--muted);margin:0 0 16px}
.stats{display:flex;flex-wrap:wrap;gap:8px;margin:0 0 16px}
.stat{background:var(--card);border:1px solid var(--line);border-radius:8px;padding:6px 10px;font-size:.85rem}
.stat b{font-size:1rem}.controls{position:sticky;top:0;background:var(--bg);padding:8px 0;
display:flex;flex-wrap:wrap;gap:12px;align-items:center;border-bottom:1px solid var(--line);z-index:1}
input[type=search]{flex:1;min-width:200px;padding:8px 10px;border:1px solid var(--line);
border-radius:6px;background:var(--card);color:var(--fg);font:inherit}
table{width:100%;border-collapse:collapse;table-layout:fixed}
td{vertical-align:top;padding:8px 6px;border-bottom:1px solid var(--line);overflow-wrap:anywhere}
td.en{width:42%}td.gr{font-family:"Gentium Plus","SBL Greek","GFS Didot","Noto Serif",
"Palatino Linotype",serif;font-size:1.12rem}.key{display:block;color:var(--muted);
font:12px ui-monospace,Menlo,Consolas,monospace;margin-top:2px}
.tag{font-family:system-ui,sans-serif;display:inline-block;font-size:.72rem;border-radius:4px;padding:1px 6px;margin:4px 4px 0 0;
background:var(--flagbg);color:var(--flag)}.tag.lock{background:var(--lockbg);color:var(--lock)}
.detail{font-family:system-ui,sans-serif;display:block;color:var(--muted);font-size:.78rem;margin-top:2px}
.hidden{display:none}
@media (max-width:640px){table,tbody,tr,td{display:block;width:100%!important}
tr{border-bottom:1px solid var(--line);padding:6px 0}td{border:0;padding:4px 0}}
"""

JS = """
const q=document.getElementById('q'),only=document.getElementById('flagged');
function apply(){const t=q.value.trim().toLowerCase();
document.querySelectorAll('section').forEach(s=>{let shown=0;
s.querySelectorAll('tr').forEach(r=>{const ok=(!only.checked||r.dataset.flagged==='1')&&
(!t||r.textContent.toLowerCase().includes(t));r.classList.toggle('hidden',!ok);if(ok)shown++;});
s.classList.toggle('hidden',shown===0);});}
q.addEventListener('input',apply);only.addEventListener('change',apply);
"""


def write_html(rows, path, title="KoineMC review sheet"):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    e = html.escape
    total = len(rows)
    done = sum(1 for r in rows if r["greek"])
    flag_counts = Counter(f for r in rows for f in r["flags"])
    locked = sum(1 for r in rows if r["locked"])

    groups = OrderedDict()
    for r in rows:
        groups.setdefault(r["category"], []).append(r)

    out = ["<!doctype html><html lang='en'><head><meta charset='utf-8'>",
           "<meta name='viewport' content='width=device-width,initial-scale=1'>",
           f"<title>{e(title)}</title><style>{CSS}</style></head><body><main>",
           f"<h1>{e(title)}</h1>",
           f"<p class='sub'>Generated {date.today().isoformat()} · {done:,} of {total:,} "
           f"lines translated · {locked:,} locked</p><div class='stats'>"]
    for flag, label in FLAG_LABELS.items():
        if flag_counts.get(flag):
            out.append(f"<span class='stat'><b>{flag_counts[flag]:,}</b> {e(label)}</span>")
    out.append("</div><div class='controls'><input id='q' type='search' "
               "placeholder='Filter by English, Greek or key'>"
               "<label><input id='flagged' type='checkbox'> Flagged only</label></div>")
    for cat, items in groups.items():
        out.append(f"<section><h2>{e(cat)} <small>({len(items)})</small></h2><table><tbody>")
        for r in items:
            tags = "".join(f"<span class='tag'>{e(FLAG_LABELS[f])}</span>" for f in r["flags"])
            if r["locked"]:
                tags += "<span class='tag lock'>Locked</span>"
            detail = f"<span class='detail'>{e(r['detail'])}</span>" if r["detail"] else ""
            out.append(
                f"<tr data-flagged='{1 if r['flags'] else 0}'>"
                f"<td class='en'>{e(r['english'])}<span class='key'>{e(r['key'])}</span></td>"
                f"<td class='gr' lang='grc'>{e(r['greek']) or '&mdash;'}"
                f"<div>{tags}</div>{detail}</td></tr>")
        out.append("</tbody></table></section>")
    out.append(f"</main><script>{JS}</script></body></html>")
    path.write_text("\n".join(out), encoding="utf-8")
    return {"total": total, "translated": done, "locked": locked, "flags": dict(flag_counts)}
