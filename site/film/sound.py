#!/usr/bin/env python3
"""What the film sounds like, every sound made here from sums (nothing recorded, nothing to license). sound.py out.wav wide|tall   (needs numpy)"""
import sys,wave,numpy as np
SR=48000; tall=sys.argv[2]=='tall'; LEN=21 if tall else 67; X=0 if tall else 10; Y=0 if tall else 4; V=0 if tall else 8; Z=X+Y+V # the wide one has 5 bars more from 11 (its cut at 10.5) 2 from 29 (at 28.45) and 4 from 35 (at 34.4)
rng=np.random.default_rng(7); N=int(SR*(46+Z))
dry=np.zeros((N,2)); wet=np.zeros((N,2)); music=np.zeros((N,2)); mwet=np.zeros((N,2))
def add(bus,t,s,g=1,pan=0,send=None,sg=0):
    add0(bus,t+X*(t>=(11 if bus is music else 10.3)-1e-6)+Y*(t>=(29 if bus is music else 28.3)-1e-6)+V*(t>=(35 if bus is music else 34.3)-1e-6),s,g,pan,send,sg)
def add0(bus,t,s,g=1,pan=0,send=None,sg=0): # at the time it is heard; add() counts without those bars
    i=int(t*SR); s=s[:max(0,N-i)]; a=(pan+1)*np.pi/4; st=np.outer(s,[np.cos(a),np.sin(a)])*g*1.2
    bus[i:i+len(s)]+=st
    if send is not None: send[i:i+len(s)]+=st*sg
tt=lambda d:np.arange(int(d*SR))/SR
def fade(s,a=.002,r=.01):
    n=int(a*SR);m=int(r*SR);s=s.copy();s[:n]*=np.linspace(0,1,n);s[-m:]*=np.linspace(1,0,m);return s
def band(s,lo,hi):
    F=np.fft.rfft(s);f=np.fft.rfftfreq(len(s),1/SR);w=1/(1+(lo/np.maximum(f,1))**4)/(1+(f/hi)**4);return np.fft.irfft(F*w,len(s))
noise=lambda d:rng.standard_normal(int(d*SR))
hz=lambda m:440*2**((m-69)/12)
# instruments
def kick(): t=tt(.32);return fade(np.sin(2*np.pi*(48*t+ (150-48)/26*(1-np.exp(-26*t))))*np.exp(-9*t)+.25*band(noise(.32),1500,7000)*np.exp(-180*t))
def clap(): t=tt(.26);e=sum(np.where(t>=d,np.exp(-(t-d)*(110 if d<.02 else 20)),0) for d in(0,.011,.022));return fade(band(noise(.26),900,6500)*e*.55)
def hat(o=False): d=.2 if o else .06;t=tt(d);return fade(band(noise(d),7000,16000)*np.exp(-t*(16 if o else 75)))
def shake(): t=tt(.09);return fade(band(noise(.09),4500,11000)*np.sin(np.pi*t/.09)**2,.004)
def bass(m,d): t=tt(d);f=hz(m);s=np.sin(2*np.pi*f*t)+.45*np.sin(4*np.pi*f*t)*np.exp(-5*t)+.18*np.sin(6*np.pi*f*t)*np.exp(-9*t);return fade(np.tanh(1.3*s)*np.exp(-2.2*t),.004,.03)
def mar(m,d=.7): t=tt(d);f=hz(m);return fade(np.sin(2*np.pi*f*t)*np.exp(-6.5*t)+.3*np.sin(2*np.pi*3.93*f*t)*np.exp(-22*t)+.1*np.sin(2*np.pi*9.2*f*t)*np.exp(-50*t),.0015)
def pluck(m,d=.5):
    t=tt(d);f=hz(m);return fade(sum(np.sin(2*np.pi*f*h*t*(1+.0007*(h%2)))/h*np.exp(-t*(5+h*3.2)) for h in range(1,9))*.6,.002)
