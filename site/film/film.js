// The film: seek(t) puts everything where it is at t seconds. 120 beats a minute, so a beat is .5 and a bar is 2, and every cut is on a bar.
const T=location.hash==='#tall',W=T?1080:1920,H=T?1920:1080,LEN=T?21:67;
document.body.className=T?'tall':'';document.body.style.setProperty('--w',W+'px');document.body.style.setProperty('--h',H+'px');
const $=i=>document.getElementById(i),cl=(v,a=0,b=1)=>Math.min(b,Math.max(a,v)),mix=(a,b,p)=>a+(b-a)*p;
const out=x=>1-(1-x)**4,io=x=>x<.5?8*x**4:1-(2-2*x)**4/2,inn=x=>x**3,back=x=>1+2.7*(x-1)**3+1.7*(x-1)**2,spring=x=>x>=1?1:1-Math.exp(-6.5*x)*Math.cos(12*x);
const P=(t,a,d,e=out)=>e(cl((t-a)/d));
const put=(e,x,y,s=1,r=0,o=1)=>{e.style.transform=`translate(${x.toFixed(2)}px,${y.toFixed(2)}px) rotate(${r.toFixed(3)}deg) scale(${s.toFixed(4)})`;e.style.opacity=o;e.style.visibility=o<=0||s<=0?'hidden':'visible'};
// words come up from behind a line of their own
const rise=(e,t,a,off=9e9)=>{const p=P(t,a,.55),q=P(t,off,.3,inn);put(e,0,(1-p)*90-q*70,1,(1-p)*3,cl((t-a)/.12)*(1-q))};
const wig=(t,a)=>t<a?0:-13*Math.sin((t-a)*13)*Math.exp(-(t-a)*3.2);
const rnd=(n)=>{const x=Math.sin(n*127.1+3.7)*43758.5453;return x-Math.floor(x)};
// a circle as a polygon: Chrome drops what lies under a big circle() for a picture, and it flashes black
const ring=(r,x,y)=>`polygon(${Array.from({length:240},(_,i)=>`${(x+r*Math.cos(i*Math.PI/120)).toFixed(1)}px ${(y+r*Math.sin(i*Math.PI/120)).toFixed(1)}px`).join()})`;
const beat=t=>Math.exp(-((t%.5+.5)%.5)*9);
const bays=(k,x)=>{const b=$('bay'+k);b.querySelector('.train').style.transform=`translate(${x.toFixed(2)}%,0)`};

const landAt=[.35,1.1,1.7,2.15,2.5,2.8,3.05,3.25,3.42],clock=['8:00','8:20','8:41','9:02','9:19','9:37','9:55','10:14','10:31','10:47'];
const spots=T?[[215,820],[870,860],[160,1130],[925,1190],[235,1470],[850,1520],[545,1700],[545,1235],[545,1465]]:[[1120,230],[1640,300],[1070,540],[1720,620],[1170,850],[1640,900],[1390,930],[1400,470],[1390,700]];
const rail=$('rail').firstChild,river=$('river').firstChild;
rail.setAttribute('d',T?'M-260 1640C60 1800 210 1190 540 1290S900 1660 1400 1330':'M-240 1010C160 1130 420 800 800 850S1290 1050 1600 720');
river.setAttribute('d',T?'M0 1430C180 1370 330 1160 560 1190S860 1500 1080 1330V1980H0z':'M0 850C260 860 500 720 760 730S1060 830 1210 820C1430 810 1500 540 1740 560C1840 570 1880 600 1920 640V1140H0z');
const L=rail.getTotalLength();
const eds=T?[235,540,845].map(x=>[x-140,1090]):[620,960,1300].map(x=>[x-120,545]);
const slot=k=>[110+k*214.5,k%3==1?1.09:1];
const order=[2,0,6,3,7,1,4];

