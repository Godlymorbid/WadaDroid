// SPDX-License-Identifier: GPL-3.0-or-later
// The radar wallpaper's style Activity: it follows the packets that the radio hears, and rests in between.
// See lib.mjs, radar.mjs and softradio.mjs.
import { press, home, screen, texts, shows, tapEl, sh, sleep, check, must, finish, shot, withRadio } from './lib.mjs';
import { says, load, picture, change, box, screenWidth, setIt } from './radar.mjs';
import { SoftRadio } from './softradio.mjs';

const PORT = +(process.env.RADIO_PORT ?? 18770);
const radio = new SoftRadio(PORT).contact('Hilltop', 2, 52.402, 4.951, 600).contact('Harbor', 2, 52.391, 4.842, 1500).contact('Ana', 1, 52.355, 4.861, 1200, 2);
const saved = () => +(sh('shell', 'run-as app.wadadroid cat shared_prefs/wallpaper.xml 2>/dev/null || true').match(/name="MOVE" value="(\d+)"/)?.[1] ?? 0);
await withRadio(PORT); await sleep(4000);
await tapEl('#btn-more'); await sleep(700); await tapEl('#wd-wallpaper'); must('its settings open', await shows(/Color: Teal/)); await sleep(1000);
// ---- Activity: still until the radio hears something ----
sh('shell', 'input swipe 500 1900 500 900 800'); await sleep(900);
check('another style: Activity', await press('Activity') && saved() === 4);
check('it is said what that means', /moves only when your radio hears traffic/.test(texts(screen()).join()));
await setIt(); await home(); await sleep(3000);
const still = picture(); await sleep(1500);
check('it stands still while nothing is heard', still.equals(picture()));
check('at no cost', await load(4) < 3);
radio.packet(); await sleep(500);
const m = change(still, picture()), mx = (m.left + m.right) / 2, my = (m.top + m.bottom) / 2;
check('a packet by way of nobody it knows: only the middle', m.right > 0 && Math.abs(mx - screenWidth() / 2) < 8 && m.right - m.left < screenWidth() * 0.5, box(m));
await sleep(3000); check('and that ends', still.equals(picture()));
radio.packet('Hilltop'); await sleep(900);
const one = change(still, picture());
check('from Hilltop, up and to the right, to the middle', one.right > mx + 150 && one.top < my - 100 && one.left > mx - 40, box(one));
await sleep(4500);
radio.packet('Harbor', 'Hilltop'); await sleep(1200);
const two = change(still, picture()); shot('p-activity');
check('from Harbor, on the left, past the middle to Hilltop', two.left < mx - 150 && two.right > mx + 150 && two.above(Math.round(mx), Math.round(my - 30)), box(two));
await sleep(5000);
check('then it rests again', still.equals(picture()));
sh('shell', 'dumpsys battery unplug; cmd power set-mode 1'); await sleep(2500);
try {
  const held = picture(); radio.packet('Harbor', 'Hilltop'); await sleep(900);
  check('with the battery saver on it ignores packets', says() === 'rests: battery saver' && held.equals(picture()), says());
} finally { sh('shell', 'cmd power set-mode 0; dumpsys battery reset'); }
finish();
