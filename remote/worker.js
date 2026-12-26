// Streamlah's phone remote: lines between a phone and the TVs and computers it controls. Deployed as streamlah-remote.
//
// GET /v1/lines/<id>/ws?as=screen|phone&me=<who>  -> WebSocket
//
// A line passes on what one side says to the other and nothing else. What is said is sealed by the apps with a key this
// server never has (Remote.kt), nothing is stored, and a line is gone when nobody is on it. It adds one thing: whether the
// two are on the same network ("near"), as only it can see that.
//
// Told to each: { t: 'in', id, near } someone of the other side is here, { t: 'out', id } gone, { t: 'm', from, near, b } a message.

import { DurableObject } from 'cloudflare:workers';
import { LINE, MAX_EACH, ROLES, WHO, counted, near, networkOf, parcel } from './rules.js';

const json = (body, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json' } });

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const line = /^\/v1\/lines\/([^/]+)\/ws$/.exec(url.pathname)?.[1];
    if (!line) return json({ error: 'not found' }, 404);
    if (!LINE.test(line) || !ROLES.has(url.searchParams.get('as')) || !WHO.test(url.searchParams.get('me') ?? '')) return json({ error: 'bad' }, 400);
    if (request.headers.get('upgrade')?.toLowerCase() !== 'websocket') return json({ error: 'websocket' }, 426);
    return env.LINES.getByName(line).fetch(request);
  },
};

export class RemoteLine extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    // Answered without waking a sleeping line.
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair('.', '.'));
  }
  /** Those of [role] on the line: one socket each. */
  of(role) { return this.ctx.getWebSockets(role).map((ws) => ({ ws, tag: ws.deserializeAttachment() })).filter((x) => x.tag?.id); }
  send(ws, msg) { try { ws.send(JSON.stringify(msg)); } catch {} }

  async fetch(request) {
    const q = new URL(request.url).searchParams;
    const role = q.get('as'); const id = q.get('me');
    const net = networkOf(request.headers.get('cf-connecting-ip'));
    const mine = this.of(role);
    const old = mine.filter((x) => x.tag.id === id);
    if (mine.length - old.length >= MAX_EACH) return json({ error: 'full' }, 429);
    const { 0: client, 1: server } = new WebSocketPair();
    this.ctx.acceptWebSocket(server, [role]);
    server.serializeAttachment({ id, role, net });
    // The same one back before its old line was seen to drop.
    for (const o of old) { o.ws.serializeAttachment({}); try { o.ws.close(4002, 'replaced'); } catch {} }
    for (const o of this.of(role === 'phone' ? 'screen' : 'phone')) {
      const n = near(net, o.tag.net);
      this.send(server, { t: 'in', id: o.tag.id, near: n });
      this.send(o.ws, { t: 'in', id, near: n });
    }
    return new Response(null, { status: 101, webSocket: client });
  }
  async webSocketMessage(ws, data) {
    const tag = ws.deserializeAttachment();
    if (!tag?.id) return;
    const [kept, ok] = counted(tag, Date.now());
    ws.serializeAttachment(kept);
    const p = ok ? parcel(data) : null;
    if (!p) return;
    for (const o of this.of(tag.role === 'phone' ? 'screen' : 'phone')) {
      if (p.to === null || p.to === o.tag.id) this.send(o.ws, { t: 'm', from: tag.id, near: near(tag.net, o.tag.net), b: p.b });
    }
  }
  async webSocketClose(ws) { this.gone(ws); }
  async webSocketError(ws) { this.gone(ws); }
  gone(ws) {
    const tag = ws.deserializeAttachment();
    if (!tag?.id) return;
    ws.serializeAttachment({});
    for (const o of this.of(tag.role === 'phone' ? 'screen' : 'phone')) this.send(o.ws, { t: 'out', id: tag.id });
    try { ws.close(1000); } catch {}
  }
}
