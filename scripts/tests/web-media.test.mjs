import {test} from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';

// The exact script the app injects into every frame of a regular (non-Bulgarian) web player.
const script = fs.readFileSync(new URL('../../app/src/main/assets/web-media.js', import.meta.url), 'utf8');

function page() {
  const messages = [];
  const listeners = {};
  class FakeXHR {
    constructor() { this.on = {}; this.headers = {}; }
    addEventListener(type, fn) { (this.on[type] ||= []).push(fn); }
    getResponseHeader(name) { return this.headers[name.toLowerCase()] ?? null; }
  }
  FakeXHR.prototype.open = function (method, url) { this.opened = url; };
  FakeXHR.prototype.send = function () { this.sent = true; };
  const responses = {};
  const context = vm.createContext({
    URL, TextEncoder,
    location: {href: 'https://player.example.com/embed/1'},
    console: {info: s => messages.push(s)},
    document: {addEventListener: (type, fn) => { (listeners[type] ||= []).push(fn); }},
    XMLHttpRequest: FakeXHR,
    fetch: url => Promise.resolve(responses[url]),
  });
  context.window = context;
  vm.runInContext(script, context, {timeout: 1000});
  const media = () => messages.filter(m => m.startsWith('TORRTV_MEDIA:')).map(m => JSON.parse(m.slice(13)));
  const played = () => messages.filter(m => m.startsWith('TORRTV_PLAYING:'));
  function xhr(url, {type = '', text = '', buffer = null, ctype = null, status = 200} = {}) {
    const x = new context.XMLHttpRequest();
    x.open('GET', url);
    x.send();
    Object.assign(x, {status, responseType: type, responseURL: url, responseText: text, response: buffer});
    if (ctype) x.headers['content-type'] = ctype;
    (x.on.load || []).forEach(fn => fn());
  }
  function respond(url, {ctype = '', text = '', ok = true} = {}) {
    const bytes = new TextEncoder().encode(text);
    responses[url] = {
      ok, url,
      headers: {get: n => (n.toLowerCase() === 'content-type' ? ctype : null)},
      clone: () => ({body: {getReader: () => ({read: () => Promise.resolve({value: bytes}), cancel() {}})}}),
    };
  }
  const fire = (type, target) => (listeners[type] || []).forEach(fn => fn({target}));
  return {context, media, played, xhr, respond, fire};
}

const MASTER = '#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nlow/index.txt\n';
const MEDIA = '#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\nseg1.png\n';

test('playlists without .m3u8 in the address are found by their content or type', () => {
  const p = page();
  p.xhr('https://cdn.example.com/source?id=7', {text: MASTER});
  p.xhr('https://cdn.example.com/low/index.txt', {type: 'arraybuffer', buffer: new TextEncoder().encode(MEDIA).buffer});
  p.xhr('/api/play', {text: 'whatever', ctype: 'application/vnd.apple.mpegurl'});
  p.xhr('https://cdn.example.com/manifest', {text: '<?xml version="1.0"?><MPD xmlns="urn:mpeg:dash:schema:mpd:2011">'});
  assert.deepEqual(p.media().map(m => [m.url, m.kind]), [
    ['https://cdn.example.com/source?id=7', 1], ['https://cdn.example.com/low/index.txt', 1],
    ['https://player.example.com/api/play', 1], ['https://cdn.example.com/manifest', 3],
  ]);
  assert.ok(p.media().every(m => m.page === 'https://player.example.com/embed/1'));
});

test('segments, plain m3u lists, failed and repeated responses are not reported', () => {
  const p = page();
  const ts = new Uint8Array(376); ts[0] = 0x47; ts[188] = 0x47;
  p.xhr('https://cdn.example.com/seg1.png', {type: 'arraybuffer', buffer: ts.buffer});
  p.xhr('https://radio.example.com/list.m3u', {text: '#EXTM3U\n#EXTINF:-1,Radio\nhttp://radio.example.com/live\n'});
  p.xhr('https://cdn.example.com/denied', {text: MASTER, status: 403});
  p.xhr('https://cdn.example.com/a', {text: MASTER});
  p.xhr('https://cdn.example.com/a', {text: MASTER});
  assert.deepEqual(p.media().map(m => m.url), ['https://cdn.example.com/a']);
});

test('fetch responses are peeked without consuming them; video and images are skipped', async () => {
  const p = page();
  p.respond('https://cdn.example.com/p1', {ctype: 'text/plain', text: MEDIA});
  p.respond('https://cdn.example.com/v.ts', {ctype: 'video/mp2t', text: MEDIA});
  p.respond('https://cdn.example.com/x.json', {ctype: 'application/json', text: '{"a":1}'});
  for (const u of ['https://cdn.example.com/p1', 'https://cdn.example.com/v.ts', 'https://cdn.example.com/x.json']) {
    const r = await p.context.fetch(u);
    assert.equal(r.url, u);
  }
  await new Promise(r => setTimeout(r, 10));
  assert.deepEqual(p.media().map(m => [m.url, m.kind]), [['https://cdn.example.com/p1', 1]]);
});

test('a long direct video is reported; ads and blob streams are not', () => {
  const p = page();
  p.fire('loadedmetadata', {tagName: 'VIDEO', currentSrc: 'https://cdn.example.com/stream?t=1', duration: 6200});
  p.fire('loadedmetadata', {tagName: 'VIDEO', currentSrc: 'https://ads.example.com/ad', duration: 25});
  p.fire('loadedmetadata', {tagName: 'VIDEO', currentSrc: 'blob:https://player.example.com/1', duration: 6200});
  assert.deepEqual(p.media().map(m => [m.url, m.kind]), [['https://cdn.example.com/stream?t=1', 2]]);
});

test('playing is reported once and only for the film, not for a short ad', () => {
  const p = page();
  p.fire('playing', {tagName: 'VIDEO', duration: 20});
  assert.equal(p.played().length, 0);
  p.fire('playing', {tagName: 'VIDEO', duration: 5400});
  p.fire('playing', {tagName: 'VIDEO', duration: 5400});
  assert.equal(p.played().length, 1);
  assert.equal(JSON.parse(p.played()[0].slice(15)).d, 5400);
});

test('injecting the script twice does not wrap the page twice', () => {
  const p = page();
  const open = p.context.XMLHttpRequest.prototype.open;
  vm.runInContext(script, p.context, {timeout: 1000});
  assert.equal(p.context.XMLHttpRequest.prototype.open, open);
});
