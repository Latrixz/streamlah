#!/usr/bin/env python3
"""The film's page: film.py <out.html> [address]. render.mjs asks it for each frame (seek(t)); sound.py makes what is heard."""
import base64,os,re,sys
R=os.path.dirname(os.path.abspath(__file__))+'/'
sys.path.insert(0,R+'../make')
import art
from art import bare,COV,SCENE,TRAINS,mark,i,cov,icon
from page import phone,BODY,CATS,queue,wk,family,door,dev
url=sys.argv[2] if len(sys.argv)>2 else 'streamlah.pages.dev'
b=lambda p:base64.b64encode(open(R+p,'rb').read()).decode()
F='../../shared/src/commonMain/composeResources/'
face=''.join(f"@font-face{{font-family:{n};font-weight:{w};src:url(data:font/ttf;base64,{b(F+'font/'+f+'.ttf')})}}" for n,w,f in(('SL',800,'display_bold'),('SB',400,'body_400'),('SB',600,'body_600')))
css=open(R+'../make/page.css').read()
kinds=css[css.index('/* one tap, another app */'):css.index('/* the library */')]
home=css[css.index('/* sync */'):css.index('/* fill it and the browser, on a phone */')]
base=css[:css.index('/* hero */')]+kinds+home+css[css.index('/* phone */'):css.index('/* search */')]
ICONS=re.search(r'<symbol id="i-home".*?</symbol>(?=<symbol id="a-)',BODY,re.S).group(0)
W=lambda s,c='':''.join(f'<span class="w {c}">{w}</span> ' for w in s.split())
apps=(('#FF6A4D','film'),('#6CB8FF','tv'),('#B79CFF','book'),('#FFB14A','sparkle'),('#5FE3B5','musicNote'),('#FF7EB6','phone'),('#FFD84A','globe'),('#8A94A6','library'),('#F5F1E8','heart'))
badge=(3,12,7,1,28,5,9,2,41)
s1='<h2 class="t" id="a1">Nine apps.</h2><h2 class="t" id="a2">One evening.</h2><div id="blank"><b id="clock">8:00</b><u></u></div>'+''.join(f'<div class="app" id="app{k}" style="background:{c}">{i(n)}<b>{badge[k]}</b></div>' for k,(c,n) in enumerate(apps))
tiles=('kopi','tide','noodle','orbit','lamp','lant','kite','tiger','disc','noodleA')
s2=f'<svg id="river"><path/></svg><svg id="rail"><path/></svg>'+''.join(f'<div class="tile" id="tile{k}" {"data-sq=1" if n in art.sq else ""}>{cov(n)}</div>' for k,n in enumerate(tiles))+f'<div id="ph">{phone()}</div><h1 id="big"><span id="b1">One app is</span><span id="b2">enough,</span> <i id="lah">lah.</i></h1>'
fly=''.join(f'<div class="fly" id="fly{k}">{cov(n)}</div>' for k,n in enumerate(['noodleA']*6+['noodle']*4+['noodleN']*3))
s3=f'<h2 class="t c" id="q1">Search once.</h2><h2 class="t c" id="q2"><span>Find it</span> <span>everywhere.</span></h2>{fly}'+''.join(f'<div class="ed" id="ed{k}"><div class="ring"></div><div class="card">{cov(n)}</div><p><b>{a}</b><span>{s}</span></p></div>' for k,(n,a,s) in enumerate((('noodleA','Anime','6 sources'),('noodle','Manga','4 sources'),('noodleN','Novel','3 sources'))))+f'<div id="box">{i("search")}<span id="ty"></span><u></u><em>Everywhere{i("down")}</em></div>'
adds=(('kopitiam.example/repo.json','CloudStream list','kopi','Kopitiam Films','24 extensions',0),('inkwell.example/index.min.json','Mihon list','noodle','Inkwell Manga','61 extensions',2),('harbour.example/tv.m3u','Live TV playlist','kite','Harbour TV','40 channels',3))
s9='<h2 class="t" id="d1">It comes empty.</h2><h2 class="t" id="d2">Fill it your way.</h2><div id="kinds">'+''.join(f'<b>{k}</b>' for k in ('CloudStream','Stremio','Mihon','Live TV','Aniyomi','LNReader','Nuvio','Websites'))+'</div><div id="pst"><div id="swp"><u></u></div><i></i><em>Paste a link</em></div>'+''.join(f'<span class="lk" id="lk{k}">{u}</span><span class="is" id="is{k}">{t}</span><div class="slot" id="sl{k}"></div><div class="cd" id="cd{k}" data-kind="{q}"><div class="pic">{bare(c)}</div><p><b>{n}</b>{d}</p><div class="ins"><span>Install</span><span class="ok2">{i("check")}Installed</span></div></div>' for k,(u,t,c,n,d,q) in enumerate(adds))
s10=CATS[CATS.index('<div class="k-bg">'):CATS.index('<div class="k-l">')]+'<h2 class="t" id="k1">Tap. Now it’s</h2>'+''.join(f'<h2 class="t kw">{w}</h2>' for w in re.findall(r'<span style="--k:\d">(an? [a-z]+ app\.)</span>',CATS))+'<div id="kpn">'+CATS[CATS.index('<div class="k-pn">'):CATS.index('<div class="k-ph"')].rsplit('</div>',1)[0]+'</div>'+CATS[CATS.index('<div class="k-ph"'):].replace('</section>','')
day0='Today'
s11=f'<div id="lbg"><h2 class="t" id="m1">What’s next?</h2><h2 class="t" id="m2">Already sorted.</h2><div id="lwin"><div id="lhd"><h3>Library</h3><b>My list <u>14</u></b><b>Updates</b><b id="cmp">Completed <span id="cnt"><i>31<br>32</i></span></b><b>Rainy days</b><b>Watch with Mum</b></div><div id="lq"><b>Then</b></div>{"".join(f"<div class=lday>{day0 if k==0 else d[0]}</div>" for k,d in enumerate(wk))}</div></div><div class="lbig" id="lo">{bare("orbit")}<div class="ltx"><small>Up next</small><h3>Orbit Girl</h3><span><u style="width:4%"></u></span></div></div>'+''.join(f'<div class="lrow" id="lr{k}"><strong>{t}</strong>{n}</div><div class="lcv" id="lc{k}">{cov(c)}</div>' for k,(c,t,n) in enumerate(queue[:4]))+f'<div class="lbig" id="lt">{bare("train")}<div id="ltc">{cov("train")}</div><div class="ltx"><small>Up next  ·  4 min left</small><h3>Last Train Home</h3><span><u id="lpr"></u></span></div><div id="ltk">{i("check")}</div></div>'
bay=lambda k:f'<div class="bay" id="bay{k}"><svg class="full"><use href="#s-bay"/></svg><div class="bridge"></div><svg class="train" viewBox="0 0 620 60"><use href="#s-train"/></svg></div>'
s4=f'{bay(4)}<div id="fr">{bay("4b")}</div><h2 class="t" id="p1">Press play.</h2><h2 class="t" id="p2">That’s it.</h2><div class="subs" id="su1"><b>If we miss this one, we walk home.</b><span>Kalau terlepas, kita jalan kaki.</span></div><div class="subs" id="su2"><b>There’s always the night bus.</b><span>Bas malam kan ada.</span></div><div class="gl" id="skip">Skip intro</div><div id="toast">{i("repeat")}Switched source. Same second.</div><div id="ctl"><em id="now">2:14</em><span><u></u></span><em>1:52:08</em></div><div id="ripple"></div><div id="go">{i("play")}</div><div id="cardc">{cov("train")}</div>'
shelf=[('tiger','Ch. 212'),('kopi','S2, ep. 8'),('noodle',''),('lamp','62%'),('orbit','Ep. 11'),('train',''),('kite','0:48:10'),('noodleN','Ch. 44')]
s5='<h2 class="t" id="h1">Bring your<br>whole shelf.</h2><p id="from">From Mihon, Aniyomi, Kototoro, QuickNovel, Letterboxd and IMDb, with your place in everything.</p>'+''.join(f'<div class="bk" id="bk{k}">{cov(n)}'+(f'<q>{g}</q>' if g else '')+'</div>' for k,(n,g) in enumerate(shelf))+'<div id="plank"></div>'
s6=f'<h2 class="t c" id="n1">Start on the bus.</h2><h2 class="t c" id="n2">Finish on the sofa.</h2>'+''.join(f'<i class="dash" id="dash{k}"></i>' for k in range(6))+f'<div id="slab">{bay("6")}<div class="off"></div></div><div id="tv">{bay("6b")}<div class="off"></div></div><span id="leg"></span><div id="cont">{i("play")}Going on from 24:31</div><i id="hop"></i>'
says={1:'He’s on the wrong train',3:'Nobody spoil it',6:'Pause, noodles are ready'}
s7=f'{bay(7)}<div id="dim"></div><h2 class="t" id="f1">Same second.</h2><h2 class="t" id="f2">Different sofas.</h2>'+''.join(f'<div class="seat" id="seat{k}"><img src="data:image/webp;base64,{b(F+f"files/avatars/avatar_{n}.webp")}">'+(f'<q>{says[k]}</q>' if k in says else '')+'</div>' for k,n in enumerate((64,57,46,63,23,51,25,59)))+f'<div id="pz">{i("pause")}</div>'
s12='<h2 class="t" id="o1">One app.</h2><h2 class="t" id="o2">The whole house.</h2>'+''.join(door(k,*f) for k,f in enumerate(family))
for n in {f[1] for f in family}: s12=s12.replace(f'/img/{n}.webp','data:image/webp;base64,'+b(f'../public/img/{n}.webp'))
s12=s12.replace(' loading="lazy"','')
s13='<h2 class="t" id="v1">Do it once.</h2><h2 class="t" id="v2">Done everywhere.</h2><div class="sy" id="syn">'+dev('lap',5,['train','orbit','tiger','lamp'],0)+'<div class="sy-ft b"></div>'+dev('tv',5,['train','orbit','tiger','lamp'],0)+'<div class="sy-ft a"></div>'+dev('pho',2,['train','orbit','tiger'],0)+f'</div><div id="syp">{bay("8")}</div>'+''.join(f'<div class="syf" id="syf{k}">{cov("noodle")}</div>' for k in range(2))
s8=f'<h2 class="t c" id="e1">Free.</h2><h2 class="t c" id="e2">Go get it.</h2><div id="logo">{mark("#0B0C0F","#fff","lm")}<b><span id="lw">Stream<i id="l2">lah</i></span></b></div><div id="url">{url}</div><p id="on">Android · TV · iPhone · Mac · Windows · Linux</p>'
body=''.join(f'<section id="s{k}">{s}</section>' for k,s in ((1,s1),(2,s2),(9,s9),(10,s10),(3,s3),(4,s4),(5,s5),(11,s11),(6,s6),(12,s12),(13,s13),(7,s7),(8,s8)))+'<svg id="wipe" viewBox="0 0 620 60"><use href="#s-train"/></svg>'
open(sys.argv[1],'w').write(f'<!doctype html><meta charset="utf-8"><style>{face}{base}{open(R+"film.css").read()}</style><body><svg width="0" height="0" style="position:absolute"><defs>{ICONS}{"".join(COV.values())}{SCENE}{TRAINS}</defs></svg><div id="film">{body}</div><script>{open(R+"film.js").read()}</script>')
