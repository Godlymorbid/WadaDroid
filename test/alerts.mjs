// SPDX-License-Identifier: GPL-3.0-or-later
// Notifications for new messages: only when wanted, only while the app is not in sight, one per chat.
// See lib.mjs and softradio.mjs. Needs no mock node.
import { home, app, attach, sh, sleep, check, must, finish, js, until, tapEl, shot, press, screen, shows, withRadio, running } from './lib.mjs';
import { SoftRadio } from './softradio.mjs';

const PORT = +(process.env.RADIO_PORT ?? 18770);
const radio = new SoftRadio(PORT).contact('Hilltop', 2, 52.40, 4.95, 600, 0).contact('Ana', 1, 52.36, 4.85, 1200, 2).contact('Ben', 1, 52.34, 4.93, 1200, 1);
const when = async (f, ms = 15000) => { const end = Date.now() + ms; while (Date.now() < end) { if (await f()) return true; await sleep(300); } return false; };
/** {tag, kind, text} of each: id 2 is a message, id 1 the radio. */
const alerts = () => sh('shell', 'dumpsys notification --noredact').split(/(?=NotificationRecord\()/).filter(r => /^NotificationRecord\(\S+ pkg=app\.wadadroid .*? id=2 /.test(r))
  .map(r => ({ tag: r.match(/ tag=(.*?) importance=/)?.[1] ?? '', kind: r.match(/Channel\{?.*?mId='(\w+)'|channel=(\w+)/)?.slice(1).find(Boolean) ?? '', text: r }));
const names = () => JSON.stringify(alerts().map(a => [a.tag, a.kind]));
const service = () => /RadioService[\s\S]*?isForeground=true/.test(sh('shell', 'dumpsys activity services app.wadadroid'));
const says = async () => { await tapEl('#btn-more'); await sleep(600); const t = await js(`document.querySelector('#wd-alerts span').textContent`); return t; };

await withRadio(PORT);
check('they are off at first', /^Off/.test(await says()), await js(`document.querySelector('#wd-alerts span').textContent`)); shot('n-menu');
await js('document.body.click()');
await home(); await sleep(1000); radio.direct('Ana', 'while it is off'); await sleep(4000);
check('then nothing is announced', !alerts().length, names());

await app(); await attach(); await running(); await sleep(1500);
await says(); await tapEl('#wd-alerts'); await sleep(1500);
check('switched on', /^On/.test(await says()), await js(`document.querySelector('#wd-alerts span').textContent`)); await js('document.body.click()');
check('the radio is kept for them', await when(service));
radio.direct('Ana', 'while the app is open'); await sleep(3500);
check('nothing while the app is in sight', !alerts().length, names());

await home(); await sleep(1500);
radio.direct('Ana', 'are you there?');
check('a direct message is announced', await when(() => alerts().length === 1), names());
const one = alerts()[0];
check('as one that sounds', one?.kind === 'direct', names());
check('with who and what', /are you there\?/.test(one?.text) && /Ana/.test(one?.text));
check('and not what was read in the app', !/while the app is open/.test(one?.text));
radio.direct('Ana', 'bring the long antenna'); await sleep(3000);
check('a second one joins it', alerts().length === 1 && /are you there\?[\s\S]*bring the long antenna/.test(alerts()[0].text), names());
radio.post('Harbor: net starts at eight'); radio.post('Ben: I will be late');
check('a channel has its own, a quiet one', await when(() => alerts().length === 2) && alerts().some(a => a.tag === 'c:Public' && a.kind === 'channels'), names());
await sleep(6000); sh('shell', 'cmd statusbar expand-notifications'); await sleep(2500); shot('n-shade');   // once nothing pops up or moves any more
const inChat = async (name, words) => { const t = await shows(words); return t.split(' | ').includes(name); };
const front = () => /topResumedActivity=.*app\.wadadroid\/\.ChatScreen/.test(sh('shell', 'dumpsys activity activities | grep topResumedActivity'));
let taps = 0;
while (taps < 3 && !front()) { taps++; await press('bring the long antenna', 2); await sleep(2000); }
check('a tap opens its chat', front(), taps + ' tap(s)');
check('with its messages', await inChat('Ana', /are you there\?.*bring the long antenna/)); shot('n-chat');
check('which clears this one only', await when(() => alerts().length === 1) && alerts()[0]?.tag === 'c:Public', names());
radio.direct('Ana', 'in sight'); await sleep(3000); check('nothing is announced for the chat in sight', alerts().length === 1, names());
await app(); await attach(); await running();
check('opening the app clears the rest', await when(() => !alerts().length), names());
check('and has the messages', await until(`wadamesh.findInStorage('bring the long antenna').length && wadamesh.findInStorage('net starts at eight').length`, 15000));

// His name is also in what he wrote on a channel, which is higher up in the list.
await home(); await sleep(1500); radio.direct('Ben', 'see you at noon'); await sleep(2500); radio.post('Ben: I am on my way');
check('two chats again', await when(() => alerts().length === 2), names());
await sleep(6000); sh('shell', 'cmd statusbar expand-notifications'); await sleep(2500);
taps = 0; while (taps < 3 && !front()) { taps++; await press('see you at noon', 2); await sleep(2000); }
check('from another chat to the right one', await inChat('Ben', /see you at noon/)); shot('n-chat2');

// The app was swiped away: the page starts anew.
await home(); await sleep(1500); sh('shell', 'am stack remove ' + sh('shell', 'am stack list').match(/taskId=(\d+): app\.wadadroid\/app\.wadadroid\.MainActivity/)[1]); await sleep(2500);
radio.post('Harbor: who is on the hill?'); check('announced without the page', await when(() => alerts().length === 1), names());
await sleep(6000); sh('shell', 'cmd statusbar expand-notifications'); await sleep(2500);
taps = 0; while (taps < 3 && !front()) { taps++; await press('(?:Harbor: )?who is on the hill\\?', 2); await sleep(2000); }
check('and its chat opens without the page', await inChat('Public', /who is on the hill\?/)); shot('n-chat3');
await app(); await attach(); await running(); await sleep(1500);

sh('shell', 'input keyevent SLEEP'); await sleep(2000); radio.direct('Ben', 'with the screen off');
check('also with the app in front but the screen off', await when(() => alerts().length === 1), names());
sh('shell', 'input keyevent WAKEUP'); sh('shell', 'wm dismiss-keyguard'); await sleep(2500);
check('gone when it is back in sight', await when(() => !alerts().length), names());

await home(); radio.away(true); await sleep(4000); radio.direct('Ana', 'sent while out of range'); radio.direct('Ana', 'and one more'); radio.away(false);
check('what waited on the radio is announced on return', await when(() => /sent while out of range[\s\S]*and one more/.test(alerts()[0]?.text ?? ''), 90000), names());

await app(); await attach(); await running(); await sleep(1000);
await says(); await tapEl('#wd-alerts'); await sleep(1500);
check('switched off again', /^Off/.test(await says())); await js('document.body.click()');
await home(); check('the radio is kept without them', service());
radio.direct('Ana', 'off again'); await sleep(3500); check('and nothing is announced', !alerts().length, names());

// Without Android's permission: it says so, and a tap leads to where that can be changed.
await app(); await attach(); await running(); await sleep(1000); await says(); await tapEl('#wd-alerts'); await sleep(1500);
sh('shell', 'pm revoke app.wadadroid android.permission.POST_NOTIFICATIONS'); await sleep(1500);   // ends the app
await app(); await attach(); await running(); await sleep(1500);
check('blocked by Android: the menu says so', /^Android does not allow/.test(await says()), await js(`document.querySelector('#wd-alerts span').textContent`));
await tapEl('#wd-alerts'); await sleep(2500);
check('and leads to Android\'s settings', /package="com\.android\.settings"/.test(screen())); shot('n-blocked');
finish();
