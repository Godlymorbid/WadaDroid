// SPDX-License-Identifier: GPL-3.0-or-later
// Every widget, added from the app and fed by a radio in software. See lib.mjs and softradio.mjs.
// Look at the screenshots too.
import { screen, texts, press, home, app, pin, tapText, sh, sleep, check, must, finish, js, until, tapEl, shot, withRadio } from './lib.mjs';
import { SoftRadio } from './softradio.mjs';

const PORT = +(process.env.RADIO_PORT ?? 18770);
const radio = new SoftRadio(PORT)
  .contact('Hilltop', 2, 52.402, 4.951, 600).contact('Harbor', 2, 52.391, 4.842, 1500).contact('Ana', 1, 52.355, 4.861, 1200, 2)
  .contact('Ben with a rather long name', 1, 52.344, 4.93, 4000, 1).contact('Club room', 3, 52.38, 4.90, 90000, 1)
  .contact('Garden sensor', 4, 52.31, 4.99, 7200, 3).contact('No position', 1, 0, 0, 300, 2).contact('Old friend', 1, 52.5, 5.1, 300000, 4);

await withRadio(PORT);
radio.post('Ana: is anyone up on the hill today?');
radio.post('Ben: I am, the view is great and the signal is even better than last week', 1);
radio.post('Harbor: net starts at eight');
await until(`wadamesh.findInStorage('net starts at eight').length`, 15000);
radio.advert('Hilltop', 9); radio.advert('Harbor', -2); radio.advert('Ana', -8.5); radio.advert('Club room', -16);
for (let i = 0; i < 40; i++) radio.packet();
await sleep(1500);

const ALL = { 'Mesh radar': null, 'Mesh map': null, 'Heard last': null, 'Signal': null, 'Follow a node': 'Hilltop', 'Mesh messages': null,
  'One chat': 'Public', 'Weather': '', 'Radio status': null, 'Radio battery': null, 'Mesh traffic': null };
await tapEl('#btn-more'); await sleep(600); await tapEl('#wd-widgets'); await sleep(1200); shot('l-list');
sh('shell', 'input keyevent BACK'); await sleep(700);
for (const [name, pick] of Object.entries(ALL)) {
  check(name + ': added', await pin(name));
  if (pick !== null) {   // the app asks for the rest itself
    await sleep(1200);
    const asks = /Choose a (node|chat)|Weather heard on the mesh/.test(texts(screen()).join('|'));
    check(name + ': its setup opens', asks); shot('l-setup-' + name.split(' ').at(-1));
    if (asks && pick) await press(pick); if (asks) await press('Save');
  }
  await app();
}
await tapEl('#screen'); await sleep(1500); await tapText('Map'); await sleep(12000); shot('l-map');
await home();
const seen = [];
for (let i = 0; i < 9; i++) { sh('shell', 'input swipe 900 1500 150 1500 200'); await sleep(600); }   // to the last page
for (let page = 0; page < 9; page++) {
  await sleep(1500); shot('l-page' + page);
  const t = texts(screen()).join(' | '); if (t === seen.at(-1)) break; seen.push(t); console.log(`      page ${page}:`, t);
  sh('shell', 'input swipe 150 1500 900 1500 200');
}
const t = seen.join(' | ');
check('no widget failed to load', !/Can't load widget|Problem loading|Can.t show content/i.test(t));
check('the map widget got its map', !/No map of this place/.test(t));
for (const [what, p] of Object.entries({ radar: /8 nodes/, 'who was heard last': /Heard last/, signal: /\+9 dB/, 'the followed node': /Heard .*(northeast|mi|km)/, chat: /net starts at eight/, battery: /82%|8\d%/, traffic: /4\d packets in 24 h/ })) check('shows ' + what, p.test(t));
finish();
