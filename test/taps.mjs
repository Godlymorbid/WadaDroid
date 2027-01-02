// SPDX-License-Identifier: GPL-3.0-or-later
// A tap on each widget opens the screen that shows more of it; and what wadamesh saved earlier gets into the app's own chats.
// See lib.mjs and softradio.mjs. Needs no mock node. Empties the emulator's home screen.
//   node test/taps.mjs <adb> [screenshot folder]      ONLY=Signal,Weather for some of them
import { home, app, attach, sh, sleep, check, must, finish, js, until, tapEl, shot, press, screen, texts, shows, withRadio, running, pin, emptyHome, connected, mode } from './lib.mjs';
import { SoftRadio } from './softradio.mjs';

const PORT = +(process.env.RADIO_PORT ?? 18770), only = process.env.ONLY?.split(',');
const radio = new SoftRadio(PORT).contact('Hilltop', 2, 52.40, 4.95, 600, 0).contact('Ana', 1, 52.36, 4.85, 1200, 2).contact('Ben', 1, 52.34, 4.93, 1200, 1);
const top = () => sh('shell', 'dumpsys activity activities | grep topResumedActivity || true').match(/app\.wadadroid\/\.(\w+)/)?.[1] ?? '';
const opens = async name => { for (let i = 0; i < 25; i++, await sleep(400)) if (top() === name) return true; return false; };
/** Taps the widget itself, a little below its middle. */
const tap = async () => {
  for (let i = 0; i < 4; i++, await sleep(1000)) {
    const all = [...screen().matchAll(/package="app\.wadadroid"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/g)].map(m => m.slice(1).map(Number));
    if (!all.length) continue;
    const [a, b, c, d] = all.sort((x, y) => (y[2] - y[0]) * (y[3] - y[1]) - (x[2] - x[0]) * (x[3] - x[1]))[0];
    sh('shell', `input tap ${(a + c) >> 1} ${Math.round(b + (d - b) * 0.55)}`); await sleep(1500);
    return true;
  }
  return false;
};

await withRadio(PORT);
radio.post('Harbor: net starts at eight'); radio.post('WX: 34\u00b0F, wind N 5 mph, RH 40%'); radio.direct('Ana', 'are you there?'); await sleep(4000);

const list = [   // name, what its setup needs, the screen, what has to be on it
  ['Mesh radar', null, 'PageScreen', /Mesh radar.*3 nodes.*Hilltop.*km|Mesh radar.*3 nodes.*Hilltop.*mi/],
  ['Heard last', null, 'PageScreen', /Hilltop.*Ana|Ana.*Hilltop|Ben/],
  ['Signal', null, 'PageScreen', /Signal/],
  ['Follow a node', 'Hilltop', 'PageScreen', /Hilltop.*Last heard.*Where.*Key/],
  ['Radio status', null, 'PageScreen', /Battery.*Nodes heard in 24 h.*Frequency.*MHz/],
  ['Radio battery', null, 'PageScreen', /Radio battery.*%/],
  ['Mesh traffic', null, 'PageScreen', /Mesh traffic/],
  ['Weather', '', 'PageScreen', /34/],
  ['Mesh messages', null, 'ChatScreen', /net starts at eight|are you there/],
  ['One chat', 'Ana', 'ChatScreen', /Ana.*are you there\?/],
  ['Mesh map', null, 'MainActivity', null],
];
for (const [name, set, where, what] of list) {
  if (only && !only.includes(name)) continue;
  await emptyHome(); await app(); await attach(); await running();
  const ok = await pin(name);
  if (set) await press(set, 5);
  if (set !== null) await press('Save', 3);
  await home();
  if (!check(`${name}: on the home screen`, ok && await tap())) { shot('t-' + name.replaceAll(' ', '-')); continue; }
  const there = await opens(where);
  check(`${name}: a tap opens ${where}`, there, top());
  if (what) { const t = await shows(what, 8000); check(`${name}: with its contents`, !!t, t ? '' : texts(screen()).join(' | ').slice(0, 300)); }
  else { await attach(); await running(); await sleep(6000); check(`${name}: the page was told once`, await js('WadaNative.wantsMap()===false')); }
  shot('t-' + name.replaceAll(' ', '-'));
  if (name === 'Follow a node') { sh('shell', 'input keyevent BACK'); await sleep(800); }
  if (name === 'Mesh radar') {
    radio.packet('Hilltop'); await sleep(700); shot('t-radar-packet');
    await press('Hilltop'); check('a node in the list opens its own page', !!await shows(/Hilltop.*Last heard/)); sh('shell', 'input keyevent BACK'); await sleep(1000);
    await press('Widget settings'); check('and the widget can be changed from here', await opens('WidgetSetup') || /Setup/.test(top()), top());
  }
}

// What wadamesh has saved goes into the app's own chats once: as if the app were updated from a version without them.
if (!only || only.includes('history')) {
  await app(); await attach(); await running(); await sleep(1500);
  must('wadamesh has saved it', await until(`wadamesh.findInStorage('are you there?').length`, 15000));
  await home(); sh('shell', 'am force-stop app.wadadroid'); await sleep(1000);
  sh('shell', `run-as app.wadadroid sh -c 'rm -rf files/mesh databases/chats.db* shared_prefs/widgets.xml'`);
  await app(); await attach(); await running(); await connected('Bluetooth'); await sleep(9000);
  await tapEl('#wd-chats'); const t = await shows(/net starts at eight|34/);
  check('older messages of a channel are there', /Public/.test(t) && !/No messages/.test(t), t.slice(0, 200));
  await press('Ana'); check('and those of a contact', !!await shows(/are you there\?/)); shot('t-history');
  const n = texts(screen()).filter(s => s === 'are you there?').length; check('once', n === 1, String(n));
}
finish();
