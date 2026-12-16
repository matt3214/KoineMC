import sys,wave,numpy as np,json,io,requests,time,math
def load(f):
    w=wave.open(f); return np.frombuffer(w.readframes(w.getnframes()),dtype=np.int16).astype(np.float32)/32768
def segments(a,loud=3.0,pause=0.6,maxlen=8.0,minspeech=0.3):
    F=480; n=len(a)//F; floor=-1; out=[]; cur=None; voiced=0; silent=0; pre=[]
    for i in range(n):
        f=a[i*F:(i+1)*F]; rms=float(np.sqrt((f*f).mean()))
        if floor<0: floor=rms
        if rms<floor: floor+=(rms-floor)*0.2
        elif cur is None: floor+=(rms-floor)*0.01
        else: floor+=(rms-floor)*0.001
        loudf=rms>max(floor*loud,0.0035)
        if cur is None:
            pre.append(i); pre=pre[-10:]
            if loudf: cur=list(pre); pre=[]; voiced=1; silent=0
        else:
            cur.append(i)
            if loudf: voiced+=1; silent=0
            else: silent+=1
            if silent>=pause/0.03 or len(cur)>=maxlen/0.03:
                if voiced*0.03>=minspeech:
                    keep=len(cur)-max(0,silent-7); out.append((cur[0]*F,(cur[0]+keep)*F))
                cur=None
    return out
def wav(x):
    b=io.BytesIO(); w=wave.open(b,'wb'); w.setnchannels(1); w.setsampwidth(2); w.setframerate(16000)
    w.writeframes((np.clip(x,-1,1)*32767).astype(np.int16).tobytes()); w.close(); return b.getvalue()
def ask(x):
    secs=len(x)/16000; ctx=int(min(1500,max(256,math.ceil(secs*50)+100)))
    t=time.time()
    d=requests.post('http://127.0.0.1:8178/inference',files={'file':('s.wav',wav(x),'audio/wav')},
        data=dict(response_format='verbose_json',language='auto',temperature='0',temperature_inc='0',suppress_nst='true',audio_ctx=str(ctx))).json()
    pen=d.get('language_probabilities',{}).get('en',0)
    words=[]
    for s in d.get('segments',[]):
        if s.get('no_speech_prob',0)>0.8: continue
        cw=None;p=1
        for t_ in s.get('words',[]):
            tok=t_['word']
            if tok.startswith('[_') or tok.startswith('<|'): continue
            if cw is None or tok.startswith(' '):
                if cw and cw.strip(): words.append((cw.strip(),p))
                cw=tok;p=t_['probability']
            else: cw+=tok; p=min(p,t_['probability'])
        if cw and cw.strip(): words.append((cw.strip(),p))
    return dict(lang=d.get('language'),pen=pen,text=d.get('text','').strip(),words=words,dt=time.time()-t,secs=secs)
if __name__=='__main__':
    label=sys.argv[1]; skip=float(sys.argv[2])
    for f in sys.argv[3:]:
        a=load(f)
        for s,e in segments(a):
            if s/16000<skip: continue
            r=ask(a[s:e]); r.update(f=f,label=label,s=round(s/16000,1))
            print(json.dumps(r,ensure_ascii=False),flush=True)
