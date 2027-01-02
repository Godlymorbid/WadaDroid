// SPDX-License-Identifier: GPL-3.0-or-later
// Puts WadaDroid's name and logo where wadamesh's web build shows its own, and takes out its demo mesh: without a
// radio the page stops before the engine, at a screen that asks for one (index.html). Run once after copying a new build
// into app/src/main/assets/web:   node tools/rename.mjs
// Not changed: addresses of wadamesh's servers and the names under which data is stored. Downloaded
// languages get the same change while the app runs (Names.java), since they are looked up by the English text.
import { readFileSync, writeFileSync } from 'node:fs';
const web = new URL('../app/src/main/assets/web/', import.meta.url), at = f => new URL(f, web);
const stop = why => { throw new Error(why + ': nothing was written'); };

// ---- the page
const note = '// Changed for WadaDroid by tools/rename.mjs: the name in the messages people see, and no demo.\n';
let app = readFileSync(at('app.js'), 'utf8');
if (app.startsWith(note)) stop('already done');
const swap = (from, to) => { const n = app.split(from).length - 1; if (n !== 1) stop(`"${from}" is there ${n} times`); app = app.replace(from, () => to); };
swap("'USB and Bluetooth need Chrome or Edge; this browser can connect over Wi-Fi.'", "'This phone has no USB (OTG) and no Bluetooth for radios: it can connect over Wi-Fi.'");
swap("'Bluetooth needs Chrome or Edge.'", "'This phone has no Bluetooth for radios.'");
swap("'USB needs Chrome or Edge on a computer.'", "'This phone cannot use a USB radio: it has no USB host (OTG).'");
swap("'This browser cannot run wadamesh'", "'This phone cannot run WadaDroid'");
swap("'Could not load wadamesh'", "'Could not load WadaDroid'");
swap("'wadamesh could not start here'", "'WadaDroid could not start here'");
swap("'wadamesh could not start'", "'WadaDroid could not start'");
swap("'wadamesh stopped'", "'WadaDroid stopped'");
swap("'Loading wadamesh'", "'Loading WadaDroid'");
swap("' is not a wadamesh browser backup.'", "' is not a WadaDroid backup.'");
swap("'wadamesh-browser-' + who", "'WadaDroid-' + who");

// ---- no demo
swap("  if (typeof WebAssembly !== 'object') {\n", "  if (!choice) { document.body.classList.add('wd-start'); return; }\n  if (typeof WebAssembly !== 'object') {\n");
swap("'Connecting to your node' : 'Back to the demo'", "'Connecting to your node' : 'Disconnecting'");
swap("back.textContent = 'Back to the demo'", "back.textContent = 'Disconnect'");
swap('The demo works, but resets on reload.', 'WadaDroid works, but forgets everything when it restarts.');
swap("    $('btn-reset').hidden = true;\n", '');
const reset = app.indexOf("  $('btn-reset2').hidden"), after = app.indexOf('  // ---- files: ');
if (reset < 0 || after < reset || after - reset > 900) stop('the reset button is not where it was');
app = app.slice(0, reset) + app.slice(after);

// ---- no message lost when the page starts over (android-bridge.js wdLeaving), or when a node comes by another kind of link
swap("    running = false;\n    setStatus(why, '', true);\n    try { if (M && M._wadaWebFlush) M._wadaWebFlush(); } catch (e) {}\n    persist(function () { location.reload(); });\n",
  "    running = false;\n    setStatus(why, '', true);\n    window.wdLeaving(function () {\n      try { if (M && M._wadaWebFlush) M._wadaWebFlush(); } catch (e) {}\n      persist(function () { location.reload(); });\n    });\n");
swap("    running = false;\n    setStatus(next ? 'Connecting to your node' : 'Disconnecting', '', true);\n    try { if (M && M._wadaWebFlush) M._wadaWebFlush(); } catch (e) {}\n    persist(function () { location.reload(); });\n",
  "    running = false;\n    setStatus(next ? 'Connecting to your node' : 'Disconnecting', '', true);\n    window.wdLeaving(function () {\n      try { if (M && M._wadaWebFlush) M._wadaWebFlush(); } catch (e) {}\n      persist(function () { location.reload(); });\n    });\n");
swap("        setStatus('Restarting', '', true);\n        persist(function () { location.reload(); });\n",
  "        setStatus('Restarting', '', true);\n        window.wdLeaving(function () { persist(function () { location.reload(); }); });\n");
swap("    resetting = true;   // nothing else writes or saves from here\n",
  "    resetting = true;   // nothing else writes or saves from here\n    window.wdLeaving();\n");
swap("        if (!first) { toast(",
  "        // A node this phone knows from another kind of link has its chats there; what this session writes in\n        // node-new would be thrown away on the next start.\n        var known = false;\n        try { M.FS.stat(nodeDir(choice)); known = true; } catch (e) {}\n        if (first && known) switchTo(choice);\n        if (!first) { toast(");

// ---- the logo while the page loads: wadamesh's two squares, the first without its top, the second with an upright: WD
let logo = readFileSync(at('wadamesh-mark.svg'), 'utf8').replace('aria-label="WADAMESH"', 'aria-label="WadaDroid"');
const oldTop = 'd="M10 60 L50 12 L90 60 L130 12 L170 60"', circles = / *<circle (?:class="wm-ping c1" )?cx="50" cy="12" r="7"\/>/g;
if (logo.split(oldTop).length !== 3 || logo.match(circles)?.length !== 2) stop('the logo has changed');
logo = logo.replaceAll(oldTop, 'd="M130 108 L130 12 L170 60"').replace(circles, '');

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

