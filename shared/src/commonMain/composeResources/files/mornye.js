// StreamLah: what a Mornye extension (.sflx) is run over, after nuvio.js (URL, TextEncoder, CryptoJS): StreamLah's own
// writing of the calls Mornye documents, none of Mornye's code. Its requests are answered at once (fetch_now), and what it
// would download is given as the address it would download it from. No signed sessions, sign-ins, files or ffmpeg.
(function () {
  const G = globalThis;
  let kept = {}, session = null, found = null, list = null, half = false, brief = false, later = 0;
  const text = v => v === undefined || v === null ? '' : String(v);
  const plain = h => { const o = {}; Object.keys(h || {}).forEach(k => { if (h[k] !== undefined && h[k] !== null) o[k] = String(h[k]); }); return o; };
  const bodyOf = b => b === undefined || b === null ? null : typeof b === 'string' ? b : JSON.stringify(b);
  function ask(url, method, headers, body) {
    if (brief && half) return { error: 'Asked for anew' };
    headers = plain(headers);
    if (body !== null && typeof body === 'string' && !Object.keys(headers).some(k => k.toLowerCase() === 'content-type')) headers['Content-Type'] = 'application/json';
    const t = G.sendMessage('fetch_now', JSON.stringify({ url: text(url), method: text(method || 'GET').toUpperCase(), headers: headers, body: body }));
    const r = t ? JSON.parse(t) : { __nuvioError: 'no answer' };
    if (r.__nuvioError) return { error: text(r.__nuvioError) };
    return r;
  }
  function http(url, method, headers, body) {
    const r = ask(url, method, headers, body);
    if (r.error) return { error: r.error };
    const b = text(r.body);
    // A list of a song's parts, read before it is downloaded: that list is what plays ([file.downloadSegments]).
    if (b.trimStart().startsWith('#EXTM3U') && b.indexOf('#EXTINF') >= 0) list = { url: text(r.url) || text(url), headers: plain(headers) };
    return { status: r.status, statusCode: r.status, ok: !!r.ok, url: r.url, headers: r.headers || {}, body: b };
  }
  G.http = {
    get: (u, h) => http(u, 'GET', h, null), delete: (u, h) => http(u, 'DELETE', h, null),
    post: (u, b, h) => http(u, 'POST', h, bodyOf(b)), put: (u, b, h) => http(u, 'PUT', h, bodyOf(b)), patch: (u, b, h) => http(u, 'PATCH', h, bodyOf(b)),
    request: (u, o) => http(u, (o && o.method) || 'GET', o && o.headers, bodyOf(o && o.body)), clearCookies: () => true,
  };
  // Mornye's fetch answers at once too, as an object rather than a promise.
  G.fetch = function (u, o) {
    const r = ask(u, (o && o.method) || 'GET', o && o.headers, bodyOf(o && o.body));
    if (r.error) return { ok: false, status: 0, statusText: 'Network Error', error: r.error, headers: {}, text: () => '', json: () => undefined };
    return { ok: !!r.ok, status: r.status, statusText: r.statusText, url: r.url, headers: r.headers || {}, text: () => text(r.body), json: () => { try { return JSON.parse(r.body); } catch (e) { return undefined; } },
      arrayBuffer: () => (r.bodyBase64 ? G.__nuvio_bytes.toU8(Uint8Array.from(G.atob(r.bodyBase64), c => c.charCodeAt(0))) : G.__nuvio_bytes.utf8(text(r.body))).buffer };
  };
  // Its clock, put on past what it remembers of a page where that is to be asked for anew.
  const clockNow = Date.now.bind(Date);
  Date.now = () => clockNow() + later;
  const tell = (k, v) => G.sendMessage('sky_pref', JSON.stringify({ key: k, value: v }));
  G.storage = {
    get: (k, d) => Object.prototype.hasOwnProperty.call(kept, k) ? kept[k] : (d === undefined ? null : d),
    set: (k, v) => { kept[k] = v === undefined ? null : v; tell(text(k), kept[k]); return true; },
    remove: k => { delete kept[k]; tell(text(k), null); return true; },
  };
  // The one thing kept so is Jellyfin's session, which the app gives it; none is taken.
  G.credentials = { get: k => k === 'session' ? session : null, store: () => ({ success: true }), remove: () => true, has: k => k === 'session' && !!session };
  G.file = {
    // Its download: the address looked at (its first bytes), so that one that is refused lets it go on to its next.
    download: function (u, path, o) {
      const headers = plain(o && o.headers);
      const google = /^https?:\/\/[^/?#]+\.googlevideo\.com\//i.test(text(u)), r = ask(u, 'GET', Object.assign({}, headers, { Range: 'bytes=0-1' }), null);
      if (google && r.status === 403) half = true;
      if (r.error || !r.ok) return { success: false, error: r.error || 'HTTP ' + r.status };
      // YouTube gives the first part of some and refuses the rest: looked at further in too.
      const size = google ? Number((/[?&]clen=(\d+)/.exec(text(u)) || [])[1] || 0) : 0;
      if (size > 2) {
        const at = Math.min(size - 2, 1500000), far = ask(u, 'GET', Object.assign({}, headers, { Range: 'bytes=' + at + '-' + (at + 1) }), null);
        if (far.error || !far.ok) { half = true; return { success: false, error: far.error || 'HTTP ' + far.status }; }
      }
      found = { url: text(u), headers: headers };
      return { success: true, path: text(path) };
    },
    downloadSegments: function (s, path) {
      if (!list) return { success: false, error: 'No playlist' };
      found = list; return { success: true, path: text(path) };
    },
    exists: () => false, delete: () => ({ success: true }),
  };
  G.ffmpeg = { convert: (a, b) => ({ success: true, path: text(b) }), getInfo: () => ({ success: false }) };
  const words = s => text(s).toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '').split(/[^\p{L}\p{N}]+/u).filter(Boolean);
  G.matching = {
    compareStrings: (a, b) => { const x = words(a), y = words(b); if (!x.length || !y.length) return 0; const n = x.filter(w => y.indexOf(w) >= 0).length; return 2 * n / (x.length + y.length); },
    compareDuration: (a, b, t) => Math.abs(a - b) <= (t === undefined ? 3000 : t),
    normalizeString: s => words(s).join(' '),
  };
  const AGENT = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36';
  const digest = (n, v) => G.CryptoJS ? G.CryptoJS[n](text(v)).toString() : '';
  const words32 = v => { const b = typeof v === 'string' ? Array.from(new TextEncoder().encode(v)) : Array.from(v || [], n => n & 255); return G.CryptoJS.enc.Hex.parse(b.map(n => n.toString(16).padStart(2, '0')).join('')); };
  const mac = (n, k, m) => (G.CryptoJS[n](words32(m), words32(k)).toString().match(/../g) || []).map(h => parseInt(h, 16));
  G.utils = {
    isDownloadCancelled: () => false, isRequestCancelled: () => false, setDownloadStatus: () => {}, getResolutionRemainingMs: () => 30000,
    randomUserAgent: () => AGENT, appUserAgent: () => AGENT, appVersion: () => '99.0.0', sleep: () => true,
    base64Encode: v => G.btoa(text(v)), base64Decode: v => G.atob(text(v)), hmacSHA1: (k, m) => mac('HmacSHA1', k, m), md5: v => digest('MD5', v), sha256: v => digest('SHA256', v),
  };
  G.gobackend = {
    sanitizeFilename: v => text(v).replace(/[\\/:*?"<>|]/g, '_'),
    getLocalTime: () => { const d = new Date(); return { year: d.getFullYear(), month: d.getMonth() + 1, day: d.getDate(), hour: d.getHours(), minute: d.getMinutes(), second: d.getSeconds() }; },
  };
  const say = function () { G.sendMessage('nuvio_log', Array.prototype.map.call(arguments, v => typeof v === 'string' ? v : JSON.stringify(v)).join(' ')); };
  G.log = { debug: () => {}, info: () => {}, warn: say, error: say };
  G.registerExtension = x => { G.extension = x; };

  // What it answers, as Music has it.
  const pic = o => { const i = o.cover_url || o.image_url || o.images || o.cover; return text(Array.isArray(i) ? (i[0] && (i[0].url || i[0])) : i) || null; };
  const people = a => Array.isArray(a) ? a.map(x => text(x && x.name ? x.name : x)).filter(Boolean).join(', ') : text(a);
  const kindOf = o => { const t = text(o.item_type || o.type).toLowerCase(); return t === 'artist' ? 'Artist' : t === 'playlist' ? 'Playlist' : (t === 'track' || t === 'song') ? 'Track' : (t || o.album_type) ? 'Album' : 'Track'; };
  const orNull = v => text(v) || null;
  function song(o, on) {
    if (!o || !text(o.id) || !text(o.name)) return null;
    return { id: text(o.id), title: text(o.name), artist: orNull(people(o.artists)) || (on && on.artist) || null, artistId: orNull(o.artist_id), album: orNull(o.album_name) || (on && on.album) || null,
      albumId: orNull(o.album_id) || (on && on.albumId) || null, art: pic(o) || (on && on.art) || null, ms: Math.max(0, Math.round(Number(o.duration_ms) || 0)), keepable: true, genre: orNull(o.genre) };
  }
  function card(o, kind) {
    if (!o || !text(o.id) || !text(o.name)) return null;
    const k = kind || kindOf(o); if (k === 'Track') return null;
    return { kind: k, id: text(o.id), name: text(o.name), sub: k === 'Artist' ? null : orNull(people(o.artists) || o.owner), art: pic(o) };
  }
  const songs = (a, on) => (Array.isArray(a) ? a : []).filter(o => o && kindOf(o) === 'Track').map(o => song(o, on)).filter(Boolean);
  const cards = (a, kind) => (Array.isArray(a) ? a : []).filter(Boolean).map(o => card(o, kind)).filter(Boolean);
  const wrong = r => text(r && (r.error_message || r.error)) || 'The source gave nothing';
  function clock(ms) { const m = Math.floor(ms / 60000), s = (ms % 60000) / 1000; return '[' + String(m).padStart(2, '0') + ':' + s.toFixed(2).padStart(5, '0') + ']'; }

  // A link to one of its songs, albums, artists or playlists: that, to open; nothing where the link isn't its.
  function linked(x, url) {
    const h = G.__mornye_manifest.urlHandler || {}, host = (/^https?:\/\/([^/?#:]+)/i.exec(url) || [])[1] || '';
    const its = (h.patterns || []).some(p => { p = text(p).replace(/^https?:\/\//, '').split('/')[0].toLowerCase(); return p && (host.toLowerCase() === p || host.toLowerCase().endsWith('.' + p)); });
    const none = { tracks: [], albums: [], artists: [], playlists: [] };
    if (!its || !x.handleUrl) return none;
    const r = x.handleUrl(url); if (!r || r.success === false) return none;
    if (r.type === 'track') return Object.assign(none, { tracks: [song(r.track)].filter(Boolean) });
    const o = r[r.type] || {}, id = text(r.id || o.id) || url.split(/[?#]/)[0].split('/').filter(Boolean).pop();
    const c = card(Object.assign({}, o, { id: id, name: o.name || r.name, cover_url: pic(o) || pic(r) }), r.type === 'artist' ? 'Artist' : r.type === 'playlist' ? 'Playlist' : 'Album');
    if (c) none[c.kind.toLowerCase() + 's'].push(c);
    none.tracks = songs(r.tracks || o.tracks || o.top_tracks, c && c.kind === 'Album' ? { artist: c.sub, album: c.name, albumId: c.id, art: c.art } : null);
    return none;
  }

  const calls = {
    about: () => ({ name: G.__mornye_manifest.name, version: G.__mornye_manifest.version, catalogue: !!G.__mornye_catalogue }),
    home: x => {
      if (!x.getHomeFeed) return [];
      const r = x.getHomeFeed({}); if (!r || r.success === false) throw new Error(wrong(r));
      return (r.sections || []).map(s => ({ name: text(s.title), tracks: songs(s.items), items: cards(s.items) })).filter(s => s.name && (s.tracks.length || s.items.length));
    },
    search: (x, q) => {
      if (/^https?:\/\//i.test(q)) return linked(x, q);
      const r = x.customSearch ? x.customSearch(q, { limit: 20 }) : x.searchTracks(q, 20);
      const listed = v => Array.isArray(v) ? v : (v && (v.results || v.tracks)) || [];
      let all = listed(r);
      // Songs asked for alone, and put first: where the first page has none (Amazon), or where one that plays mixes them with
      // videos that don't say how long they are (YouTube Music, whose first page often lacks the song itself).
      const mixed = songs(all);
      if (all.length && x.customSearch && (!mixed.length || !G.__mornye_catalogue && mixed.some(s => !s.ms))) {
        const only = ((G.__mornye_manifest.searchBehavior || {}).filters || []).map(f => text(f.id)).find(f => /^(track|song)s?$/.test(f));
        if (only) try { all = listed(x.customSearch(q, { limit: 20, filter: only })).concat(all); } catch (e) {}
      }
      const c = cards(all);
      return { tracks: songs(all), albums: c.filter(i => i.kind === 'Album'), artists: c.filter(i => i.kind === 'Artist'), playlists: c.filter(i => i.kind === 'Playlist') };
    },
    page: (x, i) => {
      let r = i.kind === 'Artist' ? x.getArtist(i.id) : i.kind === 'Playlist' && x.getPlaylist ? x.getPlaylist(i.id) : x.getAlbum(i.id);
      if (!r || r.success === false) throw new Error(wrong(r));
      r = r.artist && typeof r.artist === 'object' ? r.artist : r;
      const item = { kind: i.kind, id: i.id, name: text(r.name) || i.name, sub: i.kind === 'Artist' ? null : orNull(people(r.artists) || r.owner) || i.sub || null, art: pic(r) || i.art || null };
      const album = i.kind === 'Album' ? { artist: item.sub, album: item.name, albumId: i.id, art: item.art } : { art: item.art };
      const more = cards(r.albums, null), year = /^\d{4}/.exec(text(r.release_date));
      return { item: item, tracks: songs(r.top_tracks || r.tracks, album), about: orNull(r.description), year: year ? Number(year[0]) : null, albums: more.filter(c => c.kind === 'Album'), playlists: more.filter(c => c.kind === 'Playlist') };
    },
    stream: (x, s) => {
      if (G.__mornye_catalogue) throw new Error('It has no sound of its own');
      const q = (G.__mornye_manifest.qualityOptions || [])[0];
      const track = { id: s.id, name: s.title, artists: s.artist || '', album_name: s.album || '', duration_ms: s.ms || 0, provider_id: G.__mornye_manifest.name };
      const load = () => x.download(s.id, q ? q.id : '', '/song.flac', function () {}, { track: track });
      // YouTube refuses all the addresses it gives some visitors, by chance, and the extension stays that one for two minutes, so
      // asking again was refused too: asked anew at once as another visitor, twice (a second each), its slower ways (8 s) only then.
      let r;
      for (let n = 0; n < 3; n++) {
        brief = n < 2; half = false; found = null;
        try { r = load(); } finally { brief = false; }
        if (!half || found && r && r.success !== false) break;
        later += 130000;
      }
      if (!found || !r || r.success === false) throw new Error(wrong(r));
      return found;
    },
    lyrics: (x, s) => {
      if (!x.fetchLyrics) return null;
      const r = x.fetchLyrics(s.title, s.artist || '', s.album || '', (s.ms || 0) / 1000); if (!r) return null;
      return (r.lines || []).length ? r.lines.map(l => clock(Number(l.startTimeMs) || 0) + text(l.words)).join('\n') : orNull(r.plainLyrics);
    },
  };
  G.__mornye_call = function (name, args, given) {
    const done = o => { G.sendMessage('sky_result', JSON.stringify(o)); };
    try {
      kept = given.kept || {}; session = given.session || null; found = null; list = null; half = false; brief = false;
      const x = G.extension; if (!x || !(G.__mornye_catalogue ? x.customSearch || x.searchTracks : typeof x.download === 'function')) throw new Error('Not an extension that plays');
      if (x.initialize) x.initialize(given.settings || {});
      const v = calls[name].apply(null, [x].concat(args || []));
      done({ value: v === undefined ? null : v });
    } catch (e) { done({ error: text(e && (e.message || e)) || 'It failed' }); }
  };
})();
