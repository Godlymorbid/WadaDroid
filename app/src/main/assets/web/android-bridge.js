// SPDX-License-Identifier: GPL-3.0-or-later
// WadaDroid: gives the unmodified wadamesh page the browser features Android's WebView
// lacks. Web Bluetooth and Web Serial are backed by the native code in Bridge.java,
// and blob downloads are handed to Android's "save file" screen.
//
// Only the parts of each API that wadamesh uses are here.
(function () {
  'use strict';
  var N = window.WadaNative;
  if (!N) return;

  function b64(bytes) {
    var s = '';
    for (var i = 0; i < bytes.length; i += 8192) s += String.fromCharCode.apply(null, bytes.subarray(i, i + 8192));
    return btoa(s);
  }
  function unb64(s) {
    var t = atob(s), out = new Uint8Array(t.length);
    for (var i = 0; i < t.length; i++) out[i] = t.charCodeAt(i);
    return out;
  }
  function bytesOf(v) {
    if (v instanceof ArrayBuffer) return new Uint8Array(v);
    return new Uint8Array(v.buffer, v.byteOffset, v.byteLength);
  }

  // ---- calls: each gets an id; Java answers with WadaBridge.done(id, ok, value) ----
  var nextId = 1, calls = {};
  function call(op, arg) {
    return new Promise(function (resolve, reject) {
      var id = nextId++;
      calls[id] = { resolve: resolve, reject: reject };
      N.call(id, op, arg == null ? '' : String(arg));
    });
  }

  var bleDev = null;      // the device object with the open link
  var bleTx = null;       // its notify characteristic
  var serialPort = null;  // the port object with the open link
  var serialRx = null;    // its ReadableStream controller

  window.WadaBridge = {
    done: function (id, ok, value) {
      var c = calls[id];
      if (!c) return;
      delete calls[id];
      if (ok) c.resolve(value); else c.reject(new Error(value || 'failed'));
    },
    bleData: function (s) {
      if (!bleTx) return;
      var b = unb64(s);
      bleTx.value = new DataView(b.buffer);
      bleTx.dispatchEvent(new Event('characteristicvaluechanged'));
    },
    bleLost: function () {
      var d = bleDev;
      bleDev = null; bleTx = null;
      if (d) { d.gatt.connected = false; d.dispatchEvent(new Event('gattserverdisconnected')); }
    },
    serialData: function (s) { if (serialRx) serialRx.enqueue(unb64(s)); },
    serialLost: function (why) {
      var c = serialRx;
      serialRx = null; serialPort = null;
      if (c) { try { c.error(new Error(why || 'USB device lost')); } catch (e) {} }
    },
    serialAttached: function () { serial.dispatchEvent(new Event('connect')); },
  };

  // ---- Web Bluetooth ----------------------------------------------------------------
  var TX = '6e400003-b5a3-f393-e0a9-e50e24dcca9e';
  var known = {};   // one object per device, so listeners are not added to copies
  function makeDevice(info) {
    if (known[info.id]) return known[info.id];
    var dev = new EventTarget();
    dev.id = info.id;
    dev.name = info.name || '';
    dev.gatt = {
      connected: false,
      connect: async function () {
        await call('bleConnect', dev.id);
        bleDev = dev;
        this.connected = true;
        return this;
      },
      disconnect: function () {
        if (bleDev === dev) { bleDev = null; bleTx = null; }
        this.connected = false;
        N.call(0, 'bleClose', '');
      },
      getPrimaryService: async function () {
        return {
          getCharacteristic: async function (uuid) {
            var ch = new EventTarget();
            ch.uuid = uuid;
            ch.value = null;
            ch.startNotifications = async function () {
              if (uuid === TX) bleTx = ch;
              await call('bleNotify', '');
              return ch;
            };
            ch.writeValueWithResponse = ch.writeValue = function (v) {
              return call('bleWrite', b64(bytesOf(v)));
            };
            return ch;
          },
        };
      },
    };
    // wadamesh adds a disconnect listener on every (re)connect: keep only the newest,
    // or one lost link would be reported several times.
    var add = dev.addEventListener.bind(dev), last = null;
    dev.addEventListener = function (type, fn, opt) {
      if (type === 'gattserverdisconnected') {
        if (last) dev.removeEventListener(type, last);
        last = fn;
      }
      add(type, fn, opt);
    };
    known[info.id] = dev;
    return dev;
  }
  var bluetooth = new EventTarget();
  bluetooth.requestDevice = async function () { return makeDevice(JSON.parse(await call('blePick', ''))); };
  bluetooth.getDevices = async function () { return JSON.parse(await call('bleKnown', '')).map(makeDevice); };
  bluetooth.getAvailability = async function () { return true; };
  if (N.hasBle()) Object.defineProperty(navigator, 'bluetooth', { value: bluetooth, configurable: true });

  // ---- Web Serial -------------------------------------------------------------------
  function makePort(info) {
    var port = {
      readable: null,
      writable: null,
      getInfo: function () { return { usbVendorId: info.vid, usbProductId: info.pid }; },
      open: async function (o) {
        await call('serialOpen', JSON.stringify({ name: info.name, baud: (o && o.baudRate) || 115200 }));
        serialPort = port;
        port.readable = new ReadableStream({
          start: function (c) { serialRx = c; },
          cancel: function () { serialRx = null; },
        });
        port.writable = new WritableStream({ write: function (b) { return call('serialWrite', b64(bytesOf(b))); } });
        await call('serialStart', '');
      },
      // DTR/RTS are chosen in Java by the kind of board: an nRF52 sends nothing over USB
      // with DTR off, which is what the page would ask for.
      setSignals: async function () {},
      close: async function () {
        if (serialPort === port) { serialPort = null; serialRx = null; }
        await call('serialClose', '');
      },
    };
    return port;
  }
  var serial = new EventTarget();
  serial.requestPort = async function () { return makePort(JSON.parse(await call('serialPick', ''))); };
  serial.getPorts = async function () { return JSON.parse(await call('serialKnown', '')).map(makePort); };
  if (N.hasUsb()) Object.defineProperty(navigator, 'serial', { value: serial, configurable: true });

  // ---- touch: a screen that also takes a pen reports itself as a "fine" pointer, and the
  // page would then never open the phone's keyboard -------------------------------------
  var realMatch = window.matchMedia;
  window.matchMedia = function (q) {
    if (q === '(pointer: coarse)' && N.hasTouch()) return realMatch.call(window, 'all');
    return realMatch.call(window, q);
  };

  // ---- downloads: a WebView cannot save a blob: URL ------------------------------------
  var realClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    if (!this.download || !/^blob:/.test(this.href)) return realClick.call(this);
    var name = this.download;
    fetch(this.href).then(function (r) { return r.arrayBuffer(); }).then(function (buf) {
      return call('save', JSON.stringify({ name: name, data: b64(new Uint8Array(buf)) }));
    }).catch(function (e) { console.warn('save failed', e); });
  };
})();
