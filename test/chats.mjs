// SPDX-License-Identifier: GPL-3.0-or-later
// The app's own chats and the reply in a notification. See lib.mjs and softradio.mjs. Needs no mock node.
import { home, app, attach, sh, sleep, check, must, finish, js, tapEl, shot, press, screen, texts, shows, withRadio, running } from './lib.mjs';
import { SoftRadio } from './softradio.mjs';

const PORT = +(process.env.RADIO_PORT ?? 18770);
const radio = new SoftRadio(PORT).contact('Hilltop', 2, 52.40, 4.95, 600, 0).contact('Ana', 1, 52.36, 4.85, 1200, 2).contact('Ben', 1, 52.34, 4.93, 1200, 1);
const when = async (f, ms = 15000) => { const end = Date.now() + ms; while (Date.now() < end) { if (await f()) return true; await sleep(300); } return false; };
const top = () => sh('shell', 'dumpsys activity activities | grep topResumedActivity').match(/app\.wadadroid\/\.(\w+)/)?.[1] ?? '';
const say = async s => { await press('Message', 3); sh('shell', `input text '${s.replaceAll(' ', '%s')}'`); await sleep(700); return press('Send', 3); };
const sent = t => radio.texts.filter(x => x.text === t);
const alert = () => sh('shell', 'dumpsys notification --noredact').split(/(?=NotificationRecord\()/).filter(r => /^NotificationRecord\(\S+ pkg=app\.wadadroid .*? id=2 /.test(r)).join('\n');
const back = async () => { sh('shell', 'input keyevent BACK'); await sleep(1000); };
const reply = async s => {
  for (let i = 0; i < 3; i++) {
    sh('shell', 'cmd statusbar expand-notifications'); await sleep(2000);
    if (!/text="Reply"/i.test(screen())) await press('Expand', 2);
    if (await press('Reply', 3)) break;
  }
  sh('shell', `input text '${s.replaceAll(' ', '%s')}'`); await sleep(1000); shot('c-reply');
  const ok = await press('Send', 3);
  return ok;
};

await withRadio(PORT);
radio.post('Harbor: net starts at eight'); radio.direct('Ana', 'are you there?'); await sleep(3000);
await tapEl('#wd-chats');
let t = await shows(/net starts at eight/);
check('the chats open from the bar', top() === 'ChatsScreen', top());
check('with the newest message of each', /are you there\?/.test(t) && /Harbor: net starts/.test(t), t.slice(0, 300)); shot('c-chats');
check('and everybody else below', /Start a chat.*#hiking.*Ben/.test(t) && !/Hilltop/.test(t));
await press('Ana'); t = await shows(/are you there\?/);
check('a chat opens', top() === 'ChatScreen' && /Ana/.test(t));
check('a message can be written', await say('yes I am'));
check('the radio sends it, once', await when(() => sent('yes I am').length === 1) && sent('yes I am')[0].to === 'Ana', JSON.stringify(radio.texts));
check('and says when it has arrived', /Delivered/.test(await shows(/Delivered/))); shot('c-chat');
radio.direct('Ana', 'see you at noon'); check('what comes in shows at once', await shows(/see you at noon/, 6000));
radio.acks = false; await say('bring water'); t = await shows(/bring water/); await sleep(2500);
check('sent but not confirmed is only "Sent"', /Sent(?! \|.*Delivered$)/.test(texts(screen()).join(' | ')) && sent('bring water').length === 1);
radio.refuses = true; await say('this fails'); check('a refusal shows', await shows(/Not sent\. Tap/)); shot('c-failed');
radio.refuses = false; await press('this fails'); check('and a tap tries again', await when(() => sent('this fails').length === 1) && !/Not sent/.test(await shows(/Sent/)));
const at = screen().match(/text="bring water"[^>]*bounds="\[(\d+),(\d+)\]/); sh('shell', `input swipe ${+at[1] + 20} ${+at[2] + 20} ${+at[1] + 20} ${+at[2] + 20} 900`); await sleep(800); await press('Delete');
check('a message can be deleted', await when(() => !/bring water/.test(texts(screen()).join(' | ')), 5000));
await back(); await back();
t = await shows(/Start a chat/); check('back in the list, nothing of it is unread', top() === 'ChatsScreen' && /Ana/.test(t), top());

await press('#hiking'); await shows(/No messages yet/); await say('hello hikers');
check('a channel works too', await when(() => sent('hello hikers')[0]?.to === '#hiking'), JSON.stringify(sent('hello hikers')));
radio.slot = 3; await say('wrong channel');   // another app has moved them meanwhile
check('never into a channel that took its number', await shows(/Not sent/) && !sent('wrong channel').length, JSON.stringify(radio.texts.at(-1))); radio.slot = 0;

// It is all still there without the page and the radio.
await home(); radio.away(true); sh('shell', 'am force-stop app.wadadroid'); await sleep(1500);
sh('shell', 'am start -W -n app.wadadroid/.MainActivity'); await sleep(2500); await attach(); await running(); await tapEl('#wd-chats');
t = await shows(/wrong channel/); check('kept after the app was ended', /wrong channel/.test(t) && /this fails/.test(t), t.slice(0, 200));
await press('Ana'); await shows(/yes I am/); await say('nobody hears this');
check('without a radio it says so', await shows(/Not sent\. Tap/, 20000)); shot('c-away');
radio.away(false); await shows(/Connected/, 60000); await press('nobody hears this');
check('and sends it once the radio is back', await when(() => sent('nobody hears this').length === 1, 20000));

// The reply in a notification.
await back(); await back(); await app(); await attach(); await running(); await sleep(1500);
await tapEl('#btn-more'); await sleep(600); await tapEl('#wd-alerts'); await sleep(1500); await js('document.body.click()');
await home(); await sleep(1500); radio.acks = true;
radio.direct('Ben', 'which way is it'); must('a message is announced', await when(() => /which way is it/.test(alert()))); await sleep(5500);
check('it can be answered there', await reply('up the hill'));
check('the radio sends the answer, once', await when(() => sent('up the hill').length === 1) && sent('up the hill')[0].to === 'Ben', JSON.stringify(radio.texts.at(-1)));
check('and it shows below the message', await when(() => /which way is it[\s\S]*up the hill/.test(alert()))); await sleep(1000); shot('c-replied');
check('without opening the app', !top(), top());
radio.refuses = true; check('another one', await reply('and then left'));
check('a refused one says so and is kept', await when(() => /Not sent/.test(alert()) && /and then left/.test(alert()))); radio.refuses = false;
sh('shell', 'cmd statusbar expand-notifications'); await sleep(2000);
for (let i = 0; i < 3 && top() !== 'ChatScreen'; i++) { await press('which way is it', 2); await sleep(1500); }
t = await shows(/up the hill/); check('a tap opens its chat', top() === 'ChatScreen' && /Ben/.test(t) && /and then left/.test(t), top() + ' ' + t.slice(0, 200)); shot('c-ben');
check('and the notification is gone', await when(() => !alert()));
finish();
