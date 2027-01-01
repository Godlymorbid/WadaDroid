// SPDX-License-Identifier: GPL-3.0-or-later
// The radar as a live wallpaper: its settings, set from the app, turning only while it can be seen, and names
// only for who can unlock the phone. See lib.mjs and softradio.mjs.
import { execFileSync } from 'node:child_process';
import { press, home, app, screen, texts, shows, tapEl, sh, sleep, check, must, finish, shot, withRadio } from './lib.mjs';
import { SoftRadio } from './softradio.mjs';

const PORT = +(process.env.RADIO_PORT ?? 18770), adb = process.argv[2];
const radio = new SoftRadio(PORT)
  .contact('Hilltop', 2, 52.402, 4.951, 600).contact('Harbor', 2, 52.391, 4.842, 1500).contact('Ana', 1, 52.355, 4.861, 1200, 2)
  .contact('Ben', 1, 52.344, 4.93, 4000, 1).contact('Old friend', 1, 52.5, 5.1, 300000, 4);
await withRadio(PORT);
await sleep(4000);

const ours = () => /app\.wadadroid\/(app\.wadadroid)?\.RadarWallpaper/.test(sh('shell', 'dumpsys wallpaper'));
await tapEl('#btn-more'); await sleep(700); await tapEl('#wd-wallpaper');
must('its settings open', await shows(/Radar wallpaper|Color: Teal/)); await sleep(1500); shot('p-setup');
check('with the nodes of the radio', !/Example nodes/.test(texts(screen()).join()));
// ---- each choice is saved at once ----
const saved = () => Object.fromEntries([...sh('shell', 'run-as app.wadadroid cat shared_prefs/wallpaper.xml 2>/dev/null || true').matchAll(/name="(\w+)" value="(\d+)"/g)].map(m => [m[1], +m[2]]));
check('a color', await press('Green') && saved().COLOR === 1, JSON.stringify(saved()));
check('the title says which', /Color: Green/.test(texts(screen()).join()));
check('names', await press('All that fit') && saved().NAMES === 2);
check('then there is a choice for the lock screen', /Hide names while locked/.test(texts(screen()).join())); shot('p-names');
sh('shell', 'input swipe 500 1900 500 900 800'); await sleep(900);   // the row of names, which has a None too, goes
check('an animation', await press('Pulse') && saved().MOVE === 1); shot('p-pulse');
sh('shell', 'input swipe 500 1900 500 1500 400'); await sleep(900);
check('none at all', await press('None') && saved().MOVE === 3);
check('then no speed to choose', !/Speed/.test(texts(screen()).join()));
check('back to defaults', await press('Back to defaults') && !Object.keys(saved()).length, JSON.stringify(saved()));
sh('shell', 'input swipe 500 1100 500 2000 400'); await sleep(900);
check('names again', await press('All that fit') && saved().NAMES === 2);
must('on to Android', await press('Set wallpaper')); await sleep(4000); shot('p-preview');
must('Android shows its preview', await press('Set wallpaper|Set as wallpaper|Apply')); shot('p-where');
await press('Home screen and lock screen|Home & lock screens?', 3) || await press('Home screen', 3); await sleep(2500);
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
// ---- names and the lock screen ----
const names = () => sh('shell', 'logcat -d -s Widgets:I').split('\n').map(l => l.match(/wallpaper: names (\w+)/)?.[1]).filter(Boolean).at(-1);
check('names show on the home screen', names() === 'shown', names());
sh('shell', 'locksettings set-pin 1234');
try {
  sh('shell', 'input keyevent SLEEP'); await sleep(2500);
  check('not once the screen is off', names() === 'hidden', names());
  sh('shell', 'input keyevent WAKEUP'); await sleep(2500); shot('p-locked');
  check('not on the lock screen', names() === 'hidden', names());
  sh('shell', 'wm dismiss-keyguard'); await sleep(1500); sh('shell', 'input text 1234'); sh('shell', 'input keyevent ENTER'); await sleep(3000); shot('p-unlocked');
  check('again once it is unlocked', names() === 'shown', names());
  // Lockdown in the power menu: the screen stays on and the wallpaper in sight, here also at rest.
  sh('shell', 'settings put global animator_duration_scale 0; settings put secure lockdown_in_power_menu 1');
  await app(); await home(); await sleep(2500); check('at rest, with names', names() === 'shown', names());
  sh('shell', 'cmd accessibility call-system-action 6'); await sleep(1500);
  if (await press('Lockdown', 3)) { await sleep(2500); shot('p-lockdown'); check('not after Lockdown', names() === 'hidden', names()); }
  else console.log('SKIP  this phone offers no Lockdown');
} finally { sh('shell', 'locksettings clear --old 1234; settings put global animator_duration_scale 1; settings delete secure lockdown_in_power_menu; wm dismiss-keyguard'); }   // or the next test starts on the lock screen
sh('shell', 'settings put global animator_duration_scale 1');
sh('shell', 'cmd wallpaper set-dim-amount 0 || true');
finish();
