// SPDX-License-Identifier: GPL-3.0-or-later
// Fingers and the phone's keyboard, on the mock node: Back swipes, fields, the send arrow. See lib.mjs.
import { keyboard, sh, sleep, check, must, finish, js, until, tapCss, tapText, tapEl, shot, started, node, fresh, cdp } from './lib.mjs';

sh('shell', 'cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural');
sh('shell', 'settings put secure show_ime_with_hard_keyboard 1');
const swipe = (...n) => sh('shell', 'input swipe ' + n.join(' '));
const canvas = (x, y) => js(`(()=>{const c=document.getElementById('screen'), r=c.getBoundingClientRect(); return [r.left+${x}*r.width/c.width, r.top+${y}*r.height/c.height]})()`);
const tapCanvas = async (x, y) => tapCss(...await canvas(x, y));
const kb = () => js(`parseFloat(getComputedStyle(document.documentElement).getPropertyValue('--kb'))||0`);
// Open means both: Android says so, and it covers a good part of the page.
const is = async want => keyboard() === want && (await kb() > 150) === want;
const settled = async want => { for (let i = 0; i < 20 && !await is(want); i++) await sleep(200); await sleep(700); return is(want); };

await fresh();
must('it asks for a radio', await started()); await sleep(1500);
const born = await js('performance.timeOrigin');

// a node's address
await tapEl('#wd-connect'); await sleep(700);
await tapEl('#ws-host');
check('the address field opens the keyboard', await settled(true)); await sleep(1500); shot('t-address');
check('the page did not start over', await js('performance.timeOrigin') === born && await js(`document.getElementById('connect-dlg').open`));
check('the address field is above the keyboard', await js(`document.getElementById('ws-host').getBoundingClientRect().bottom`) < await js('innerHeight') - await kb());
sh('shell', 'input keyevent BACK'); await settled(false);
await js(`document.getElementById('connect-dlg').close()`);

// on a node, into the chats
await node(); await sleep(9000);   // its last message comes after 8 s
const bar = await js(`document.querySelector('.bar').offsetHeight`);

// a field near the top must stay in view
await tapCanvas(324, 697); await sleep(1500); await tapText('Profile'); await sleep(1500);
const field = await until(`(()=>{const m=wadamesh._m(), c=document.getElementById('screen'); for(let y=60;y<c.height;y+=4) if(m._wadaWebTextareaAt(c.width>>1,y)) return y+8; return 0})()`, 5000);
if (check('the name field is there', field)) {
  await tapCanvas(180, field);
  check('a tap on it opens the keyboard', await settled(true)); shot('t-name');
  const y = (await canvas(180, field))[1];
  check('and it is still in view', y > bar && y < await js('innerHeight') - await kb(), `at ${Math.round(y)}`);
  sh('shell', 'input keyevent BACK'); await settled(false);
}

const keys = `(()=>{const M=wadamesh._m(); if(window.__p) return; window.__p=[]; window.__back=0; const P=M._wadaWebPointer, K=M._wadaWebKey;
  M._wadaWebPointer=(d,x,y)=>{__p.push(d); return P(d,x,y)}; window.__key=K; M._wadaWebKey=k=>{ if(k===27) {__back++; return} return K(k) }})()`;
await js(keys);   // Back is counted here, not done, so what is left is what the finger did
// Alice's row is the one that gets tapped. In her chat her name is at the top; the list below it is still found.
const alice = () => js(`(wadamesh.findText('Alice')||[0,0])[1]`);
const chat = async () => { const y = await alice(); return y > 0 && y < 50; };
// wadamesh can miss a tap while its home page draws itself anew.
const list = async () => {
  for (let n = 0; n < 4; n++) {
    for (let i = 0; i < 3; i++) { await js('__key(27)'); await sleep(350); }
    await tapCanvas(35, 696); await sleep(1300);
    if (await alice() > 50) break;
  }
  await js('__p.length=0; __back=0');
};
await list();
must('the chat list is open', await alice() > 50);
const y = 643;
for (const [side, from, to] of [['left', 45, 460], ['right', 1035, 620]]) {
  await list(); swipe(from, y, to, y, 220); await until('__back>0', 5000); await sleep(600);
  check(`a Back swipe from the ${side} is only Back`, await js('__back===1 && __p.length===0') && !await chat(), await js('[__back,String(__p)]'));
}
// A busy Android claims the swipe late: the cancel comes after a while, or not before the finger is up.
const touch = (type, x) => cdp('Input.dispatchTouchEvent', { type, touchPoints: x === undefined ? [] : [{ x, y: 214 }] });
for (const [name, wait, end] of [['cancelled late', 700, 'touchCancel'], ['never cancelled', 0, 'touchEnd']]) {
  await list(); await touch('touchStart', 15);
  for (const x of [30, 60, 100, 140]) { await touch('touchMove', x); await sleep(20); }
  await sleep(wait); await touch(end); await sleep(900);
  check(`a Back swipe that is ${name} is no tap`, await js('__p.length===0') && !await chat(), await js('String(__p)'));
}
await list(); await touch('touchStart', 15); await sleep(80); await touch('touchEnd'); await sleep(900);
check('but a tap there is one', await js('String(__p)') === '1,0', await js('String(__p)'));
await list(); swipe(1040, 1300, 1036, y, 300); await sleep(900);
check('a scroll at the edge still works', await js('__p.length>4 && __p.at(-1)===0') && !await chat());
await list(); swipe(1040, y, 1040, y, 140); await sleep(1500);
must('a tap at the edge still opens the chat', await chat());

const full = await js('innerHeight');
await tapCanvas(150, 690);
check('a tap on the message box opens the keyboard', await settled(true)); shot('t-chat');
check('the page keeps its size', await js('innerHeight') === full && await js(`document.querySelector('.bar').offsetHeight`) === bar);
check('the message box sits on the keyboard', Math.abs(await js(`document.getElementById('screen').getBoundingClientRect().bottom`) - (full - await kb())) < 4);
for (const word of ['first', 'second']) {
  sh('shell', 'input text ' + word);
  check(`"${word}" is typed`, await until(`wadamesh.editText()===${JSON.stringify(word)}`, 5000), await js('wadamesh.editText()'));
  await tapCanvas(342, 703); await until(`wadamesh.editText()===''`, 5000); await sleep(1500);
  check('the arrow sends it and the keyboard stays', await is(true) && await js(`wadamesh.editText()===''`), [keyboard(), await kb(), await js('wadamesh.editText()')]);
}
check('both were sent', await until(`wadamesh.persist().then(()=>wadamesh.findInStorage('first').length && wadamesh.findInStorage('second').length)`)); shot('t-sent');
sh('shell', 'input keyevent BACK');
check('Back closes the keyboard', await settled(false));
await tapCanvas(100, 300);
await sleep(1500);
check('a tap on a message does not bring it back', await is(false));
swipe(500, 1100, 500, 2230, 350); await sleep(1500);
check('nor does a drag that ends on the message box', await is(false)); shot('t-end');
await tapCanvas(150, 690);
check('a tap on the message box does', await settled(true));
finish();