def pad(m,d): t=tt(d);f=hz(m);s=sum(np.sin(2*np.pi*f*(1+c)*t+c*900)+.25*np.sin(4*np.pi*f*(1+c)*t) for c in(-.004,0,.004));return s/4*np.minimum(1,t/.25)*np.minimum(1,(d-t)/.3)
# the tune: F, two beats a second, a bar 2 s. Counted from the drop at 5
CH={'F':(41,(65,69,72,76)),'Dm':(38,(62,65,69,72)),'Bb':(34,(62,65,70,74)),'C':(36,(64,67,72,76)),'Am':(33,(64,69,72,76))}
prog=['F','Dm','Bb', 'F','Dm','C', 'F','Am','Bb', 'F','Dm','C', 'Bb','Am','Dm', 'F','Bb','C']
A=[(0,77),(.75,81),(1,84),(1.5,81),(1.75,79)];B=[(0,77),(.5,74),(.75,77),(1.25,81),(1.5,79)];C=[(0,86),(.75,84),(1,81),(1.5,79),(1.75,77)];D=[(0,79),(.75,76),(1,79),(1.5,84)]
tune={20:A,21:D,22:C,23:A,24:D,25:C,26:D,27:B,28:A,29:C,30:D,0:A,1:B,2:C,4:None,6:A,7:B,8:C,9:A,10:B,11:D,12:C,13:B,14:A,15:A,16:C,17:D}
START,STOP=5,39.5
def bar(n,c,t0,add):
    root,ch=CH[c]; build=n in(3,); bus=n in(12,13); soft=build or n==12
    pads=.10 if not build else .16
    for m in ch: add(music,t0,pad(m-12,2.02),pads*.5,(m%5-2)*.2,mwet,.4)
    if n==3: # the search: only ticking and the chord until the covers snap at 14
        pass
    for k in range(8):
        t=t0+k*.25
        if n<20 and t>=STOP: break
        beatn=k//2; snap= n==4 and t<14
        quiet=build or snap
        if k%2==0 and not quiet and not(bus): add(music,t,kick(),.85)
        if bus and k%4==0: add(music,t,kick(),.6)
        if k in(2,6) and not quiet and not bus: add(music,t,clap(),.5,0,mwet,.18)
        if not quiet: add(music,t,hat(k%2==1 and n%3==2 and k==7),.16 if k%2 else .09,.25)
        for h in(0,.125): add(music,t+h+(.012 if h else 0),shake(),(.05 if quiet else .085)*(1 if h else .7),-.35)
        if k in(0,3,6) and not quiet: add(music,t,bass(root+(12 if k==3 else 0),.42),.5 if not bus else .4)
        if k in(1,3,4,7) and not quiet:
            for j,m in enumerate(ch): add(music,t+j*.004,pluck(m,.42),.075,(-.5+j*.33),mwet,.35)
    for o,m in (tune.get(n) or []):
        if n>=20 or t0+o<STOP: add(music,t0+o,mar(m),.27,.12,mwet,.5)
for n,c in enumerate(prog): bar(n,c,START+2*n,add)
if not tall:
    for n,c in enumerate(('F','Am','Bb','F','C','F','C','Bb','F','Dm','C')): bar(20+n,c,11+2*n if n<5 else 29+2*n if n<7 else 35+2*n,add0)
# before the drop, nothing but a low hum that rises with the apps; the search builds with a roll
t=tt(4.9);add(music,.05,band(np.sin(2*np.pi*(55*t+3.2*t**2))*.5+.2*noise(4.9),40,420)*(t/4.9)**2,.32)
for k in range(24): add(music,11+k*.125,mar(77+[0,4,7,12][k%4]-(12 if k<12 else 0),.3),.05+.006*k,(k%2-.5)*.7,mwet,.6)
def lp(x,fc):
    F=np.fft.rfft(x,axis=0);f=np.fft.rfftfreq(len(x),1/SR)[:,None];return np.fft.irfft(F/(1+(f/fc)**4),len(x),axis=0)