function seek(film){
  // the short is the first 17 seconds and the end
  // the wide one has more: filling the app (10.5 to 16.5), its kinds (to 20.5), the library (38.45 to 42.45), and a family and sync (48.4 to 56.4). What comes after each was drawn for that much earlier
  const fill=!T&&film>=10.5&&film<20.5,lib=!T&&film>=38.45&&film<42.45,t=T?(film>=17?film+24:film):fill?Math.min(film,11.04):film<20.5?film:film<38.45?film-10:lib?28.44:film<48.4?film-14:film<56.4?34.39:film-22,b=beat(film);
  const on=(k,a,z)=>{const v=t>=a&&t<z;$('s'+k).style.display=v?'block':'none';return v};if(T)for(const k of [4,5,6,7])$('s'+k).style.display='none';

  if(on(1,0,5.2)){
    rise($('a1'),t,.35);rise($('a2'),t,2.15);$('a1').style.top=(T?220:360)+'px';$('a2').style.top=(T?370:510)+'px';
    const buzz=P(t,3.5,1.1,inn),wave=t>4.5?mix(-400,W+700,P(t,4.5,.55,io)):-1e4;
    const px=T?344:1204,py=T?920:140;const shove=x=>Math.max(0,wave-x);
    put($('blank'),px+Math.sin(t*61)*4*buzz+shove(px)*1.1,py+(1-P(t,0,.6))*500,1,Math.sin(t*47)*.9*buzz);
    $('clock').textContent=clock[landAt.filter(a=>t>=a).length];
    landAt.forEach((a,k)=>{const [x,y]=spots[k],p=cl((t-a+.16)/.16),q=t<a?0:Math.exp(-(t-a)*8)*Math.sin((t-a)*30),r=(rnd(k)-.5)*34;
      put($('app'+k),x-88+Math.sin(t*(57+k*3)+k)*7*buzz+shove(x)*(1+k*.05),mix(-260,y-88,inn(p))-Math.abs(q)*46,1+q*.08,r+Math.sin(t*(43+k*2))*5*buzz+(1-p)*30,p>0?1:0);
      $('app'+k).lastChild.style.transform=`scale(${P(t,a+.12,.35,back)*(1+.1*buzz*Math.sin(t*50+k))})`});
  }
  if(on(2,4.5,T||film<11.05?11.05:0)){
    const e=mix(-400,W+700,P(t,4.5,.55,io));$('s2').style.clipPath=t<5.1?`path("M-10 -10L${e} -10C${e+220} ${H*.3} ${e-240} ${H*.6} ${e+80} ${H+10}L-10 ${H+10}Z")`:'none';
    river.style.transform=`translateY(${(1-P(t,5,1.1))*260+Math.sin(t*1.5)*9}px)`;
    const flow=.075*(t-5)+1.25*(1-Math.exp(-(t-5.15)*1.15));
    for(let k=0;k<10;k++){const el=$('tile'+k),sq=el.dataset.sq,w=sq?200:168,h=sq?200:252;let s=flow-k*.112;if(t<5.2||s<0){put(el,0,-900,1,0,0);continue}s%=1.12;const c=cl(s),q=rail.getPointAtLength(c*L),n=rail.getPointAtLength(cl(c+.01)*L),m=rail.getPointAtLength(cl(c-.01)*L);
      put(el,q.x-w/2,q.y-h/2-b*8,.94+c*.16,Math.atan2(n.y-m.y,n.x-m.x)*57.3*.7,s>1?0:1)}
    const zoom=P(t,10.1,.9,io),up=P(t,5.25,.8,back);const f=T?25:22,pw=f*20.6,phh=f*43.4,cx=T?540:1560,cy=T?1330:590;
    put($('ph'),cx-pw/2,cy-phh/2+(1-up)*1200+Math.sin(t*1.7)*8,1+b*.008+zoom*.12,4+Math.sin(t*1.1)*1.1);
    rise($('b1'),t,5.35);rise($('b2'),t,5.9);const l=P(t,7,.7,spring);put($('lah'),0,0,t<7?0:l,wig(t,7.05)+wig(t,9),t<7?0:1);$('lah').style.transformOrigin='10% 90%';
  }
  $('s9').style.display=!T&&film>=10.5&&film<17.1?'block':'none';
  if(!T&&film>=10.5&&film<17.1){const f=film;
    if(f<11.1){const r=$('ph').querySelector('.top .rnd').getBoundingClientRect();$('s9').style.clipPath=`circle(${(P(f,10.5,.5,inn)*2300).toFixed(1)}px at ${r.x+r.width/2}px ${r.y+r.height/2}px)`}else $('s9').style.clipPath='none';
    rise($('d1'),f,11);rise($('d2'),f,12);$('d1').style.top='80px';$('d2').style.top='225px';
    put($('pst'),0,(1-P(f,10.95,.6))*140,1+b*.005,0,cl((f-10.95)/.15));put($('kinds'),0,(1-P(f,11.15,.6))*90,1,0,cl((f-11.15)/.2));
    const u=(f-11)%2,k=f<11?-1:Math.min(2,Math.floor((f-11)/2));$('pst').lastChild.style.opacity=f<11.3||(k>0&&u<.12)?1:0;
    const sw=f>=11.3&&f<17?P(k==0?u-.05:u,.38,.55,io):0;$('swp').firstChild.style.transform=`translateX(${mix(-640,1740,sw)}px)`;
    const lit=[0,0,0,0,0,0,0,0];
    for(let j=0;j<3;j++){const a=11+j*2+(j?.12:.3),z=11+(j+1)*2-.02,g=11+j*2+.88,x=110+j*577,y=722;
      const p=P(f,a,.28,back);put($('lk'+j),(1-p)*-70,0,1,0,f<a||f>=(j==2?99:z)?0:cl((f-a)/.08));$('lk'+j).style.transformOrigin='0 50%';
      const q=P(f,g,.35,back);put($('is'+j),0,0,.5+.5*q,0,f<g||f>=(j==2?99:z)?0:1);
      const it=$('cd'+j).dataset.kind;if(f>=g&&f<(j==2?99:z))lit[it]=q;
      const s=P(f,11.3+j*.1,.4,back);put($('sl'+j),x,y,.8+.2*s,0,f<g+.4?cl((f-11.3-j*.1)/.1):0);
      const c=P(f,g+.05,.42,x=>x<.7?inn(x/.7):1),w=f-(g+.05+.294),qq=w<0?0:Math.exp(-w*9)*Math.sin(w*26);put($('cd'+j),mix(690,x,c),mix(450,y,c),mix(.55,1,c)*(1+qq*.05),(1-c)*-7+qq*2.4,f<g+.05?0:1);
      const o=P(f,11+j*2+1.5,.3);$('cd'+j).querySelector('.ok2').style.clipPath=`circle(${(o*160).toFixed(1)}px at 50% 50%)`;$('cd'+j).querySelector('.ins').style.transform=`scale(${1-.1*Math.exp(-(((f-(11+j*2+1.48))/.06)**2))})`}
    [...$('kinds').children].forEach((e,n)=>{const v=lit[n];e.style.background=v?'#0B0C0F':'none';e.style.color=v?'#C7F24A':'#77766F';e.style.transform=`scale(${v?.8+.24*v:1})`});
  }
  $('s10').style.display=!T&&film>=16.5&&film<21.1?'block':'none';
  if(!T&&film>=16.5&&film<21.1){const f=film,k=f<17?0:Math.min(6,Math.floor((f-17)*2+1e-6)),u=k?f-17-k*.5:f-17,S=$('s10');
    S.style.clipPath=f<16.98?ring(P(f,16.5,.5,inn)*2300,1537,857):'none';
    rise($('k1'),f,16.9);$('k1').style.top='90px';const px=1335,py=66,m=k?mix(k-1,k,P(u,-.04,.2)):0;
    S.querySelectorAll('.k-bg i').forEach((e,j)=>{const now=j==k,was=j==k-1;e.style.display=now||was?'block':'none';e.style.zIndex=now?2:1;e.style.clipPath=now&&k?`circle(${(P(u,0,.32,x=>x*(2-x))*2300).toFixed(1)}px at ${230+k*152}px 700px)`:'none'});
    S.querySelectorAll('.kw').forEach((e,j)=>{const s=j?17+j*.5:17.02;e.style.top='235px';if(j==k){const p=P(f,s,j?.24:.5);put(e,0,(1-p)*80,1,(1-p)*3,cl((f-s+.02)/.08))}else put(e,0,0,1,0,0)});
    const g=P(f,16.75,.6);put($('kpn'),110,480+(1-g)*620,1.39*(1+b*.004));$('kpn').querySelector('.k-tb').style.setProperty('--m',m);
    $('kpn').querySelectorAll('.k-tb button').forEach((e,j)=>{const now=j==k;e.style.color=now?'#F5F1E8':'#A4A59F';const c=e.firstChild;c.style.color=now?e.style.getPropertyValue('--c'):'#A4A59F';const h=now?Math.exp(-Math.max(0,u)*9):0;c.style.transform=`scale(${1+.4*h}) rotate(${-14*h}deg)`});
    $('kpn').querySelectorAll('.k-pv>div').forEach((e,j)=>{e.style.display=j==k?'flex':'none';if(j==k){const p=P(u,0,.28);e.style.transform=`translateX(${(1-p)*(k?90:0)}px)`;e.style.opacity=k?p:1}});
    const ph=S.querySelector('.k-ph');put(ph,px,py+(1-P(f,16.7,.65))*1100,1);ph.style.zIndex=3;
    ph.querySelectorAll('.ph').forEach((e,j)=>{const now=j==k,was=j==k-1&&u<.3;e.style.display=now||was?'block':'none';e.style.zIndex=now?2:1;const p=k&&now?P(u,0,.3,back):1;e.style.transform=`rotate(${3+(1-p)*5}deg) scale(${.9+.1*p})`;e.style.opacity=now&&k?cl(u/.05):1});
  }
  if(on(3,fill?99:10.5,T?17.4:17.2)){
    if(t<11.1){const r=T?$('ph').querySelector('.top .rnd').getBoundingClientRect():$('s10').querySelectorAll('.k-ph .top .rnd')[6].getBoundingClientRect(),x=r.x+r.width/2,y=r.y+r.height/2;$('s3').style.clipPath=`circle(${(P(t,10.5,.5,inn)*(T?2300:2300)).toFixed(1)}px at ${x}px ${y}px)`}else $('s3').style.clipPath='none';
    rise($('q1'),t,11.05);rise($('q2'),t,14.06);const f=T?1.07:1;
    $('q1').style.top=(T?190:80)+'px';$('q2').style.top=(T?345:225)+'px';if(!T){$('q1').style.fontSize=$('q2').style.fontSize='144px'}
    const bw=T?940:1120,by=mix(T?430:300,T?760:395,P(t,13.8,.35,io));put($('box'),(W-bw)/2,by+(1-P(t,11.1,.6))*140,1+b*.006,0,cl((t-11.1)/.15));$('box').style.zIndex=3;
    $('ty').textContent='ghost noodle'.slice(0,Math.floor(cl((t-11.6)/1.15)*12.01));$('box').children[2].style.opacity=t>11.5&&(t<12.9||t%1<.5)?1:0;
    for(let k=0;k<13;k++){const g=k<6?0:k<10?1:2,[x,y]=eds[g],a=12.75+k*.055,an=rnd(k)*6.283,far=[x+Math.cos(an)*W*1.1,y+Math.sin(an)*H],hx=mix(T?-40:30,T?840:1650,((k*5)%13)/12),hy=mix(T?860:470,T?1400:760,(k%3)/2)+(rnd(k+50)-.5)*90,p=P(t,a,.6),q=P(t,13.62,.38,inn),r=(rnd(k+9)-.5)*60;
      put($('fly'+k),mix(mix(far[0],hx,p),x,q),mix(mix(far[1],hy,p),y,q),mix(.8,1,q),r*(1-q),t>=a&&t<14?1:0)}
    eds.forEach(([x,y],k)=>{const c=$('ed'+k),go=t<14?0:1,s=1+.32*Math.exp(-(t-14)*7)*Math.cos((t-14)*15);put(c,x,y,1,0,go);c.children[1].style.transform=`scale(${s*(1+b*.012)})`;const g=P(t,14,.6);c.children[0].style.transform=`scale(${1+g*.55})`;c.children[0].style.opacity=1-g;const q=P(t,14.25+k*.12,.4,back);c.children[2].style.transform=`translateY(${(1-q)*30}px)`;c.children[2].style.opacity=cl((t-14.25-k*.12)/.12)});
  }
  if(!T&&on(4,16.2,23.02)){
    const e=mix(-150,3300,P(t,16.25,1.05,x=>x*x*(1.6-.6*x)));$('s4').style.clipPath=t<17.2?`inset(0 ${Math.max(0,W-e+60)}px 0 0)`:'none';
    const wp=$('wipe');wp.style.display='block';put(wp,e-3000,742);
    const lit=P(t,17.95,.35),cut=t>=20.1;$('bay4').style.filter=`brightness(${mix(.42,1,lit)})`;
    const run=t<18?0:cut?(t-20.1)*46+128+34*(1-Math.exp(-(t-20.1)*5)):(t-18)*22;const hold=21.5,x=-91+(t>hold&&t<22?(hold-20.1)*46+162:t>=22?(hold-20.1)*46+162+(t-22)*46:run);bays('4',x);bays('4b',x);
    $('fr').style.display=t>=hold&&t<22?'block':'none';
    rise($('p1'),t,17.1,20);rise($('p2'),t,18,20);$('p1').style.top='90px';$('p2').style.top='235px';
    const g=P(t,17.2,.45,back)*(1-.18*Math.exp(-(((t-17.9)/.06)**2))),gone=P(t,18,.25);put($('go'),850,470,g*(1+gone*.35),0,1-gone);$('go').style.visibility=t<17.2||gone>=1?'hidden':'visible';
    const rp=P(t,17.95,.7);put($('ripple'),850,470,1+rp*3.6,0,t<17.95?0:1-rp);
    const c=P(t,18,.4);put($('ctl'),0,(1-c)*60,1,0,c*(1-P(t,22.3,.15)));const pos=cut?.072+(t-20.1)*.0006:.02+(cl(t-18,0,9))*.0006;$('ctl').children[1].firstChild.style.width=(mix(.02,.072,P(t,20.1,.3,io))*100+(t-18)*.06).toFixed(2)+'%';
    const sec=cut?223+Math.min(t,hold)-20.1+Math.max(0,t-22):134+Math.max(0,t-18);$('now').textContent=Math.floor(sec/60)+':'+String(Math.floor(sec%60)).padStart(2,'0');
    put($('su1'),0,0,1,0,t>18.5&&t<20.05?1:0);put($('su2'),0,0,1,0,t>20.6&&t<22.4?1:0);
    const sk=P(t,19.25,.35,back)*(1-.12*Math.exp(-(((t-20)/.05)**2)));put($('skip'),(1-P(t,19.25,.4))*120,0,sk,0,t<19.25?0:1-P(t,20.08,.12));
    const to=P(t,21.6,.35,back);const tw=$('toast').offsetWidth;put($('toast'),-tw/2,(1-to)*50,.7+.3*to,0,t<21.6?0:1-P(t,22.35,.12));
    // the picture becomes a cover and drops to its place
    const z=P(t,22.5,.5,io);if(z>0){const [sx,ss]=slot(5),s=mix(1,300*ss/1080,z),tx=mix(W/2,sx+100,z),ty=mix(H/2,H-110-150*ss,z);$('s4').style.transform=`translate(${tx-W/2}px,${ty-H/2}px) scale(${s})`;$('s4').style.clipPath=`inset(0 ${600*z}px round ${40*z}px)`;put($('cardc'),600,0,1,0,P(t,22.72,.22,x=>x))}else{$('s4').style.transform='none';put($('cardc'),600,0,1,0,0)}
    $('s4').style.zIndex=t>22.4?5:0;
  }
  $('wipe').style.display=!T&&t>16.2&&t<17.9?'block':'none';
  const pan=P(t,28.45,.55,io);
  if(!T&&on(5,22.4,film>=39.1?0:29.02)){
    $('s5').style.transform=`translateY(${P(film,38.45,.6,io)*H}px)`;rise($('h1'),t,23.05);$('h1').style.top='90px';const fp=P(t,25.75,.6);put($('from'),0,(1-fp)*40,1,0,fp);
    for(let k=0;k<8;k++){const [x,s]=slot(k),n=order.indexOf(k),a=k==5?23:23.5+n*.25,fall=k==5?1:cl((t-a+.24)/.24),u=t-a,q=u<0?0:Math.exp(-u*9)*Math.sin(u*26),hopp=Math.max(0,Math.sin(cl((t-27-k*.07)/.38)*Math.PI))*54;
      put($('bk'+k),x+(1-fall)*70,H-110-300-(1-inn(fall))*1050-hopp,s,(1-fall)*(k%2?24:-24)+q*3,k==5?(t>=23?1:0):fall>0?1:0);$('bk'+k).style.transform+=` scaleY(${(1-Math.max(0,q)*.13).toFixed(4)})`;
      if(film>=38.45&&[0,1,3,4,5].includes(k))$('bk'+k).style.visibility='hidden';
      const g=$('bk'+k).querySelector('q');if(g){const p=P(t,25.5+k*.125,.35,back);g.style.transform=`translateX(-50%) scale(${p})`}}
  }
  $('s11').style.display=!T&&film>=38.45&&film<43.05?'block':'none';
  if(!T&&film>=38.45&&film<43.05){const f=film,z=P(f,38.45,.6,io),mv=P(f,41,.42,io),from=k=>{const [x,s]=slot(k);return [x+100-100*s,H-110-300*s,s]};
    $('s11').style.transform=`translateX(${-pan*W}px)`;$('lbg').style.transform=`translateY(${(z-1)*H}px)`;
    rise($('m1'),f,38.95);rise($('m2'),f,40);$('m1').style.top='62px';$('m2').style.top='205px';
    document.querySelectorAll('.lday').forEach((e,n)=>{e.style.left=36+n*235.5+'px';e.style.boxShadow=n?'none':'inset 0 0 0 4px #C7F24A';if(!n)e.style.color='#C7F24A'});
    [4,0,1,3].forEach((q,k)=>{const [x,y,s]=from(q),ty=574+k*138-mv*138,p=P(f,38.45+k*.05,.6,io),hid=k==0?1-P(f,41,.2):k==3?P(f,41.1,.3):1,c=$('lc'+k);c.style.transform=`translate(${mix(x,1246,p)}px,${mix(y,ty,p)-Math.sin(p*Math.PI)*90}px) scale(${mix(s,.42,p)})`;c.style.opacity=k==3&&f<41?1-P(f,38.8,.2):hid;
      put($('lr'+k),0,ty,1,0,P(f,38.98+k*.07,.25)*hid)});
    const [x,y,s]=from(5),p=P(f,38.45,.62,io),go=P(f,40.5,.5,inn),e=$('lt').style,c=$('cmp').getBoundingClientRect(),w=mix(200*s,1040,p),h=mix(300*s,470,p),L0=mix(x,146,p),T0=mix(y,506,p);
    e.width=w+'px';e.height=h+'px';e.left=L0+'px';e.top=T0+'px';e.borderRadius=mix(12,34,p)+'px';
    const dx=(c.x+c.width/2-(L0+w/2))*go,dy=(c.y+c.height/2-(T0+h/2))*go;e.transform=`translate(${dx}px,${dy}px) rotate(${-6*go}deg) scale(${1-.95*go})`;e.visibility=f>=41?'hidden':'visible';
    $('lt').firstChild.style.top=mix(0,-68,p)+'%';$('ltc').style.opacity=1-P(f,38.7,.25);$('lt').children[2].style.opacity=P(f,38.98,.2);$('lpr').style.width=mix(91,100,P(f,39.15,.75,io))+'%';
    const tk=P(f,39.96,.35,back);$('ltk').style.transform=`scale(${f<39.96?0:tk})`;
    const n=P(f,41,.35,back);put($('lo'),0,0,.88+.12*n,0,f<41?0:cl((f-41)/.1));if(f<39.05)$('lo').style.visibility='hidden';
    const hit=f<41?0:1,cs=$('cmp').style;cs.background=hit?'#5FE3B5':'none';cs.color=hit?'#0B0C0F':'';cs.transform=`scale(${1+.22*Math.exp(-(f-41)*7)*hit})`;$('cnt').firstChild.style.transform=`translateY(${-50*P(f,41.02,.3)}%)`;
  }
  if(!T&&on(6,28.4,film>=49.05?0:35.05)){
    $('s6').style.transform=`translateX(${(1-pan)*W}px)`;rise($('n1'),t,29.05);rise($('n2'),t,32.55);$('n1').style.top='70px';$('n2').style.top='215px';
    const stop=P(t,31.4,.6,x=>1-(1-x)**2),dist=t<31.4?t:31.4+.3*stop,j=1-stop,bump=(Math.abs(Math.sin(t*6.3))*9+Math.sin(t*23)*2.4)*j;put($('slab'),110,560-bump,1,-7+Math.sin(t*6.3)*1.1*j);
    for(let k=0;k<6;k++)put($('dash'+k),((k*420-dist*1500)%2520+2520)%2520-300,0,1,0,.28*(1-P(t,32.6,.3)));
    const x=-100+(t-29)*20;bays('6',x);bays('6b',x);$('slab').lastChild.style.opacity=P(t,32,.35)*.86;$('tv').lastChild.style.opacity=mix(.95,0,P(t,32.55,.3));
    const h=P(t,32.05,.5,io);put($('hop'),mix(410,1290,h),mix(690,690,h)-Math.sin(h*Math.PI)*430,1,0,t>32&&t<32.58?1:0);
    const c=P(t,32.8,.4,back);put($('cont'),0,0,c,0,t<32.8?0:1);$('cont').style.transformOrigin='0 50%';const s=P(t,32.55,.5,back);$('tv').style.transform=`scale(${t<32.5?1:mix(.97,1,s)})`;
  }
  $('s12').style.display=!T&&film>=48.4&&film<53.05?'block':'none';
  if(!T&&film>=48.4&&film<53.05){const f=film,S=$('s12'),turn=[0,1,2,4,3],at=[49,49.5,50,51,51.5];
    S.style.clipPath=f<49.02?`inset(${(1-P(f,48.4,.55,io))*100}% 0 0 0)`:'none';rise($('o1'),f,48.9);rise($('o2'),f,50);$('o1').style.top='80px';$('o2').style.top='225px';
    let n=0;while(n<4&&f>=at[n+1])n++;const p=n?P(f,at[n]-.02,.34):1,v=turn.map(()=>0);v[turn[n]]=p;if(n)v[turn[n-1]]=1-p;let x=110;
    S.querySelectorAll('.fm-d').forEach((e,k)=>{const w=162+818*v[k],up=P(f,48.5+k*.07,.6,back);e.style.width=w+'px';e.style.transform=`translate(${x}px,${(1-up)*760}px)`;x+=w+18;
      const o=cl((v[k]-.25)/.4);e.firstChild.style.opacity=o;e.firstChild.style.visibility=o?'visible':'hidden';e.lastChild.style.opacity=1-cl(v[k]/.3);
      e.querySelector('.fm-o>.av').style.transform=`scale(${.6+.4*v[k]}) rotate(${-14*(1-v[k])+Math.sin(f*6.283)*2.5}deg)`;e.querySelector('.ph').style.transform=`translateY(${(1-v[k])*160-b*4}px)`;
      e.querySelector('.fm-c .av').style.transform=`translateY(${-b*7*(k%2?1:.4)}px)`});
  }
  $('s13').style.display=!T&&film>=52.5&&film<57.05?'block':'none';
  if(!T&&film>=52.5&&film<57.05){const f=film,S=$('s13'),z=P(f,52.5,.45,io),dv=['.pho','.lap','.tv'].map(q=>S.querySelector(q));
    // Kai's door is this colour already: it grows until it is the room
    S.style.clipPath=z<1?`inset(${mix(430,0,z)}px ${mix(290,0,z)}px 0 ${mix(650,0,z)}px round ${mix(52,0,z)}px)`:'none';
    S.style.opacity=cl((f-52.48)/.1);
    rise($('v1'),f,52.95);rise($('v2'),f,54);$('v1').style.top='80px';$('v2').style.top='225px';
    dv.forEach((e,k)=>{const u=P(f,52.62+k*.08,.6,back);e.style.transform=`translateY(${(1-u)*760}px)`;if(k)e.nextSibling.style.transform=e.style.transform;
      const a=k?53.62+k*.06:53,c=e.querySelector('.sy-n .cv'),q=P(f,a,.3,back);c.style.transform=k?`scale(${f<a?0:.8+.2*q})`:`translateY(${(1-P(f,52.86,.16,inn))*-130}%)`;c.style.opacity=f<(k?a:52.86)?0:1;
      const s=54+k*.12,w=P(f,s,.35,x=>1-(1-x)**2);e.querySelector('.sy-b i').style.clipPath=f<s?'circle(0 at 50% 50%)':`circle(${w*120}% at 50% 50%)`;e.querySelector('.sy-b').style.transform=`scale(${f<s?1:1+.35*Math.exp(-(f-s)*8)*Math.cos((f-s)*16)})`;
      const m=55+k*.12,r=P(f,m-.06,.36,back);e.querySelector('.sy-x').style.transform=`translateY(${(1-r)*180}%)`});
    [1,2].forEach(k=>{const e=$('syf'+(k-1)),A=dv[0].querySelector('.sy-n').getBoundingClientRect(),B=dv[k].querySelector('.sy-n').getBoundingClientRect(),q=P(f,53.2+k*.04,.42,io),w=mix(A.width,B.width,q)/200;e.style.transform=`translate(${mix(A.x,B.x,q)}px,${mix(A.y,B.y,q)-Math.sin(q*Math.PI)*190}px) scale(${w*(1+.25*Math.sin(q*Math.PI))})`;e.style.display=f>=53.2+k*.04&&f<53.62+k*.06?'block':'none'});
    const g=P(f,55.95,.4,inn),pl=dv[2].querySelector('.sy-b').getBoundingClientRect();$('syp').style.display=f<55.95?'none':'block';$('syp').style.clipPath=ring(g*1150,pl.x+pl.width/2-830,pl.y+pl.height/2-440);bays('8',-100+((Math.max(f,55.95)-22-29)*20)%310);
  }
  if(!T&&on(7,34.4,41.5)){
    const z=P(t,34.4,.6,io);$('s7').style.transform=z<1?`translate(${mix(830,0,z)}px,${mix(440,0,z)}px) scale(${mix(.5,1,z)})`:'none';$('s7').style.transformOrigin='0 0';
    const u=Math.min(t,39.5);bays('7',-100+((u-29)*20)%310);$('dim').style.opacity=P(t,35,.5);
    rise($('f1'),t,35.1);rise($('f2'),t,36.1);$('f1').style.top='90px';$('f2').style.top='235px';
    for(let k=0;k<8;k++){const a=35.25+k*.25,p=P(t,a,.55,back),bob=t<39.5?Math.abs(Math.sin((t-35)*Math.PI*2+0))*16*(k%2?1:.5):0;put($('seat'+k),82+k*224,mix(1120,800,p)-bob,1,t<39.5?Math.sin(t*3.14+k)*2.2:0,t<a?0:1)}
    [[1,37.5,39.3],[3,38.25,39.45],[6,39.05,99]].forEach(([k,a,z])=>{const q=$('seat'+k).querySelector('q'),p=P(t,a,.35,back);q.style.transformOrigin=k==6?'100% 100%':'0 100%';q.style.transform=`scale(${p})`;q.style.opacity=t<a?0:1-P(t,z,.15)});
    const p=P(t,39.5,.3,back);put($('pz'),850,430,p,0,t<39.5?0:1);
  }
  if(on(8,40.72,99)){
    const r=P(t,40.72,.34,inn)*2300;$('s8').style.clipPath=t<41.1?`circle(${r}px at ${W/2}px ${H/2}px)`:'none';
    rise($('e1'),t,41,42.35);rise($('e2'),t,41.5,42.4);$('e1').style.top=(T?700:230)+'px';$('e2').style.top=(T?920:530)+'px';
    const [a,m]=document.querySelectorAll('.lm path');const p1=P(t,42.45,.6),p2=P(t,42.57,.6);a.style.transform=`translateX(${(1-p1)*-2600}px)`;m.style.transform=`translateX(${(1-p2)*-3400}px)`;
    const l=P(t,42.8,.55);$('lw').style.transform=`translateY(${(1-l)*110}px)`;$('lw').style.opacity=cl((t-42.8)/.15);$('logo').style.visibility=t<42.45?'hidden':'visible';$('l2').style.transform=`rotate(${wig(t,43.5)}deg)`;$('l2').style.transformOrigin='10% 90%';
    const u=P(t,43,.45,back),uw=$('url').offsetWidth;put($('url'),-uw/2,0,.6+.4*u,0,t<43?0:1);const o=P(t,43.25,.5);put($('on'),0,(1-o)*30,1,0,o);
  }
}
window.LEN=LEN;seek(0);
