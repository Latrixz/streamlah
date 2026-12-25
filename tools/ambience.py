#!/usr/bin/env python3
"""The novel reader's Atmosphere sounds, from BigSoundBank's recordings (SOURCES.md): needs ffmpeg and numpy.
  mkdir loops; ambience.py rain-1 1293.ogg   makes loops/rain-1.m4a, of whole AAC frames: a player that keeps the last one whole left a gap."""
# Cuts the steadiest stretch of a recording into a loop: its last seconds blended into its first, at one loudness.
import subprocess as sp,sys,re,wave
import numpy as np
name,src=sys.argv[1],sys.argv[2]; L=float(sys.argv[3]) if len(sys.argv)>3 else 50; X=4; SR=44100; swings=name.startswith('thunder')
raw=sp.run(['ffmpeg','-v','error','-t','420','-i',src,'-ac','2','-ar',str(SR),'-af','highpass=f=45','-f','f32le','-'],capture_output=True,check=True).stdout
a=np.frombuffer(raw,'<f4').reshape(-1,2).astype('f8')
L=min(L,len(a)/SR-X-1.2)
hop=SR//10; n=len(a)//hop
e=10*np.log10((a[:n*hop]**2).mean(1).reshape(n,hop).mean(1)+1e-9)
w=int((L+X)*10); best=None
for i in range(5,max(6,n-w-4),5):
    s=e[i:i+w]; lo,md,hi=np.percentile(s,[5,50,99.5]); c=(-(hi-md) if swings else (hi-md)+.5*(md-lo))+ (0 if md>-55 else 50)
    if best is None or c<best[0]: best=(c,i)
i=best[1]*hop; N=int(L*SR)//1024*1024; x=int(X*SR); s=a[i:i+N+x].copy(); N=len(s)-x
t=np.linspace(0,np.pi/2,x)[:,None]; out=s[:N].copy(); out[:x]=s[:x]*np.sin(t)+s[N:N+x]*np.cos(t)
tmp=f'loops/{name}.raw.wav'
def save(p,d):
    with wave.open(p,'wb') as f: f.setnchannels(2);f.setsampwidth(2);f.setframerate(SR);f.writeframes((np.clip(d,-1,1)*32767).astype('<i2').tobytes())
def lufs(p): return float(re.findall(r'I: *(-?[\d.]+) LUFS',sp.run(['ffmpeg','-hide_banner','-nostats','-i',p,'-af','ebur128','-f','null','-'],capture_output=True,text=True).stderr)[-1])
save(tmp,out/max(1,np.abs(out).max())); g=10**((-24-lufs(tmp))/20); d=out/max(1,np.abs(out).max())*g
# A lone crack or clap is rounded, not cut.
k=.7; big=np.abs(d)>k; d[big]=np.sign(d[big])*(k+(.95-k)*np.tanh((np.abs(d[big])-k)/(.95-k)))
save(f'loops/{name}.wav',d); __import__("os").remove(tmp)
sp.run(['ffmpeg','-v','error','-y','-i',f'loops/{name}.wav','-c:a','aac','-b:a','96k',f'loops/{name}.m4a'],check=True)
print(name,f'from {best[1]/10:.0f}s, {N/SR:.1f}s, gain {20*np.log10(g):.0f} dB, seam step {np.abs(d[0]-d[-1]).max():.4f}, rounded {big.mean()*100:.2f}%')
