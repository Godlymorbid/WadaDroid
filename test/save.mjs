// SPDX-License-Identifier: GPL-3.0-or-later
// A message that just arrived must survive leaving the app and Android killing it later.
// Needs a freshly started mock node (it hands out its waiting messages once). See lib.mjs.
import { sh, sleep, must, check, finish, js, until, tapEl, running, restart, fresh, connected, started } from './lib.mjs';

await fresh();
must('it asks for a radio', await started());
await tapEl('#wd-connect');
must('Connect opens', await until(`document.getElementById('connect-dlg').open`, 5000));
await js(`document.getElementById('ws-host').value='10.0.2.2:${process.env.MOCK_PORT ?? 18765}'`);
await tapEl('[data-kind="ws"]');
must('connected', await connected('Wi-Fi'));
must('a message arrives', await until(`wadamesh.findInStorage('hello from the mock').length`));
sh('shell', 'input', 'keyevent', 'HOME');      // at once: no time for the page's own timer
await sleep(2500);
await restart();
await running();
check('it is still there', await until(`wadamesh.findInStorage('hello from the mock').length`, 5000));
finish();
