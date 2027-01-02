#!/usr/bin/env python3
"""Makes site/public/index.html and 404.html, and the fonts with only the letters the page uses.
python3 site/make/build.py [address]   (needs fonttools and brotli: pip install fonttools brotli)"""
import base64,hashlib,html,os,re,sys
os.chdir(os.path.dirname(os.path.abspath(__file__)))
from page import BODY
from art import mark
from fontTools import subset
SITE=(sys.argv[1] if len(sys.argv)>1 else 'https://streamlah.pages.dev').rstrip('/')
P='../public/'; F='../../shared/src/commonMain/composeResources/font/'
letters=set(html.unescape(re.sub(r'<[^>]+>',' ',BODY)))|{chr(c) for c in range(32,127)}|set('’“”–…·')
face=''
for name,weight,file in(('SL',800,'display_bold'),('SB',400,'body_400'),('SB',600,'body_600'),('Lit',400,'literata_400')):
    o=subset.Options(flavor='woff2',layout_features=['kern','liga','mark','mkmk','ccmp','calt','tnum']); f=subset.load_font(F+file+'.ttf',o)
    s=subset.Subsetter(o); s.populate(text=''.join(letters)); s.subset(f); subset.save_font(f,P+f'fonts/{file}.woff2',o)
    v=hashlib.sha256(open(P+f'fonts/{file}.woff2','rb').read()).hexdigest()[:8]
    face+=f"@font-face{{font-family:{name};font-weight:{weight};font-display:swap;src:url(/fonts/{file}.woff2?{v}) format('woff2')}}"
css=face+open('page.css').read()+open('live.css').read()
css=re.sub(r'/\*.*?\*/','',css,flags=re.S).replace('\n','')
js=open('head.js').read().strip()
ver=hashlib.sha256(open(P+'site.js','rb').read()).hexdigest()[:8]
T='Streamlah: one app for everything you watch, read and listen to'
D='Films, shows, anime, manga, novels, live TV and music in one free app, for Android, TV, iPhone, Mac, Windows and Linux. No ads, no account.'
def head(t,index=True):
    pre=''.join(re.findall(r'url\((/fonts/(?:display_bold|body_400|body_600)[^)]*)\)',face) and [f'<link rel="preload" as="font" type="font/woff2" crossorigin href="{u}">' for u in re.findall(r'url\((/fonts/(?:display_bold|body_400|body_600)[^)]*)\)',face)])
    og=f'<link rel="canonical" href="{SITE}/"><meta property="og:type" content="website"><meta property="og:url" content="{SITE}/"><meta property="og:title" content="{T}"><meta property="og:description" content="{D}"><meta property="og:image" content="{SITE}/og.jpg"><meta property="og:image:width" content="1200"><meta property="og:image:height" content="630"><meta name="twitter:card" content="summary_large_image">' if index else '<meta name="robots" content="noindex">'
    return f'<!doctype html><html lang="en"><head><meta charset="utf-8"><title>{t}</title><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="description" content="{D}"><meta name="theme-color" content="#C7F24A"><link rel="icon" href="/icon.svg" type="image/svg+xml"><link rel="apple-touch-icon" href="/icon-180.png">{og}{pre}<script>{js}</script><style>{css}</style></head><body>'
body=re.sub(r'>\s*\n\s*<','><',BODY)
open(P+'index.html','w').write(head(T)+body+f'<script src="/site.js?{ver}" type="module"></script></body></html>\n')
open(P+'404.html','w').write(head('Not here, lah. · Streamlah',False)+'<main class="lost"><h1>Not here, <i>lah.</i></h1><p>That page doesn’t exist.</p><a class="btn" href="/">Go to Streamlah</a></main></body></html>\n')
sha=base64.b64encode(hashlib.sha256(js.encode()).digest()).decode()
open(P+'_headers','w').write(f"""/*
  Content-Security-Policy: default-src 'none'; script-src 'self' 'sha256-{sha}'; style-src 'unsafe-inline'; img-src 'self'; media-src 'self'; connect-src 'self'; font-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'
  X-Content-Type-Options: nosniff
  Referrer-Policy: no-referrer
  Permissions-Policy: camera=(), microphone=(), geolocation=()
/fonts/*
  Cache-Control: public, max-age=31536000, immutable
/img/*
  Cache-Control: public, max-age=604800
""")
open(P+'_routes.json','w').write('{"version":1,"include":["/film.mp4","/count"],"exclude":[]}\n')
open(P+'robots.txt','w').write('User-agent: *\nAllow: /\n')
if not os.path.exists(P+'film.mp4'): print('No film: site/film/make.sh makes it (git-ignored); don\'t deploy without it')
print('index.html',os.path.getsize(P+'index.html'),'for',SITE)
