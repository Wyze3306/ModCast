'use strict';
const $ = s => document.querySelector(s), body = document.body;
const canvas = $('#screen'), ctx = canvas.getContext('2d', { alpha: false });
let socket, state = 'loading', base = {}, gain = 1, list = [], scale = 0, soundOn = true, retry = 0;
const storage = { read: k => { try { return localStorage.getItem(k); } catch { return null; } }, write: (k, v) => { try { localStorage.setItem(k, v); } catch { } } };
const send = m => { if (socket && socket.readyState === 1) socket.send(JSON.stringify(m)); };

/* ---- connection ---- */
function connect(code) {
  socket = new WebSocket((location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + '/ws');
  socket.binaryType = 'arraybuffer';
  socket.onopen = () => send({ t: 'enter', token: storage.read('token'), ...(code ? { code } : {}) });
  socket.onclose = () => { if (!$('#welcome').hidden) { showError('The PC is not answering. Check that ModCast is open on it.'); return; } say('Connection lost, trying again…'); clearTimeout(retry); retry = setTimeout(() => connect(), 1500); };
  socket.onmessage = e => typeof e.data === 'string' ? receive(JSON.parse(e.data)) : new Uint8Array(e.data, 0, 1)[0] === 1 ? image(e.data) : sound(e.data);
}
function receive(m) {
  if (m.t === 'code') { $('#code-block').hidden = false; $('#code').focus(); if (m.failed) showError('That is not the right code. Look at the one shown on the PC.'); closeSocket(); }
  if (m.t === 'ok') { sendShape(); if (m.token) storage.write('token', m.token); $('#welcome').hidden = true; canvas.focus(); send({ t: 'keys' }); if (soundOn) startSound(); }
  if (m.t === 'state') changeState(m.state);
  if (m.t === 'keys') { base = m.base; gain = m.gain; list = m.list; showList(); }
}
/** The Java game takes the shape of this screen: no black bars. */
function sendShape() { send({ t: 'format', ratio: innerWidth / innerHeight }); }
let resizeTimer; addEventListener('resize', () => { clearTimeout(resizeTimer); resizeTimer = setTimeout(sendShape, 400); });
function closeSocket() { socket.onclose = null; socket.close(); }
function showError(t) { $('#error').textContent = t; }
function say(t) { $('#message').textContent = t || ''; $('#message').hidden = !t; }
function changeState(e) {
  if (e !== state) releaseAll();
  state = e;
  body.classList.toggle('game', e === 'game'); body.classList.toggle('menu', e !== 'game');
  say(e === 'waiting' ? 'Start Minecraft Java on the PC: it will show up here.' : e === 'loading' ? 'Loading the image…' : '');
  if (e !== 'game' && document.pointerLockElement) document.exitPointerLock();
  if (e === 'game' || e === 'menu') send({ t: 'keys' });
}
$('#welcome').onsubmit = e => {
  e.preventDefault(); showError('');
  const code = $('#code').value.trim();
  if (!$('#code-block').hidden && code.length !== 6) { showError('The code has 6 digits.'); return; }
  if (soundOn) prepareSound();
  if (matchMedia('(pointer:coarse)').matches && document.documentElement.requestFullscreen) document.documentElement.requestFullscreen().then(() => screen.orientation && screen.orientation.lock && screen.orientation.lock('landscape').catch(() => { })).catch(() => { });
  if (socket && socket.readyState < 2) closeSocket();
  connect(code);
};
// QR code scanned from the PC: the code is already in the address
if (/^#\d{6}$/.test(location.hash)) { $('#code').value = location.hash.slice(1); $('#code-block').hidden = false; history.replaceState(null, '', '/'); }
if (!isSecureContext) $('#hint').innerHTML = 'Playing with a gamepad? Open <a style="color:#8fd97a" href="https://' + location.host + '/">the secure version</a> instead. The browser will show a warning, because the certificate comes from your own PC.';

/* ---- image ---- */
let queue = Promise.resolve();
function image(b) {
  const v = new DataView(b), n = v.getUint32(1), l = v.getUint16(5), h = v.getUint16(7), c = v.getUint8(9), t = [];
  let o = 10;
  for (let i = 0; i < c; i++) { const x = v.getUint16(o), y = v.getUint16(o + 2), k = v.getUint32(o + 4); t.push(createImageBitmap(new Blob([new Uint8Array(b, o + 8, k)], { type: 'image/jpeg' })).then(m => [m, x, y])); o += 8 + k; }
  const ready = Promise.all(t);
  queue = queue.then(() => ready).then(r => {
    if (canvas.width !== l || canvas.height !== h) { canvas.width = l; canvas.height = h; }
    for (const [m, x, y] of r) { ctx.drawImage(m, x, y); m.close(); }
    if (state === 'loading') say('');
  }).catch(() => { }).then(() => send(['a', n]));
}
/** Position in the image, from 0 to 1, in spite of black bars. */
function place(e) {
  const r = canvas.getBoundingClientRect(), k = Math.min(r.width / canvas.width, r.height / canvas.height), l = canvas.width * k, h = canvas.height * k;
  const top = matchMedia('(orientation:portrait)').matches ? 0 : (r.height - h) / 2;
  return [Math.max(0, Math.min(.999, (e.clientX - r.left - (r.width - l) / 2) / l)), Math.max(0, Math.min(.999, (e.clientY - r.top - top) / h))];
}

/* ---- sound ---- */
let audio, nextTime = 0;
function prepareSound() { audio = audio || new (window.AudioContext || window.webkitAudioContext)({ sampleRate: 48000 }); audio.resume(); }
function startSound() { if (audio) send({ t: 'sound', on: true }); }
function sound(b) {
  if (!audio) return;
  const p = new Int16Array(b.slice(1)), n = p.length / 2, a = audio.createBuffer(2, n, 48000), g = a.getChannelData(0), d = a.getChannelData(1);
  for (let i = 0; i < n; i++) { g[i] = p[2 * i] / 32768; d[i] = p[2 * i + 1] / 32768; }
  const s = audio.createBufferSource(); s.buffer = a; s.connect(audio.destination);
  const now = audio.currentTime;
  // Too far ahead = audible delay: skip; nothing left = keep a small reserve
  if (nextTime < now + .01) nextTime = now + .06; else if (nextTime > now + .3) return;
  s.start(nextTime); nextTime += n / 48000;
}

/* ---- held keys ---- */
const held = new Set();
function hold(code, on, mods) { if (code == null) return; if (on === held.has(code)) return; on ? held.add(code) : held.delete(code); send(['k', code, on ? 1 : 0, mods || 0]); }
function tap(code) { if (code == null) return; send(['k', code, 1]); setTimeout(() => send(['k', code, 0]), 70); }
function releaseAll() { held.clear(); send(['r']); document.querySelectorAll('#touch .active').forEach(b => b.classList.remove('active')); shift = rightClick = false; }
addEventListener('blur', releaseAll);

/* ---- keyboard and mouse ---- */
const codes = { Space: 32, Quote: 39, Comma: 44, Minus: 45, Period: 46, Slash: 47, Semicolon: 59, Equal: 61, BracketLeft: 91, Backslash: 92, BracketRight: 93, Backquote: 96, IntlBackslash: 162, Escape: 256, Enter: 257, Tab: 258, Backspace: 259, Insert: 260, Delete: 261, ArrowRight: 262, ArrowLeft: 263, ArrowDown: 264, ArrowUp: 265, PageUp: 266, PageDown: 267, Home: 268, End: 269, CapsLock: 280, NumpadDecimal: 330, NumpadDivide: 331, NumpadMultiply: 332, NumpadSubtract: 333, NumpadAdd: 334, NumpadEnter: 335, ShiftLeft: 340, ControlLeft: 341, AltLeft: 342, ShiftRight: 344, ControlRight: 345, AltRight: 346 };
for (let i = 0; i < 26; i++) codes['Key' + String.fromCharCode(65 + i)] = 65 + i;
for (let i = 0; i < 10; i++) { codes['Digit' + i] = 48 + i; codes['Numpad' + i] = 320 + i; }
for (let i = 1; i < 13; i++) codes['F' + i] = 289 + i;
const mods = e => (e.shiftKey ? 1 : 0) | (e.ctrlKey ? 2 : 0) | (e.altKey ? 4 : 0);
const playable = e => $('#welcome').hidden && $('#keys').hidden && e.target !== $('#typing');
addEventListener('keydown', e => {
  if (!playable(e)) return;
  e.preventDefault();
  const c = codes[e.code]; if (c && !e.repeat) hold(c, true, mods(e)); else if (c && e.repeat && state !== 'game') send(['k', c, 2, mods(e)]);
  if (e.key.length === 1 && (!e.ctrlKey || e.altKey)) send(['c', e.key.codePointAt(0)]);
});
addEventListener('keyup', e => { if (playable(e)) { e.preventDefault(); hold(codes[e.code], false, mods(e)); } });
let mouse = false;
canvas.addEventListener('mousedown', e => { if (!mouse) return; canvas.focus(); e.preventDefault(); if (state === 'game' && document.pointerLockElement !== canvas) { canvas.requestPointerLock(); return; } if (state !== 'game') send(['p', ...place(e)]); hold(1000 + [0, 2, 1, 3, 4][e.button], true, mods(e)); });
addEventListener('mouseup', e => { if (mouse) hold(1000 + [0, 2, 1, 3, 4][e.button], false, mods(e)); });
addEventListener('mousemove', e => { if (!mouse) return; if (document.pointerLockElement === canvas) send(['m', e.movementX, e.movementY]); else if (state !== 'game' && e.target === canvas) send(['p', ...place(e)]); });
canvas.addEventListener('wheel', e => { e.preventDefault(); send(['s', -Math.sign(e.deltaY)]); }, { passive: false });
addEventListener('contextmenu', e => e.preventDefault());
document.addEventListener('pointerlockchange', () => { if (!document.pointerLockElement && state === 'game') tap(256); });
addEventListener('pointermove', e => { if (e.pointerType === 'mouse' && !mouse) { mouse = true; $('#touch').hidden = true; } });
addEventListener('pointerdown', e => { if (e.pointerType === 'touch') { mouse = false; $('#touch').hidden = false; } else if (e.pointerType === 'mouse' && !mouse) { mouse = true; $('#touch').hidden = true; } }, true);
if (matchMedia('(pointer:coarse)').matches) $('#touch').hidden = false;

/* ---- fingers ---- */
let shift = false, rightClick = false;
const walkZone = $('#walk-zone'), lookZone = $('#look-zone'), stick = $('#stick'), knob = $('#stick i');
let foot = null;
function walk(x, y) {
  hold(base.previous, y < -.35); hold(base.back, y > .35); hold(base.left, x < -.35); hold(base.right, x > .35);
}
/** Finger on the hotbar drawn by the game: that slot is selected. */
function hotbarSlot(e) {
  const [x, y] = place(e), s = Math.max(1, Math.min(Math.floor(canvas.width / 320), Math.floor(canvas.height / 240))), l = 182 * s / canvas.width, h = 24 * s / canvas.height;
  return y > 1 - h && Math.abs(x - .5) < l / 2 ? Math.min(9, 1 + Math.floor((x - .5 + l / 2) / l * 9)) : 0;
}
function menuStart(e) {
  send(['p', ...place(e)]);
  if (shift) hold(340, true);
  const b = rightClick ? 1001 : 1000;
  setTimeout(() => hold(b, true, shift ? 1 : 0), 35);
  const end = () => { setTimeout(() => { hold(b, false); if (shift) hold(340, false); }, 70); e.target.removeEventListener('pointerup', end); e.target.removeEventListener('pointercancel', end); };
  e.target.addEventListener('pointerup', end); e.target.addEventListener('pointercancel', end);
}
walkZone.addEventListener('pointerdown', e => {
  walkZone.setPointerCapture(e.pointerId);
  if (state !== 'game') { menuStart(e); return; }
  const c = hotbarSlot(e); if (c) { tap(base['hotbar' + c]); return; }
  foot = { id: e.pointerId, x: e.clientX, y: e.clientY };
  const r = $('#touch').getBoundingClientRect(), d = stick.offsetWidth / 2;
  stick.style.left = e.clientX - r.left - d + 'px'; stick.style.top = e.clientY - r.top - d + 'px'; stick.style.bottom = 'auto';
});
walkZone.addEventListener('pointermove', e => {
  if (state !== 'game') { if (e.buttons) send(['p', ...place(e)]); return; }
  if (!foot || foot.id !== e.pointerId) return;
  let x = (e.clientX - foot.x) / 52, y = (e.clientY - foot.y) / 52; const n = Math.hypot(x, y); if (n > 1) { x /= n; y /= n; }
  knob.style.transform = `translate(${x * 40}px,${y * 40}px)`; walk(x, y);
});
const releaseFoot = e => { if (foot && foot.id === e.pointerId) { foot = null; knob.style.transform = ''; stick.removeAttribute('style'); walk(0, 0); } };
walkZone.addEventListener('pointerup', releaseFoot); walkZone.addEventListener('pointercancel', releaseFoot);
const fingers = new Map();
lookZone.addEventListener('pointerdown', e => {
  lookZone.setPointerCapture(e.pointerId);
  const c = hotbarSlot(e); if (c) { tap(base['hotbar' + c]); return; }
  const d = { x: e.clientX, y: e.clientY, moved: 0, breaking: false, t: performance.now() };
  // Same as Bedrock: tap = use, long press = break
  d.timer = setTimeout(() => { if (d.moved < 12) { d.breaking = true; hold(base.attack, true); } }, 350);
  fingers.set(e.pointerId, d);
});
lookZone.addEventListener('pointermove', e => {
  const d = fingers.get(e.pointerId); if (!d) return;
  const x = e.clientX - d.x, y = e.clientY - d.y; d.x = e.clientX; d.y = e.clientY; d.moved += Math.hypot(x, y);
  send(['m', x * 1.6 / gain, y * 1.6 / gain]);
});
const releaseFinger = e => {
  const d = fingers.get(e.pointerId); if (!d) return; fingers.delete(e.pointerId); clearTimeout(d.timer);
  if (d.breaking) hold(base.attack, false); else if (d.moved < 12 && performance.now() - d.t < 350) tap(base.use);
};
lookZone.addEventListener('pointerup', releaseFinger); lookZone.addEventListener('pointercancel', releaseFinger);
document.querySelectorAll('#touch button').forEach(b => {
  b.addEventListener('pointerdown', e => {
    e.preventDefault(); e.stopPropagation(); b.setPointerCapture(e.pointerId);
    const d = b.dataset;
    if (d.hold) { b.classList.add('active'); hold(base[d.hold], true); }
    if (d.toggle) { b.classList.toggle('active'); hold(base[d.toggle], b.classList.contains('active')); }
    if (d.tap) tap(base[d.tap]);
    if (d.wheel) send(['s', +d.wheel]);
    if (d.act === 'escape') tap(256);
    if (d.act === 'shift') b.classList.toggle('active', shift = !shift);
    if (d.act === 'rightclick') b.classList.toggle('active', rightClick = !rightClick);
    if (d.act === 'sound') { soundOn = !soundOn; if (soundOn) { prepareSound(); startSound(); } else send({ t: 'sound', on: false }); b.classList.toggle('active', soundOn); }
  });
  const end = () => { if (b.dataset.hold) { b.classList.remove('active'); hold(base[b.dataset.hold], false); } };
  b.addEventListener('pointerup', end); b.addEventListener('pointercancel', end);
  // Browsers only allow opening a keyboard or a panel on a real click
  b.addEventListener('click', () => { if (b.dataset.act === 'keys') { send({ t: 'keys' }); $('#keys').hidden = false; } if (b.dataset.act === 'keyboard') { const o = $('#typing').classList.toggle('open'); if (o) $('#typing').focus(); else canvas.focus(); } });
});
document.querySelector('[data-act=sound]').classList.add('active');

/* ---- typing with the phone keyboard ---- */
$('#typing').addEventListener('beforeinput', e => { if (e.inputType === 'deleteContentBackward' && !$('#typing').value) tap(259); });
$('#typing').addEventListener('input', e => { if (e.isComposing) return; if (e.inputType === 'deleteContentBackward') { tap(259); return; } if (e.data) send({ t: 'text', text: e.data }); });
$('#typing').addEventListener('compositionend', e => { if (e.data) send({ t: 'text', text: e.data }); });
$('#typing').addEventListener('keydown', e => { if (e.key === 'Enter') { tap(257); e.target.value = ''; e.target.classList.remove('open'); e.target.blur(); canvas.focus(); } });

/* ---- mod keys ---- */
function showList() {
  const q = $('#search').value.toLowerCase(), z = $('#list'); z.textContent = '';
  let g = '';
  for (const t of list) {
    if (q && !(t.name + ' ' + t.id).toLowerCase().includes(q)) continue;
    if (t.group !== g) { g = t.group; const h = document.createElement('h3'); h.textContent = g; z.append(h); }
    const b = document.createElement('button'); b.type = 'button'; b.textContent = t.name; b.title = t.id;
    b.onclick = () => { send({ t: 'key', id: t.id }); $('#keys').hidden = true; canvas.focus(); };
    z.append(b);
  }
  if (!z.children.length) z.textContent = q ? 'No key matches.' : 'Keys will show up as soon as Minecraft Java is open.';
}
$('#search').oninput = showList;
$('#close-keys').onclick = () => { $('#keys').hidden = true; canvas.focus(); };

/* ---- gamepad ---- */
const previous = []; let sx = .5, sy = .5, last = 0, sneak = false, slot = 1, scrolled = 0;
function gamepad(t) {
  requestAnimationFrame(gamepad);
  const g = navigator.getGamepads && [...navigator.getGamepads()].find(x => x && x.connected && x.mapping === 'standard');
  const dt = Math.min(.05, (t - last) / 1000); last = t;
  if (!g || !socket || !$('#welcome').hidden || !$('#keys').hidden) return;
  const b = i => !!g.buttons[i] && g.buttons[i].value > .4, justPressed = i => b(i) && !previous[i], justReleased = i => !b(i) && previous[i];
  const axis = v => Math.abs(v) < .15 ? 0 : Math.sign(v) * ((Math.abs(v) - .15) / .85) ** 1.7;
  const [gx, gy, dx, dy] = [0, 1, 2, 3].map(i => axis(g.axes[i] || 0));
  if (g.buttons.some((x, i) => x.pressed) || gx || gy) $('#touch').hidden = true;
  if (state === 'game') {
    if (gx || gy || previous.walking) { walk(gx, gy); previous.walking = !!(gx || gy); }
    if (dx || dy) send(['m', dx * 1500 * dt / gain, dy * 1100 * dt / gain]);
    const holds = (i, k) => { if (justPressed(i)) hold(base[k], true); if (justReleased(i)) hold(base[k], false); };
    holds(0, 'jump'); holds(6, 'use'); holds(7, 'attack'); holds(10, 'sprint');
    if (justPressed(11)) { sneak = !sneak; hold(base.sneak, sneak); }
    if (justPressed(1)) tap(base.drop); if (justPressed(2)) tap(base.swap); if (justPressed(3)) tap(base.inventory);
    if (justPressed(4)) { slot = (slot + 7) % 9 + 1; tap(base['hotbar' + slot]); } if (justPressed(5)) { slot = slot % 9 + 1; tap(base['hotbar' + slot]); }
    if (justPressed(9)) tap(256); if (justPressed(12)) tap(base.view); if (justPressed(13)) { send({ t: 'keys' }); $('#keys').hidden = false; $('#search').focus(); } if (justPressed(15)) tap(base.chat);
  } else {
    if (gx || gy) { sx = Math.max(0, Math.min(.999, sx + gx * .75 * dt)); sy = Math.max(0, Math.min(.999, sy + gy * .75 * dt * canvas.width / canvas.height)); send(['p', sx, sy]); }
    scrolled += dy * dt * 14; if (Math.abs(scrolled) >= 1) { send(['s', -Math.sign(scrolled)]); scrolled = 0; }
    if (justPressed(0)) hold(1000, true); if (justReleased(0)) hold(1000, false);
    if (justPressed(2)) hold(1001, true); if (justReleased(2)) hold(1001, false);
    if (justPressed(3)) { hold(340, true); hold(1000, true, 1); } if (justReleased(3)) { hold(1000, false); hold(340, false); }
    if (justPressed(1) || justPressed(9)) tap(256); if (justPressed(4)) send(['s', 1]); if (justPressed(5)) send(['s', -1]);
    sneak = false;
  }
  g.buttons.forEach((x, i) => previous[i] = x.value > .4);
}
requestAnimationFrame(gamepad);
