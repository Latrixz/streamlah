// What Vega's providers are written against (their providerContext: axios, cheerio, Crypto, commonHeaders, getBaseUrl,
// openWebView, getCookies, kvStore), over nuvio.js's fetch, CryptoJS, URL and timers. Bundled by build.sh into
// files/vega.js; run before a provider's module (globalThis.__vega_mod), then __vega_call. A provider's calls and what
// they answer are as Vega's own (github.com/vega-org/vega-app, src/lib/providers/types.ts); this is written anew.

import * as cheerio from 'cheerio';

const G = globalThis;
function bridge(channel, payload) { return G.sendMessage(channel, JSON.stringify(payload === undefined ? {} : payload)); }
const NAME = String(G.__VEGA_NAME__ || '');
const AGENT = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';
const HEADERS = G.__VEGA_HEADERS__ && typeof G.__VEGA_HEADERS__ === 'object' ? G.__VEGA_HEADERS__ : {
  'User-Agent': AGENT,
  Accept: 'text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8',
  'Accept-Language': 'en-US,en;q=0.9',
};

// ---------------------------------------------------------------- waiting for the app
function settle(channel, payload) {
  const id = 'v' + (++G.__nuvio_seq);
  return new Promise(function (resolve, reject) {
    G.__nuvio_pending[id] = { resolve: function (t) { resolve(t); }, reject: function (e) { reject(new Error(String(e))); } };
    G.sendMessage(channel, JSON.stringify(Object.assign({ id: id }, payload)));
  });
}

