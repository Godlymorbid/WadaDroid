// SPDX-License-Identifier: GPL-3.0-or-later
// The settings of the widgets, opened from the app. Fed by a radio in software. See lib.mjs and softradio.mjs.
// Look at the screenshots too.
import { screen, texts, press, home, app, pin, sh, sleep, check, must, finish, until, tapEl, shot, shows, withRadio } from './lib.mjs';
import { SoftRadio } from './softradio.mjs';

const PORT = +(process.env.RADIO_PORT ?? 18770);
const radio = new SoftRadio(PORT)
  .contact('Hilltop', 2, 52.402, 4.951, 600).contact('Harbor', 2, 52.391, 4.842, 1500).contact('Ana', 1, 52.355, 4.861, 1200, 2)
  .contact('Ben', 1, 52.344, 4.93, 4000, 1).contact('Club room', 3, 52.38, 4.90, 90000, 1);
await withRadio(PORT);
radio.post('Ana: is anyone up on the hill today?');
await until("wadamesh.findInStorage('on the hill today').length", 15000);
radio.advert('Hilltop', 9); radio.advert('Harbor', -2);
for (let i = 0; i < 12; i++) radio.packet(...(i % 2 ? ['Hilltop'] : ['Harbor', 'Hilltop']));
await sleep(1500);

for (const name of ['Mesh radar', 'Heard last', 'Mesh traffic', 'Radio battery', 'Mesh messages', 'Mesh map']) {
  check(name + ': added', await pin(name));
  const asks = !!await shows(/Save/i, name === 'Mesh messages' ? 8000 : 2500);
  check(name + (name === 'Mesh messages' ? ': asks' : ': asks nothing'), asks === (name === 'Mesh messages'));
  if (asks) await press('Save');
  await app();
}

/** Every page of the home screen, from the last one back. */
async function seen(picture) {
  for (let i = 0; i < 4; i++) { sh('shell', 'input swipe 900 1500 150 1500 200'); await sleep(500); }
  const all = [];
  for (let page = 0; page < 6; page++) {
    await sleep(900); const t = texts(screen()).join(' | '); if (t === all.at(-1)) break;
    all.push(t); if (picture) shot(picture + page); sh('shell', 'input swipe 150 1500 900 1500 200'); await sleep(500);
  }
  return all.join(' || ');
}
/** Opens a widget's settings, chooses, and looks at the home screen. */
async function set(name, choices, picture) {
  await app(); await tapEl('#btn-more'); await sleep(600); await tapEl('#wd-widgets'); await sleep(900);
  if (!await press('Change a widget')) return 'no list';
  if (!await press(name)) return 'not in the list';
  await sleep(600); if (picture) shot(picture);
  for (const c of choices) {
    let ok = false;
    for (let i = 0; i < 4 && !ok; i++) { ok = await press(c, 1); if (!ok) { sh('shell', 'input swipe 500 1700 500 1100 400'); await sleep(700); } }
    if (!ok) return 'no choice ' + c;
  }
  if (!await press('Save')) return 'no Save';
  await sleep(1500); await home();
  return seen(picture && picture + '-home');
}
await home(); let t = await seen('s-before'); console.log('      before:', t);
check('before: all nodes', /5 nodes/.test(t) && /Hilltop/.test(t) && /packets in 24 h/.test(t), t);
t = await set('Mesh radar', ['Repeaters', '1 h', 'Amber'], 's-radar'); check('the radar: only repeaters', /2 nodes/.test(t), t);
t = await set('Heard last', ['People', 'Show how far away they are', 'See-through'], 's-heard');
check('heard last: only people', /Heard last \| [^|]*\| (?:Person \| )?(Ana|Ben)/.test(t), t); check('with distances', /\d (mi|km)/.test(t));
t = await set('Mesh map', ['People', '6 h', '10', 'Night red'], 's-map'); check('the map: only people', /2 nodes \S/.test(t), t);
t = await set('Mesh map', ['Repeaters'], 's-map2'); check('and only repeaters', /2 nodes/.test(t) && !/3 nodes/.test(t), t);
t = await set('Mesh traffic', ['6 h', 'Blue'], 's-traffic'); check('traffic: six hours', /packets in 6 h/.test(t) && /6 h ago/.test(t), t);
t = await set('Radio battery', ['Volts instead of percent', 'Violet'], 's-battery'); check('battery: in volts', /\d[.,]\d+ V/.test(t), t);
t = await set('Mesh messages', ['Only people', 'None'], 's-messages'); check('messages: the channel is left out', !/on the hill today/.test(t) && /New messages will show here/.test(t), t);
sh('shell', 'am force-stop app.wadadroid'); await app(); await home(); t = await seen('s-all');
check('all of it is kept', /2 nodes/.test(t) && /packets in 6 h/.test(t) && !/on the hill today/.test(t), t);
check('nothing crashed', !/FATAL EXCEPTION/.test(sh('shell', 'logcat -d -t 2000 AndroidRuntime:E *:S')));
finish();
