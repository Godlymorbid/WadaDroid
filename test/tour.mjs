// SPDX-License-Identifier: GPL-3.0-or-later
// The app itself: start, bundled page, Store and map, Wi-Fi node, typing, restart. See lib.mjs.
import { sh, sleep, check, must, finish, js, until, tapCss, tapEl, tapText, press, shot, running, restart, fresh, mode, connected, started } from './lib.mjs';

await fresh();
must('it asks for a radio', await started()); shot('1-start');
check('with one button, and no demo', await js(`[...document.querySelectorAll('header .btn')].filter(b=>b.offsetWidth).length===1 && !/demo/i.test(document.documentElement.outerHTML)`));
check('and nothing of wadamesh runs yet', await js(`!window.wadamesh && !document.querySelector('canvas').offsetWidth`));
check('secure context (location)', await js('isSecureContext'));
check('Bluetooth offered', await js('!!navigator.bluetooth'));
check('Store catalog', await js(`fetch('fw/apps/apps.json').then(r=>r.json()).then(j=>j.apps.length)`) > 50);
check('map tile', await js(`fetch('tiles/6/17/23.jpg').then(r=>r.ok&&r.blob()).then(b=>b.size>1000)`));
check('other paths refused', await js(`fetch('fw/other').then(r=>r.status)`) === 404);

await tapEl('#wd-connect');
must('a real tap opens Connect', await until(`document.getElementById('connect-dlg').open`, 5000));
await sleep(500); shot('2-connect');
await js(`document.getElementById('ws-host').value='10.0.2.2:${process.env.MOCK_PORT ?? 18765}'`);
await tapEl('[data-kind="ws"]');
must('connected over Wi-Fi', await connected('Wi-Fi'), await mode());
await sleep(2500); shot('3-node');
check("the node's message is stored", await until(`wadamesh.findInStorage('hello from the mock').length`, 15000));
await js('wadamesh.persist()');   // only now: a save that began earlier may not hold it

await restart();
await running();
must('reconnects after the app is closed', await connected('Wi-Fi'), await mode());
check('messages are still there', await js(`wadamesh.findInStorage('hello from the mock').length`));
// wadamesh can miss a tap in the moment it draws its home page anew for a message that arrives.
let opened = false;
for (let i = 0; i < 3 && !opened; i++) { await tapText('Chats'); await sleep(1500); opened = !await js(`!!wadamesh.findText('Terminal')`); }
check('opens Chats', opened);
await sleep(1200); shot('4-chats');
check('opens a chat', await tapText('Alice'));
await sleep(1200); shot('5-chat');
await tapCss(...await js(`(()=>{const r=document.getElementById('screen').getBoundingClientRect();return [r.left+r.width*0.4,r.bottom-25]})()`));
check("a tap opens the phone's keyboard", await until(`document.activeElement.id==='ime'`, 4000));
await sleep(1500); shot('6-keyboard');
sh('shell', 'input', 'text', 'hello%sfrom%sthe%sapp');
check('typing reaches wadamesh', await until(`wadamesh.editText()==='hello from the app'`, 5000), await js('wadamesh.editText()'));
await sleep(600); shot('7-typed');
sh('shell', 'input', 'keyevent', 'ENTER');
check('the message is answered', await until(`wadamesh.persist().then(()=>wadamesh.findInStorage('mock reply').length)`, 12000));
shot('8-sent');
sh('shell', 'input', 'keyevent', 'BACK'); await sleep(1200);
await tapEl('#btn-connect'); await sleep(1200);
check('Disconnect asks first', await press('Disconnect'));
check('and then it asks for a radio again', await started()); shot('9-start');
finish();
