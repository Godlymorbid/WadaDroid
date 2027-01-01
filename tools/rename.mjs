// SPDX-License-Identifier: GPL-3.0-or-later
// Puts WadaDroid's name where wadamesh's web build shows its own. Run once after copying a new build
// into app/src/main/assets/web:   node tools/rename.mjs
// Not changed: addresses of wadamesh's servers and the names under which data is stored. Downloaded
// languages get the same change while the app runs (Names.java), since they are looked up by the English text.
import { readFileSync, writeFileSync } from 'node:fs';
const web = new URL('../app/src/main/assets/web/', import.meta.url), at = f => new URL(f, web);
const stop = why => { throw new Error(why + ': nothing was written'); };

// ---- the page
const note = '// Changed for WadaDroid by tools/rename.mjs: the name in the messages people see.\n';
let app = readFileSync(at('app.js'), 'utf8');
if (app.startsWith(note)) stop('already done');
const swap = (from, to) => { const n = app.split(from).length - 1; if (n !== 1) stop(`"${from}" is there ${n} times`); app = app.replace(from, () => to); };
swap("'This browser cannot run wadamesh'", "'This phone cannot run WadaDroid'");
swap("'Could not load wadamesh'", "'Could not load WadaDroid'");
swap("'wadamesh could not start here'", "'WadaDroid could not start here'");
swap("'wadamesh could not start'", "'WadaDroid could not start'");
swap("'wadamesh stopped'", "'WadaDroid stopped'");
swap("'Loading wadamesh'", "'Loading WadaDroid'");
swap("' is not a wadamesh browser backup.'", "' is not a WadaDroid backup.'");
swap("'wadamesh-browser-' + who", "'WadaDroid-' + who");

