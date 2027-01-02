// SPDX-License-Identifier: GPL-3.0-or-later
// The home-screen widgets, fed by wadamesh's mock node over Wi-Fi. See lib.mjs. Needs the mock node.
import { plane, screen, texts, press, home, shows, app, pin, emptyHome, attach, leave, sh, sleep, check, must, finish, js, until, tapEl, shot, running, fresh, connected, mode, started } from './lib.mjs';

process.on('exit', () => { try { plane(false); } catch {} });

plane(false);
await emptyHome(); await fresh(); must('it asks for a radio', await started()); await sleep(1500);
const files = () => { try { return sh('shell', 'run-as app.wadadroid ls files/mesh'); } catch { return ''; } };
check('without a radio there is nothing for the widgets', !files().includes('.json'), files());

await tapEl('#wd-connect'); await sleep(700);
await js(`document.getElementById('ws-host').value='10.0.2.2:${process.env.MOCK_PORT ?? 18765}'`);
await tapEl('[data-kind="ws"]');
must('connected over Wi-Fi', await connected('Wi-Fi'), await mode());
await until(`wadamesh.findInStorage('hello from the mock').length`, 15000); await sleep(2000);

const names = ['Mesh radar', 'Weather', 'Mesh messages', 'Radio status'];
for (const [i, name] of names.entries()) {
  check(`${name}: the home screen takes it`, await pin(name));
  if (name === 'Weather') { check('its setup opens by itself', await shows(/Weather heard on the mesh/)); shot('w-setup-first'); sh('shell', 'input keyevent BACK'); await sleep(1000); }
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
check('weather heard on the mesh shows without a setup', /34/.test(await shows(/34/)));
check('a tap opens the setup', await press('34[^"]{0,3}') && await shows(/Weather heard on the mesh/)); shot('w-weather-setup');   // for it is not set up yet
check('it can be saved', await press('Save'));
await home(); check('the weather heard on the mesh is shown', /34/.test(await shows(/34/))); await sleep(800); shot('w-weather-heard');
await press('34[^"]{0,3}'); check('now a tap opens its page', await shows(/Map and tools/)); await press('Widget settings'); await shows(/Forecast from the internet/); await press('Weather heard on the mesh'); await press('Forecast from the internet');
must('the place field is there', await press('City or postal code')); sh('shell', 'input text London'); await sleep(500); sh('shell', 'input keyevent ENTER');
must('a place is found', /London, England/.test(await shows(/London, England/))); shot('w-weather-place');
await press('London, England[^"]*'); await press('Save'); await home();
check('a forecast is shown', await shows(/\d+.{0,2} \| (?!Wind)[A-Z][a-z]+[^|]* \| as of/, 25000)); await sleep(1500); shot('w-weather-forecast');

// forgetting
await app(); await until('wadamesh.running()'); await tapEl('#btn-more'); await sleep(600); await tapEl('#wd-widgets'); await sleep(900);
check('the copy can be cleared', await press('Clear their messages')); await sleep(1500); await home(); await sleep(1500);
check('and the messages are gone from the home screen', !/hello from the mock/.test(seen())); shot('w-cleared');
finish();
