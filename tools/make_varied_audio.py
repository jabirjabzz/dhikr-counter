import subprocess,numpy as np,io,sys,os,random
from scipy.io import wavfile
from scipy.signal import resample_poly,fftconvolve,butter,lfilter
rng=np.random.default_rng(int(sys.argv[1]) if len(sys.argv)>1 else 1)
SR=16000
P={'subhanallah':'سُبْحَانَ اللّٰه','alhamdulillah':'اَلْحَمْدُ لِلّٰه','allahuakbar':'اَللّٰهُ أَكْبَر','lailaha':'لَا إِلٰهَ إِلَّا اللّٰه','astaghfirullah':'أَسْتَغْفِرُ اللّٰه',
'salawat':'اَللّٰهُمَّ صَلِّ عَلَىٰ مُحَمَّدٍ وَعَلَىٰ آلِ مُحَمَّد','bihamdihi':'سُبْحَانَ اللّٰهِ وَبِحَمْدِهِ سُبْحَانَ اللّٰهِ الْعَظِيم'}
def tts(txt,v,lang,speed,pitch):
    o=subprocess.run(['espeak-ng','-v',f'{lang}+{v}','-s',str(int(speed)),'-p',str(int(pitch)),'--stdout',txt],capture_output=True).stdout
    b=np.frombuffer(o[44:],dtype=np.int16).astype(float)
    b=resample_poly(b,320,441)
    k=np.where(abs(b)>250)[0]
    return b[k[0]:k[-1]]
def vary(x):
    # smooth random time warp of up to +-20% locally, small formant shift, level and tilt changes
    n=len(x); m=max(4,n//3000); r=np.interp(np.arange(n),np.linspace(0,n,m),1+rng.uniform(-.33,.33,m))
    pos=np.cumsum(r); pos=pos[pos<n-1]
    # overlap-add stretching to keep pitch
    W=480;H=120;win=np.hanning(W); L=int(len(pos)); y=np.zeros(L+W);w=np.zeros(L+W)+1e-6
    for i in range(0,L,H):
        a=int(pos[i]); a=min(max(0,a+int(rng.integers(-20,20))),max(0,n-W)); s=x[a:a+W]
        y[i:i+len(s)]+=s*win[:len(s)]; w[i:i+len(s)]+=win[:len(s)]
    y=y/w; y=y[:L]
    y=lfilter([1,rng.uniform(-.25,.25)],[1],y)
    return y*10**(rng.uniform(-4,3)/20)
def scene(parts,gapf,snr,rev=True):
    out=[np.zeros(int(SR*.6))]
    for p in parts:
        out.append(p); out.append(np.zeros(int(SR*gapf())))
    out.append(np.zeros(SR))
    x=np.concatenate(out)
    if rev:
        h=rng.normal(size=int(SR*.25))*np.exp(-np.arange(int(SR*.25))/(SR*.05)); h/=np.sqrt((h**2).sum()); h*=.35; h[0]=1; x=fftconvolve(x,h)[:len(x)]
    p=np.sqrt((x[abs(x)>300]**2).mean()); nz=np.cumsum(rng.normal(size=len(x))); nz=lfilter([1,-1],[1,-.97],nz); nz=nz/nz.std()+rng.normal(size=len(x))*.4
    x=x+nz*p*10**(-snr/20); x*=6000/p*10**(rng.uniform(-6,2)/20)
    return np.clip(x,-32767,32767).astype(np.int16)
def save(f,x): x.tofile(f)

os.makedirs('d',exist_ok=True)
man=open('d/list.txt','w'); cid=0
for v in ['m1','m3','m7','f2','whisper']:
  for name,txt in P.items():
    base=rng.uniform(170,290); pit=rng.uniform(30,60)
    def rep(sp=1.0): return vary(tts(txt,v,'ar',max(85,base*sp*rng.uniform(.85,1.15)),pit+rng.uniform(-10,10)))
    sn=lambda:rng.choice([25,18,12])
    d=f'd/c{cid}'; cid+=1; os.makedirs(d,exist_ok=True)
    for i in range(3): save(f'{d}/t{i}.raw',scene([rep(.55)],lambda:.3,sn()))
    g=rng.choice([0,.1,.35]); gap=lambda:rng.uniform(0,.05+g)
    def wild():
        # long or short, high or low, soft or loud: how people really recite
        x=vary(tts(txt,v,'ar',max(80,base*rng.choice([.55,.75,1,1.25])*rng.uniform(.9,1.1)),np.clip(pit+rng.uniform(-28,28),0,99)))
        return x*10**(rng.uniform(-9,4)/20)
    save(f'{d}/cal.raw',scene([wild() for _ in range(10)],gap,sn()))
    save(f'{d}/normal.raw',scene([wild() for _ in range(33)],gap,sn()))
    save(f'{d}/nopause.raw',scene([rep() for _ in range(33)],lambda:0.0,sn()))
    save(f'{d}/fast.raw',scene([rep(1.25) for _ in range(33)],lambda:rng.uniform(0,.08),sn()))
    save(f'{d}/slow.raw',scene([rep(.7) for _ in range(33)],lambda:rng.uniform(.1,1.5),sn()))
    talk=[vary(tts(t,v,l,rng.uniform(150,190),pit)) for l,t in [('en','please send me the invoice for the boxes and call me when the driver reaches the warehouse'),('ml','നാളെ രാവിലെ കട തുറക്കുമ്പോൾ എന്നെ വിളിക്കണം വണ്ടി വന്നാൽ പറയണം'),('en','what time are you coming home today I am waiting here')]]
    others=[vary(tts(t,v,'ar',base,pit)) for n,t in P.items() if n!=name and not (name=='subhanallah' and n=='bihamdihi') and not(name=='bihamdihi' and n=='subhanallah')]
    save(f'{d}/talk.raw',scene(talk*2,lambda:.4,sn())); save(f'{d}/others.raw',scene(others*2,lambda:.3,sn()))
    man.write(f'{d} {v}/{name}/{int(base)}wpm\n')