// ---------------------------------------------------------------- axios, as far as providers use it
function lower(h) {
  const out = {};
  Object.keys(h || {}).forEach(k => { out[String(k).toLowerCase()] = h[k]; });
  Object.defineProperty(out, 'get', { enumerable: false, value: function (n) { return this[String(n).toLowerCase()]; } });
  Object.defineProperty(out, 'has', { enumerable: false, value: function (n) { return this[String(n).toLowerCase()] !== undefined; } });
  return out;
}
function headerOf(h, name) {
  const k = Object.keys(h || {}).find(x => x.toLowerCase() === name.toLowerCase());
  return k === undefined ? undefined : h[k];
}
function query(params) {
  if (!params) return '';
  if (typeof params === 'string') return params;
  if (params instanceof G.URLSearchParams) return params.toString();
  const parts = [];
  Object.keys(params).forEach(k => {
    const v = params[k];
    if (v === undefined || v === null) return;
    (Array.isArray(v) ? v : [v]).forEach(x => parts.push(encodeURIComponent(k) + '=' + encodeURIComponent(typeof x === 'object' ? JSON.stringify(x) : String(x))));
  });
  return parts.join('&');
}
function joined(base, url) {
  const u = String(url || '');
  if (!base || /^[a-z][a-z0-9+.-]*:/i.test(u)) return u;
  return String(base).replace(/\/+$/, '') + '/' + u.replace(/^\/+/, '');
}
function bodyOf(headers, data) {
  if (data === undefined || data === null) return undefined;
  if (typeof data === 'string') return data;
  if (data instanceof G.URLSearchParams) {
    if (headerOf(headers, 'content-type') === undefined) headers['Content-Type'] = 'application/x-www-form-urlencoded;charset=utf-8';
    return data.toString();
  }
  if (G.FormData && data instanceof G.FormData) {
    // Sent as a plain form where the provider says it is one, else in parts.
    if (String(headerOf(headers, 'content-type') || '').indexOf('application/x-www-form-urlencoded') === -1) return data;
    return Array.from(data.entries()).map(p => encodeURIComponent(p[0]) + '=' + encodeURIComponent(String(p[1]))).join('&');
  }
  if (data instanceof Uint8Array || data instanceof ArrayBuffer) return data;
  if (typeof data === 'object') {
    const type = String(headerOf(headers, 'content-type') || '');
    if (type.indexOf('application/x-www-form-urlencoded') !== -1) return query(data);
    if (!type) headers['Content-Type'] = 'application/json';
    return JSON.stringify(data);
  }
  return String(data);
}
function failure(message, config, response, code) {
  const e = new Error(message);
  e.config = config; e.isAxiosError = true; e.code = code;
  if (response) { e.response = response; e.status = response.status; e.request = response.request; }
  e.toJSON = function () { return { message: e.message, code: e.code, status: e.status }; };
  return e;
}
function timed(promise, ms, config) {
  if (!ms || ms <= 0) return promise;
  return new Promise(function (resolve, reject) {
    let done = false;
    const t = setTimeout(function () { if (!done) { done = true; reject(failure('timeout of ' + ms + 'ms exceeded', config, null, 'ECONNABORTED')); } }, ms);
    promise.then(function (v) { if (!done) { done = true; clearTimeout(t); resolve(v); } }, function (e) { if (!done) { done = true; clearTimeout(t); reject(e); } });
  });
}
async function send(config) {
  const method = String(config.method || 'get').toUpperCase();
  let url = joined(config.baseURL, config.url);
  const q = query(config.params);
  if (q) url += (url.indexOf('?') === -1 ? '?' : '&') + q;
  const h = {};
  const given = Object.assign({}, config.headers || {});
  Object.keys(given).forEach(k => {
    const v = given[k];
    if (v === undefined || v === null || v === false) return;
    if (typeof v === 'object') return; // axios's per-method header groups
    h[k] = String(v);
  });
  if (headerOf(h, 'user-agent') === undefined) h['User-Agent'] = AGENT;
  const body = method === 'GET' || method === 'HEAD' ? undefined : bodyOf(h, config.data);
  const manual = config.maxRedirects === 0;
  const res = await G.fetch(url, { method, headers: h, body, redirect: manual ? 'manual' : 'follow' });
  if (res._networkError) throw failure(String(res._networkError), config, null, 'ERR_NETWORK');
  const type = config.responseType || 'json';
  let data;
  if (method === 'HEAD') data = '';
  else if (type === 'arraybuffer') data = await res.arrayBuffer();
  else {
    const text = await res.text();
    data = text;
    if (type === 'json') { const t = text.trim(); if (t && (t[0] === '{' || t[0] === '[' || t === 'null' || t === 'true' || t === 'false' || /^-?\d/.test(t))) { try { data = JSON.parse(t); } catch (e) { data = text; } } }
  }
  const out = {};
  res.headers.forEach((v, k) => { out[String(k).toLowerCase()] = v; });
  const finalUrl = res.url || url;
  const response = {
    data, status: res.status, statusText: res.statusText || '', headers: lower(out), config,
    request: { responseURL: finalUrl, res: { responseUrl: finalUrl }, _redirectable: { _currentUrl: finalUrl }, path: finalUrl.replace(/^[a-z]+:\/\/[^/]+/i, '') },
  };
  const ok = typeof config.validateStatus === 'function' ? config.validateStatus(res.status) : config.validateStatus === null || (res.status >= 200 && res.status < 300);
  if (!ok) throw failure('Request failed with status code ' + res.status, config, response, res.status >= 500 ? 'ERR_BAD_RESPONSE' : 'ERR_BAD_REQUEST');
  return response;
}
function makeAxios(defaults) {
  const own = { headers: {}, timeout: 0 };
  Object.assign(own, defaults || {});
  const before = [], after = [];
  function uses(list) {
    return { use: function (ok, bad) { list.push({ ok, bad }); return list.length - 1; }, eject: function (i) { list[i] = null; }, clear: function () { list.length = 0; } };
  }
  async function request(a, b) {
    let config = typeof a === 'string' ? Object.assign({}, b || {}, { url: a }) : Object.assign({}, a || {});
    const common = own.headers && own.headers.common ? own.headers.common : {};
    config = Object.assign({}, own, config, { headers: Object.assign({}, common, own.headers || {}, config.headers || {}) });
    for (const i of before) if (i && i.ok) config = (await i.ok(config)) || config;
    let p = timed(send(config), Number(config.timeout) || 0, config);
    for (const i of after) if (i) p = p.then(i.ok || (x => x), i.bad || (e => { throw e; }));
    return p;
  }
  const ax = function (a, b) { return request(a, b); };
  ax.request = request;
  ['get', 'delete', 'head', 'options'].forEach(m => { ax[m] = (url, config) => request(Object.assign({}, config || {}, { url, method: m })); });
  ['post', 'put', 'patch'].forEach(m => { ax[m] = (url, data, config) => request(Object.assign({}, config || {}, { url, data, method: m })); });
  ax.defaults = own;
  ax.interceptors = { request: uses(before), response: uses(after) };
  ax.create = d => makeAxios(Object.assign({}, own, d || {}, { headers: Object.assign({}, own.headers || {}, (d && d.headers) || {}) }));
  ax.isAxiosError = e => !!(e && e.isAxiosError);
  ax.isCancel = () => false;
  ax.CancelToken = { source: () => ({ token: {}, cancel: () => {} }) };
  ax.all = Promise.all.bind(Promise);
  ax.spread = fn => arr => fn.apply(null, arr);
  ax.AxiosHeaders = Object;
  return ax;
}
const axios = makeAxios();