ramp=lambda a,b,d=.02:np.clip((np.arange(N)/SR-a)/d,0,1)*np.clip((b-np.arange(N)/SR)/d,0,1)
# on the bus it plays out of a phone; on the television it opens up
thin=ramp(29+Z-V,32.55+Z-V,.03)[:,None]; music=music*(1-thin)+(lp(music,1700)-lp(music,260))*1.15*thin
# stopped source: the picture freezes for half a second, so does the music, under water
und=ramp(21.5+X,22+X,.02)[:,None]; music=music*(1-und)+lp(music,380)*.8*und
music*=np.where((np.arange(N)/SR>STOP+Z+.02)&(np.arange(N)/SR<41+Z),0,1)[:,None]
# sounds of what is seen
def whoosh(d,lo,hi,peak=.7):
    t=tt(d);x=t/d;s=np.zeros(len(t));n=noise(d)
    for j in range(8): c=lo*(hi/lo)**((j+.5)/8);w=np.exp(-((x*8-j-.5)/1.1)**2);s+=band(n,c*.6,c*1.6)*w
    return fade(s*np.where(x<peak,(x/peak)**2,((1-x)/(1-peak))**1.2),.005,.02)
def pop(f=520,d=.13): t=tt(d);return fade(np.sin(2*np.pi*(f*t+f*.9*(1-np.exp(-34*t))/34*1.0))*np.exp(-24*t))
def thud(f=74): t=tt(.24);return fade(np.sin(2*np.pi*(f*t+2.2*(1-np.exp(-40*t))))*np.exp(-15*t)+.35*band(noise(.24),200,1400)*np.exp(-55*t))
def key(): t=tt(.05);return fade(band(noise(.05),1600,5200)*np.exp(-130*t)+.35*np.sin(2*np.pi*rng.uniform(190,250)*t)*np.exp(-80*t),.0006)
def bell(f=1318,d=1.3): t=tt(d);return fade(sum(a*np.sin(2*np.pi*f*r*t)*np.exp(-t*k) for r,a,k in((1,.6,3.5),(2.01,.35,5),(2.76,.25,8),(5.4,.12,16))),.001)
fx=lambda t,s,g,p=0,r=.15:add(dry,t,s,g,p,wet,r)
for k,a in enumerate((.35,1.1,1.7,2.15,2.5,2.8,3.05,3.25,3.42)): fx(a,thud(88+k*7),.75,.25+(k%3-1)*.25);fx(a+.12,pop(700+k*95),.34,.3+(k%3-1)*.25)
z=tt(1.05);fx(3.5,band(np.sign(np.sin(2*np.pi*155*z))*(np.sin(2*np.pi*13*z)>-.2),90,900)*(z/1.05)**1.6,.24,.25)
fx(4.42,whoosh(.72,250,5200),1.0,0,.3);fx(5,thud(50),.9);fx(7.03,mar(84),.42,0,.5);fx(7.16,mar(81),.42,0,.5)
fx(10.32,pop(620),.4,.5);fx(10.45,whoosh(.6,500,3500),.7)
for k in range(12): fx(11.65+k*.0957,key(),.5,(k%3-1)*.12,.05)
for k in range(13): fx(12.75+k*.055,whoosh(.32,700,4200),.28,(k%5-2)*.4)
fx(13.5,whoosh(.52,300,7500,.93),.95,0,.2);fx(14,thud(62),1.0)
for m in(77,81,84,89): fx(14,mar(m,1.1),.2,(m%3-1)*.4,.7)
for k in range(3): fx(14.25+k*.12,pop(780+130*k),.3,(k-1)*.5)
if not tall:
    f0=lambda t,s,g,p=0,r=.15:add0(dry,t,s,g,p,wet,r)
    f0(10.32,pop(620),.4,.5);f0(10.45,whoosh(.6,500,3500),.7)
    for k in range(3): # a link lands, is known, its card drops in, Installed
        t0=11+2*k;f0(t0+(.12 if k else .3),pop(430),.38,-.4);f0(t0+.38,whoosh(.5,900,4800),.34,-.1)
        f0(t0+.88,mar(77+4*k,.9),.34,.45,.5);f0(t0+.95,mar(84+4*k,.9),.26,.45,.5);f0(t0+1.22,thud(84),.8,(k-1)*.5);f0(t0+1.5,pop(760+90*k),.42,(k-1)*.5)
    f0(16.45,whoosh(.6,500,3500),.7)
    for k,m in enumerate((77,79,81,84,86,89,91)): f0(17+k*.5,mar(m,.7),.34,(k-3)/5,.5);f0(17+k*.5,pop(420+70*k),.26,(k-3)/5);f0(16.97+k*.5,whoosh(.26,900,4200),.22,(k-3)/5) # seven kinds, up the scale
    f0(38.42,whoosh(.66,2600,350,.8),.7);f0(39.02,thud(70),.8)
    f0(39.96,mar(84,1),.36,-.2,.5);f0(39.96,mar(89,1),.3,-.2,.5);f0(39.96,pop(620),.45,-.2) # the tick
    f0(40.5,whoosh(.52,500,4200,.9),.6,-.2);f0(41,bell(1568,.9),.24,0,.4);f0(41,thud(82),.6)
    f0(48.38,whoosh(.66,350,3200,.85),.7);f0(49,thud(62),.8) # a family: a door on each beat
    for a,k,m in((49,0,77),(49.5,1,79),(50,2,84),(51,4,81),(51.5,3,86)): f0(a,mar(m,.8),.32,(k-2)/3,.5);f0(a,pop(400+60*k),.28,(k-2)/3);f0(a-.03,whoosh(.3,700,3400),.26,(k-2)/3)
    f0(52.45,whoosh(.6,400,4200,.85),.7);f0(53,thud(66),.9,-.1) # sync: a cover lands, flies to the others; a colour; an extension
    f0(53.2,whoosh(.46,900,5200,.6),.42);f0(53.68,pop(620),.42,-.5);f0(53.74,pop(780),.42,.4)
    for k in range(3): f0(54+k*.12,bell(1046*2**([0,4,7][k]/12),.8),.2,[-.1,-.5,.4][k],.5);f0(55+k*.12,pop(520+140*k),.4,[-.1,-.5,.4][k])
    f0(55.93,pop(480),.45,.5)
    d=1.75;z=tt(d);clk=np.zeros(len(z))
    for j in range(14): i=int(j*.12*SR);q=thud(120)*.4;clk[i:i+len(q)]+=q[:len(clk)-i]
    fx(16.2,(band(noise(d),60,900)*.9+clk)*np.sin(np.pi*z/d)**1.3,.62,0,.25)
    fx(17.2,pop(480),.42);fx(17.9,pop(300),.6);fx(17.95,mar(72,1),.25,0,.5)
    fx(19.25,pop(560),.2,.6);fx(20,pop(420),.45,.6);fx(20.05,whoosh(.4,600,5000,.4),.6,.3)
    z=tt(.22);fx(21.48,fade(np.sin(2*np.pi*(330*z-520*z**2))*np.exp(-7*z)),.4);fx(21.62,pop(660),.4);fx(22,mar(81),.3,0,.5)
    fx(22.45,whoosh(.55,2600,350,.85),.6);fx(23,thud(66),1.05,.25)
    for n,k in enumerate((2,0,6,3,7,1,4)): fx(23.5+n*.25,thud(70+k*5),.95,(k-3.5)/5)
    for n,k in enumerate((0,1,3,4,6,7)): fx(25.5+k*.125,mar(77+[0,2,4,7,9,12][n],.4),.24,(k-3.5)/5,.4)
    fx(28.4,whoosh(.62,300,2600),.75)
    z=tt(3.4);fx(29,band(noise(3.4),45,260)*np.minimum(1,z/.4)*np.minimum(1,(3.4-z)/1.1)*(1+.25*np.sin(2*np.pi*7*z)),.42,-.3)
    fx(29.4,bell(1318),.2,-.4,.5);fx(29.62,bell(1046),.2,-.4,.5)
    z=tt(.55);fx(32.03,fade(np.sin(2*np.pi*(380*z+900*z**2))*np.sin(np.pi*z/.55)),.24,0,.6);fx(32.55,thud(56),.9,.3);fx(32.8,pop(640),.32,.3)
    fx(34.4,whoosh(.65,280,3800,.85),.7)
    for k in range(8): fx(35.25+k*.25+.1,pop(420+[0,60,110,190,250,330,400,520][k]),.42,(k-3.5)/4.5)
    for a,p in((37.5,-.5),(38.25,-.1),(39.05,.4)): fx(a,pop(880),.4,p)
    fx(39.5,thud(95),.7);fx(39.5,pop(260),.5)
    fx(40.38,whoosh(.66,250,6500,.92),.95,0,.2)
