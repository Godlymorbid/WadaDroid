// SPDX-License-Identifier: GPL-3.0-or-later
// Messages that a radio has but that would not reach the phone by themselves. See lib.mjs and softradio.mjs. Needs no mock node.
import { home, app, attach, sleep, check, finish, js, until, running, withRadio } from './lib.mjs';
import { SoftRadio } from './softradio.mjs';

const PORT = +(process.env.RADIO_PORT ?? 18770);
const radio = new SoftRadio(PORT).contact('Hilltop', 2, 52.40, 4.95, 600, 0).contact('Ana', 1, 52.36, 4.85, 1200, 2);
const stored = (t, ms) => until(`wadamesh.findInStorage(${JSON.stringify(t)}).length`, ms);
const on = () => until(`/Connected: .* over Bluetooth/i.test(document.getElementById('mode').textContent)`, 25000);

await withRadio(PORT); await sleep(3000);
radio.direct('Ana', 'an ordinary one');
check('an ordinary message arrives', await stored('an ordinary one', 10000));

radio.busy = true; radio.post('Ana: the radio was too busy to say so');
check('one the radio did not tell of is found', await stored('too busy to say so', 45000));
radio.busy = false;

radio.data(); radio.data(); radio.post('Ana: behind something else');
check('what wadamesh does not know does not hold up the next one', await stored('behind something else', 5500));

radio.contact('Newcomer', 1, 52.37, 4.90, 5);   // and the radio's news of it never came
radio.direct('Newcomer', 'we have not met');
check('a message from somebody new is not thrown away', await stored('we have not met', 30000));
check('and the radio is connected', await on());

// The page starts over, as it does for every change of radio, while messages keep coming.
const again = async () => { await js(`document.getElementById('connect-dlg').showModal()`); await js(`document.querySelector('[data-kind="ble"]').click(); 1`); };
let n = 0; const rain = setInterval(() => radio.post('Ana: drop ' + String(++n).padStart(3, '0') + '.'), 60);
await sleep(600); await again(); await sleep(5000); clearInterval(rain);
await attach(); await running(); await on(); await sleep(4000);
const gone = []; for (let i = 1; i <= n; i++) if (!await js(`wadamesh.findInStorage('drop ${String(i).padStart(3, '0')}.').length`)) gone.push(i);
check(`none of ${n} messages is lost while the page starts over`, n > 40 && !gone.length, 'lost: ' + gone);

// The same radio, but known from another kind of link: its chats are there, and stay there.
const dir = await js('wadamesh.dataDir');
await js(`(()=>{ localStorage.removeItem('wadamesh.nodes'); for (const k of Object.keys(localStorage)) if (/node/i.test(k)) localStorage.removeItem(k);
  const c = JSON.parse(localStorage.getItem('wadamesh.backend')); delete c.key; localStorage.setItem('wadamesh.backend', JSON.stringify(c)); setTimeout(() => location.reload(), 50); return 1 })()`);
await sleep(3000); await attach();
check('a radio that was used before gets its own chats back', await until(`window.wadamesh && wadamesh.running() && wadamesh.dataDir === '${dir}'`, 40000), await js('wadamesh.dataDir')); await on();
radio.post('Ana: on the second cable'); check('a message arrives there', await stored('on the second cable', 15000));
await again(); await sleep(3000); await attach(); await running();
check('and is still there after the next start', await stored('on the second cable', 10000));

await home(); await sleep(2000);
radio.busy = true; radio.post('Ana: too busy, and nobody looking'); radio.direct('Newcomer', 'nor here');
await sleep(61000); radio.packet('Hilltop');
await sleep(4000);
check('out of sight it is fetched when the radio hears people talk', !radio.waiting.length, radio.waiting.length + ' left');
await app(); await attach(); await running();
check('and wadamesh has it', await stored('nobody looking', 20000) && await stored('nor here', 5000));
finish();