// ---------------------------------------------------------------- expo-crypto, over CryptoJS
function digest(algorithm, data, options) {
  const C = G.CryptoJS;
  const fn = { 'SHA-1': C.SHA1, 'SHA-256': C.SHA256, 'SHA-384': C.SHA384, 'SHA-512': C.SHA512, MD5: C.MD5 }[String(algorithm).toUpperCase().replace(/^SHA(\d)/, 'SHA-$1')] || C.SHA256;
  const h = fn(String(data));
  return options && options.encoding === 'base64' ? h.toString(C.enc.Base64) : h.toString(C.enc.Hex);
}
function randomBytes(n) { const a = new Uint8Array(Math.max(0, Number(n) || 0)); G.crypto.getRandomValues(a); return a; }
const Crypto = Object.freeze({
  CryptoDigestAlgorithm: Object.freeze({ SHA1: 'SHA-1', SHA256: 'SHA-256', SHA384: 'SHA-384', SHA512: 'SHA-512', MD5: 'MD5' }),
  CryptoEncoding: Object.freeze({ HEX: 'hex', BASE64: 'base64' }),
  digestStringAsync: async (algorithm, data, options) => digest(algorithm, data, options),
  digestString: (algorithm, data, options) => digest(algorithm, data, options),
  getRandomBytesAsync: async n => randomBytes(n),
  getRandomBytes: n => randomBytes(n),
  getRandomValues: a => G.crypto.getRandomValues(a),
  randomUUID: () => {
    const b = randomBytes(16); b[6] = (b[6] & 0x0f) | 0x40; b[8] = (b[8] & 0x3f) | 0x80;
    const x = Array.from(b, v => v.toString(16).padStart(2, '0')).join('');
    return x.slice(0, 8) + '-' + x.slice(8, 12) + '-' + x.slice(12, 16) + '-' + x.slice(16, 20) + '-' + x.slice(20);
  },
});

// ---------------------------------------------------------------- what a provider keeps (its settings among it)
const kept = G.__VEGA_STORE__ || {};
function has(key) { return Object.prototype.hasOwnProperty.call(kept, key); }
function read(key) { if (!has(key)) return undefined; try { return JSON.parse(kept[key]); } catch (e) { return kept[key]; } }
function keep(key, value) {
  const text = value === undefined || value === null ? null : JSON.stringify(value);
  if (text === null) delete kept[key]; else kept[key] = text;
  try { bridge('sky_pref', { key: String(key), value: text }); } catch (e) {}
}
const kvStore = Object.freeze({
  get: async key => read(String(key)),
  set: async (key, value) => { keep(String(key), value); },
  delete: async key => { const was = has(String(key)); keep(String(key), null); return was; },
  keys: async () => Object.keys(kept),
  clear: async () => { Object.keys(kept).forEach(k => keep(k, null)); },
});

// ---------------------------------------------------------------- a site's check, cleared in the app's browser
async function openWebView(url, options) {
  let got = null;
  try { got = await settle('nuvio_cf_solve', { url: String(url) }); } catch (e) { got = null; }
  if (!got) throw new Error('streamlah:webview');
  const cookie = String(got.Cookie || got.cookie || '');
  const cookies = {};
  cookie.split(';').forEach(p => { const i = p.indexOf('='); if (i > 0) cookies[p.slice(0, i).trim()] = p.slice(i + 1).trim(); });
  const userAgent = got['User-Agent'] || got['user-agent'] || AGENT;
  // Vega gives the page as it was once through (data); the app's browser gives only what lets one through, so it is asked for with that.
  let html = '';
  try {
    const res = await G.fetch(String(url), { headers: Object.assign({}, (options && options.headers) || {}, { 'User-Agent': userAgent, Cookie: cookie }) });
    if (res.ok) html = await res.text();
  } catch (e) {}
  return { success: true, url: String(url), data: html, html, cookie, cookies: cookie, cookieMap: cookies, userAgent };
}

