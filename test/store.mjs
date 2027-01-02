// SPDX-License-Identifier: GPL-3.0-or-later
// Installs a Lua tool from the Store, and opens it. See lib.mjs. Needs the mock node.
import { sh, sleep, must, check, finish, until, js, tapText, leave, shot, running, restart, node } from './lib.mjs';

await node();
must('setup can be skipped', await leave('Skip'));
await sleep(1500); shot('s1');
if (!await js(`!!wadamesh.findText('Store')`)) { must('Apps', await tapText('Apps')); await sleep(1000); }   // on the first home page
must('Store', await tapText('Store'));
must('catalog', await until(`wadamesh.findText('Network')`, 15000));
await tapText('Network');
must('an app that is not installed yet', await tapText('Net Log'));
await sleep(1500); shot('s2');
must('Get', await tapText('Get'));
must('installed', await until(`wadamesh.findText('Remove') || wadamesh.findText('Open')`, 15000));
await sleep(500); shot('s3');
finish();
