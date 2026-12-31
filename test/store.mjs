// SPDX-License-Identifier: GPL-3.0-or-later
// Installs a Lua tool from the Store, on the demo mesh, and opens it. See lib.mjs.
import { sh, sleep, must, check, finish, until, js, tapText, shot, running, restart, fresh } from './lib.mjs';

await fresh();
must('UI starts', await running());
must('setup can be skipped', await tapText('Skip'));
await sleep(1500); shot('s1');
must('Apps', await tapText('Apps'));
await sleep(1000);
must('Store', await tapText('Store'));
must('catalog', await until(`wadamesh.findText('Network')`, 15000));
await tapText('Network');
await sleep(1500); shot('s2');
must('Get', await tapText('Get'));
must('installed', await until(`wadamesh.findText('Remove') || wadamesh.findText('Open')`, 15000));
await sleep(500); shot('s3');
finish();