else: fx(16.38,whoosh(.66,250,6500,.92),.95,0,.2)
def end(at):
    fx(at,kick(),1.05);fx(at,clap(),.45,0,.5)
    for m in(41,): add(music,at,bass(m,.5),.6)
    for m in(65,69,72,77): add(music,at,pluck(m,.9),.12,(m%5-2)*.25,mwet,.6)
    fx(at+.5,kick(),1.0);fx(at+.5,clap(),.4,0,.4);add(music,at+.5,bass(46,.5),.55)
    for m in(65,70,74,77): add(music,at+.5,pluck(m,.9),.12,(m%5-2)*.25,mwet,.6)
    fx(at+1.42,whoosh(.5,400,3600),.5);fx(at+1.82,thud(58),.9)
    add(music,at+1.8,bass(41,1.6),.62)
    for j,m in enumerate((53,60,65,69,72,79)): add(music,at+1.8+j*.012,pluck(m,1.8),.13,(j-2.5)*.25,mwet,.7);add(music,at+1.8,pad(m,2.1),.045,0,mwet,.6)
    fx(at+2,pop(560),.3)
    add(music,at+2.5,mar(84,1),.42,0,mwet,.8);add(music,at+2.66,mar(81,1.2),.42,0,mwet,.8) # "lah"
