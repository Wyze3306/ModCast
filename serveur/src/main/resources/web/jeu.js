'use strict';
const $ = s => document.querySelector(s), corps = document.body;
const ecran = $('#ecran'), dessin = ecran.getContext('2d', { alpha: false });
let lien, etat = 'charge', base = {}, gain = 1, liste = [], echelle = 0, sonVoulu = true, essai = 0;
const memoire = { lire: k => { try { return localStorage.getItem(k); } catch { return null; } }, ecrire: (k, v) => { try { localStorage.setItem(k, v); } catch { } } };
const env = m => { if (lien && lien.readyState === 1) lien.send(JSON.stringify(m)); };

/* ---- liaison ---- */
function connecter(code) {
  lien = new WebSocket((location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + '/ws');
  lien.binaryType = 'arraybuffer';
  lien.onopen = () => env({ t: 'entrer', jeton: memoire.lire('jeton'), ...(code ? { code } : {}) });
  lien.onclose = () => { if (!$('#accueil').hidden) { erreur('Le PC ne répond pas. Vérifie que Passerelle y est ouvert.'); return; } dire('Connexion perdue, nouvel essai…'); clearTimeout(essai); essai = setTimeout(() => connecter(), 1500); };
  lien.onmessage = e => typeof e.data === 'string' ? recevoir(JSON.parse(e.data)) : new Uint8Array(e.data, 0, 1)[0] === 1 ? image(e.data) : son(e.data);
}
function recevoir(m) {
  if (m.t === 'code') { $('#bloc-code').hidden = false; $('#code').focus(); if (m.rate) erreur('Ce code n’est pas le bon. Regarde celui affiché sur le PC.'); fermerLien(); }
  if (m.t === 'ok') { forme(); if (m.jeton) memoire.ecrire('jeton', m.jeton); $('#accueil').hidden = true; ecran.focus(); env({ t: 'touches' }); if (sonVoulu) ouvrirSon(); }
  if (m.t === 'etat') changer(m.etat);
  if (m.t === 'touches') { base = m.base; gain = m.gain; liste = m.liste; montrerListe(); }
}
/** Le jeu Java prend la forme de cet ecran : pas de bandes noires. */
function forme() { env({ t: 'format', ratio: innerWidth / innerHeight }); }
let attente; addEventListener('resize', () => { clearTimeout(attente); attente = setTimeout(forme, 400); });
function fermerLien() { lien.onclose = null; lien.close(); }
function erreur(t) { $('#erreur').textContent = t; }
function dire(t) { $('#message').textContent = t || ''; $('#message').hidden = !t; }
function changer(e) {
  if (e !== etat) toutLacher();
  etat = e;
  corps.classList.toggle('jeu', e === 'jeu'); corps.classList.toggle('menu', e !== 'jeu');
  dire(e === 'attente' ? 'Lance Minecraft Java sur le PC : il apparaîtra ici.' : e === 'charge' ? 'Chargement de l’image…' : '');
  if (e !== 'jeu' && document.pointerLockElement) document.exitPointerLock();
  if (e === 'jeu' || e === 'menu') env({ t: 'touches' });
}
$('#accueil').onsubmit = e => {
  e.preventDefault(); erreur('');
  const code = $('#code').value.trim();
  if (!$('#bloc-code').hidden && code.length !== 6) { erreur('Le code a 6 chiffres.'); return; }
  if (sonVoulu) preparerSon();
  if (matchMedia('(pointer:coarse)').matches && document.documentElement.requestFullscreen) document.documentElement.requestFullscreen().then(() => screen.orientation && screen.orientation.lock && screen.orientation.lock('landscape').catch(() => { })).catch(() => { });
  if (lien && lien.readyState < 2) fermerLien();
  connecter(code);
};
// Carre scanne sur le PC : le code est deja dans l'adresse
if (/^#\d{6}$/.test(location.hash)) { $('#code').value = location.hash.slice(1); $('#bloc-code').hidden = false; history.replaceState(null, '', '/'); }
if (!isSecureContext) $('#conseil').innerHTML = 'Tu joues à la manette ? Ouvre plutôt <a style="color:#8fd97a" href="https://' + location.host + '/">la version sécurisée</a>. Le navigateur affichera un avertissement, car le certificat vient de ton propre PC.';

/* ---- image ---- */
let file = Promise.resolve();
function image(b) {
  const v = new DataView(b), n = v.getUint32(1), l = v.getUint16(5), h = v.getUint16(7), c = v.getUint8(9), t = [];
  let o = 10;
  for (let i = 0; i < c; i++) { const x = v.getUint16(o), y = v.getUint16(o + 2), k = v.getUint32(o + 4); t.push(createImageBitmap(new Blob([new Uint8Array(b, o + 8, k)], { type: 'image/jpeg' })).then(m => [m, x, y])); o += 8 + k; }
  const pret = Promise.all(t);
  file = file.then(() => pret).then(r => {
    if (ecran.width !== l || ecran.height !== h) { ecran.width = l; ecran.height = h; }
    for (const [m, x, y] of r) { dessin.drawImage(m, x, y); m.close(); }
    if (etat === 'charge') dire('');
  }).catch(() => { }).then(() => env(['a', n]));
}
/** Position dans l'image, de 0 a 1, malgre les bandes noires. */
function place(e) {
  const r = ecran.getBoundingClientRect(), k = Math.min(r.width / ecran.width, r.height / ecran.height), l = ecran.width * k, h = ecran.height * k;
  const haut = matchMedia('(orientation:portrait)').matches ? 0 : (r.height - h) / 2;
  return [Math.max(0, Math.min(.999, (e.clientX - r.left - (r.width - l) / 2) / l)), Math.max(0, Math.min(.999, (e.clientY - r.top - haut) / h))];
}

/* ---- son ---- */
let audio, prochain = 0;
function preparerSon() { audio = audio || new (window.AudioContext || window.webkitAudioContext)({ sampleRate: 48000 }); audio.resume(); }
function ouvrirSon() { if (audio) env({ t: 'son', oui: true }); }
function son(b) {
  if (!audio) return;
  const p = new Int16Array(b.slice(1)), n = p.length / 2, a = audio.createBuffer(2, n, 48000), g = a.getChannelData(0), d = a.getChannelData(1);
  for (let i = 0; i < n; i++) { g[i] = p[2 * i] / 32768; d[i] = p[2 * i + 1] / 32768; }
  const s = audio.createBufferSource(); s.buffer = a; s.connect(audio.destination);
  const ici = audio.currentTime;
  // Trop d'avance = retard entendu : on saute ; plus d'avance du tout = petite reserve
  if (prochain < ici + .01) prochain = ici + .06; else if (prochain > ici + .3) return;
  s.start(prochain); prochain += n / 48000;
}

/* ---- touches tenues ---- */
const tenues = new Set();
function tenir(code, oui, mods) { if (code == null) return; if (oui === tenues.has(code)) return; oui ? tenues.add(code) : tenues.delete(code); env(['k', code, oui ? 1 : 0, mods || 0]); }
function taper(code) { if (code == null) return; env(['k', code, 1]); setTimeout(() => env(['k', code, 0]), 70); }
function toutLacher() { tenues.clear(); env(['r']); document.querySelectorAll('#tactile .actif').forEach(b => b.classList.remove('actif')); maj = droit = false; }
addEventListener('blur', toutLacher);

/* ---- clavier et souris ---- */
const codes = { Space: 32, Quote: 39, Comma: 44, Minus: 45, Period: 46, Slash: 47, Semicolon: 59, Equal: 61, BracketLeft: 91, Backslash: 92, BracketRight: 93, Backquote: 96, IntlBackslash: 162, Escape: 256, Enter: 257, Tab: 258, Backspace: 259, Insert: 260, Delete: 261, ArrowRight: 262, ArrowLeft: 263, ArrowDown: 264, ArrowUp: 265, PageUp: 266, PageDown: 267, Home: 268, End: 269, CapsLock: 280, NumpadDecimal: 330, NumpadDivide: 331, NumpadMultiply: 332, NumpadSubtract: 333, NumpadAdd: 334, NumpadEnter: 335, ShiftLeft: 340, ControlLeft: 341, AltLeft: 342, ShiftRight: 344, ControlRight: 345, AltRight: 346 };
for (let i = 0; i < 26; i++) codes['Key' + String.fromCharCode(65 + i)] = 65 + i;
for (let i = 0; i < 10; i++) { codes['Digit' + i] = 48 + i; codes['Numpad' + i] = 320 + i; }
for (let i = 1; i < 13; i++) codes['F' + i] = 289 + i;
const mods = e => (e.shiftKey ? 1 : 0) | (e.ctrlKey ? 2 : 0) | (e.altKey ? 4 : 0);
const jouable = e => $('#accueil').hidden && $('#touches').hidden && e.target !== $('#saisie');
addEventListener('keydown', e => {
  if (!jouable(e)) return;
  e.preventDefault();
  const c = codes[e.code]; if (c && !e.repeat) tenir(c, true, mods(e)); else if (c && e.repeat && etat !== 'jeu') env(['k', c, 2, mods(e)]);
  if (e.key.length === 1 && (!e.ctrlKey || e.altKey)) env(['c', e.key.codePointAt(0)]);
});
addEventListener('keyup', e => { if (jouable(e)) { e.preventDefault(); tenir(codes[e.code], false, mods(e)); } });
let souris = false;
ecran.addEventListener('mousedown', e => { if (!souris) return; ecran.focus(); e.preventDefault(); if (etat === 'jeu' && document.pointerLockElement !== ecran) { ecran.requestPointerLock(); return; } if (etat !== 'jeu') env(['p', ...place(e)]); tenir(1000 + [0, 2, 1, 3, 4][e.button], true, mods(e)); });
addEventListener('mouseup', e => { if (souris) tenir(1000 + [0, 2, 1, 3, 4][e.button], false, mods(e)); });
addEventListener('mousemove', e => { if (!souris) return; if (document.pointerLockElement === ecran) env(['m', e.movementX, e.movementY]); else if (etat !== 'jeu' && e.target === ecran) env(['p', ...place(e)]); });
ecran.addEventListener('wheel', e => { e.preventDefault(); env(['s', -Math.sign(e.deltaY)]); }, { passive: false });
addEventListener('contextmenu', e => e.preventDefault());
document.addEventListener('pointerlockchange', () => { if (!document.pointerLockElement && etat === 'jeu') taper(256); });
addEventListener('pointermove', e => { if (e.pointerType === 'mouse' && !souris) { souris = true; $('#tactile').hidden = true; } });
addEventListener('pointerdown', e => { if (e.pointerType === 'touch') { souris = false; $('#tactile').hidden = false; } else if (e.pointerType === 'mouse' && !souris) { souris = true; $('#tactile').hidden = true; } }, true);
if (matchMedia('(pointer:coarse)').matches) $('#tactile').hidden = false;

/* ---- doigts ---- */
let maj = false, droit = false;
const marche = $('#zone-marche'), regard = $('#zone-regard'), manche = $('#manche'), bille = $('#manche i');
let pied = null;
function marcher(x, y) {
  tenir(base.avant, y < -.35); tenir(base.arriere, y > .35); tenir(base.gauche, x < -.35); tenir(base.droite, x > .35);
}
/** Doigt pose sur la barre d'objets dessinee par le jeu : on choisit la case. */
function caseBarre(e) {
  const [x, y] = place(e), s = Math.max(1, Math.min(Math.floor(ecran.width / 320), Math.floor(ecran.height / 240))), l = 182 * s / ecran.width, h = 24 * s / ecran.height;
  return y > 1 - h && Math.abs(x - .5) < l / 2 ? Math.min(9, 1 + Math.floor((x - .5 + l / 2) / l * 9)) : 0;
}
function menuDebut(e) {
  env(['p', ...place(e)]);
  if (maj) tenir(340, true);
  const b = droit ? 1001 : 1000;
  setTimeout(() => tenir(b, true, maj ? 1 : 0), 35);
  const fin = () => { setTimeout(() => { tenir(b, false); if (maj) tenir(340, false); }, 70); e.target.removeEventListener('pointerup', fin); e.target.removeEventListener('pointercancel', fin); };
  e.target.addEventListener('pointerup', fin); e.target.addEventListener('pointercancel', fin);
}
marche.addEventListener('pointerdown', e => {
  marche.setPointerCapture(e.pointerId);
  if (etat !== 'jeu') { menuDebut(e); return; }
  const c = caseBarre(e); if (c) { taper(base['barre' + c]); return; }
  pied = { id: e.pointerId, x: e.clientX, y: e.clientY };
  const r = $('#tactile').getBoundingClientRect(), d = manche.offsetWidth / 2;
  manche.style.left = e.clientX - r.left - d + 'px'; manche.style.top = e.clientY - r.top - d + 'px'; manche.style.bottom = 'auto';
});
marche.addEventListener('pointermove', e => {
  if (etat !== 'jeu') { if (e.buttons) env(['p', ...place(e)]); return; }
  if (!pied || pied.id !== e.pointerId) return;
  let x = (e.clientX - pied.x) / 52, y = (e.clientY - pied.y) / 52; const n = Math.hypot(x, y); if (n > 1) { x /= n; y /= n; }
  bille.style.transform = `translate(${x * 40}px,${y * 40}px)`; marcher(x, y);
});
const lacherPied = e => { if (pied && pied.id === e.pointerId) { pied = null; bille.style.transform = ''; manche.removeAttribute('style'); marcher(0, 0); } };
marche.addEventListener('pointerup', lacherPied); marche.addEventListener('pointercancel', lacherPied);
const doigts = new Map();
regard.addEventListener('pointerdown', e => {
  regard.setPointerCapture(e.pointerId);
  const c = caseBarre(e); if (c) { taper(base['barre' + c]); return; }
  const d = { x: e.clientX, y: e.clientY, bouge: 0, casse: false, t: performance.now() };
  // Comme dans Bedrock : toucher = utiliser, rester appuye = casser
  d.minuteur = setTimeout(() => { if (d.bouge < 12) { d.casse = true; tenir(base.attaquer, true); } }, 350);
  doigts.set(e.pointerId, d);
});
regard.addEventListener('pointermove', e => {
  const d = doigts.get(e.pointerId); if (!d) return;
  const x = e.clientX - d.x, y = e.clientY - d.y; d.x = e.clientX; d.y = e.clientY; d.bouge += Math.hypot(x, y);
  env(['m', x * 1.6 / gain, y * 1.6 / gain]);
});
const lacherDoigt = e => {
  const d = doigts.get(e.pointerId); if (!d) return; doigts.delete(e.pointerId); clearTimeout(d.minuteur);
  if (d.casse) tenir(base.attaquer, false); else if (d.bouge < 12 && performance.now() - d.t < 350) taper(base.utiliser);
};
regard.addEventListener('pointerup', lacherDoigt); regard.addEventListener('pointercancel', lacherDoigt);
document.querySelectorAll('#tactile button').forEach(b => {
  b.addEventListener('pointerdown', e => {
    e.preventDefault(); e.stopPropagation(); b.setPointerCapture(e.pointerId);
    const d = b.dataset;
    if (d.tenir) { b.classList.add('actif'); tenir(base[d.tenir], true); }
    if (d.bascule) { b.classList.toggle('actif'); tenir(base[d.bascule], b.classList.contains('actif')); }
    if (d.taper) taper(base[d.taper]);
    if (d.molette) env(['s', +d.molette]);
    if (d.act === 'echap') taper(256);
    if (d.act === 'maj') b.classList.toggle('actif', maj = !maj);
    if (d.act === 'droit') b.classList.toggle('actif', droit = !droit);
    if (d.act === 'son') { sonVoulu = !sonVoulu; if (sonVoulu) { preparerSon(); ouvrirSon(); } else env({ t: 'son', oui: false }); b.classList.toggle('actif', sonVoulu); }
  });
  const fin = () => { if (b.dataset.tenir) { b.classList.remove('actif'); tenir(base[b.dataset.tenir], false); } };
  b.addEventListener('pointerup', fin); b.addEventListener('pointercancel', fin);
  // L'ouverture d'un clavier ou d'un panneau n'est permise par les navigateurs que sur un vrai clic
  b.addEventListener('click', () => { if (b.dataset.act === 'touches') { env({ t: 'touches' }); $('#touches').hidden = false; } if (b.dataset.act === 'clavier') { const o = $('#saisie').classList.toggle('ouvert'); if (o) $('#saisie').focus(); else ecran.focus(); } });
});
document.querySelector('[data-act=son]').classList.add('actif');

/* ---- texte au clavier du telephone ---- */
$('#saisie').addEventListener('beforeinput', e => { if (e.inputType === 'deleteContentBackward' && !$('#saisie').value) taper(259); });
$('#saisie').addEventListener('input', e => { if (e.isComposing) return; if (e.inputType === 'deleteContentBackward') { taper(259); return; } if (e.data) env({ t: 'texte', texte: e.data }); });
$('#saisie').addEventListener('compositionend', e => { if (e.data) env({ t: 'texte', texte: e.data }); });
$('#saisie').addEventListener('keydown', e => { if (e.key === 'Enter') { taper(257); e.target.value = ''; e.target.classList.remove('ouvert'); e.target.blur(); ecran.focus(); } });

/* ---- touches des mods ---- */
function montrerListe() {
  const q = $('#cherche').value.toLowerCase(), z = $('#liste'); z.textContent = '';
  let g = '';
  for (const t of liste) {
    if (q && !(t.nom + ' ' + t.id).toLowerCase().includes(q)) continue;
    if (t.groupe !== g) { g = t.groupe; const h = document.createElement('h3'); h.textContent = g; z.append(h); }
    const b = document.createElement('button'); b.type = 'button'; b.textContent = t.nom; b.title = t.id;
    b.onclick = () => { env({ t: 'touche', id: t.id }); $('#touches').hidden = true; ecran.focus(); };
    z.append(b);
  }
  if (!z.children.length) z.textContent = q ? 'Aucune touche ne correspond.' : 'Les touches apparaîtront dès que Minecraft Java sera ouvert.';
}
$('#cherche').oninput = montrerListe;
$('#ferme-touches').onclick = () => { $('#touches').hidden = true; ecran.focus(); };

/* ---- manette ---- */
const avant = []; let sx = .5, sy = .5, dernier = 0, accroupi = false, cran = 1, defile = 0;
function manette(t) {
  requestAnimationFrame(manette);
  const g = navigator.getGamepads && [...navigator.getGamepads()].find(x => x && x.connected && x.mapping === 'standard');
  const dt = Math.min(.05, (t - dernier) / 1000); dernier = t;
  if (!g || !lien || !$('#accueil').hidden || !$('#touches').hidden) return;
  const b = i => !!g.buttons[i] && g.buttons[i].value > .4, neuf = i => b(i) && !avant[i], lache = i => !b(i) && avant[i];
  const axe = v => Math.abs(v) < .15 ? 0 : Math.sign(v) * ((Math.abs(v) - .15) / .85) ** 1.7;
  const [gx, gy, dx, dy] = [0, 1, 2, 3].map(i => axe(g.axes[i] || 0));
  if (g.buttons.some((x, i) => x.pressed) || gx || gy) $('#tactile').hidden = true;
  if (etat === 'jeu') {
    if (gx || gy || avant.marche) { marcher(gx, gy); avant.marche = !!(gx || gy); }
    if (dx || dy) env(['m', dx * 1500 * dt / gain, dy * 1100 * dt / gain]);
    const tient = (i, k) => { if (neuf(i)) tenir(base[k], true); if (lache(i)) tenir(base[k], false); };
    tient(0, 'saut'); tient(6, 'utiliser'); tient(7, 'attaquer'); tient(10, 'course');
    if (neuf(11)) { accroupi = !accroupi; tenir(base.accroupi, accroupi); }
    if (neuf(1)) taper(base.jeter); if (neuf(2)) taper(base.echange); if (neuf(3)) taper(base.inventaire);
    if (neuf(4)) { cran = (cran + 7) % 9 + 1; taper(base['barre' + cran]); } if (neuf(5)) { cran = cran % 9 + 1; taper(base['barre' + cran]); }
    if (neuf(9)) taper(256); if (neuf(12)) taper(base.vue); if (neuf(13)) { env({ t: 'touches' }); $('#touches').hidden = false; $('#cherche').focus(); } if (neuf(15)) taper(base.discussion);
  } else {
    if (gx || gy) { sx = Math.max(0, Math.min(.999, sx + gx * .75 * dt)); sy = Math.max(0, Math.min(.999, sy + gy * .75 * dt * ecran.width / ecran.height)); env(['p', sx, sy]); }
    defile += dy * dt * 14; if (Math.abs(defile) >= 1) { env(['s', -Math.sign(defile)]); defile = 0; }
    if (neuf(0)) tenir(1000, true); if (lache(0)) tenir(1000, false);
    if (neuf(2)) tenir(1001, true); if (lache(2)) tenir(1001, false);
    if (neuf(3)) { tenir(340, true); tenir(1000, true, 1); } if (lache(3)) { tenir(1000, false); tenir(340, false); }
    if (neuf(1) || neuf(9)) taper(256); if (neuf(4)) env(['s', 1]); if (neuf(5)) env(['s', -1]);
    accroupi = false;
  }
  g.buttons.forEach((x, i) => avant[i] = x.value > .4);
}
requestAnimationFrame(manette);
