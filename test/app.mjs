// SPDX-License-Identifier: GPL-3.0-or-later
// The Android side of the app: start-up, Back, the menu, turning, map files. See lib.mjs. Needs the mock node.
import { DatabaseSync } from 'node:sqlite';
import { readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { leave, sh, sleep, check, must, finish, js, until, tapEl, shot, running, started, node, fresh, restart } from './lib.mjs';

const top = () => sh('shell', 'dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity"');
const here = () => top().includes('app.wadadroid');
const become = async want => { for (let i = 0; i < 25 && here() !== want; i++) await sleep(300); return here() === want; };
const back = async () => { sh('shell', 'input keyevent BACK'); await sleep(900); };
const screen = () => { sh('shell', 'uiautomator dump /sdcard/ui.xml'); return sh('shell', 'cat /sdcard/ui.xml'); };
const press = async text => {   // a button of Android's own
  const m = screen().match(new RegExp(`text="${text}"[^>]*bounds="\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]"`, 'i'));
  if (m) sh('shell', `input tap ${(+m[1] + +m[3]) >> 1} ${(+m[2] + +m[4]) >> 1}`);
  await sleep(900);
  return !!m;
};

// a map file made for this test, put where "Add a map file" puts them
const file = join(tmpdir(), 'wadadroid-test.mbtiles');
const pic = n => readFileSync(new URL(`../app/src/test/resources/tile-${n}.jpg`, import.meta.url));
rmSync(file, { force: true });
const db = new DatabaseSync(file);
db.exec(`CREATE TABLE metadata(name TEXT, value TEXT); INSERT INTO metadata VALUES('format','jpg');
  CREATE TABLE tiles(zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB)`);
const put = db.prepare('INSERT INTO tiles VALUES(?,?,?,?)');
put.run(5, 3, 31 - 7, pic(256)); put.run(5, 4, 31 - 7, pic(512));   // rows count from the bottom
db.close();

// before there is a radio
await fresh(); must('it asks for a radio', await started()); await sleep(1500); shot('a-start');
await tapEl('#btn-more'); await sleep(500);
check('the menu leaves out what needs one', await js(`['btn-backup','btn-restore'].every(i=>!document.getElementById(i).offsetHeight) && !!document.getElementById('wd-maps').offsetHeight`)); shot('a-start-menu');
await back(); check('Back closes the menu there', await js(`document.getElementById('more-menu').hidden`) && here());
await tapEl('#wd-connect'); await sleep(700);
check('its button opens the connect window', await js(`document.getElementById('connect-dlg').open`)); shot('a-connect');
await back(); check('and Back closes that', !await js(`document.getElementById('connect-dlg').open`) && here());

await node(); await restart(); must('the UI starts', await running()); await sleep(2500);
check('at its final size, in one go', await js(`performance.getEntriesByType('navigation')[0].type==='navigate' && Math.abs(document.getElementById('screen').getBoundingClientRect().bottom-innerHeight)<9`));
must('setup can be skipped', await leave('Skip'));

check('an ordinary link still works', await js(`(()=>{const a=document.createElement('a'); a.href='#x'; a.click(); return location.hash==='#x'})()`));

// Loaded early by index.html, which must name the same version as app.js does: or they come twice.
const engine = await js(`performance.getEntriesByType('resource').map(e=>e.name).filter(n=>/wadamesh\\.(js|wasm)/.test(n)).map(n=>n.split('/').pop())`);
check('the engine is loaded once', engine.length === 2, engine.join(' '));

// frames: few while nothing happens, all of them as soon as something may
const rate = async ms => { const a = await js('wadamesh.stats.frames'), t = Date.now(); await sleep(ms); return (await js('wadamesh.stats.frames') - a) * 1000 / (Date.now() - t); };
await sleep(3000);
const idle = await rate(4000); await js(`window.dispatchEvent(new Event('focus'))`); const awake = await rate(700);
check('it rests while nothing happens, and wakes at once', idle < 22 && awake > idle * 1.5, `${idle.toFixed(0)} and ${awake.toFixed(0)} frames a second`);

// Back
await back(); check('Back at the start stays', here());
await sleep(3200);
await js(`document.getElementById('btn-more').click()`); await back();
check('Back closes the menu', await js(`document.getElementById('more-menu').hidden`) && here());
const born = await js('performance.timeOrigin');
sh('shell', 'input keyevent BACK; sleep 1; input keyevent BACK');
check('Back twice leaves', await become(false), top());
await sleep(1500);
sh('shell', 'am start -W -n app.wadadroid/.MainActivity'); await become(true); await sleep(1500);
check('coming back finds it as it was', await js('performance.timeOrigin') === born && await js('wadamesh.running()'));

// the menu
await tapEl('#btn-more'); await sleep(500); shot('a-menu');
await tapEl('#wd-maps'); await sleep(1500);
check('Offline maps opens', /Offline maps/.test(screen())); shot('a-maps'); await press('Close');
await tapEl('#btn-more'); await sleep(500); await tapEl('#wd-about'); await sleep(1200);
check('About opens', /OpenStreetMap/.test(screen())); shot('a-about'); await press('OK');
await tapEl('#btn-connect'); await sleep(1500);
const ask = screen();
check('a question is one of Android, with a clear button', /Disconnect from your node\?/.test(ask) && /text="Disconnect"/i.test(ask)); shot('a-confirm');
await press('Cancel');

// turning
sh('shell', 'settings put system accelerometer_rotation 0; settings put system user_rotation 1'); await sleep(2500);
check('it stays upright', await js('innerWidth<innerHeight'));
await tapEl('#btn-more'); await sleep(500); await tapEl('#wd-rotate');
check('unless the user lets it turn', await until('innerWidth>innerHeight', 8000)); await sleep(3000);
await running(); await sleep(1500); shot('a-landscape');
check('and it fills the screen then', await js(`Math.abs(document.getElementById('screen').getBoundingClientRect().bottom-innerHeight)<9`));
await tapEl('#btn-more'); await sleep(500); await tapEl('#wd-rotate');
check('and upright again', await until('innerWidth<innerHeight', 8000)); await sleep(3000); await running();
sh('shell', 'settings put system user_rotation 0');

// a map file, and nothing else
sh('push', file, '/data/local/tmp/t.mbtiles');
sh('shell', 'run-as app.wadadroid mkdir -p files/maps; run-as app.wadadroid cp /data/local/tmp/t.mbtiles files/maps/Test.mbtiles; rm /data/local/tmp/t.mbtiles');
await restart(); must('it starts with a map file', await running()); await sleep(500);
check('its tiles are there', await js(`atob(WadaNative.tile('5/3/7.jpg')).length`) === pic(256).length);
const big = await js(`(async()=>{const s=atob(WadaNative.tile('5/4/7.jpg')); const i=await createImageBitmap(new Blob([Uint8Array.from(s,c=>c.charCodeAt(0))])); return [i.width,i.height,s.length]})()`);
check('a bigger picture is made to fit', big[0] === 256 && big[1] === 256, big);
check('and no others are', await js(`WadaNative.tile('5/9/9.jpg')`) === '');
check('wadamesh reads it as its own file', await js(`wadamesh._m().FS.stat(wadamesh.dataDir+'/littlefs/tiles/5/3/7.jpg').size`) === pic(256).length);
rmSync(file, { force: true });
finish();
