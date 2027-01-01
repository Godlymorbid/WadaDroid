// SPDX-License-Identifier: GPL-3.0-or-later
// The home-screen widgets, fed by wadamesh's mock node over Wi-Fi. See lib.mjs. Needs the mock node.
import { attach, leave, sh, sleep, check, must, finish, js, until, tapEl, shot, running, fresh, connected, mode } from './lib.mjs';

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
  for (let i = 0; i < 3 && !/app.wadadroid.*mesh|as of/i.test(screen()); i++) { sh('shell', 'input swipe 900 1500 150 1500 200'); await sleep(1500); }
};
const shows = async (pattern, ms = 15000) => { const end = Date.now() + ms; let t; do { t = texts(screen()).join(' | '); if (pattern.test(t)) return t; await sleep(700); } while (Date.now() < end); return ''; };
const app = async () => { sh('shell', 'am start -W -n app.wadadroid/.MainActivity'); await sleep(1500); };
process.on('exit', () => { try { plane(false); } catch {} });

plane(false);
await fresh(); must('the UI starts', await running()); await sleep(1500); await leave('Skip');
await js('wadamesh.persist()');
const files = () => { try { return sh('shell', 'run-as app.wadadroid ls files/mesh'); } catch { return ''; } };
check('the demo leaves nothing for the widgets', !files().includes('.json'), files());

await tapEl('#btn-connect'); await sleep(700);
await js(`document.getElementById('ws-host').value='10.0.2.2:${process.env.MOCK_PORT ?? 18765}'`);
await tapEl('[data-kind="ws"]');
must('connected over Wi-Fi', await connected('Wi-Fi'), await mode());
await until(`wadamesh.findInStorage('hello from the mock').length`, 15000); await sleep(2000);

const names = ['Mesh radar', 'Weather', 'Messages', 'Radio status'];
for (const [i, name] of names.entries()) {
  await tapEl('#btn-more'); await sleep(600); await tapEl('#wd-widgets'); await sleep(900);
  const rows = texts(screen());
  if (i === 0) { check('the app offers four widgets', rows.length >= 5, rows.join(' | ')); shot('w-offer'); }
  const row = rows.find(r => new RegExp(name.split(' ').at(-1), 'i').test(r));
  check(`${name}: offered`, row && await press(row.replace(/[()?+.*]/g, '\\$&')), row);
  check(`${name}: the home screen takes it`, await press('Add to home screen|Add automatically|Add'));
  await app();
}
await home(); await shows(/hello from the mock/); await sleep(1500); shot('w-home');
const seen = () => texts(screen()).join(' | ');
let t = seen();
console.log('      on the home screen:', t);
check('the radar says what was heard', /node|heard/i.test(t));
check('messages show the last one', /hello from the mock/.test(t));
check('times are given', /as of|\d{1,2}:\d{2}/.test(t));
check('the weather asks to be set up', /set up the weather/i.test(t));
check('no widget failed to load', !/Can't load widget|Problem loading/i.test(t) && !/Problem|Can.t show content/i.test(t));

// without internet, and after the app has been closed
plane(true);
sh('shell', 'am kill app.wadadroid'); await sleep(2500);
t = seen();
check('all of it is still there without internet and without the app', /hello from the mock/.test(t) && /node|heard/i.test(t)); shot('w-offline');
const inFront = async () => { for (let i = 0; i < 40; i++, await sleep(500)) if (sh('shell', 'dumpsys activity activities | grep topResumedActivity || true').includes('app.wadadroid')) return true; return false; };
check('a tap on a widget opens the app', await press('[^"]*hello from the mock[^"]*') && await inFront()); shot('w-tapped');

// the weather: first as a station posts it in a channel, then as a forecast for a neutral place
plane(false); await app(); await attach(); await running();   // a new process since it was closed
must('connected again', await connected('Wi-Fi'), await mode());
const post = 'WX: 34' + String.fromCharCode(176) + 'F, wind N 5 mph, RH 40%';
await js(`(()=>{const t=new TextEncoder().encode(${JSON.stringify(post)}), n=Math.floor(Date.now()/1000);
  const f=new Uint8Array([17,22,0,0,1,1,0,n&255,n>>8&255,n>>16&255,n>>>24,...t]); WadaNative.wsData(false, btoa(String.fromCharCode(...f)))})()`);
await sleep(1000); await home();
check('a tap opens the setup', await press('Tap to set up the weather') && await shows(/Weather heard on the mesh/)); shot('w-weather-setup');
check('it can be saved', await press('Save'));
await home(); check('the weather heard on the mesh is shown', /34/.test(await shows(/34/))); await sleep(800); shot('w-weather-heard');
await press('34[^"]{0,3}'); await shows(/Forecast from the internet/); await press('Weather heard on the mesh'); await press('Forecast from the internet');
must('the place field is there', await press('City or postal code')); sh('shell', 'input text London'); await sleep(500); sh('shell', 'input keyevent ENTER');
must('a place is found', /London, England/.test(await shows(/London, England/))); shot('w-weather-place');
await press('London, England[^"]*'); await press('Save'); await home();
check('a forecast is shown', await shows(/\d+.{0,2} \| (?!Wind)[A-Z][a-z]+[^|]* \| as of/, 25000)); await sleep(1500); shot('w-weather-forecast');

// forgetting
await app(); await until('wadamesh.running()'); await tapEl('#btn-more'); await sleep(600); await tapEl('#wd-widgets'); await sleep(900);
check('the copy can be cleared', await press('Clear their messages')); await sleep(1500); await home(); await sleep(1500);
check('and the messages are gone from the home screen', !/hello from the mock/.test(seen())); shot('w-cleared');
finish();