// ---- the engine: texts in a compiled file. A text that fits stays where it is; a longer one moves to
// the far end of the stack, which becomes that much shorter, and the code is pointed at it.
const SHORTER = [
  ['wadamesh web', 'WadaDroid'],
  ['Fetching the app list from firmware.wadamesh.com', 'Fetching the app list from the Store'],
];
const INSIDE = [['tiles come from the wadamesh proxy', 'tiles come from a map server']];
const LONGER = [   // how the text begins, what to replace in it, by what
  ['WADA#15B6A6 MESH#', 'MESH', 'DROID'],
  ['Welcome to WADAMESH', 'WADAMESH', 'WADADROID'],
  ['Build\n', 'WADAMESH', 'WADADROID'],
  ['WADAMESH terminal', 'WADAMESH', 'WADADROID'],
];
const STACK = 2 << 20;
const old = readFileSync(at('nt/wadamesh.wasm')), b = Buffer.from(old);
let p = 8;
const u = () => { let r = 0, s = 1, x; do { x = b[p++]; r += (x & 127) * s; s *= 128; } while (x & 128); return r; };
const i = () => { let r = 0, s = 0, x; do { x = b[p++]; r |= (x & 127) << s; s += 7; } while (x & 128); return s < 32 && x & 64 ? r | -1 << s : r; };
const ub = v => { const r = []; do { r.push(v % 128 | (v > 127 ? 128 : 0)); v = Math.floor(v / 128); } while (v); return Buffer.from(r); };
const ib = v => { const r = []; for (;;) { const x = v & 127; v >>= 7; if (v === 0 && !(x & 64) || v === -1 && x & 64) { r.push(x); return Buffer.from(r); } r.push(x | 128); } };
const sections = [];
while (p < b.length) { const id = b[p++], n = u(); sections.push({ id, p, n }); p += n; }
const sec = id => sections.find(s => s.id === id);
p = sec(6).p; u(); p += 2;
if (b[p++] !== 0x41) stop('no stack pointer');
const top = i();
p = sec(10).p;
const fns = [];
for (let n = u(); n--;) { const len = u(); fns.push({ p, n: len, edits: [] }); p += len; }
p = sec(11).p;
const count = u(), dataStart = p, segs = [];
for (let n = count; n--;) {
  if (u() !== 0 || b[p++] !== 0x41) stop('a kind of data this does not know');
  const addr = i(); p++;
  const len = u(); segs.push({ addr, p, len }); p += len;
}
const addrOf = o => { const s = segs.find(s => o >= s.p && o < s.p + s.len); return s ? s.addr + o - s.p : stop('not in the data'); };
/** Where the code loads this number: [function, position, length]. */
const refs = v => {
  const pat = Buffer.concat([Buffer.from([0x41]), ib(v)]), out = [];
  for (let o = sec(10).p; (o = b.indexOf(pat, o)) >= 0 && o < sec(10).p + sec(10).n; o++) out.push([fns.find(f => o >= f.p && o < f.p + f.n), o, pat.length]);
  return out;
};
/** How many words of the data hold this number. */
const words = v => { let n = 0; for (const s of segs) for (let o = s.p + (4 - s.addr % 4) % 4; o + 4 <= s.p + s.len; o += 4) if (b.readInt32LE(o) === v) n++; return n; };
/** The one text that begins like this: [position, length]. */
const text = start => {
  const pat = Buffer.from('\0' + start, 'latin1'), found = [];
  for (let o = sec(11).p; (o = b.indexOf(pat, o)) >= 0; o++) found.push(o + 1);
  if (found.length !== 1) stop(`"${start}" is there ${found.length} times`);
  return [found[0], b.indexOf(0, found[0]) - found[0]];
};
const loads = pos => b[pos] >= 0x28 && b[pos] <= 0x35;   // the code reads memory right there
for (const [from, to] of SHORTER) {
  const [o, n] = text(from + '\0'), a = addrOf(o);
  // Copies of its whole length may read from its middle; they then copy the new name and zeros.
  for (let k = 1; k < n; k++) if (words(a + k) || refs(a + k).some(([, pos, len]) => !loads(pos + len))) stop(`something uses the end of "${from}"`);
  for (const [, pos, len] of refs(a)) {   // the compiler may have put the first letter into the code: load address, keep it, load letter
    const k = pos + len + 2, first = ib(from.charCodeAt(0));
    if (b[pos + len] === 0x21 && b[k] === 0x41 && b.subarray(k + 1, k + 1 + first.length).equals(first)) ib(to.charCodeAt(0)).copy(b, k + 1);
  }
  b.fill(0, o, o + n); b.write(to, o, 'latin1');
}
for (const [from, to] of INSIDE) {
  const o = b.indexOf(from);
  if (o < 0 || b.indexOf(from, o + 1) >= 0) stop(`"${from}" is not there once`);
  const end = b.indexOf(0, o), now = Buffer.concat([Buffer.from(to), b.subarray(o + from.length, end)]);
  b.fill(0, o, end); now.copy(b, o);
}
const low = top - STACK, ends = refs(low);
if (ends.length !== 1 || segs.some(s => s.addr + s.len > low)) stop('the stack is not where it was');
const moved = [];
let free = low;
for (const [start, from, to] of LONGER) {
  const [o, n] = text(start), was = b.toString('latin1', o, o + n), addr = addrOf(o), use = refs(addr);
  if (was.split(from).length !== 2) stop(`"${from}" is not in "${start}" once`);
  if (!use.length || words(addr)) stop(`"${start}" is used in another way`);
  for (const [f, pos, len] of use) {
    if (loads(pos + len)) stop(`"${start}" is copied by its length`);
    f.edits.push([pos, len, free]);
  }
  // A text that another one ends with is stored only once: "WADAMESH" is the end of "Welcome to WADAMESH".
  // (Ends without the name can go on using the old text, which is still there.)
  for (let k = 1; k <= was.indexOf(from); k++) {
    if (words(addr + k)) stop(`something uses the end of "${start}"`);
    for (const [f, pos, len] of refs(addr + k)) f.edits.push([pos, len, free + k]);
  }
  const bytes = Buffer.from(was.replace(from, to) + '\0', 'latin1');
  moved.push(bytes); free += bytes.length;
}
const extra = Buffer.concat(moved);
ends[0][0].edits.push([ends[0][1], ends[0][2], low + Math.ceil(extra.length / 16) * 16]);
const code = [ub(fns.length)];
for (const f of fns) {
  const parts = [];
  let o = f.p;
  for (const [pos, len, v] of f.edits.sort((x, y) => x[0] - y[0])) { parts.push(b.subarray(o, pos), Buffer.from([0x41]), ib(v)); o = pos + len; }
  const body = Buffer.concat([...parts, b.subarray(o, f.p + f.n)]);
  code.push(ub(body.length), body);
}
const d = sec(11), data = [ub(count + 1), b.subarray(dataStart, d.p + d.n), Buffer.from([0, 0x41]), ib(low), Buffer.from([0x0b]), ub(extra.length), extra];
const out = [b.subarray(0, 8)];
for (const s of sections) {
  const body = s.id === 10 ? Buffer.concat(code) : s.id === 11 ? Buffer.concat(data) : s.id === 12 ? ub(count + 1) : b.subarray(s.p, s.p + s.n);
  out.push(Buffer.from([s.id]), ub(body.length), body);
}
const wasm = Buffer.concat(out);
await WebAssembly.compile(wasm);   // refuses a broken file
writeFileSync(at('nt/wadamesh.wasm'), wasm);
writeFileSync(at('app.js'), note + app);
console.log(`Done: ${old.length} -> ${wasm.length} bytes, ${extra.length} bytes of text moved, ${fns.reduce((n, f) => n + f.edits.length, 0)} places in the code changed.`);
