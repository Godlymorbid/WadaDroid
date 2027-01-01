// SPDX-License-Identifier: GPL-3.0-or-later
// Without internet: what was seen before is still there, and nothing waits. See lib.mjs. Needs internet itself.
import { attach, sh, sleep, check, must, finish, js, until, running, fresh, restart } from './lib.mjs';
const plane = on => sh('shell', 'cmd connectivity airplane-mode ' + (on ? 'enable' : 'disable'));
const get = path => js(`(async()=>{const t=performance.now(), r=await fetch('${path}'), b=await r.arrayBuffer(); return [r.status, b.byteLength, Math.round(performance.now()-t)]})()`);
const online = want => until(`navigator.onLine===${want}`, 20000);
const FILE = '/data/demo/littlefs/tiles/', TILE = '6/17/23.jpg', OLD = '6/17/22.jpg';
process.on('exit', () => { try { plane(false); } catch {} });

plane(false);
await fresh(); must('the UI starts', await running());
must('internet is there to begin with', await online(true)); await sleep(500);
const first = await get('tiles/' + TILE);
check('a map tile comes from the internet', first[0] === 200 && first[1] > 1000, first);
check('the Store list too', (await get('fw/apps/apps.json'))[0] === 200);
const heights = 'tiles/elev?locations=52.1,5.1|52.2,5.2';
check('and heights', (await get(heights))[0] === 200);
check('wadamesh finds the tile as its own file', await js(`wadamesh._m().FS.stat('${FILE + TILE}').size`) === first[1]);
check('but it takes no room in the page', await js(`(()=>{const F=wadamesh._m().FS; try{return F.readdir('/data/demo/littlefs/tiles').length<=2}catch(e){return true}})()`));
// what an earlier version left behind: a tile in the page's own storage
await js(`(async()=>{const F=wadamesh._m().FS, b=new Uint8Array(await (await fetch('tiles/${OLD}')).arrayBuffer()); WadaNative.dropTile('${OLD}');
  F.mkdirTree('/data/demo/littlefs'); F.writeFile('/data/demo/littlefs/x',b); for(const d of ['tiles','tiles/6','tiles/6/17']) try{F.mknod('/data/demo/littlefs/'+d,16895,0)}catch(e){}
  F.rename('/data/demo/littlefs/x','${FILE + OLD}'); await wadamesh.persist(); return 1})()`);
check('(an old tile is in place)', await js(`WadaNative.tile('${OLD}')===''`));

plane(true);
check('the page hears that it is offline', await online(false));
const again = await get('tiles/' + TILE);
// A slow emulator takes a second for anything; waiting for a dead network would take six or more.
check('the tile is still there, without a wait', again[0] === 200 && again[1] === first[1] && again[2] < 3000, again);
const other = await get('tiles/7/1/1.jpg');
check('one never seen fails without a wait', other[0] === 504 && other[2] < 3000, other);
check('the Store list is still there', (await get('fw/apps/apps.json'))[0] === 200);
check('and the heights', (await get(heights))[0] === 200);

await restart();
check('the app starts offline', await running());
check('and knows it', await js('navigator.onLine') === false);
check('the tile outlived the restart', (await get('tiles/' + TILE))[0] === 200);
check('the old tile moved to the phone', await until(`WadaNative.tile('${OLD}')!==''`, 8000));
check('and left the page', await until(`!wadamesh._m().FS.readdir('/data/demo/littlefs/tiles/6/17').includes('22.jpg')`, 5000));

plane(false);
check('it notices when the internet is back', await online(true));
check('and fetches again', await until(`fetch('tiles/7/60/40.jpg').then(r=>r.status===200)`, 15000));
finish();
