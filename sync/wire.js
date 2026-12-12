// A key's wire (friends.js opens it, /v1/friends/wire): the open apps of one profile, each on a WebSocket, told "m" the
// moment something comes to its inbox, so it asks for it at once instead of on its next look. Nothing is kept here and
// nothing of the message goes on the wire: it says only that there is one. One of these per key, by its name.
//
// A plain class (not extends DurableObject) so friends.test.mjs can load it in node; Cloudflare takes it the same.
export class FriendWire {
  constructor(ctx, env) {
    this.ctx = ctx;
    // The app's "." every half minute keeps the line open; answered without waking a sleeping wire.
    if (typeof WebSocketRequestResponsePair !== 'undefined') ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair('.', '.'));
  }

  async fetch(request) {
    const url = new URL(request.url);
    // Something came: each open app hears it.
    if (url.pathname === '/ring') {
      let n = 0;
      for (const ws of this.ctx.getWebSockets()) { try { ws.send('m'); n++; } catch {} }
      return new Response(JSON.stringify({ heard: n }), { headers: { 'content-type': 'application/json' } });
    }
    // An app of this key's comes on (friends.js checked that it is this key's).
    if (request.headers.get('upgrade') !== 'websocket') return new Response('websocket', { status: 426 });
    // A few devices for one profile at most; one more pushes out the oldest.
    const open = this.ctx.getWebSockets();
    if (open.length >= 8) try { open[0].close(1000, 'too many'); } catch {}
    const { 0: client, 1: server } = new WebSocketPair();
    this.ctx.acceptWebSocket(server);
    return new Response(null, { status: 101, webSocket: client });
  }

  webSocketMessage() {}
  webSocketClose(ws, code) { try { ws.close(code === 1005 ? 1000 : code); } catch {} }
  webSocketError() {}
}

/** [to]'s open apps are told something came; nothing when there is no wire (tests, or none open). */
export async function ring(env, to) {
  if (!env.WIRE) return;
  try { await env.WIRE.get(env.WIRE.idFromName(to)).fetch('https://wire/ring', { method: 'POST' }); } catch {}
}
