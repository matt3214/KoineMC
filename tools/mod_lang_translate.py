import json, re, csv, sys, os, concurrent.futures as cf, urllib.request, time
SRC='/mnt/user-data/uploads/Laterst/koine-mod-lang-src/'
OUT='/home/user/modtr/out/'; os.makedirs(OUT, exist_ok=True)
MODEL=os.environ.get('MODEL','openai/gpt-6.2-astra')
NS=sys.argv[1:] or ['jade','sodium','xaerominimap','xaerolib','distanthorizons','fabric','fabric-data-attachment-api-v1','fabric-registry-sync-v0','fabric-resource-loader-v1']
SKIP=re.compile(r'^(__comment|jade\.metadata|jade\.modName\.cpp|mymod\.|config\.jade\.plugin_debug|gui\.jade\.translators|jade\.infinity)|_extra_msg$')
sys.path.insert(0,'/home/user/KoineMC')
TOK=re.compile(r"%(?:%|(?:\d+\$)?[-#+ 0,(]*\d*(?:\.\d+)?[a-zA-Z])|§[0-9a-fk-orA-FK-OR]|\$\{[A-Z_]+\}|\{\d+\}|\\n|\n")
def toks(s): return sorted(TOK.findall(s))
def bare(s): return [t for t in TOK.findall(s) if t.startswith('%') and '$' not in t and t!='%%']
def check(en, gr):
    p=[]
    if en.strip() and not gr.strip(): p.append('empty')
    if '{' in en and 'choice' in en: return p  # MessageFormat choice: checked by hand
    if toks(en)!=toks(gr): p.append(f'format tokens differ: need {toks(en)} got {toks(gr)}')
    elif bare(en)!=bare(gr): p.append('bare %s/%d reordered; rephrase keeping order')
    if re.search(r'[a-zA-Z]{4,}', TOK.sub('', gr)) and not re.search(r'(Minecraft|Jade|Sodium|Xaero|Distant Horizons|Fabric|OpenGL|Vulkan|GPU|CPU|FPS|LOD|API|NBT|JSON|SQL|Iris|Mojang|Discord|Snownee|Patreon|VSync|Realms|Ender|ID)', gr):
        p.append('contains Latin-script words; write Greek')
    return p
# glossary
en=json.load(open('/tmp/w/en_us_vanilla.json')); grc=json.load(open('/tmp/pack/assets/minecraft/lang/grc.json'))
gl={}
for k,v in en.items():
    if k in grc and 0<len(v.split())<=3 and not TOK.search(v) and (k.startswith(('block.','item.','entity.','effect.','biome.','options.','key.','gui.','enchantment.')) ):
        gl.setdefault(v.lower(), grc[k])
locked={}
for r in csv.DictReader(open('/mnt/project-files/deck500/phase2.csv')):
    locked[r['english'].lower()]=r['greek']
def glossary_for(text):
    t=text.lower(); out=[]
    for src in (locked, gl):
        for e,g in src.items():
            if len(e)>=3 and re.search(r'\b'+re.escape(e)+r's?\b', t): out.append((e,g))
    seen=set(); res=[]
    for e,g in sorted(out, key=lambda x:-len(x[0])):
        if e in seen: continue
        seen.add(e); res.append((e,g))
    return res[:80]
from importlib import util
INSTR=open('/home/user/modtr/instr.txt').read()
SCHEMA={"type":"object","properties":{"translations":{"type":"array","items":{"type":"object","properties":{"key":{"type":"string"},"greek":{"type":"string"}},"required":["key","greek"],"additionalProperties":False}}},"required":["translations"],"additionalProperties":False}
usage={'in':0,'out':0}
def call(ns, entries, feedback=None):
    text=' '.join(entries.values())
    g=glossary_for(text)
    msg=f"Mod: {ns}\n"
    if g: msg+="Glossary (the learner's terms; use them, inflected as needed):\n"+"\n".join(f"{e} = {gg}" for e,gg in g)+"\n\n"
    if feedback: msg+="A previous attempt was rejected. Fix:\n"+"\n".join(f"{k}: {v}" for k,v in feedback.items())+"\n\n"
    msg+="Translate (JSON key -> English):\n"+json.dumps(entries,ensure_ascii=False,indent=1)
    body={"model":MODEL,"messages":[{"role":"system","content":INSTR},{"role":"user","content":msg}],
          "response_format":{"type":"json_schema","json_schema":{"name":"t","strict":True,"schema":SCHEMA}}}
    for a in range(4):
        try:
            req=urllib.request.Request('https://openrouter.ai/api/v1/chat/completions',data=json.dumps(body).encode(),headers={'Authorization':'Bearer '+os.environ['OPENROUTER_API_KEY'],'Content-Type':'application/json'})
            r=json.load(urllib.request.urlopen(req,timeout=600))
            u=r.get('usage',{}); usage['in']+=u.get('prompt_tokens',0); usage['out']+=u.get('completion_tokens',0)
            c=r['choices'][0]['message']['content']
            return {x['key']:x['greek'] for x in json.loads(c)['translations']}
        except Exception as ex:
            print('retry',ns,a,ex,file=sys.stderr); time.sleep(5*(a+1))
    return {}
def do_chunk(ns, entries):
    res={}; todo=dict(entries); fb=None
    for attempt in range(3):
        got=call(ns, todo, fb); fb={}
        for k,e in todo.items():
            gr=got.get(k)
            if gr is None: fb[k]='missing'; continue
            p=check(e,gr)
            if p: fb[k]='; '.join(p)+f' (your text: {gr})'
            else: res[k]=gr
        todo={k:todo[k] for k in fb}
        if not todo: break
    return res, todo
for ns in NS:
    d=json.load(open(SRC+ns+'.en_us.json'))
    path=OUT+ns+'.grc.json'
    done=json.load(open(path)) if os.path.exists(path) else {}
    items=[(k,v) for k,v in d.items() if not SKIP.search(k) and re.search('[A-Za-z]',v) and k not in done]
    chunks=[dict(items[i:i+35]) for i in range(0,len(items),35)]
    fails={}
    with cf.ThreadPoolExecutor(8) as ex:
        for res,todo in ex.map(lambda c: do_chunk(ns,c), chunks):
            done.update(res); fails.update(todo)
    json.dump(done, open(path,'w'), ensure_ascii=False, indent=1)
    json.dump(fails, open(OUT+ns+'.fail.json','w'), ensure_ascii=False, indent=1)
    print(ns, 'done', len(done), 'fail', len(fails), usage, flush=True)
