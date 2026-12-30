// Sora's modules (Sora, Luna and the apps that read them): one script of global async functions, written against the
// host's fetchv2 (and its older fetch). This is that host over nuvio.js's fetch, written anew from the modules' own
// description of it (SORA_MODULES_GUIDE.md); run before a module's script, then __myo_call, whose calls and answers are
// mangayomi.js's, so that the app reads both the same way.
// __SORA__ is {kind: "video" | "manga" | "novel", base: the module's baseUrl, agent: the app's own User-Agent}.
(function (G) {
  var S = G.__SORA__ || {};
  var KIND = S.kind || 'video';
  var BASE = String(S.base || '');
  var nuvioFetch = G.fetch;
  function send(channel, payload) { return G.sendMessage(channel, JSON.stringify(payload === undefined ? {} : payload)); }
  function list(v) { return Array.isArray(v) ? v : []; }
  function text(v) { if (v === null || v === undefined) return null; var s = String(v).trim(); return s ? s : null; }
  function abs(u) {
    var s = text(u);
    if (!s) return null;
    if (/^[a-z][a-z0-9+.-]*:/i.test(s)) return s;
    if (s.indexOf('//') === 0) return 'https:' + s;
    if (!BASE) return s;
    try { return new G.URL(s, BASE).href; } catch (e) { return s; }
  }
  // What a module calls a title or an episode by, handed back to it later: a place on its site made whole, a bare id ("ustv-abc",
  // USA TV's) as it is, as Sora hands it back. Made an address, the module knew none of its own channels.
  function ref(s) { return KIND === 'manga' || !/[\/.?#]/.test(s) ? s : (abs(s) || s); }

  // ---------------------------------------------------------------- the host's requests
  // Its headers as a module reads them: by their names as sent (Set-Cookie) and in small letters, and get() as the Fetch standard's.
  function headersOf(h) {
    var out = {};
    if (h && typeof h.forEach === 'function') h.forEach(function (v, k) {
      var low = String(k).toLowerCase();
      out[low] = v;
      out[low.replace(/(^|-)([a-z])/g, function (_, d, c) { return d + c.toUpperCase(); })] = v;
    });
    Object.defineProperty(out, 'get', { enumerable: false, value: function (n) { var v = this[String(n).toLowerCase()]; return v === undefined ? null : v; } });
    Object.defineProperty(out, 'has', { enumerable: false, value: function (n) { return this[String(n).toLowerCase()] !== undefined; } });
    Object.defineProperty(out, 'getSetCookie', { enumerable: false, value: function () { var v = this['set-cookie']; return v === undefined ? [] : String(v).split(/\n|,(?=\s*[^;,=\s]+=)/); } });
    return out;
  }
  function answered(r) {
    var body = r && r._body !== undefined ? r._body : '';
    return {
      ok: !!(r && r.ok), status: r ? r.status : 0, statusText: r ? r.statusText : '', url: r ? r.url : '', headers: headersOf(r && r.headers),
      body: body,
      text: function () { return Promise.resolve(body); },
      json: function () { try { return Promise.resolve(body === '' ? null : JSON.parse(body)); } catch (e) { return Promise.resolve(null); } },
      arrayBuffer: function () { return r.arrayBuffer(); },
    };
  }
  // fetchv2(url, headers, method, body, redirect?, encoding?) and the newer fetchv2(url, headers, method, body, {impersonate}).
  // A request naming no agent goes as the app does, not as a browser (S.agent), as Sora's own go.
  function agented(h) {
    var out = {};
    if (h && typeof h === 'object') Object.keys(h).forEach(function (k) { out[k] = h[k]; });
    if (S.agent && !Object.keys(out).some(function (k) { return k.toLowerCase() === 'user-agent'; })) out['User-Agent'] = String(S.agent);
    return out;
  }
  G.fetchv2 = function (url, headers, method, body, opts) {
    var m = String(method || 'GET').toUpperCase();
    var init = { method: m, headers: agented(headers) };
    if (body !== null && body !== undefined && m !== 'GET' && m !== 'HEAD') init.body = typeof body === 'string' ? body : JSON.stringify(body);
    if (opts === false || (opts && typeof opts === 'object' && opts.redirect === false)) init.redirect = 'manual';
    return nuvioFetch(String(url), init).then(answered);
  };
  // Sora's older fetch: (url, headers) or (url, {headers, method, body}).
  G.fetch = function (url, options) {
    var o = options || {};
    var init = (o.headers !== undefined || o.method !== undefined || o.body !== undefined) ? Object.assign({}, o) : { headers: o };
    init.headers = agented(init.headers);
    if (init.body !== undefined && init.body !== null && typeof init.body !== 'string') init = Object.assign({}, init, { body: JSON.stringify(init.body) });
    return nuvioFetch(typeof url === 'string' ? url : (url && url.url) || String(url), init).then(answered);
  };
  G.networkFetch = undefined;

  // ---------------------------------------------------------------- what a module answers
  // Video and novel modules answer JSON as text, manga modules as it is; some answer a link alone.
  function read(v) {
    if (typeof v !== 'string') return v;
    var t = v.trim();
    if (t[0] === '{' || t[0] === '[' || t[0] === '"') { try { return JSON.parse(t); } catch (e) {} }
    return v;
  }
  function own(name) {
    var fn = G[name];
    if (typeof fn !== 'function') return null;
    return function () { return Promise.resolve(fn.apply(null, arguments)).then(read); };
  }
  function needed(name) {
    var fn = own(name);
    if (!fn) throw new Error('streamlah:unsupported');
    return fn;
  }
  function headersText(h) {
    if (!h || typeof h !== 'object') return null;
    var out = {}, any = false;
    Object.keys(h).forEach(function (k) { if (h[k] !== null && h[k] !== undefined && typeof h[k] !== 'object') { out[k] = String(h[k]); any = true; } });
    return any ? out : null;
  }

  // Its titles: {title, image, href} (videos, novels), {id, title, imageURL} (manga).
  function titles(found) {
    var seen = {};
    return list(found).map(function (x) {
      if (!x || typeof x !== 'object') return null;
      var link = text(x.href) || text(x.id) || text(x.url) || text(x.link);
      var name = text(x.title) || text(x.name);
      if (!link || !name || seen[link]) return null;
      seen[link] = true;
      return { name: name, link: ref(link), imageUrl: abs(x.image || x.imageURL || x.imageUrl || x.poster || x.cover) };
    }).filter(Boolean);
  }
  // A page of what was searched for: a manga module may page its search (its second argument), the others give all at once.
  function search(query, n) {
    var page = Number(n) || 1;
    var fn = needed('searchResults');
    if (page > 1 && (KIND !== 'manga' || G.searchResults.length < 2)) return Promise.resolve({ list: [], hasNextPage: false });
    var asked = KIND === 'manga' && G.searchResults.length >= 2 ? fn(String(query), page - 1) : fn(String(query));
    return asked.then(function (found) {
      var all = titles(found);
      return { list: all, hasNextPage: KIND === 'manga' && G.searchResults.length >= 2 && all.length >= 10 };
    });
  }
  // What extractDetails gives: [{description, aliases, airdate}], or {description, tags} (manga).
  function about(d) {
    var o = Array.isArray(d) ? (d[0] || {}) : (d && typeof d === 'object' ? d : {});
    var tags = list(o.tags).concat(list(o.genres)).map(text).filter(Boolean);
    var author = text(o.author) || text(o.authors);
    return { description: text(o.description) || text(o.synopsis), genre: tags, author: author, imageUrl: abs(o.image || o.imageURL || o.cover), name: text(o.title) };
  }
  function number(v) { var n = typeof v === 'number' ? v : parseFloat(v); return isFinite(n) && n >= 0 ? n : null; }
  // A manga module's chapters, by language: {"en": [["1", [{id, title, chapter, scanlation_group}]], …]}; English where it has some.
  function mangaChapters(c) {
    if (Array.isArray(c)) return c;
    var langs = c && typeof c === 'object' ? Object.keys(c) : [];
    if (!langs.length) return [];
    var lang = langs.indexOf('en') >= 0 ? 'en' : langs[0];
    return list(c[lang]).map(function (e) {
      var said = Array.isArray(e) ? e[0] : null;
      var x = Array.isArray(e) ? list(e[1])[0] : e;
      if (!x || typeof x !== 'object') return null;
      return { id: x.id || x.href || x.url, title: x.title || x.name, chapter: x.chapter !== undefined ? x.chapter : said, group: x.scanlation_group || x.group };
    }).filter(Boolean);
  }
  function detail(url) {
    var details = own('extractDetails');
    var listed = KIND === 'video' ? needed('extractEpisodes') : needed('extractChapters');
    return Promise.all([details ? details(String(url)).then(null, function () { return null; }) : Promise.resolve(null), listed(String(url))]).then(function (got) {
      var d = about(got[0]);
      var items = KIND === 'manga' ? mangaChapters(got[1]) : list(got[1]);
      var chapters = items.map(function (e) {
        if (!e || typeof e !== 'object') return null;
        var link = text(e.href) || text(e.id) || text(e.url) || text(e.link);
        if (!link) return null;
        var n = number(e.number !== undefined ? e.number : e.chapter);
        return {
          name: text(e.title) || text(e.name), url: ref(link), number: n,
          thumbnailUrl: abs(e.image || e.thumbnail), description: text(e.description), scanlator: text(e.group), dateUpload: null,
        };
      }).filter(Boolean);
      // Newest first, as Mangayomi's are: the app turns them round. Modules list them oldest first.
      var numbered = chapters.every(function (c) { return c.number !== null; });
      if (numbered) chapters.sort(function (a, b) { return b.number - a.number; }); else chapters.reverse();
      return { name: d.name, imageUrl: d.imageUrl, description: d.description, author: d.author, artist: null, status: null, genre: d.genre, link: KIND === 'manga' || !/^https?:/i.test(String(url)) ? null : String(url), chapters: chapters };
    });
  }

  // extractStreamUrl's answer: a link; {streams: [{title, streamUrl, headers}] | ["SUB", link, "DUB", link] | [link…], subtitles};
  // or {stream, subtitles}, {streamUrl}, {url}.
  function isLink(s) { return typeof s === 'string' && /^(https?:|magnet:)/i.test(s.trim()); }
  function subtitlesOf(o, headers) {
    var all = [];
    function add(s, label) {
      if (isLink(s)) all.push({ file: s.trim(), label: label || '' });
      else if (s && typeof s === 'object') { var u = s.url || s.file || s.src || s.link; if (isLink(u)) all.push({ file: String(u).trim(), label: text(s.label) || text(s.title) || text(s.lang) || text(s.language) || label || '' }); }
    }
    [o.subtitles, o.subtitle, o.allSubtitles, o.subs].forEach(function (x) { if (Array.isArray(x)) x.forEach(function (s) { add(s); }); else add(x); });
    var seen = {};
    return all.filter(function (s) { return !/none\.com/.test(s.file) && !seen[s.file] && (seen[s.file] = true); });
  }
  function videos(url) {
    return needed('extractStreamUrl')(String(url)).then(function (got) {
      var out = [];
      function add(link, title, headers) {
        if (!isLink(link)) return;
        out.push({ url: String(link).trim(), originalUrl: String(link).trim(), quality: text(title) || '', headers: headersText(headers), subtitles: [], audios: [] });
      }
      if (typeof got === 'string') add(got, '', null);
      else if (Array.isArray(got)) got.forEach(function (x) { if (typeof x === 'string') add(x, '', null); else if (x) add(x.streamUrl || x.url || x.file || x.link, x.title || x.quality || x.name, x.headers); });
      else if (got && typeof got === 'object') {
        var common = got.headers;
        var streams = got.streams;
        if (Array.isArray(streams)) {
          // Names and links in turn ("SUB", link, "DUB", link), or links alone.
          var paired = streams.length % 2 === 0 && streams.length > 0 && streams.every(function (s, i) { return typeof s === 'string' && (i % 2 === 1) === isLink(s); });
          if (paired) for (var i = 0; i < streams.length; i += 2) add(streams[i + 1], streams[i], common);
          else streams.forEach(function (s) { if (typeof s === 'string') add(s, '', common); else if (s && typeof s === 'object') add(s.streamUrl || s.url || s.file || s.link || s.stream, s.title || s.quality || s.name || s.server, s.headers || common); });
        }
        [got.stream, got.streamUrl, got.url, got.link].forEach(function (s) { if (typeof s === 'string') add(s, '', common); });
        var subs = subtitlesOf(got, common);
        if (out.length && subs.length) out[0].subtitles = subs;
        // Every stream may be played with them.
        if (subs.length) out.forEach(function (v) { v.subtitles = subs; });
      }
      var seen = {};
      return out.filter(function (v) { return !seen[v.url] && (seen[v.url] = true); });
    });
  }

  // A manga chapter's pictures, asked with the module's site as where they were seen.
  function pages(id) {
    return needed('extractImages')(String(id)).then(function (got) {
      var referer = BASE ? { Referer: BASE.replace(/\/?$/, '/') } : null;
      var seen = {};
      return list(got).map(function (p) {
        var u = typeof p === 'string' ? p : p && (p.url || p.imageURL || p.image);
        u = abs(u);
        if (!u || seen[u]) return null;
        seen[u] = true;
        return { url: u, headers: headersText(p && p.headers) || referer, page: undefined };
      }).filter(Boolean);
    });
  }
  // A novel chapter's text: HTML, or JSON saying it ({text}, {content}).
  function html(name, url) {
    return needed('extractText')(String(url)).then(function (got) {
      if (typeof got === 'string') return got;
      if (got && typeof got === 'object') return String(got.text || got.content || got.html || '');
      return '';
    });
  }

  var calls = {
    about: function () {
      var need = KIND === 'video' ? ['searchResults', 'extractEpisodes', 'extractStreamUrl'] : KIND === 'manga' ? ['searchResults', 'extractChapters', 'extractImages'] : ['searchResults', 'extractChapters', 'extractText'];
      var missing = need.filter(function (n) { return typeof G[n] !== 'function'; });
      if (missing.length) throw new Error('Not a Sora module: ' + missing.join(', ') + ' missing');
      return { supportsLatest: false, headers: {}, settings: false };
    },
    // No home of its own: Sora's are searched. Its popular is what an empty search gives, where it gives any.
    popular: function (n) { return search('', n).then(null, function () { return { list: [], hasNextPage: false }; }); },
    latest: function () { return { list: [], hasNextPage: false }; },
    search: search,
    detail: detail,
    videos: videos,
    pages: pages,
    html: html,
    settings: function () { return []; },
    setting: function () { return []; },
  };

  G.__myo_call = function (name, args) {
    var done = false;
    function answer(v) { if (done) return; done = true; send('sky_result', { value: v === undefined ? null : v }); }
    function fail(e) { if (done) return; done = true; send('sky_result', { error: String((e && (e.message || e)) || 'It failed') }); }
    try {
      var fn = calls[name];
      if (!fn) { fail('No such call: ' + name); return; }
      Promise.resolve().then(function () { return fn.apply(null, args || []); }).then(answer, fail);
    } catch (e) { fail(e); }
  };
})(globalThis);
