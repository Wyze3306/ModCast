'use strict';
const $ = s => document.querySelector(s), secret = location.hash.slice(1);
let dernierCarre = '';

async function demander(action) {
  try {
    const r = await fetch('/pc/' + (action || 'etat'), { method: action ? 'POST' : 'GET', headers: { 'X-Passerelle': secret } });
    if (r.status === 403) { dire('Ferme cette page et rouvre Passerelle : ce lien a expiré.'); return; }
    montrer(await r.json());
  } catch { dire('Passerelle est fermé.'); }
}
function dire(t, pret) { $('#etat').textContent = t; $('#etat').classList.toggle('pret', !!pret); }
function montrer(e) {
  dire(e.jeu ? (e.joueurs ? `Minecraft Java est affiché sur ${e.joueurs} appareil${e.joueurs > 1 ? 's' : ''}.` : 'Minecraft Java est prêt. Tu peux entrer.') : 'En attente de Minecraft Java.', e.jeu);
  $('#lancer').hidden = false;
  $('#lancer h2').textContent = e.jeu ? 'Minecraft Java trouvé' : 'Ouvre ton Minecraft Java';
  $('#lancer p').textContent = e.jeu ? (e.dossier ? `Dossier du jeu : ${e.dossier}. ` : '') + `Garde-le ouvert pendant que tu joues ailleurs.` : 'Lance-le comme d’habitude, avec CurseForge, Modrinth, Prism ou le lanceur officiel. Passerelle le trouve tout seul, avec tous tes mods.';
  $('#code').textContent = e.sansCode ? 'Aucun' : e.code.slice(0, 3) + ' ' + e.code.slice(3);
  $('#aide-code').textContent = e.appareils ? `${e.appareils} appareil${e.appareils > 1 ? 's' : ''} déjà autorisé${e.appareils > 1 ? 's' : ''}.` : 'Demandé une seule fois à chaque nouvel appareil.';
  $('#oublier').hidden = !e.appareils;
  $('#adresse').textContent = e.adresse; $('#port').textContent = e.portBedrock;
  const lien = `http://${e.adresse}:${e.portWeb}/`; $('#lien').textContent = lien;
  $('#parefeu').hidden = e.parefeu !== 'ferme';
  $('#journal').textContent = e.journal.join('\n');
  const c = lien + (e.sansCode ? '' : '#' + e.code);
  if (c !== dernierCarre) { dernierCarre = c; dessiner(carre(c)); }
}
document.querySelectorAll('[data-agir]').forEach(b => b.onclick = () => demander(b.dataset.agir));
demander(); setInterval(demander, 1500);

/* ---- carre a scanner (QR, octets, correction L, versions 1 a 5) ---- */
function carre(texte) {
  const o = [...new TextEncoder().encode(texte)], donnees = [19, 34, 55, 80, 108], secours = [7, 10, 15, 20, 26];
  const v = donnees.findIndex(d => o.length + 2 <= d), nd = donnees[v], ns = secours[v], t = 21 + 4 * v;
  const b = []; const mettre = (x, n) => { for (let i = n - 1; i >= 0; i--) b.push(x >> i & 1); };
  mettre(4, 4); mettre(o.length, 8); o.forEach(x => mettre(x, 8)); mettre(0, Math.min(4, nd * 8 - b.length)); while (b.length % 8) b.push(0);
  const m = []; for (let i = 0; i < b.length; i += 8) m.push(parseInt(b.slice(i, i + 8).join(''), 2));
  for (let i = 0; m.length < nd; i++) m.push(i % 2 ? 17 : 236);
  // Reed-Solomon sur GF(256)
  const ex = [], lo = []; for (let i = 0, x = 1; i < 255; i++) { ex[i] = x; lo[x] = i; x <<= 1; if (x > 255) x ^= 285; }
  const mul = (a, c) => a && c ? ex[(lo[a] + lo[c]) % 255] : 0;
  let g = [1]; for (let i = 0; i < ns; i++) { const n = [...g, 0]; g.forEach((x, j) => n[j + 1] ^= mul(x, ex[i])); g = n; }
  const r = [...m, ...Array(ns).fill(0)]; for (let i = 0; i < nd; i++) { const c = r[i]; if (c) g.forEach((x, j) => r[i + j] ^= mul(x, c)); }
  const mots = [...m, ...r.slice(nd)];
  const q = Array.from({ length: t }, () => Array(t).fill(null));
  const mire = (x, y) => { for (let j = -1; j < 8; j++) for (let i = -1; i < 8; i++) if (q[y + j] && q[y + j][x + i] !== undefined) q[y + j][x + i] = i >= 0 && i < 7 && j >= 0 && j < 7 && (i % 6 === 0 || j % 6 === 0 || i > 1 && i < 5 && j > 1 && j < 5) ? 1 : 0; };
  mire(0, 0); mire(t - 7, 0); mire(0, t - 7);
  for (let i = 8; i < t - 8; i++) q[6][i] = q[i][6] = (i + 1) % 2;
  if (v) for (let j = -2; j < 3; j++) for (let i = -2; i < 3; i++) q[t - 7 + j][t - 7 + i] = Math.max(Math.abs(i), Math.abs(j)) === 1 ? 0 : 1;
  const f = '111011111000100'; // correction L, masque 0
  for (let i = 0; i < 15; i++) {
    const x = +f[i];
    if (i < 6) q[8][i] = x; else if (i === 6) q[8][7] = x; else if (i === 7) q[8][8] = x; else if (i === 8) q[7][8] = x; else q[14 - i][8] = x;
    if (i < 7) q[t - 1 - i][8] = x; else q[8][t - 15 + i] = x;
  }
  q[t - 8][8] = 1;
  let k = 0; const bit = () => { const x = k < mots.length * 8 ? mots[k >> 3] >> 7 - k % 8 & 1 : 0; k++; return x; };
  for (let x = t - 1, haut = true; x > 0; x -= 2, haut = !haut) { if (x === 6) x--; for (let i = 0; i < t; i++) { const y = haut ? t - 1 - i : i; for (const c of [x, x - 1]) if (q[y][c] === null) q[y][c] = bit() ^ ((y + c) % 2 === 0 ? 1 : 0); } }
  return q;
}
function dessiner(q) {
  const c = $('#carre'), n = q.length + 8; c.width = c.height = n * 4; const d = c.getContext('2d');
  d.fillStyle = '#fff'; d.fillRect(0, 0, n * 4, n * 4); d.fillStyle = '#000';
  q.forEach((l, y) => l.forEach((x, i) => { if (x) d.fillRect((i + 4) * 4, (y + 4) * 4, 4, 4); }));
}
