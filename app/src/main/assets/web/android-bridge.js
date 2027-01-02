// SPDX-License-Identifier: GPL-3.0-or-later
// WadaDroid: gives the wadamesh page the browser features Android's WebView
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

  // ---- frames: wadamesh asks for the next one all the time, also when nothing on the screen changes,
  // and that keeps the phone's processor and screen busy. When nobody has touched it, nothing came in
  // and nothing was drawn for a moment it gets 8 a second; what moves by itself, such as its screen
  // saver, gets 20. Whatever may change the picture calls wake(). ---
  var wake = (function () {
    var IDLE = 120, CALM = 45;   // ms between frames
    var CALM_AFTER = 8000;
    var real = window.requestAnimationFrame.bind(window);
    var due = [], now = [], nextId = 1, asked = false, timer = 0, ranAt = -1e9, frameAt = -1e9;
    var until = 0, busy = 0, touched = performance.now(), fingers = {}, drawn = 0, drawnAt = -1e9;
    function plan() {
      if (asked || !due.length) return;
      var t = performance.now();
      clearTimeout(timer); timer = 0;
      if (Object.keys(fingers).length || t < busy || t - touched < CALM_AFTER && t < until) { ask(); return; }
      if (t < until) timer = setTimeout(ask, Math.max(0, ranAt + CALM - t - 4));   // the next frame of the screen is a few ms away
      else timer = setTimeout(check, Math.max(0, ranAt + IDLE - t));
    }
    function ask() { timer = 0; asked = true; real(frame); }
    function frame(t) {
      asked = false;
      if (t - frameAt < 10) { ask(); return; }   // a screen that can do 120: every second time
      frameAt = t;
      run(t);
    }
    // Most likely nothing will be drawn: not as a frame, which would start up everything that draws.
    function check() { timer = 0; if (document.hidden) ask(); else run(performance.now()); }
    function run(t) {
      ranAt = performance.now();
      now = due; due = [];
      for (var i = 0; i < now.length; i++) if (now[i].fn) try { now[i].fn(t); } catch (e) { later(e); }
      now = [];
      look();
      plan();
    }
    function later(e) { setTimeout(function () { throw e; }, 0); }
    function look() {
      var w = window.wadamesh, t = performance.now();
      if (!w || !w.running()) { touched = t; until = t + 3000; return; }   // it starts
      if (w.stats.presents === drawn) return;
      // The clock changes once in a while; what moves is drawn again within a few frames.
      until = Math.max(until, t + (t - drawnAt < 260 ? 300 : 70));
      drawn = w.stats.presents; drawnAt = t;
    }
    window.requestAnimationFrame = function (fn) { due.push({ id: nextId, fn: fn }); plan(); return nextId++; };
    window.cancelAnimationFrame = function (id) { due.concat(now).forEach(function (d) { if (d.id === id) d.fn = null; }); };
    function wake(ms) { until = Math.max(until, performance.now() + (ms || 1000)); plan(); }
    // The radio answered, or a download is there: wadamesh asks for the next part in its next frame.
    wake.data = function () { busy = performance.now() + 250; wake(); };
    ['pointerdown', 'pointermove', 'pointerup', 'pointercancel', 'keydown', 'keyup', 'input', 'wheel', 'focus', 'resize', 'visibilitychange'].forEach(function (type) {
      window.addEventListener(type, function (e) {
        if (type === 'pointerdown') fingers[e.pointerId] = 1;   // held down: something may come of it any moment
        if (type === 'pointerup' || type === 'pointercancel' || type === 'visibilitychange') { if (e.pointerId === undefined) fingers = {}; else delete fingers[e.pointerId]; }
        touched = performance.now();
        wake();
      }, { capture: true, passive: true });
    });
    var send = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.send = function () {
      this.addEventListener('loadend', wake.data);
      return send.apply(this, arguments);
    };
    return wake;
  })();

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

  // Which radio this page is set to use. One that Android kept connected for another choice is let go.
  (function () {
    var c = null;
    try { c = JSON.parse(localStorage.getItem('wadamesh.backend')); } catch (e) {}
    N.call(0, 'backend', c && c.kind ? String(c.kind) : '');
  })();

  window.WadaBridge = {
    done: function (id, ok, value) {
      var c = calls[id];
      if (!c) return;
      wake.data();
      delete calls[id];
      if (ok) { c.resolve(value); return; }
      var p = value.charAt(0) === '{' ? JSON.parse(value) : null;   // LinkProblem.java
      var e = new Error(p ? p.text : value || 'failed');
      e.problem = p;
      c.reject(e);
    },
    bleData: function (s) {
      if (!bleTx) return;
      wake.data();
      var b = unb64(s);
      bleTx.value = new DataView(b.buffer);
      bleTx.dispatchEvent(new Event('characteristicvaluechanged'));
    },
    bleLost: function () {
      wake();
      var d = bleDev;
      bleDev = null; bleTx = null;
      if (d) { d.gatt.connected = false; d.dispatchEvent(new Event('gattserverdisconnected')); }
    },
    serialData: function (s) { wake.data(); if (serialRx) serialRx.enqueue(unb64(s)); },
    serialLost: function (why) {
      wake();
      var c = serialRx;
      serialRx = null; serialPort = null;
      if (c) { try { c.error(new Error(why || 'USB device lost')); } catch (e) {} }
    },
    linkProblem: function (p) { if (!p) unwanted = ''; problem(p); },   // null: over
    serialAttached: function () { serial.dispatchEvent(new Event('connect')); },
    toChat: function () { toChat(); },
    back: function () { wake(); goBack(); },
    internet: function (there) { setInternet(there); },
    keyboard: function (height, ms) { wake(); keyboardIs(height, ms); },   // in CSS pixels; Android 11+
  };

  // ---- what is wrong with the Bluetooth link, and a button that helps. wadamesh shows no reason
  // on a phone. It lies over the picture: a strip that took room would make the page start over. ---
  var strip = null, unwanted = '';
  function problem(p) {
    if (p && p.text === unwanted) return;
    if (p) unwanted = '';
    if (!strip) {
      if (!p) return;
      strip = document.createElement('div');
      strip.id = 'wd-problem';
      strip.className = 'link-help';
      strip.setAttribute('role', 'status');
      strip.appendChild(document.createElement('p'));
      strip.appendChild(document.createElement('button'));
      strip.lastChild.type = 'button';
      strip.lastChild.className = 'btn primary';
      strip.firstChild.onclick = function () { unwanted = strip.firstChild.textContent; problem(null); };   // read, and in the way
      document.body.appendChild(strip);
    }
    strip.hidden = !p;
    document.body.classList.toggle('wd-problem', !!p);   // hides wadamesh's own, vaguer box
    if (!p) return;
    var text = strip.firstChild, button = strip.lastChild;
    if (text.textContent !== p.text) text.textContent = p.text;   // not read out again on every retry
    button.textContent = p.button;
    button.hidden = !p.button;
    button.onclick = function () {
      button.disabled = true;
      call('bleFix', p.code).then(function () { problem(null); }, function (e) { problem(e.problem || p); })
        .then(function () { button.disabled = false; });   // wadamesh tries again within 3 seconds
    };
    strip.style.top = Math.round(document.querySelector('.bar').getBoundingClientRect().bottom + 6) + 'px';
  }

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
        var asked = dev.asked;   // just picked: Android's windows may open. Never for a retry.
        dev.asked = false;
        try { await call('bleConnect', JSON.stringify({ id: dev.id, asked: !!asked })); }
        catch (e) { problem(e.problem); throw e; }
        unwanted = ''; problem(null);   // should it come back, say so again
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
  bluetooth.requestDevice = async function () {
    var dev = makeDevice(JSON.parse(await call('blePick', '')));
    dev.asked = true;
    return dev;
  };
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

  // ---- Back swipes: the page sees the start of one, then a cancel, which wadamesh takes for
  // a tap (or its own swipe) on whatever is under the thumb. So a touch that starts where
  // Android looks for them waits until it is a tap, a scroll or a long press. ----------------
  (function () {
    var held = null, lifting = null;
    var STILL = 420;   // Android gives up on a Back swipe that has not moved for 400 ms
    function pass(type, e) {
      e.target.dispatchEvent(new PointerEvent(type, { bubbles: true, cancelable: true, pointerId: e.pointerId,
        pointerType: e.pointerType, isPrimary: e.isPrimary, button: e.button, buttons: e.buttons,
        clientX: e.clientX, clientY: e.clientY }));
    }
    function letGo() {
      if (!held) return;
      var h = held;
      held = null;
      clearTimeout(h.timer);
      pass('pointerdown', h.first);
    }
    function lift() {
      if (!lifting) return;
      var e = lifting;
      lifting = null;
      pass('pointerup', e);
    }
    function on(type, fn) {
      window.addEventListener(type, function (e) {
        if (!e.isTrusted || e.pointerType !== 'touch' || !e.target || e.target.id !== 'screen') return;
        if (type === 'pointerdown' ? fn(e) : held && e.pointerId === held.first.pointerId && fn(e)) e.stopImmediatePropagation();
      }, true);
    }
    on('pointerdown', function (e) {
      lift();
      if (held) return e.pointerId !== held.first.pointerId;   // one finger, as wadamesh has it
      var w = N.backEdges().split(',');   // CSS pixels, left and right; 0 with navigation buttons
      if (e.clientX >= +w[0] && e.clientX < window.innerWidth - w[1]) return false;
      // One that has moved sideways by then is a swipe that a busy Android has yet to claim.
      held = { first: e, sideways: false, timer: setTimeout(function () { if (!held.sideways) letGo(); }, STILL) };
      e.preventDefault();
      return true;
    });
    on('pointermove', function (e) {
      var dx = Math.abs(e.clientX - held.first.clientX), dy = Math.abs(e.clientY - held.first.clientY);
      if (dx > 10 && dx > dy) held.sideways = true;
      if (dy < 10 || dy <= dx) return true;
      letGo();
      return false;
    });
    on('pointerup', function (e) {
      // A Back swipe over before Android had claimed it. It still goes Back, so it is nothing else.
      if (Math.abs(e.clientX - held.first.clientX) > 24) { clearTimeout(held.timer); held = null; return true; }
      letGo();
      lifting = e;   // wadamesh looks once per frame: let it see the finger down first
      requestAnimationFrame(function () { requestAnimationFrame(lift); });
      return true;
    });
    on('pointercancel', function () {
      clearTimeout(held.timer);
      held = null;
      return true;
    });
  })();

  // ---- the phone's keyboard. The page keeps its size; the picture slides up just far enough
  // to show the field being typed in. -----------------------------------------------------
  var keyboardIs = function () {};
  (function () {
    var cv = document.getElementById('screen'), ime = document.getElementById('ime');
    var host = document.getElementById('ws-host'), css = document.documentElement.style;
    var m = null, isField = function () { return 0; }, isEditing;   // wadamesh, and its own _wadaWebTextareaAt and _wadaWebEditing
    var returning = 0;     // until then: on the way back to the message box
    var kb = 0;            // height of the keyboard over the page (Android 11+; older ones shorten the page)
    var field = null;      // bottom of the field being edited, in canvas pixels; null = keep the picture's bottom in view
    var start = null, dragged = false, tapped = 0, tallest = window.innerHeight, wide = window.innerWidth;

    function lift() {
      var top = 0, up = 0;
      for (var e = cv; e; e = e.offsetParent) top += e.offsetTop;   // where it is without the lift
      var seen = window.innerHeight - kb, over = top + cv.offsetHeight - seen;
      if (over > 0 && document.activeElement === ime) {
        up = field === null ? over : Math.min(over, top + field * cv.offsetHeight / cv.height + 12 - seen);
      }
      css.setProperty('--lift', Math.max(0, Math.round(up)) + 'px');
    }
    function at(e) {
      var r = cv.getBoundingClientRect();
      return [Math.floor((e.clientX - r.left) * cv.width / r.width), Math.floor((e.clientY - r.top) * cv.height / r.height)];
    }
    function bottomOf(x, y) {
      while (y < cv.height - 2 && isField(x, y + 2)) y += 2;
      return y > cv.height - 60 ? null : y;   // a chat's message box: the send arrow stays in view too
    }
    // The UI went to a field by itself: the only one down the middle, if there is just one.
    function find() {
      var x = cv.width >> 1, found = [];
      for (var y = 4; y < cv.height; y += 6) if (isField(x, y)) { found.push(y); while (y < cv.height && isField(x, y)) y += 2; }
      return found.length === 1 ? bottomOf(x, found[0]) : null;
    }
    function closed() {   // by the user: or the next tap anywhere would bring it back
      setTimeout(function () { if (kb === 0 && document.activeElement === ime && window.innerHeight >= tallest - 100) ime.blur(); }, 300);
    }
    keyboardIs = function (height, ms) {
      var was = kb;
      kb = height;
      css.setProperty('--kb', kb + 'px');
      css.setProperty('--ime-ms', (ms || 0) + 'ms');
      lift();
      if (was && !kb) closed();
    };
    window.addEventListener('resize', function () {
      if (window.innerWidth !== wide) { wide = window.innerWidth; tallest = 0; }
      var grew = tallest && window.innerHeight >= tallest - 100;
      tallest = Math.max(tallest, window.innerHeight);
      hold(); lift();
      if (grew) closed();
    });
    ime.addEventListener('focus', function () { if (Date.now() - tapped > 500) field = find(); lift(); });
    ime.addEventListener('blur', lift);

    // Typing a node's address: the page must not take the keyboard for a screen that got
    // too short, and start over (app.js overflowCheck, which leaves it alone for 30 s).
    function hold() {
      if (document.activeElement === host) try { sessionStorage.setItem('wada.refit', String(Date.now())); } catch (e) {}
    }
    host.addEventListener('focus', hold);
    setInterval(hold, 10000);

    window.addEventListener('pointerdown', function (e) {
      if (e.target !== cv || (start && start.id !== e.pointerId)) return;
      start = { id: e.pointerId, x: e.clientX, y: e.clientY, text: m && document.activeElement === ime ? wadamesh.editText() : '' };
      dragged = false;
    }, true);
    window.addEventListener('pointermove', function (e) {
      if (start && e.pointerId === start.id && Math.hypot(e.clientX - start.x, e.clientY - start.y) > 24 * cv.offsetWidth / cv.width) dragged = true;
    }, true);
    window.addEventListener('pointercancel', function () { start = null; dragged = true; }, true);
    window.addEventListener('pointerup', function (e) {
      if (!start || e.pointerId !== start.id) return;
      var p = at(e), text = start.text;
      start = null;
      if (!m || dragged) return;
      if (isField(p[0], p[1])) { tapped = Date.now(); field = bottomOf(p[0], p[1]); lift(); }
      else if (text && p[0] > cv.width - 40) sent(p);
    }, true);

    // The send arrow leaves the message box, which would close the keyboard: go back to it,
    // as wadamesh does by itself after Enter.
    function sent(p) {
      var x = p[0];
      while (x > 0 && !isField(x, p[1])) x -= 8;
      if (x <= 0) return;
      returning = Date.now() + 4000;   // app.js closes the keyboard once nothing has been edited for 0.3 s
      // wadamesh looks once per frame, and a phone that is busy sending has few of them: so wait
      // for what has to happen, not for a time.
      frames(2, function () { back(3); });   // it sees the finger leave the arrow first
      function back(tries) {
        when(function () { return !isEditing(); }, 1000, function (left) {
          if (!left) { returning = 0; return; }   // still in the box
          m._wadaWebPointer(1, x, p[1]);
          frames(2, function () {
            m._wadaWebPointer(0, x, p[1]);
            when(isEditing, 800, function (there) {
              if (there) frames(2, clear); else if (tries > 1) back(tries - 1); else returning = 0;
            });
          });
        });
      }
    }
    function frames(n, then) { requestAnimationFrame(function () { if (n > 1) frames(n - 1, then); else then(); }); }
    function when(ready, ms, then) {
      var end = Date.now() + ms;
      (function look() {
        if (ready()) then(true); else if (Date.now() > end) then(false); else requestAnimationFrame(look);
      })();
    }
    // The hidden field still holds what was sent. Emptying it must not type Backspaces.
    function clear() {
      returning = 0;
      if (!isEditing() || wadamesh.editText()) return;
      var key = m._wadaWebKey;
      m._wadaWebKey = function () {};
      try {
        ime.value = ' '; ime.setSelectionRange(1, 1);
        ime.dispatchEvent(new Event('input'));
      } finally { m._wadaWebKey = key; }
    }

    var edits = false;
    var wait = setInterval(function () {
      if (document.body.classList.contains('wd-start')) { clearInterval(wait); return; }
      if (!m) {
        if (!window.wadamesh || !wadamesh.running()) return;
        m = wadamesh._m();
        isField = m._wadaWebTextareaAt;
        isEditing = m._wadaWebEditing;
        m._wadaWebEditing = function () { return Date.now() < returning ? 1 : isEditing(); };
        m._wadaWebTextareaAt = function (x, y) { return dragged ? 0 : isField(x, y); };   // a drag that ends on a field is no tap
      }
      // A page that opens in its own field (a search): open the keyboard too. Not for a chat.
      var now = !!m._wadaWebEditing();
      if (now && !edits && document.activeElement !== ime && Date.now() - tapped > 500 && find() !== null)
        document.getElementById('kb-pill').click();
      edits = now;
    }, 250);
  })();

  // ---- offline: Android also calls it "online" on a network with no internet behind it (a
  // radio's own Wi-Fi). wadamesh then waits out every map tile instead of showing the nearest
  // zoom it has. ----------------------------------------------------------------------------
  var internet = N.internet();
  Object.defineProperty(navigator, 'onLine', { get: function () { return internet; }, configurable: true });
  ['online', 'offline'].forEach(function (type) {   // WebView's own events say less: app.js gets only ours
    window.addEventListener(type, function (e) { if (e.isTrusted) e.stopImmediatePropagation(); }, true);
  });
  function setInternet(there) {
    if (there === internet) return;
    internet = there;
    window.dispatchEvent(new Event(there ? 'online' : 'offline'));
  }

  // ---- map tiles: wadamesh keeps them in the page's storage, which it stops filling at 4.75 MB.
  // Here they are files on the phone (LocalSite.java saves each one it fetches), next to the maps
  // the user added. wadamesh asks for "tiles/<zoom>/<x>/<y>.jpg" as before and gets a copy. ----
  function tilesOnPhone(FS) {
    var TILE = /\/littlefs\/tiles\/((?:topo\/)?\d+\/\d+\/\d+\.jpg)$/, FOLDER = /\/littlefs\/tiles\/(?:topo|(?:topo\/)?\d+(?:\/\d+)?)$/;
    var stat = FS.stat, open = FS.open, unlink = FS.unlink, mkdir = FS.mkdir;
    var copies = [], missing = {};
    function copyOf(name) { return '/tmp/wd-' + name.replace(/\//g, '-'); }
    function exists(path) { try { stat.call(FS, path); return true; } catch (e) { return false; } }
    function keep(name) {
      var i = copies.indexOf(name);
      if (i >= 0) copies.splice(i, 1);
      copies.push(name);
      if (copies.length > 24) { var old = copyOf(copies.shift()); if (exists(old)) unlink.call(FS, old); }
    }
    function use(path) {   // where to look for this file
      var t = typeof path === 'string' && TILE.exec(path);
      if (!t) return path;
      var name = t[1], copy = copyOf(name);
      if (copies.indexOf(name) >= 0 && exists(copy)) return copy;
      if (missing[name] > Date.now()) return path;
      var data = N.tile(name);
      if (!data) {
        if (Object.keys(missing).length > 500) missing = {};
        missing[name] = Date.now() + 3000;
        return path;
      }
      FS.writeFile(copy, unb64(data));
      keep(name);
      return copy;
    }
    FS.stat = function (path, x) { return stat.call(FS, use(path), x); };
    FS.open = function (path, flags, mode) {
      var t = typeof path === 'string' && TILE.exec(path);
      if (!t) return open.call(FS, path, flags, mode);
      if (typeof flags === 'number' ? !(flags & 3) : flags === 'r') return open.call(FS, use(path), flags, mode);
      delete missing[t[1]];          // wadamesh saves what it just fetched: the phone has it already
      keep(t[1]);
      return open.call(FS, copyOf(t[1]), flags, mode);
    };
    FS.unlink = function (path) {
      var t = typeof path === 'string' && TILE.exec(path);
      if (!t) return unlink.call(FS, path);
      N.dropTile(t[1]);
      if (exists(copyOf(t[1]))) unlink.call(FS, copyOf(t[1]));
      if (exists(path)) unlink.call(FS, path);
    };
    FS.mkdir = function (path, mode) { if (!FOLDER.test(path)) return mkdir.call(FS, path, mode); };

    // Tiles an earlier version left in the page's storage move over, a few at a time.
    var old = [];
    (function walk(dir) {
      FS.readdir(dir).forEach(function (n) {
        if (n === '.' || n === '..') return;
        var p = dir + '/' + n;
        if (FS.isDir(stat.call(FS, p).mode)) walk(p); else if (TILE.test(p)) old.push(p);
      });
    })('/data');
    (function move() {
      old.splice(0, 5).forEach(function (p) {
        try { if (N.keepTile(TILE.exec(p)[1], b64(FS.readFile(p)))) unlink.call(FS, p); } catch (e) { console.warn('tile', p, e); }
      });
      if (old.length) setTimeout(move, 200);
    })();
  }
  var tilesWait = setInterval(function () {
    if (document.body.classList.contains('wd-start')) clearInterval(tilesWait);   // no radio: wadamesh does not run
    if (!window.wadamesh || !wadamesh.running()) return;
    clearInterval(tilesWait);
    tilesOnPhone(wadamesh._m().FS);
  }, 50);

  // ---- a radio on a Wi-Fi without internet (WifiRoute.java) ------------------------------
  var RealSocket = window.WebSocket, sockets = 0, toNode = null;
  function isChosen(url) {   // the node the user picked, never a tool's own socket
    try {
      var c = JSON.parse(localStorage.getItem('wadamesh.backend'));
      return !!c && c.kind === 'ws' && c.arg === String(url);
    } catch (e) { return false; }
  }
  // A busy radio can fail to say that a message waits: now and then wadamesh asks without that, as if it had
  // (Relay.java does it for Bluetooth and USB).
  var WAITING = new Uint8Array([0x83]).buffer;
  // Bluetooth and USB pass through Java anyway. A Wi-Fi link lives in the page: Java gets a copy.
  function tellWidgets(s) {
    var look = 0;
    s.addEventListener('open', function () {
      toNode = s; N.wsLink(true);
      look = setInterval(function () { s.dispatchEvent(new MessageEvent('message', { data: WAITING })); }, 30000);
    });
    s.addEventListener('close', function () { clearInterval(look); });
    s.addEventListener('close', function () { if (toNode === s) { toNode = null; N.wsLink(false); } });
    s.addEventListener('message', function (e) {
      if (toNode === s && e.data instanceof ArrayBuffer) N.wsData(false, b64(new Uint8Array(e.data)));
    });
    s.send = function (data) {
      RealSocket.prototype.send.call(s, data);
      if (toNode === s && typeof data !== 'string') N.wsData(true, b64(bytesOf(data)));
    };
  }
  window.WebSocket = function (url, protocols) {
    var host = '';
    try { host = new URL(url).hostname; } catch (e) {}
    N.wifiFor(host);
    var mine = ++sockets, s = protocols === undefined ? new RealSocket(url) : new RealSocket(url, protocols);
    s.addEventListener('close', function () { if (mine === sockets) N.wifiFor(''); });
    ['open', 'message', 'close'].forEach(function (type) { s.addEventListener(type, wake.data); });
    if (isChosen(url)) tellWidgets(s);
    return s;
  };
  window.WebSocket.prototype = RealSocket.prototype;
  ['CONNECTING', 'OPEN', 'CLOSING', 'CLOSED'].forEach(function (k) { window.WebSocket[k] = RealSocket[k]; });

  // The page has saved and starts over, for another radio or another size. A radio hands each message over only
  // once: from here on they are for the next page. The last ones are still on their way into wadamesh, so it gets a
  // moment before it saves for the last time.
  window.wdLeaving = function (then) {
    N.call(0, 'leaving', '');
    if (toNode) toNode.close();
    wake.data();
    if (then) setTimeout(then, 400);
  };

  // ---- Android's Back: what the page has open, else wadamesh's own Back key. When that changes
  // nothing on the screen there is nothing left to go back to. -------------------------------
  function goBack() {
    var dlg = document.getElementById('connect-dlg'), menu = document.getElementById('more-menu');
    if (dlg.open) { dlg.close(); return; }
    if (!menu.hidden) { document.body.click(); return; }
    if (!window.wadamesh || !wadamesh.running()) { N.call(0, 'idleBack', ''); return; }
    var before = wadamesh.stats.presentedPx, size = wadamesh.size();
    wadamesh._m()._wadaWebKey(0x1B);
    setTimeout(function () {   // a clock that ticks on is about 0.5 % of the screen, a page that closes all of it
      if (wadamesh.stats.presentedPx - before < 0.03 * size[0] * size[1]) N.call(0, 'idleBack', '');
    }, 350);
  }

  // ---- the chat of a tapped notification. wadamesh cannot be told to open one, so this goes there as a finger
  // would: back to the start, the Chats tab, the row with the name. Its search also finds parts of a text and
  // what lies below a page, so only a row's first line counts. A touch, or something half written, ends it. ---
  var chatRun = 0;
  function toChat() {
    var want = N.chat();
    if (!want) return;
    want = JSON.parse(want);
    var ROW = 56, NAME = 83, TEXT = 111, TOP = 50;   // wadamesh's list: the height of a row, its two lines; above it the title
    var mine = ++chatRun, end = Date.now() + 30000, tries = 0, m = null;
    function stop() {
      if (mine !== chatRun) return;
      chatRun++;
      window.removeEventListener('pointerdown', touched, true);
      N.call(0, 'chatDone', '');
    }
    function touched(e) { if (e.isTrusted) stop(); }
    window.addEventListener('pointerdown', touched, true);
    function then(ms, f) {
      setTimeout(function () {
        if (mine !== chatRun) { window.removeEventListener('pointerdown', touched, true); return; }
        if (Date.now() > end) stop(); else f();
      }, ms);
    }
    function onLine(p, first) { var off = (p[1] - first + ROW) % ROW; return p[1] > TOP && p[1] < wadamesh.size()[1] - 60 && (off < 3 || off > ROW - 3); }
    function row() {
      var p = wadamesh.findText(want.name), part = want.text.split('\n')[0].slice(0, 14);
      if (!p || onLine(p, NAME)) return p;
      p = part.length > 7 && wadamesh.findText(part);   // the name was in what somebody wrote: then by the message
      return p && onLine(p, TEXT) ? [p[0], p[1] - TEXT + NAME] : null;
    }
    function isOpen() { var p = wadamesh.findText(want.name); return !!p && p[1] < TOP; }
    function drawn() { return wadamesh.stats.presentedPx / (wadamesh.size()[0] * wadamesh.size()[1]); }
    function tap(x, y) {
      wake();
      m._wadaWebPointer(1, x, y);
      setTimeout(function () { m._wadaWebPointer(0, x, y); wake(); }, 90);
    }
    function begin() {
      if (document.body.classList.contains('wd-start')) { stop(); return; }
      if (document.hidden || !window.wadamesh || !wadamesh.running()) { then(200, begin); return; }
      m = wadamesh._m();
      if (isOpen() || wadamesh.editText() || document.getElementById('connect-dlg').open) stop(); else up(6);
    }
    function up(left) {
      var before = drawn();
      wake();
      m._wadaWebKey(0x1B);
      then(350, function () { if (left > 1 && drawn() - before > 0.03) up(left - 1); else list(); });
    }
    function list() {
      tap(wadamesh.size()[0] / 10, wadamesh.size()[1] - 22);
      then(500, function () { look(5); });
    }
    function look(left) {
      var p = row();
      if (p) {
        var before = drawn();
        tap(p[0], p[1]);
        then(800, function () { if (isOpen() || drawn() - before > 0.3) stop(); else look(left); });
      } else if (left) then(300, function () { look(left - 1); });
      else if (++tries < 6) up(6);   // still starting, or the message is not there yet
      else stop();
    }
    begin();
  }
  toChat();

  // ---- the bar and its menu --------------------------------------------------------------
  (function () {
    var mode = document.getElementById('mode'), connect = document.getElementById('btn-connect');
    function shorten() {   // "Connected: <name> over Bluetooth" leaves no room for the name; its color says the rest
      var m = /^Connected: (.*) over [^ ]+$/.exec(mode.textContent);
      if (m && m[1]) mode.setAttribute('data-short', m[1]); else mode.removeAttribute('data-short');
    }
    new MutationObserver(shorten).observe(mode, { childList: true, characterData: true, subtree: true });
    shorten();
    connect.addEventListener('click', function (e) {
      if (e.isTrusted && connect.textContent === 'Disconnect' && !confirm('Disconnect from your node? What the app keeps for it stays on this phone.')) e.stopImmediatePropagation();
    }, true);
    document.getElementById('wd-connect').addEventListener('click', function () { connect.click(); });
    function item(id, op, arg) {
      document.getElementById(id).addEventListener('click', function () { document.body.click(); N.call(0, op, arg ? arg() : ''); });
    }
    item('wd-maps', 'maps');
    item('wd-widgets', 'widgets');
    item('wd-wallpaper', 'wallpaper');
    document.getElementById('wd-wallpaper').hidden = !N.hasWallpaper();
    item('wd-about', 'about');
    var turn = document.getElementById('wd-rotate'), turns = turn.querySelector('span');
    function showTurn() {
      var now = N.rotates();
      turn.hidden = !now;
      turns.textContent = now === 'on' ? 'On: the screen turns with the phone' : 'Off: the screen stays upright';
    }
    var keep = document.getElementById('wd-keep'), keeps = keep.querySelector('span');
    function showKeep() {
      keep.hidden = !N.hasBle() && !N.hasUsb();
      keeps.textContent = N.keeps() === 'on' ? 'On: messages keep coming in while the app is closed, with a quiet notification'
        : 'Off: the radio is let go half a minute after you leave the app';
    }
    var alerts = document.getElementById('wd-alerts'), says = alerts.querySelector('span');
    function showAlerts() {
      alerts.hidden = !N.hasBle() && !N.hasUsb();
      says.textContent = {
        on: 'On: also while the app is closed, over Bluetooth or USB',
        blocked: 'Android does not allow them. Tap to change that',
        alone: 'None, because "Stay connected" is off. Tap to turn both on'
      }[N.alerts()] || 'Off: new messages show only in the app';
    }
    document.getElementById('btn-more').addEventListener('click', function () { showTurn(); showAlerts(); showKeep(); });
    item('wd-alerts', 'alerts');
    item('wd-keep', 'keep', function () { return N.keeps() === 'on' ? 'off' : 'on'; });
    item('wd-rotate', 'rotate', function () { return N.rotates() === 'on' ? 'off' : 'on'; });
    showTurn();
  })();

  // ---- a window that got taller (split screen closed): wadamesh keeps the size it started with,
  // and only starts over by itself when the window gets shorter -------------------------------
  (function () {
    var cv = document.getElementById('screen'), times = 0;
    setInterval(function () {
      var busy = document.activeElement && /^(INPUT|TEXTAREA)$/.test(document.activeElement.tagName);
      var top = 0;
      for (var e = cv; e; e = e.offsetParent) top += e.offsetTop;
      if (document.hidden || busy || !window.wadamesh || !wadamesh.running()) { times = 0; return; }
      if (window.innerHeight - top - cv.offsetHeight < 60) { times = 0; sessionStorage.removeItem('wd.grown'); return; }
      if (++times < 2) return;
      var size = window.innerWidth + 'x' + window.innerHeight;
      if (sessionStorage.getItem('wd.grown') === size) return;   // it was started at this size: as good as it gets
      sessionStorage.setItem('wd.grown', size);
      wadamesh.flush().then(function () { location.reload(); });
    }, 700);
  })();

  // ---- downloads: a WebView cannot save a blob: URL ------------------------------------
  var realClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    if (!this.download || !/^blob:/.test(this.href)) return realClick.call(this);
    var name = this.download;
    fetch(this.href).then(function (r) { return r.arrayBuffer(); }).then(function (buf) {
      // The page says "Saved" at once; Android's own screen comes first, and says how it went.
      document.getElementById('toast').hidden = true;
      return call('save', JSON.stringify({ name: name, data: b64(new Uint8Array(buf)) }));
    }).catch(function (e) { console.warn('save failed', e); });
  };
})();
