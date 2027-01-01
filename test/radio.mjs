// SPDX-License-Identifier: GPL-3.0-or-later
// The radio stays connected for the widgets while the app is left, swiped away or out of range, and no
// message is lost. See lib.mjs and softradio.mjs. Needs no mock node.
import { screen, press, home, shows, app, pin, attach, sh, sleep, check, must, finish, js, until, tapEl, shot, running, withRadio } from './lib.mjs';
import { SoftRadio } from './softradio.mjs';

const PORT = +(process.env.RADIO_PORT ?? 18770), LONG = process.env.QUICK ? 10000 : 80000;   // Android freezes an app about a minute after it was left
const radio = new SoftRadio(PORT).contact('Hilltop', 2, 52.40, 4.95, 600, 0).contact('Ana', 1, 52.36, 4.85, 1200, 2);
const service = () => /RadioService[\s\S]*?isForeground=true/.test(sh('shell', 'dumpsys activity services app.wadadroid'));
const when = async (f, ms = 20000) => { const end = Date.now() + ms; while (Date.now() < end) { if (await f()) return true; await sleep(300); } return false; };
const on = () => until(`/Connected: .* over Bluetooth/i.test(document.getElementById('mode').textContent)`, 25000);
const stored = t => until(`wadamesh.findInStorage(${JSON.stringify(t)}).length`, 15000);
const count = t => js(`wadamesh.findInStorage(${JSON.stringify(t)}).length`);

await withRadio(PORT);
radio.post('Ana: first before');
check('a message reaches wadamesh', await stored('first before'));
check('without a widget nothing stays behind', !service());

must('the messages widget is added', await pin('Mesh messages'));
check('now the radio is kept', await when(service));
await app(); await tapEl('#btn-more'); await sleep(600);
check('the menu says so', /^On/.test(await js(`document.querySelector('#wd-keep span').textContent`))); shot('r-menu');
await home(); await sleep(LONG);

radio.asked.length = 0;
radio.post('Ana: second while away');
check('a message arrives on the home screen while the app is away', await shows(/second while away/, 20000)); shot('r-away');
check('fetched from the radio by the app itself', radio.asked.includes(10) && !radio.waiting.length, String(radio.asked));

const pid = sh('shell', 'pidof app.wadadroid');
sh('shell', 'input keyevent APP_SWITCH'); await sleep(2500); shot('r-recents');
const task = () => sh('shell', 'am stack list').match(/taskId=(\d+): app\.wadadroid\/app\.wadadroid\.MainActivity/)?.[1];
sh('shell', 'input swipe 540 1200 540 100 200'); await sleep(2000); sh('shell', 'input keyevent HOME'); await sleep(1500);
if (task()) { console.log('      the launcher ignored the swipe: Android removes the task'); sh('shell', 'am stack remove ' + task()); sh('shell', 'input keyevent HOME'); await sleep(2500); }
must('swiped away', !task());
check('the radio is still kept', radio.linked && service(), `${pid} -> ${sh('shell', 'pidof app.wadadroid || true')}`);
await home(); radio.post('Ana: third swiped away');
check('and messages still arrive', await shows(/third swiped away/, 20000));

radio.away(true); await sleep(6000);
check('out of range the notification says so', /Waiting for/.test(sh('shell', 'dumpsys notification --noredact | grep android.title || true')));
radio.post('Ana: fourth out of range');
radio.away(false);
check('it connects again by itself', await when(() => radio.linked, 90000));
check('and fetches what was missed', await shows(/fourth out of range/, 20000)); shot('r-back');

await app(); await attach(); must('the app opens', await running());
check('wadamesh connects to the kept link', await on());
for (const t of ['second while away', 'third swiped away', 'fourth out of range']) check('wadamesh has it too: ' + t, await stored(t));
check('each one only once', await count('third swiped away') === await count('first before'), await count('third swiped away') + '/' + await count('first before'));
radio.post('Ana: fifth in sight'); check('in sight, messages reach wadamesh as before', await stored('fifth in sight'));

await home(); sh('shell', 'cmd statusbar expand-notifications'); await sleep(2000); shot('r-notification');
if (!/text="Stop"/.test(screen())) { await press('Expand', 2); await sleep(800); }
check('the notification has a Stop button', await press('Stop', 4));
sh('shell', 'cmd statusbar collapse');
check('which ends it', await when(() => !service() && !radio.linked, 10000));
await app(); await attach(); check('opening the app starts it again', await on() && await when(service));
finish();
