// Streamlah's site: what the page does with a scroll, a pointer and a press. Without it, everything still shows and moves by CSS.
const $=(s,e=document)=>e.querySelector(s),$$=(s,e=document)=>[...e.querySelectorAll(s)];
const still=matchMedia('(prefers-reduced-motion:reduce)').matches;
const clamp=(v,a,b)=>Math.min(b,Math.max(a,v));

// Counted: a visit, a download pressed, the film opened and seen to its end, and where the visit came from, as one word. Nothing about who (functions/count.js).
const place=()=>{
  const said=new URLSearchParams(location.search).get('from');if(['discord','telegram','reddit','youtube','x','facebook','tiktok'].includes(said))return said;
  let h='';try{h=new URL(document.referrer).hostname}catch{}
  if(!h||h===location.hostname)return 'direct';
  const is=d=>h===d||h.endsWith('.'+d);
  for(const [name,...ds] of [['discord','discord.com','discordapp.com'],['telegram','t.me','telegram.org','org.telegram.messenger'],['reddit','reddit.com'],['github','github.com'],['youtube','youtube.com','youtu.be'],['x','x.com','twitter.com','t.co'],['facebook','facebook.com','instagram.com'],['tiktok','tiktok.com'],['search','bing.com','duckduckgo.com','yahoo.com','ecosia.org','search.brave.com','yandex.ru','yandex.com','baidu.com','naver.com']])if(ds.some(is))return name;
  return /(^|\.)google\.[a-z.]+$/.test(h)?'google':'other';
};
const from=place(),uncounted=navigator.globalPrivacyControl||navigator.doNotTrack==='1'||navigator.webdriver;
const count=what=>{if(!uncounted)try{navigator.sendBeacon('/count',JSON.stringify({what,from}))}catch{}};
try{if(!sessionStorage.counted){sessionStorage.counted=1;count('visit')}}catch{}
$$('[data-for]').forEach(a=>a.addEventListener('click',()=>count(a.dataset.for)));

// A part moves only while it is seen, and starts from its beginning the first time a good piece of it is.
const seen=new WeakSet,near=new IntersectionObserver(es=>es.forEach(e=>{
  const enough=e.intersectionRect.height>Math.min(innerHeight*.45,e.boundingClientRect.height*.45);
  if(enough)seen.add(e.target);
  e.target.classList.toggle('on',e.isIntersecting&&seen.has(e.target));
}),{threshold:[0,.1,.2,.3,.4,.5,.6]});
$$('.s').forEach(s=>near.observe(s));
$('.hero')?.classList.add('on');

// The switch: goes on by itself until someone presses it.
const watch=$('.watch'),scenes=$$('.sc'),keys=$$('.switch button'),says=$$('.says p');
let at=0,mine=false,since=0;
const show=n=>{at=n;since=0;[scenes,keys,says].forEach(l=>l.forEach((e,k)=>e.classList.toggle('cur',k===n)));
  keys.forEach((b,k)=>b.setAttribute('aria-pressed',k===n));$('.switch').style.setProperty('--c',n)};
keys.forEach((b,k)=>b.onclick=()=>{mine=true;show(k)});
show(0);
if(!still)setInterval(()=>{if(mine||document.hidden||!watch.classList.contains('on'))return;if(++since>=5)show((at+1)%scenes.length)},1000);

// The scroll: translates the manga page, and pushes the covers along.
const manga=$('.manga'),leaf=$('.leaf'),tiles=still?[]:$$('.tile').flatMap(t=>t.getAnimations());
let last=scrollY,push=0,rate=1,running=false;
const frame=()=>{
  const b=leaf.getBoundingClientRect();
  if(still)manga.style.setProperty('--p',1);
  else if(b.top<innerHeight&&b.bottom>0){const p=clamp((innerHeight*.8-b.top)/(innerHeight*.62),0,1);manga.style.setProperty('--p',p);manga.style.setProperty('--w',p>0&&p<1?1:0)}
  push=Math.max(push*.92,Math.min(7,Math.abs(scrollY-last)/8));last=scrollY;
  const want=push<.05?1:1+push;
  if(want!==rate){rate=want;tiles.forEach(a=>a.playbackRate=rate)}
  if(rate>1)requestAnimationFrame(frame);else running=false;
};
const wake=()=>{if(!running){running=true;requestAnimationFrame(frame)}};
addEventListener('scroll',wake,{passive:true});addEventListener('resize',wake);wake();

// The phone leans towards the pointer.
const hero=$('.hero'),tilt=$('.tilt');
if(!still&&matchMedia('(hover:hover)').matches){
  hero.onpointermove=e=>{tilt.style.setProperty('--ry',((e.clientX/innerWidth-.5)*14).toFixed(1)+'deg');tilt.style.setProperty('--rx',((.5-e.clientY/innerHeight)*9).toFixed(1)+'deg')};
  hero.onpointerleave=()=>{tilt.style.removeProperty('--rx');tilt.style.removeProperty('--ry')};
}

// The film opens over the page; it stops when closed. Without this, the link is the film itself.
const cinema=$('.cinema'),reel=$('video',cinema);
$('.film').onclick=e=>{if(!cinema.showModal)return;e.preventDefault();cinema.showModal();count('film');reel.currentTime=0;reel.play().catch(()=>{})};
$('.shut').onclick=()=>cinema.close();cinema.onclick=e=>{if(e.target===cinema)cinema.close()};
cinema.onclose=()=>reel.pause();reel.onended=()=>{count('film-end');cinema.close()};

// A room pressed paints its part of the page.
const rooms=$('.rooms');
$$('.try').forEach(b=>b.onclick=()=>{rooms.style.background=b.dataset.bg;rooms.style.color=b.dataset.tx;$('h2',rooms).style.color=b.dataset.ac});

// The download for this device stands out.
const ua=navigator.userAgent,touch=navigator.maxTouchPoints>1;
const me=/Android/.test(ua)?(/TV|AFT|BRAVIA|SHIELD/i.test(ua)?'tv':'android'):/iPhone|iPad/.test(ua)||(/Mac/.test(ua)&&touch)?'iphone':/Mac/.test(ua)?'mac':/Windows/.test(ua)?'windows':/Linux/.test(ua)?'linux':'';
const row=me&&$(`[data-for=${me}]`);
if(row){row.classList.add('mine');$('span',row).textContent='For this device';row.parentNode.prepend(row)}
// the picker: a press goes to that kind and stays there a while; its loop is 14 s, 2 for each
const cats=document.querySelector('.cats');let free;
cats.querySelectorAll('.k-tb button').forEach(b=>b.addEventListener('click',()=>{
  cats.classList.remove('held');clearTimeout(free);
  const to=ms=>{for(const a of cats.getAnimations({subtree:true}))if(/^k/.test(a.animationName||''))a.currentTime=14000+b.dataset.k*2000+ms};
  to(still?1000-7000:0);
  if(!still)free=setTimeout(()=>{to(1000);cats.classList.add('held');free=setTimeout(()=>cats.classList.remove('held'),7000)},1000);
}));

// The family: a door opens after another by itself until one is pressed.
const fam=$('.fm'),doors=$$('.fm-d');let open=0,kept=false,held=0;
const enter=n=>{open=n;held=0;doors.forEach((d,k)=>{d.classList.toggle('cur',k===n);d.setAttribute('aria-pressed',k===n)})};
doors.forEach((d,k)=>d.onclick=()=>{kept=true;enter(k)});enter(0);
if(!still)setInterval(()=>{if(kept||document.hidden||!fam.classList.contains('on'))return;if(++held>=3)enter((open+1)%doors.length)},1000);
