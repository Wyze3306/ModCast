'use strict';
const $ = s => document.querySelector(s), secret = location.hash.slice(1);
let lastQr = '';

async function ask(action) {
  try {
    const r = await fetch('/pc/' + (action || 'state'), { method: action ? 'POST' : 'GET', headers: { 'X-ModCast': secret } });
    if (r.status === 403) { say('Close this page and open ModCast again: this link has expired.'); return; }
    show(await r.json());
  } catch { say('ModCast is closed.'); }
}
function say(t, ready) { $('#status').textContent = t; $('#status').classList.toggle('ready', !!ready); }
function show(e) {
  say(e.game ? (e.players ? `Minecraft Java is showing on ${e.players} device${e.players > 1 ? 's' : ''}.` : 'Minecraft Java is ready. You can join.') : 'Waiting for Minecraft Java.', e.game);
  $('#start').hidden = false;
  $('#start h2').textContent = e.game ? 'Minecraft Java found' : 'Open your Minecraft Java';
  $('#start p').textContent = e.game ? (e.folder ? `Game folder: ${e.folder}. ` : '') + `Keep it open while you play elsewhere.` : 'Start it as usual, with CurseForge, Modrinth, Prism or the official launcher. ModCast finds it by itself, with all your mods.';
  $('#code').textContent = e.noCode ? 'None' : e.code.slice(0, 3) + ' ' + e.code.slice(3);
  $('#code-help').textContent = e.devices ? `${e.devices} device${e.devices > 1 ? 's' : ''} already allowed.` : 'Asked only once for each new device.';
  $('#forget').hidden = !e.devices;
  $('#address').textContent = e.address; $('#port').textContent = e.bedrockPort;
  const link = `http://${e.address}:${e.webPort}/`; $('#link').textContent = link;
  $('#no-image').hidden = !e.noImage; $('#music').checked = e.music;
  $('#firewall').hidden = e.firewall !== 'closed';
  $('#log').textContent = e.log.join('\n');
  const c = link + (e.noCode ? '' : '#' + e.code);
  if (c !== lastQr) { lastQr = c; draw(qrCode(c)); }
}
document.querySelectorAll('[data-action]').forEach(b => b.onclick = () => ask(b.dataset.action));
$('#music').onchange = () => ask('music');
ask(); setInterval(ask, 1500);

/* ---- QR code (bytes, L correction, versions 1 to 5) ---- */
function qrCode(text) {
  const o = [...new TextEncoder().encode(text)], dataBytes = [19, 34, 55, 80, 108], eccBytes = [7, 10, 15, 20, 26];
  const v = dataBytes.findIndex(d => o.length + 2 <= d), nd = dataBytes[v], ns = eccBytes[v], t = 21 + 4 * v;
  const b = []; const put = (x, n) => { for (let i = n - 1; i >= 0; i--) b.push(x >> i & 1); };
  put(4, 4); put(o.length, 8); o.forEach(x => put(x, 8)); put(0, Math.min(4, nd * 8 - b.length)); while (b.length % 8) b.push(0);
  const m = []; for (let i = 0; i < b.length; i += 8) m.push(parseInt(b.slice(i, i + 8).join(''), 2));
  for (let i = 0; m.length < nd; i++) m.push(i % 2 ? 17 : 236);
  // Reed-Solomon over GF(256)
  const ex = [], lo = []; for (let i = 0, x = 1; i < 255; i++) { ex[i] = x; lo[x] = i; x <<= 1; if (x > 255) x ^= 285; }
  const mul = (a, c) => a && c ? ex[(lo[a] + lo[c]) % 255] : 0;
  let g = [1]; for (let i = 0; i < ns; i++) { const n = [...g, 0]; g.forEach((x, j) => n[j + 1] ^= mul(x, ex[i])); g = n; }
  const r = [...m, ...Array(ns).fill(0)]; for (let i = 0; i < nd; i++) { const c = r[i]; if (c) g.forEach((x, j) => r[i + j] ^= mul(x, c)); }
  const words = [...m, ...r.slice(nd)];
  const q = Array.from({ length: t }, () => Array(t).fill(null));
  const finder = (x, y) => { for (let j = -1; j < 8; j++) for (let i = -1; i < 8; i++) if (q[y + j] && q[y + j][x + i] !== undefined) q[y + j][x + i] = i >= 0 && i < 7 && j >= 0 && j < 7 && (i % 6 === 0 || j % 6 === 0 || i > 1 && i < 5 && j > 1 && j < 5) ? 1 : 0; };
  finder(0, 0); finder(t - 7, 0); finder(0, t - 7);
  for (let i = 8; i < t - 8; i++) q[6][i] = q[i][6] = (i + 1) % 2;
  if (v) for (let j = -2; j < 3; j++) for (let i = -2; i < 3; i++) q[t - 7 + j][t - 7 + i] = Math.max(Math.abs(i), Math.abs(j)) === 1 ? 0 : 1;
  const f = '111011111000100'; // L correction, mask 0
  for (let i = 0; i < 15; i++) {
    const x = +f[i];
    if (i < 6) q[8][i] = x; else if (i === 6) q[8][7] = x; else if (i === 7) q[8][8] = x; else if (i === 8) q[7][8] = x; else q[14 - i][8] = x;
    if (i < 7) q[t - 1 - i][8] = x; else q[8][t - 15 + i] = x;
  }
  q[t - 8][8] = 1;
  let k = 0; const bit = () => { const x = k < words.length * 8 ? words[k >> 3] >> 7 - k % 8 & 1 : 0; k++; return x; };
  for (let x = t - 1, up = true; x > 0; x -= 2, up = !up) { if (x === 6) x--; for (let i = 0; i < t; i++) { const y = up ? t - 1 - i : i; for (const c of [x, x - 1]) if (q[y][c] === null) q[y][c] = bit() ^ ((y + c) % 2 === 0 ? 1 : 0); } }
  return q;
}
function draw(q) {
  const c = $('#qr'), n = q.length + 8; c.width = c.height = n * 4; const d = c.getContext('2d');
  d.fillStyle = '#fff'; d.fillRect(0, 0, n * 4, n * 4); d.fillStyle = '#000';
  q.forEach((l, y) => l.forEach((x, i) => { if (x) d.fillRect((i + 4) * 4, (y + 4) * 4, 4, 4); }));
}
