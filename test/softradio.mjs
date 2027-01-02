// SPDX-License-Identifier: GPL-3.0-or-later
// A MeshCore companion radio in software. In a debug build of the app it takes the place of Bluetooth
// (TestLink.java in app/src/debug): the app connects to it over TCP and everything above is the real thing.
import { createServer } from 'node:net';
import { createHash } from 'node:crypto';

const key = name => createHash('sha256').update(name).digest();
const u32 = v => { const b = Buffer.alloc(4); b.writeUInt32LE(v >>> 0); return b; };
const i32 = v => { const b = Buffer.alloc(4); b.writeInt32LE(Math.round(v)); return b; };
const fixed = (s, n) => { const b = Buffer.alloc(n); b.write(s); return b; };
const now = () => Math.floor(Date.now() / 1000);

export class SoftRadio {
  name = 'Test Node'; lat = 52.37; lon = 4.89; millivolts = 3980;
  contacts = []; channels = ['Public', '#hiking']; waiting = []; asked = [];
  near = true; sockets = new Set(); links = 0;
  busy = false;   // it takes messages in, but has no room to say so
  texts = [];  // what it was told to send: {to, text}
  refuses = false; acks = true; slot = 0;   // no direct messages; they arrive; where its first channel is
  brief = 0;   // ms: at the edge of its range, each link ends after this long

  constructor(port) {
    this.server = createServer(s => this.#serve(s)).listen(port, '127.0.0.1');
  }
  get linked() { return this.sockets.size > 0; }

  /** type: 1 person, 2 repeater, 3 room, 4 sensor. ago: seconds since it was heard. hops 255: unknown. */
  contact(name, type, lat, lon, ago, hops = 255) { this.contacts.push({ name, type, lat, lon, ago, hops }); return this; }

  /** Out of range, or back. */
  away(yes) { this.near = !yes; if (yes) for (const s of this.sockets) s.destroy(); }
  send(...parts) {
    const f = Buffer.concat(parts.map(p => Buffer.from(p)));
    for (const s of this.sockets) s.write(Buffer.concat([Buffer.from([0x3e, f.length & 255, f.length >> 8]), f]));
  }
  /** A channel post: kept until the app fetches it, and handed over once. */
  post(text, channel = 0) {
    this.waiting.push(Buffer.concat([Buffer.from([17, 24, 0, 0, channel, 1, 0]), u32(now()), Buffer.from(text)]));
    this.#tell();
  }
  /** What some tool sends over a channel. */
  data(channel = 0) { this.waiting.push(Buffer.from([27, 24, 0, 0, channel, 0, 1, 0, 4, 1, 2, 3, 4])); this.#tell(); }
  #tell() { if (!this.busy) this.send([0x83]); }
  direct(name, text) {
    this.waiting.push(Buffer.concat([Buffer.from([16, 28, 0, 0]), key(name).subarray(0, 6), Buffer.from([1, 0]), u32(now()), Buffer.from(text)]));
    this.#tell();
  }
  /** Heard straight from a node, with this signal in dB. */
  advert(name, snr) {
    const c = this.contacts.find(c => c.name === name);
    this.send([0x88, Math.round(snr * 4) & 255, 0xb0, 0x11, 0], key(name), u32(now()), Buffer.alloc(64), [0x90 | c.type], i32(c.lat * 1e6), i32(c.lon * 1e6), Buffer.from(name));
  }
  /** A group text, sent on by these repeaters, in this order. Without any: by one that nobody knows. */
  packet(...via) { const way = via.length ? via.map(v => key(v)[0]) : [0xab]; this.send([0x88, 20, 0xb0, 0x15, way.length, ...way, 0x11, 0xde, 0xad], Buffer.alloc(16)); }

  #serve(s) {
    s.on('error', () => {});
    if (!this.near) { s.destroy(); return; }
    this.sockets.add(s); this.links++;
    if (this.brief) setTimeout(() => { if (this.brief) s.destroy(); }, this.brief);
    s.on('close', () => this.sockets.delete(s));
    s.write('!');
    let kept = Buffer.alloc(0);
    s.on('data', d => {
      kept = Buffer.concat([kept, d]);
      while (kept.length >= 3 && kept.length >= 3 + kept.readUInt16LE(1)) {
        const n = kept.readUInt16LE(1);
        this.#handle(kept.subarray(3, 3 + n));
        kept = kept.subarray(3 + n);
      }
    });
  }
  #handle(f) {
    this.asked.push(f[0]);
    const name = i => this.channels[i - this.slot];
    switch (f[0]) {
      case 22: return this.send([13, 10, 200, 8, 0, 0, 0, 0], fixed('7 Jun 2026', 12), fixed('Test Board', 40), fixed('v-test', 20), [0, 0]);
      case 1: return this.send([5, 1, 22, 22], key(this.name), i32(this.lat * 1e6), i32(this.lon * 1e6), [0, 0, 0, 0], u32(869618), u32(62500), [8, 5], Buffer.from(this.name));
      case 5: return this.send([9], u32(now()));
      case 4:
        this.send([2], u32(this.contacts.length));
        for (const c of this.contacts) this.send([3], key(c.name), [c.type, 0, c.hops], Buffer.alloc(64), fixed(c.name, 32), u32(now() - c.ago), i32(c.lat * 1e6), i32(c.lon * 1e6), u32(now() - c.ago));
        return this.send([4], u32(now()));
      case 31: return this.send([18, f[1]], fixed(name(f[1]) ?? '', 32), name(f[1]) ? key(name(f[1])).subarray(0, 16) : Buffer.alloc(16));
      case 20: return this.send([12, this.millivolts & 255, this.millivolts >> 8], u32(10), u32(100));
      case 10: return this.send(this.waiting.shift() ?? [10]);
      case 7: case 14: return this.send([0]);
      case 3: this.texts.push({ to: name(f[2]), text: f.subarray(7).toString() }); return this.send([0]);
      case 2: {
        if (this.refuses) return this.send([1, 2]);
        const to = this.contacts.find(c => key(c.name).subarray(0, 6).equals(f.subarray(7, 13))), ack = u32(0xa1b20000 + this.texts.length);
        this.texts.push({ to: to?.name, text: f.subarray(13).toString() });
        this.send([6, 1], ack, u32(5000));
        if (this.acks) setTimeout(() => this.send([0x82], ack, u32(900)), 700);
        return;
      }
      default: return this.send([1, 1]);
    }
  }
}
