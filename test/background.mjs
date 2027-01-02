// SPDX-License-Identifier: GPL-3.0-or-later
// In the background, without any network and without a widget or notifications asking for it. The radio in software is
// reached through the phone's own loopback, which airplane mode leaves alone. See lib.mjs. Needs no mock node.
import { home, app, attach, sh, sleep, check, must, finish, js, until, running, restart, withRadio, plane } from './lib.mjs';
import { SoftRadio } from './softradio.mjs';

const PORT = +(process.env.RADIO_PORT ?? 18770), LONG = process.env.QUICK ? 10000 : 80000;   // Android freezes an app about a minute after it was left
const radio = new SoftRadio(PORT).contact('Hilltop', 2, 52.40, 4.95, 600, 0).contact('Ana', 1, 52.36, 4.85, 1200, 2);
const stored = (t, ms = 15000) => until(`wadamesh.findInStorage(${JSON.stringify(t)}).length`, ms);
const when = async (f, ms = 15000) => { const end = Date.now() + ms; while (Date.now() < end) { if (await f()) return true; await sleep(300); } return false; };
process.on('exit', () => { try { plane(false); } catch {} });

sh('reverse', `tcp:${PORT}`, `tcp:${PORT}`);
await withRadio(PORT, '127.0.0.1');
plane(true); await sleep(3000);
must('there is no network', !/NetworkAgentInfo\{/.test(sh('shell', 'dumpsys connectivity')) || await js('navigator.onLine') === false);
check('the radio stays connected', radio.linked);
radio.post('Ana: no network, in sight'); check('a message arrives', await stored('no network, in sight'));

await home(); sh('shell', 'input keyevent SLEEP'); await sleep(LONG);
check('with the app left and the screen off it is still connected', radio.linked);
for (let i = 1; i <= 20; i++) { radio.post(`Ana: in the dark ${i}.`); await sleep(150); }
radio.direct('Ana', 'are you there in the dark');
check('messages are fetched', await when(() => !radio.waiting.length), radio.waiting.length + ' left');
radio.away(true); await sleep(5000); radio.post('Ana: missed in the dark'); radio.away(false);
check('after a lost link it connects again by itself', await when(() => radio.linked, 90000));
check('and fetches what it missed', await when(() => !radio.waiting.length));

sh('shell', 'input keyevent WAKEUP'); sh('shell', 'wm dismiss-keyguard'); await sleep(1000);
await app(); await attach(); await running();
check('wadamesh has them all', await stored('in the dark 1.') && await stored('in the dark 20.') && await stored('are you there in the dark') && await stored('missed in the dark'));
await restart(); check('the app starts without a network too', await running());
check('and connects', await until(`/Connected: .* over Bluetooth/i.test(document.getElementById('mode').textContent)`, 25000));
sh('reverse', '--remove', `tcp:${PORT}`);
finish();
