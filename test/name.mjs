// SPDX-License-Identifier: GPL-3.0-or-later
// The app says WadaDroid, also in another language. See lib.mjs. Needs internet, no mock node.
import { sh, sleep, check, must, finish, js, until, tapCss, tapText, shot, running, restart, fresh, leave } from './lib.mjs';

const says = t => js(`!!wadamesh.findText(${JSON.stringify(t)})`);
await fresh();
await sleep(1500); shot('n-start');
must('the UI starts', await running());
check('it welcomes you to WadaDroid', await until(`wadamesh.findText('Welcome to WADADROID')`, 15000));
check('and not to wadamesh', !await says('WADAMESH'));
shot('n-welcome');
check('the bar has the name', await js(`document.querySelector('.brand').textContent.trim()==='WadaDroid' && document.querySelector('.brand img').alt==='WadaDroid'`));
check('so does the page', !await js(`/wadamesh/i.test(document.body.innerText + [...document.querySelectorAll('[alt],[title],[aria-label]')].map(e => e.alt + e.title + e.ariaLabel))`));
const de = await js(`fetch('fw/apps/lang/de.lang').then(r=>r.text())`);
check('a language has it', de.includes('Welcome to WADADROID\tWillkommen bei WADADROID') && !/WADAMESH|firmware\.wadamesh/.test(de));
await leave('Skip'); await sleep(1500);
await tapCss(...await js(`(()=>{const r=document.getElementById('screen').getBoundingClientRect();return [r.left+r.width*0.9,r.bottom-22]})()`));   // the last icon in the bar at the bottom
await sleep(1800); shot('n-settings');
check('the device page opens', await tapText('Device')); await sleep(1800); shot('n-device');
check('it does not say wadamesh', await says('WadaDroid') && !await says('WADAMESH') && !await says('wadamesh'));
await restart(); await running(); await sleep(1000); shot('n-again');
finish();
