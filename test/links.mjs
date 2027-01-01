// SPDX-License-Identifier: GPL-3.0-or-later
// wadamesh's own Bluetooth and USB code through assets/web/android-bridge.js. An emulator has no
// radio, so the native side is replaced by one that relays to the mock node: this does NOT
// test BleLink.java or UsbLink.java, which need a real phone and radio. See lib.mjs.
import { sh, check, must, finish, js, cdp, running, restart, fresh, mode, connected, until } from './lib.mjs';

const fake = `(() => {
  let ws, serial = false;
  const b64 = u => btoa(String.fromCharCode(...u)), un = s => Uint8Array.from(atob(s), c => c.charCodeAt(0));
  const open = () => new Promise((ok, no) => { ws = new WebSocket('ws://10.0.2.2:18765/'); ws.binaryType = 'arraybuffer';
    ws.onopen = ok; ws.onerror = () => no(new Error('no mock'));
    ws.onmessage = e => { const p = new Uint8Array(e.data);
      if (!serial) return WadaBridge.bleData(b64(p));
      const f = new Uint8Array([62, p.length & 255, p.length >> 8, ...p]);      // as a byte stream, in pieces
      WadaBridge.serialData(b64(f.slice(0, 5))); WadaBridge.serialData(b64(f.slice(5))); }; });
  const D = { id: 'AA:BB', name: 'MeshCore-Fake' }, P = { name: 'usb1', vid: 9114, pid: 1 };
  const ops = {
    blePick: async () => JSON.stringify(D), bleKnown: async () => JSON.stringify([D]), bleConnect: open, bleNotify: async () => '',
    bleWrite: async a => { const p = un(a); ws.send(new Uint8Array([60, p.length & 255, p.length >> 8, ...p])); }, bleClose: async () => ws && ws.close(),
    serialPick: async () => JSON.stringify(P), serialKnown: async () => JSON.stringify([P]), serialOpen: async () => { serial = true; await open(); },
    serialStart: async () => '', serialWrite: async a => ws.send(un(a)), serialClose: async () => ws && ws.close() };
  const N = { hasBle: () => true, hasUsb: () => true, hasTouch: () => true, hasWallpaper: () => false, internet: () => true, backEdges: () => '0,0', keeps: () => 'off', drop: () => { ws.onmessage = null; ws.close(); serial ? WadaBridge.serialLost('x') : WadaBridge.bleLost(); },
    call: (id, op, arg) => (ops[op] ?? (async () => ''))(arg).then(v => WadaBridge.done(id, true, v || ''), e => WadaBridge.done(id, false, e.message)) };
  Object.defineProperty(window, 'WadaNative', { value: new Proxy(N, { get: (n, k) => n[k] ?? (() => '')   // the rest is not about a radio
    }) });
})()`;

await fresh();
must('UI starts', await running());
await cdp('Page.enable', {});
await cdp('Page.addScriptToEvaluateOnNewDocument', { source: fake });
await js('location.reload()').catch(() => {});
await until('!!window.WadaNative && !!WadaNative.drop');
must('restarts on the fake native side', await running());
for (const [kind, via] of [['ble', 'Bluetooth'], ['web-serial', 'USB']]) {
  await js(`document.querySelector('[data-kind="${kind}"]').click()`);
  must(`connected over ${via}`, await connected(via), await mode());
  await js('WadaNative.drop()');
  check(`${via}: a lost link is noticed`, await until(`/Reconnecting/i.test(document.getElementById('mode').textContent)`, 5000));
  check(`${via}: and comes back`, await connected(via), await mode());
  await js(`document.getElementById('btn-connect').click()`);
  await until(`/^Demo/i.test(document.getElementById('mode').textContent)`);
  await running();
}
finish();