// The pages a provider read in this call: what a title is called in full is looked up in them ([whole]).
const pages = [];
const reading = Object.assign({}, cheerio, { load: (...a) => { const $ = cheerio.load(...a); if (pages.length < 4) pages.push($); return $; } });

const providerContext = Object.freeze({
  axios, cheerio: reading, Crypto, commonHeaders: HEADERS,
  getBaseUrl: async () => '',
  openWebView,
  getCookies: async () => ({}),
  kvStore,
});
G.providerGlobal = G.__VEGA_STATE__ || {};

// ---------------------------------------------------------------- the calls the app makes
function text(x) { return x === undefined || x === null ? null : String(x); }
function mod(name) {
  const m = G.__vega_mod && G.__vega_mod[name];
  if (!m) throw new Error('streamlah:missing:' + name);
  return m;
}
function args(more) { return Object.assign({ providerValue: NAME, signal: new G.AbortController().signal, providerContext }, more); }
async function listOf(x) {
  const v = typeof x === 'function' ? await x({ signal: new G.AbortController().signal, providerContext }) : x;
  return (Array.isArray(v) ? v : []).filter(c => c && c.title != null && c.filter != null).map(c => ({ title: String(c.title), filter: String(c.filter) }));
}
// ---------------------------------------------------------------- a title's name in full
// Providers cut the names of a page's titles short ("Tantara (2026)") where the site has them whole ("Tantara (2026) Season 1 (P.1 - P.3)
// NetFlix : Dual-Audio (Hindi-Korean)…"): the same link's own words in the page, beginning with the name given.
function letters(x) { return String(x).toLowerCase().replace(/&/g, 'and').replace(/[^\p{L}\p{N}]+/gu, ''); }
function neat(x) { return String(x || '').replace(/\s+/g, ' ').trim().replace(/^download\s+/i, ''); }
function path(link) { return String(link).trim().replace(/^(?:https?:)?\/\/[^/]+/i, '').replace(/#.*$/, '').replace(/^\/+|\/+$/g, ''); }
function longer(name, said) {
  const short = letters(neat(name));
  let best = null;
  for (const s of said) {
    const n = neat(s);
    if (short && n.length <= 300 && letters(n).length > short.length + 2 && letters(n).startsWith(short) && (!best || n.length > best.length)) best = n;
  }
  return best;
}
function whole(list) {
  const said = {};
  list.forEach(p => { said[path(p.link)] = []; });
  for (const $ of pages) try {
    $('a[href]').each((i, a) => {
      const to = said[path($(a).attr('href'))];
      if (!to || to.length > 24) return;
      to.push($(a).attr('title'), $(a).attr('aria-label'));
      $(a).find('img[alt]').each((j, x) => { to.push($(x).attr('alt')); });
      $(a).find('[class*="title"],h1,h2,h3,h4').each((j, x) => { to.push($(x).text()); });
      if (!$(a).children().length) to.push($(a).text());
    });
  } catch (e) {}
  return list.map(p => { const full = longer(p.title, said[path(p.link)]); return full ? Object.assign(p, { full }) : p; });
}
function posts(got) {
  const seen = {};
  return whole((Array.isArray(got) ? got : []).filter(p => p && p.link && p.title && !seen[p.link] && (seen[p.link] = true))
    .map(p => ({ title: String(p.title), link: String(p.link), image: text(p.image), tag: text(p.tag || p.cornerTag) })));
}
// Vega's settings as the settings screen draws a Mihon extension's.
function settingsOf(schema) {
  return (Array.isArray(schema) ? schema : []).filter(s => s && s.key).map(s => {
    const v = has(s.key) ? read(s.key) : s.defaultValue;
    const options = (Array.isArray(s.options) ? s.options : []).map(o => (o && typeof o === 'object' ? o : { label: String(o), value: String(o) }));
    const entries = options.map(o => String(o.label != null ? o.label : o.value)), values = options.map(o => String(o.value));
    const summary = text(s.description);
    switch (String(s.type)) {
      case 'toggle': case 'switch': case 'boolean': return { key: s.key, type: 'switch', title: text(s.label) || s.key, summary, value: !!v };
      case 'select': return { key: s.key, type: 'list', title: text(s.label) || s.key, summary, value: v == null ? null : String(v), entries, values };
      case 'multiselect': return { key: s.key, type: 'multi', title: text(s.label) || s.key, summary, value: (Array.isArray(v) ? v : []).map(String), entries, values };
      default: return { key: s.key, type: 'text', title: text(s.label) || s.key, summary, message: summary, value: v == null ? '' : String(v) };
    }
  });
}
async function schema() {
  const m = G.__vega_mod && G.__vega_mod.settings;
  if (!m || typeof m.getSettingsSchema !== 'function') return [];
  return await m.getSettingsSchema({ providerContext });
}
// A setting given back as its schema says it is: a number stays one, a list stays a list.
function typed(s, value) {
  if (value === null || value === undefined) return null;
  if (s && String(s.type) === 'multiselect') return (Array.isArray(value) ? value : [value]).map(x => { const o = (s.options || []).find(o => o && String(o.value) === String(x)); return o ? o.value : x; });
  if (s && String(s.type) === 'select') { const o = (s.options || []).find(o => o && String(o.value) === String(value)); return o ? o.value : value; }
  if (s && typeof s.defaultValue === 'number') { const n = Number(value); return isNaN(n) ? value : n; }
  return value;
}
const calls = {
  async about() {
    const c = mod('catalog');
    const s = await schema().catch(() => []);
    return { catalog: await listOf(c.catalog), genres: await listOf(c.genres).catch(() => []), settings: s.length > 0, search: !!(G.__vega_mod.posts && G.__vega_mod.posts.getSearchPosts) };
  },
  async catalog() { const c = mod('catalog'); return { catalog: await listOf(c.catalog), genres: await listOf(c.genres).catch(() => []) }; },
  async posts(filter, page) { return posts(await mod('posts').getPosts(args({ filter: String(filter), page: Number(page) || 1 }))); },
  async search(q, page) {
    const m = mod('posts');
    if (typeof m.getSearchPosts !== 'function') return [];
    return posts(await m.getSearchPosts(args({ searchQuery: String(q), page: Number(page) || 1 })));
  },
  async meta(link) {
    const got = await mod('meta').getMeta(args({ link: String(link), provider: NAME }));
    if (!got || typeof got !== 'object' || !got.title) return got;
    const said = [];
    for (const $ of pages) try { $('h1').each((i, x) => { if (i < 6) said.push($(x).text()); }); said.push($('meta[property="og:title"]').attr('content')); } catch (e) {}
    const full = longer(got.title, said);
    return full ? Object.assign({}, got, { full }) : got;
  },
  async episodes(url) {
    const got = await mod('episodes').getEpisodes(args({ url: String(url) }));
    return (Array.isArray(got) ? got : []).filter(e => e && e.link).map(e => ({ title: text(e.title), link: String(e.link), image: text(e.image), description: text(e.description) }));
  },
  async stream(link, type) {
    const got = await mod('stream').getStream(args({ link: String(link), type: String(type || 'movie'), isDownload: false }));
    return (Array.isArray(got) ? got : []).filter(s => s && s.link).map(s => ({
      server: text(s.server), link: String(s.link), type: text(s.type), quality: text(s.quality), headers: s.headers && typeof s.headers === 'object' ? s.headers : null,
      drm: !!s.drm, subtitles: (Array.isArray(s.subtitles) ? s.subtitles : []).filter(t => t && t.uri).map(t => ({ title: text(t.title), language: text(t.language), type: text(t.type), uri: String(t.uri) })),
    }));
  },
  async settings() { return settingsOf(await schema()); },
  async setting(key, value) {
    const all = await schema();
    keep(String(key), typed(all.find(s => s && s.key === key), value));
    return settingsOf(all);
  },
};
G.__vega_call = function (name, list) {
  let done = false;
  const answer = v => { if (done) return; done = true; let state = {}; try { state = JSON.parse(JSON.stringify(G.providerGlobal || {})); } catch (e) {} bridge('sky_result', { value: v === undefined ? null : v, state }); };
  const fail = e => { if (done) return; done = true; bridge('sky_result', { error: String((e && (e.message || e)) || 'It failed') }); };
  try {
    const fn = calls[name];
    if (!fn) { fail('No such call: ' + name); return; }
    fn.apply(null, list || []).then(answer, fail);
  } catch (e) { fail(e); }
};
