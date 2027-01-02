// SPDX-License-Identifier: GPL-3.0-or-later
// Without internet: what was seen before is still there, and nothing waits. See lib.mjs. Needs internet itself, and the mock node.
import { attach, sh, sleep, check, must, finish, js, until, running, node, restart } from './lib.mjs';
const plane = on => sh('shell', 'cmd connectivity airplane-mode ' + (on ? 'enable' : 'disable'));
const get = path => js(`(async()=>{const t=performance.now(), r=await fetch('${path}'), b=await r.arrayBuffer(); return [r.status, b.byteLength, Math.round(performance.now()-t)]})()`);
const online = want => until(`navigator.onLine===${want}`, 20000);
const TILE = '6/17/23.jpg', OLD = '6/17/22.jpg';
/** Internet that Android believes in, but that does not answer this app: one bar of signal. Needs an emulator with root. */
const weak = on => { const uid = sh('shell', 'dumpsys package app.wadadroid').match(/(?:userId|appId)=(\d+)/)[1];
  for (const t of ['iptables', 'ip6tables']) sh('shell', `su 0 ${t} -${on ? 'I' : 'D'} OUTPUT -m owner --uid-owner ${uid} -p tcp --dport 443 -j DROP || true`); };
process.on('exit', () => { try { weak(false); } catch {} try { plane(false); } catch {} });

plane(false);
await node(); await restart(); must('the UI starts again', await running());   // now in the node's own folder
const DIR = await js('wadamesh.dataDir') + '/littlefs/', FILE = DIR + 'tiles/';
must('internet is there to begin with', await online(true)); await sleep(500);
const first = await get('tiles/' + TILE);
check('a map tile comes from the internet', first[0] === 200 && first[1] > 1000, first);
check('the Store list too', (await get('fw/apps/apps.json'))[0] === 200);
const heights = 'tiles/elev?locations=52.1,5.1|52.2,5.2';
check('and heights', (await get(heights))[0] === 200);
check('wadamesh finds the tile as its own file', await js(`wadamesh._m().FS.stat('${FILE + TILE}').size`) === first[1]);
check('but it takes no room in the page', await js(`(()=>{const F=wadamesh._m().FS; try{return F.readdir('${DIR}tiles').length<=2}catch(e){return true}})()`));
// what an earlier version left behind: a tile in the page's own storage
await js(`(async()=>{const F=wadamesh._m().FS, b=new Uint8Array(await (await fetch('tiles/${OLD}')).arrayBuffer()); WadaNative.dropTile('${OLD}');
  F.mkdirTree('${DIR}'); F.writeFile('${DIR}x',b); for(const d of ['tiles','tiles/6','tiles/6/17']) try{F.mknod('${DIR}'+d,16895,0)}catch(e){}
  F.rename('${DIR}x','${FILE + OLD}'); await wadamesh.persist(); return 1})()`);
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
check('and left the page', await until(`(()=>{try{return !wadamesh._m().FS.readdir('${DIR}tiles/6/17').includes('22.jpg')}catch(e){return true}})()`, 5000));

plane(false);
check('it notices when the internet is back', await online(true));
check('and fetches again', await until(`fetch('tiles/7/60/40.jpg').then(r=>r.status===200)`, 15000));

// A network that Android has only just found good starts with a clean slate.
for (let i = 0; i < 30 && !/NetworkAgentInfo.*VALIDATED/.test(sh('shell', 'dumpsys connectivity')); i++) await sleep(500);
await sleep(1500);
weak(true);
await js(`window.__net=[navigator.onLine]; for(const t of ['online','offline']) addEventListener(t,()=>__net.push(navigator.onLine)); Promise.all([1,2,3,4].map(y=>fetch('tiles/7/61/4'+y+'.jpg'))); 1`);
check('internet that does not answer counts as none', await online(false));
await sleep(18000);
check('and not as some again after a few seconds', String(await js('__net')) === 'true,false', String(await js('__net')));
const kept = await get('tiles/' + TILE), none = await get('tiles/7/62/44.jpg');
check('what is on the phone shows at once meanwhile', kept[0] === 200 && kept[2] < 3000 && none[0] === 504 && none[2] < 3000, [kept, none]);
weak(false);
check('it finds out by itself when the internet answers again', await until('navigator.onLine===true', 40000), String(await js('__net')));
check('and fetches once more', (await get('tiles/7/63/44.jpg'))[0] === 200);
finish();
