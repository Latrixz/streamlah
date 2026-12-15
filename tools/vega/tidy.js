// Run once as a Vega provider is installed (files/vega-tidy.js, by build.sh): its modules made ready for QuickJS.
// QuickJS here fails on a regular expression written inside a template's ${…} ("unexpected end of string", as
// `${/\//.test(x) ? "a" : ""}` in VMovies' meta), so each one there is written as new RegExp(…) instead, which
// means the same: a regular expression literal is a new object each time it is reached, as new RegExp's is.

import { tokenizer, tokTypes as tt } from 'acorn';

function tidy(code) {
  const edits = [];
  // What each open brace is: a template's ${ or a block's {.
  const open = [];
  let inside = 0;
  try {
    for (const t of tokenizer(code, { ecmaVersion: 'latest', allowHashBang: true, allowReturnOutsideFunction: true, allowAwaitOutsideFunction: true })) {
      if (t.type === tt.dollarBraceL) { open.push(true); inside++; }
      else if (t.type === tt.braceL) open.push(false);
      else if (t.type === tt.braceR) { if (open.pop()) inside--; }
      else if (t.type === tt.regexp && inside > 0) edits.push([t.start, t.end, 'new RegExp(' + JSON.stringify(t.value.pattern) + ', ' + JSON.stringify(t.value.flags) + ')']);
    }
  } catch (e) { return code; }
  if (!edits.length) return code;
  let out = '', at = 0;
  for (const [a, b, s] of edits) { out += code.slice(at, a) + s; at = b; }
  return out + code.slice(at);
}

globalThis.__vega_tidy = function (modules) {
  const out = {};
  try { Object.keys(modules).forEach(k => { out[k] = tidy(String(modules[k])); }); } catch (e) { globalThis.sendMessage('sky_result', JSON.stringify({ error: String(e && e.message || e) })); return; }
  globalThis.sendMessage('sky_result', JSON.stringify({ value: out }));
};