if tall:
    k=int(17*SR); music[k:]=0; mwet[k:]=0; end(17)
else: end(41)
# a small room
n=int(1.5*SR);z=np.arange(n)/SR;ir=np.stack([band(rng.standard_normal(n),250,6500)*np.exp(-4.6*z) for _ in(0,1)],1);ir/=np.sqrt((ir**2).sum(0))
def room(x):
    M=N+n;return np.fft.irfft(np.fft.rfft(x,M,axis=0)*np.fft.rfft(ir,M,axis=0),M,axis=0)[:N]
gate=np.where((np.arange(N)/SR>STOP+Z+.35)&(np.arange(N)/SR<41+Z),.25,1)[:,None]
mix=music*.9+room(mwet)*.42*gate+dry*.62+room(wet)*.3
mix=mix[:LEN*SR]; mix-=mix.mean(0); mix=np.tanh(mix*1.15)/1.15
f=int(.25*SR); mix[-f:]*=np.linspace(1,0,f)[:,None]
mix*=.89/np.abs(mix).max()
w=wave.open(sys.argv[1],'wb');w.setnchannels(2);w.setsampwidth(2);w.setframerate(SR);w.writeframes((mix*32767).astype('<i2').tobytes());w.close()
for a in range(0,LEN,2): s=mix[a*SR:(a+2)*SR];print(a,round(20*np.log10(np.sqrt((s**2).mean())+1e-9),1),end='  ')
print()
