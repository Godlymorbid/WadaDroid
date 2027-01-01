// SPDX-License-Identifier: GPL-3.0-or-later
// The radar as a live wallpaper: set from the app, turning only while it can be seen. See lib.mjs and softradio.mjs.
import { execFileSync } from 'node:child_process';
import { press, home, app, tapEl, sh, sleep, check, must, finish, shot, withRadio } from './lib.mjs';
import { SoftRadio } from './softradio.mjs';

const PORT = +(process.env.RADIO_PORT ?? 18770), adb = process.argv[2];
const radio = new SoftRadio(PORT)
  .contact('Hilltop', 2, 52.402, 4.951, 600).contact('Harbor', 2, 52.391, 4.842, 1500).contact('Ana', 1, 52.355, 4.861, 1200, 2)
  .contact('Ben', 1, 52.344, 4.93, 4000, 1).contact('Old friend', 1, 52.5, 5.1, 300000, 4);
await withRadio(PORT);
await sleep(4000);

const ours = () => /app\.wadadroid\/(app\.wadadroid)?\.RadarWallpaper/.test(sh('shell', 'dumpsys wallpaper'));
await tapEl('#btn-more'); await sleep(700); await tapEl('#wd-wallpaper'); await sleep(4000); shot('p-preview');
must('Android shows its preview', await press('Set wallpaper|Set as wallpaper|Apply')); shot('p-where');
await press('Home screen', 3); await sleep(2500);
must('it is set', ours());
check('the radio is kept for it', /RadioService[\s\S]*?isForeground=true/.test(sh('shell', 'dumpsys activity services app.wadadroid')) || (await app(), await sleep(1500), /isForeground=true/.test(sh('shell', 'dumpsys activity services app.wadadroid'))));

// How busy the app is, in ticks of 10 ms of processor time. The page sleeps when the app is not in sight.
const ticks = () => { const f = sh('shell', 'cat /proc/$(pidof app.wadadroid)/stat').split(') ')[1].split(' '); return +f[11] + +f[12]; };
const load = async s => { const a = ticks(); await sleep(s * 1000); return (ticks() - a) / s; };   // percent of one core
const picture = () => execFileSync(adb, ['exec-out', 'screencap', '-p'], { maxBuffer: 1 << 26 });
await home(); await sleep(3000); shot('p-home');
const a = picture(); await sleep(1700); const b = picture(); shot('p-home2');
check('it turns', !a.equals(b));
const seen = await load(8);
sh('shell', 'am start -W -a android.settings.SETTINGS'); await sleep(3000);
const hidden = await load(8);
check('behind another app it rests', hidden < 3, `${seen.toFixed(1)}% of a core in sight, ${hidden.toFixed(1)}% hidden`);
radio.contact('Newcomer', 2, 52.33, 4.80, 5);
sh('shell', 'settings put global animator_duration_scale 0');
await home(); await sleep(3000);
const c = picture(); await sleep(1500);
check('without animations it stands still', c.equals(picture())); shot('p-still');
sh('shell', 'settings put global animator_duration_scale 1');
sh('shell', 'cmd wallpaper set-dim-amount 0 || true');
finish();