// The logo the engine draws, as lists of 16-bit numbers: the upper line (five points, left to right) and the
// seven dots, for the opening animation and for the lock screen (the build of 2026-12-31 has none there). The dot that WD does not have goes out of sight.
const AWAY = -2000;
const DRAWN = [
  [[0, 42, 35, 0, 70, 42, 105, 0, 140, 42], [105, 84, 105, 42, 105, 0, 120, 18, 140, 42]],
  [[0, 42, 35, 0, 35, 84, 70, 42, 105, 0, 105, 84, 140, 42], [0, 42, AWAY, 0, 35, 84, 70, 42, 105, 0, 105, 84, 140, 42]],
  [[10, 60, 50, 12, 90, 60, 130, 12, 170, 60], [130, 108, 130, 60, 130, 12, 150, 36, 170, 60]],
  [[10, 60, 0, 90, 60, 600, 170, 60, 1200, 50, 12, 300, 130, 12, 900, 50, 108, 300, 130, 108, 900],
    [10, 60, 0, 90, 60, 600, 170, 60, 1200, AWAY, 12, 300, 130, 12, 900, 50, 108, 300, 130, 108, 900]],
];
const memory = Buffer.alloc(low);   // as it is after the start: the file leaves out zeros
for (const s of segs) b.copy(memory, s.addr, s.p, s.p + s.len);
const shorts = a => { const r = Buffer.alloc(a.length * 2); a.forEach((v, k) => r.writeInt16LE(v, k * 2)); return r; };
const added = [[low, extra]];
for (const [n, [from, to]] of DRAWN.entries()) {
  const was = shorts(from), a = memory.indexOf(was);
  if (a < 0 && n > 1) { console.log(`No lock screen logo: ${from}`); continue; }
  if (a < 0 || memory.indexOf(was, a + 1) >= 0) stop(`the logo's ${from} is not there once`);
  added.push([a, shorts(to)]);      // later data goes over earlier data
  if (n === 0) upright(refs(a)[0][0]);
}

/** The opening animation's lines: the compiler wrote the points into the code that draws them, one line after the other. */
function upright(f) {
  const all = hex => { const pat = Buffer.from(hex.replaceAll(' ', ''), 'hex'), out = []; for (let o = f.p; (o = b.indexOf(pat, o)) >= 0 && o < f.p + f.n; o++) out.push([o, pat.length]); return out; };
  // get 8, get 5, get 1, get 7, call lv_draw_line: the first two lines, the top of the first square. Nothing instead (nop).
  const lines = all('20 08 20 05 20 01 20 07 10 d6 14');
  // The third line starts at x = get 11 (70), y = get 0 (42); get 4 and get 6 are the corner of the drawing.
  const third = all('20 01 20 00 3b 01 02 20 01 20 0b 3b 01 00 20 01 20 0e 3b 01 8a 01 20 01 20 04 41 f0 00 6a 22 07');
  if (lines.length !== 2 || third.length !== 1 || lines[1][0] > third[0][0]) stop('the opening animation draws its lines in another way');
  for (const [o, len] of lines) f.edits.push([o, len, Buffer.alloc(len, 1)]);
  // ... and now at the bottom dot: y = get 6 + 91 (84 and the margin of 7), x = get 4 + 112 (105 and 7).
  f.edits.push([third[0][0], 14, Buffer.from('2001 2006 41db00 6a 3b0102 2001 2004 41f000 6a 3b0100'.replaceAll(' ', ''), 'hex')]);
}
ends[0][0].edits.push([ends[0][1], ends[0][2], low + Math.ceil(extra.length / 16) * 16]);
const code = [ub(fns.length)];
for (const f of fns) {
  const parts = [];
  let o = f.p;
  for (const [pos, len, v] of f.edits.sort((x, y) => x[0] - y[0])) { parts.push(b.subarray(o, pos), ...(Buffer.isBuffer(v) ? [v] : [Buffer.from([0x41]), ib(v)])); o = pos + len; }
  const body = Buffer.concat([...parts, b.subarray(o, f.p + f.n)]);
  code.push(ub(body.length), body);
}
const d = sec(11), data = [ub(count + added.length), b.subarray(dataStart, d.p + d.n), ...added.flatMap(([a, bytes]) => [Buffer.from([0, 0x41]), ib(a), Buffer.from([0x0b]), ub(bytes.length), bytes])];
const out = [b.subarray(0, 8)];
for (const s of sections) {
  const body = s.id === 10 ? Buffer.concat(code) : s.id === 11 ? Buffer.concat(data) : s.id === 12 ? ub(count + added.length) : b.subarray(s.p, s.p + s.n);
  out.push(Buffer.from([s.id]), ub(body.length), body);
}
const wasm = Buffer.concat(out);
await WebAssembly.compile(wasm);   // refuses a broken file
writeFileSync(at('nt/wadamesh.wasm'), wasm);
writeFileSync(at('app.js'), note + app);
writeFileSync(at('wadamesh-mark.svg'), logo);
console.log(`Done: ${old.length} -> ${wasm.length} bytes, ${extra.length} bytes of text moved, ${fns.reduce((n, f) => n + f.edits.length, 0)} places in the code changed.`);
