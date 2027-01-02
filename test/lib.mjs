// SPDX-License-Identifier: GPL-3.0-or-later
// Shared by tour.mjs and links.mjs: drives a debug build in an emulator, against wadamesh's mock node
// (web/mesh/test/mock_ws_node.py 18765 on this computer = 10.0.2.2 in the emulator).
//   node test/<name>.mjs <adb> [screenshot folder]      (Node 22+)
import { execFileSync } from 'node:child_process';
import { writeFileSync } from 'node:fs';
const [adb, shots] = process.argv.slice(2);
const sh = (...a) => execFileSync(adb, a, { encoding: 'utf8', timeout: 60000 }).trim();
const sleep = ms => new Promise(r => setTimeout(r, ms));
let ws, seq = 0, waits = new Map(), failed = 0, bar = null;

function check(name, ok, extra = '') { console.log(`${ok ? 'PASS' : 'FAIL'}  ${name} ${extra}`); if (!ok) failed++; return ok; }
// Later steps depend on this one: stop here instead of waiting out every timeout.
function must(name, ok, extra) { if (!check(name, ok, extra)) finish(); }
function finish() { console.log(failed ? `${failed} FAILED` : 'ALL PASSED'); process.exit(failed ? 1 : 0); }
async function attach() {
  for (let i = 0; i < 60; i++) {
    try {
      const pid = sh('shell', 'pidof', 'app.wadadroid');
      sh('forward', 'tcp:9333', 'localabstract:webview_devtools_remote_' + pid);
      const page = (await (await fetch('http://127.0.0.1:9333/json')).json()).find(p => p.url.startsWith('http://localhost'));
      ws = new WebSocket(page.webSocketDebuggerUrl);
      await new Promise((ok, no) => { ws.onopen = ok; ws.onerror = no; });
      ws.onmessage = m => { const d = JSON.parse(m.data); waits.get(d.id)?.(d); waits.delete(d.id); };
      return;
    } catch { await sleep(500); }
  }
  throw new Error('no page to attach to');
}
const js = expression => cdp('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true, userGesture: true });
async function cdp(method, params) {
  const id = ++seq;
  const r = await new Promise((ok, no) => {
    waits.set(id, ok); setTimeout(() => no(new Error('timeout: ' + (params.expression ?? method))), 15000);
    ws.send(JSON.stringify({ id, method, params }));
  });
  if (r.error) throw new Error(r.error.message);
  if (r.result?.exceptionDetails) throw new Error(r.result.exceptionDetails.exception?.description ?? 'js error');
  return r.result?.result?.value;
}
async function until(expr, ms = 20000) {
  const end = Date.now() + ms;
  while (Date.now() < end) { try { const v = await js(expr); if (v) return v; } catch {} await sleep(300); }
  return null;
}
// Real touches, through Android's own input: page position -> screen pixels.
async function tapCss(x, y) {
  const dpr = await js('devicePixelRatio');
  const off = (bar ??= sh('shell', 'dumpsys', 'window').match(/statusBars frame=\[\d+,\d+\]\[\d+,(\d+)\]/));
  const at = [String(Math.round(x * dpr)), String(Math.round(y * dpr + (off ? +off[1] : 0)))];
  sh('shell', 'input', 'swipe', ...at, ...at, '120');   // held: wadamesh looks once per frame, and a busy emulator drops some
}
async function tapText(t) {
  const p = await until(`(()=>{const p=wadamesh.findText(${JSON.stringify(t)}); if(!p) return null; const r=document.getElementById('screen').getBoundingClientRect(), s=wadamesh.size(); return [r.left+p[0]*r.width/s[0], r.top+p[1]*r.height/s[1]]})()`, 10000);
  if (p) await tapCss(...p);
  return !!p;
}
async function tapEl(sel) { await tapCss(...await js(`(()=>{const e=document.querySelector(${JSON.stringify(sel)}); e.scrollIntoView({block:'nearest'}); const r=e.getBoundingClientRect(); return [r.left+r.width/2,r.top+r.height/2]})()`)); }
function shot(name) {
  if (!shots) return;
  writeFileSync(`${shots}/${name}.png`, execFileSync(adb, ['exec-out', 'screencap', '-p'], { maxBuffer: 1 << 26 }));
}
const running = () => until('window.wadamesh && wadamesh.running()', 45000);

const restart = () => { sh('shell', 'am', 'force-stop', 'app.wadadroid'); sh('shell', 'am', 'start', '-W', '-n', 'app.wadadroid/.MainActivity'); return attach(); };
// Close it before clearing it: Android kills a cleared task a little later, and would hit the new one.
const fresh = async () => { sh('shell', 'am', 'force-stop', 'app.wadadroid'); await sleep(1000); sh('shell', 'pm', 'clear', 'app.wadadroid'); await sleep(1000); return restart(); };
/** The screen that asks for a radio. Nothing of wadamesh runs then. */
const started = () => until("document.readyState==='complete' && document.body.classList.contains('wd-start') && !window.wadamesh", 30000);
const MOCK = '10.0.2.2:' + (process.env.MOCK_PORT ?? 18765);
/** A cleared app that is set to use the mock node, and wadamesh running. */
async function node() {
  await fresh(); must('it asks for a radio', await started());
  await js(`localStorage.setItem('wadamesh.backend', JSON.stringify({kind:'ws', arg:'ws://${MOCK}/'})); setTimeout(() => location.reload(), 50); 1`);
  must('the UI starts', await running()); must('on the mock node', await connected('Wi-Fi'), await mode());
}
const mode = () => js(`document.getElementById('mode').textContent`);
const connected = via => until(`/Connected: (Mock|Test) Node over ${via}/i.test(document.getElementById('mode').textContent)`, 20000);
// Again until it has worked: right after a start the UI misses some taps.
async function leave(t) {
  for (let i = 0; i < 5 && await js(`!!wadamesh.findText(${JSON.stringify(t)})`); i++) { await tapText(t); await sleep(1500); }
  return !await js(`!!wadamesh.findText(${JSON.stringify(t)})`);
}
// Android's own word for it, not the page's.
const keyboard = () => /mInputShown=true/.test(sh('shell', 'dumpsys', 'input_method'));
const plane = on => sh('shell', 'cmd connectivity airplane-mode ' + (on ? 'enable' : 'disable'));
const screen = () => { sh('shell', 'uiautomator dump /sdcard/ui.xml'); return sh('shell', 'cat /sdcard/ui.xml'); };
const texts = xml => [...xml.matchAll(/(?:text|content-desc)="([^"]+)"/g)].map(m => m[1]);
async function press(pattern, tries = 8) {   // a button of Android's own, or of the launcher
  for (let i = 0; i < tries; i++, await sleep(700)) {
    const m = screen().match(new RegExp(`(?:text|content-desc)="(?:${pattern})"[^>]*bounds="\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]"`, 'i'));
    if (m) { sh('shell', `input tap ${(+m[1] + +m[3]) >> 1} ${(+m[2] + +m[4]) >> 1}`); await sleep(1200); return true; }
  }
  return false;
}
const home = async () => {   // the launcher puts new widgets on its last page
  sh('shell', 'input keyevent HOME'); await sleep(2000);
  for (let i = 0; i < 3 && !screen().includes('app.wadadroid'); i++) { sh('shell', 'input swipe 900 1500 150 1500 200'); await sleep(1500); }
};
const shows = async (pattern, ms = 15000) => { const end = Date.now() + ms; let t; do { t = texts(screen()).join(' | '); if (pattern.test(t)) return t; await sleep(700); } while (Date.now() < end); return ''; };
const app = async () => { sh('shell', 'am start -W -n app.wadadroid/.MainActivity'); await sleep(1500); };
/** An emulator's home screen without the widgets of earlier tests. */
async function emptyHome() {
  const launcher = sh('shell', 'cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME').split('\n').at(-1).split('/')[0];
  sh('shell', 'pm clear ' + launcher); sh('shell', 'input keyevent HOME'); await sleep(4000);
}
/** The app, connected to the radio in software, without any widget. */
async function withRadio(port, host = '10.0.2.2') {
  await emptyHome(); await fresh(); await started();
  sh('shell', `run-as app.wadadroid sh -c 'echo ${host}:${port} > files/test-radio'`);
  sh('shell', 'pm grant app.wadadroid android.permission.POST_NOTIFICATIONS');
  await restart(); must('it asks for a radio', await started());
  await tapEl('#wd-connect'); await sleep(700); await tapEl('[data-kind="ble"]');
  must('connected', await connected('Bluetooth'), await mode()); await sleep(1500); await leave('Skip');
}
/** Puts a widget on the home screen the way a user does it from the app. */
async function pin(name) {
  await tapEl('#btn-more'); await sleep(600); await tapEl('#wd-widgets'); await sleep(900);
  for (let i = 0; i < 4 && !texts(screen()).includes(name); i++) { sh('shell', 'input swipe 500 1500 500 1000 300'); await sleep(700); }
  const ok = await press(name, 2) && await press('Add to home screen|Add automatically|Add');
  await sleep(1200);
  return ok;
}
export { started, node, MOCK, plane, screen, texts, press, home, shows, app, pin, emptyHome, withRadio, leave, keyboard, attach, sh, sleep, check, must, finish, js, cdp, until, tapCss, tapText, tapEl, shot, running, restart, fresh, mode, connected };
