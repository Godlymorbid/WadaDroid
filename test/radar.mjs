// SPDX-License-Identifier: GPL-3.0-or-later
// What the two tests of the radar wallpaper share: what it does, what it costs, and what is on the screen.
import { execFileSync } from 'node:child_process';
import { press, sh, sleep, must } from './lib.mjs';

const adb = process.argv[2];
export const ours = () => /app\.wadadroid\/(app\.wadadroid)?\.RadarWallpaper/.test(sh('shell', 'dumpsys wallpaper'));
/** What the log says it does now. */
export const says = () => sh('shell', 'logcat -d -s Widgets:I').split('\n').map(l => l.match(/wallpaper: ((?:moves|rests|waits|out of|has no).*)/)?.[1]?.trim()).filter(Boolean).at(-1) ?? '';
// How busy the app is, in ticks of 10 ms of processor time. The page sleeps when the app is not in sight.
export const ticks = () => { const f = sh('shell', 'cat /proc/$(pidof app.wadadroid)/stat').split(') ')[1].split(' '); return +f[11] + +f[12]; };
export const load = async s => { const a = ticks(); await sleep(s * 1000); return (ticks() - a) / s; };   // percent of one core
// The screen below the status bar, whose clock moves on.
let wide = 0;
export const screenWidth = () => wide;
export const picture = () => { const b = execFileSync(adb, ['exec-out', 'screencap'], { maxBuffer: 1 << 26 }); wide = b.readUInt32LE(0); return b.subarray(16 + wide * 4 * 150); };
/** Where two pictures differ: the box around it, and whether anything does in the column x above y. */
export const change = (a, b) => {
  const p = new Uint32Array(a.buffer.slice(a.byteOffset, a.byteOffset + a.length)), q = new Uint32Array(b.buffer.slice(b.byteOffset, b.byteOffset + b.length));
  const r = { left: 1e9, right: -1, top: 1e9, bottom: -1, above: (x, y) => { for (let i = x; i < y * wide; i += wide) if (p[i] !== q[i]) return true; return false; } };
  for (let i = 0; i < p.length; i++) if (p[i] !== q[i]) { const x = i % wide, y = (i - x) / wide; r.left = Math.min(r.left, x); r.right = Math.max(r.right, x); r.top = Math.min(r.top, y); r.bottom = Math.max(r.bottom, y); }
  return r;
};
export const box = r => `${r.left}-${r.right}, ${r.top}-${r.bottom}`;
/** From its settings through Android's own screens. */
export async function setIt(shot = () => {}) {
  must('on to Android', await press('Set wallpaper')); await sleep(4000); shot('p-preview');
  must('Android shows its preview', await press('Set wallpaper|Set as wallpaper|Apply')); shot('p-where');
  await press('Home screen and lock screen|Home & lock screens?', 3) || await press('Home screen', 3); await sleep(2500);
  must('it is set', ours());
}
