// QA round 3: nastier request-lifecycle / race cases for the contract API (docs/DESTINATION_MODEL.md), against the
// REAL phonejs/navcore.js with the REAL nationwide packs (places format 3 + index + admin, landmark pack) and a FAKE
// network (deterministic; no internet). Complements tools/search/lifecycle_test.js (toy format-1 pack).
//   node tools/search/lifecycle_adv_test.js [--pack DIR,DIR] [--json out.json]      exit 1 when a case fails
// Env: ONLY=<substring> runs matching cases; V=1 prints the app log of each case.
const fs = require('fs'), vm = require('vm'), zlib = require('zlib'), path = require('path');
const root = path.join(__dirname, '..', '..');
const argv = process.argv.slice(2), opt = (k, d) => { const i = argv.indexOf('--' + k); return i < 0 ? d : argv[i + 1]; };
const packDirs = String(opt('pack', [path.join(root, '..', 'work-geocode', 'ph3'), path.join(root, '..', 'work-poi', 'landmarks')].join(','))).split(',').map(d => path.resolve(d));
const jsonOut = opt('json', null);
for (const d of packDirs) if (!fs.existsSync(d)) { console.error('pack folder missing: ' + d); process.exit(2); }

// ---- pack files, with a gate: 'all' | 'none' (not downloaded) | 'partial' (download in progress: tiles/index/admin truncated)
const gate = { mode: 'all' };
const fileCache = new Map();
function realFile(n) { const k = String(n).replace(/^map-/, ''); if (fileCache.has(k)) return fileCache.get(k);
  const d = packDirs.find(d => fs.existsSync(path.join(d, k))); const b = d ? fs.readFileSync(path.join(d, k)) : undefined; fileCache.set(k, b); return b; }
const isPackFile = n => /places|admin-areas|landmarks/.test(n);
function visibleSize(n) {
  const b = realFile(n); if (!b) return -1;
  if (!isPackFile(n) || gate.mode === 'all') return b.length;
  if (gate.mode === 'none') return -1;
  return /manifest/.test(n) ? b.length : Math.floor(b.length / 2);   // partial: manifest there, data files half written
}

// ---- fake network ----
const P = { kape: [14.66010, 121.04420] };   // an online-only cafe (not in any pack)
const net = { photon: 'ok', nominatim: 'ok', valhalla: 'ok', resolve: 'ok', delay: { photon: 5, nominatim: 5, valhalla: 5 } };
function enc6(pts) { let o = '', pl = 0, po = 0; const e = v => { v = v < 0 ? ~(v << 1) : v << 1; let s = ''; while (v >= 0x20) { s += String.fromCharCode((0x20 | (v & 0x1f)) + 63); v >>= 5; } return s + String.fromCharCode(v + 63); };
  for (const [la, lo] of pts) { const a = Math.round(la * 1e6), b = Math.round(lo * 1e6); o += e(a - pl) + e(b - po); pl = a; po = b; } return o; }
function valhallaReply(u) {
  const j = JSON.parse(decodeURIComponent(u.split('json=')[1] || '{}')); const l = j.locations; const a = l[0], b = l[l.length - 1];
  if (j.format === 'osrm') return null;
  const shape = enc6([[a.lat, a.lon], [(a.lat + b.lat) / 2, (a.lon + b.lon) / 2], [b.lat, b.lon]]);
  return JSON.stringify({ trip: { status: 0, summary: { length: 3.1, time: 600 }, legs: [{ shape, summary: { length: 3.1, time: 600 },
    maneuvers: [{ type: 1, instruction: 'Head north.', begin_shape_index: 0, end_shape_index: 1, length: 1.5, time: 300 },
      { type: 4, instruction: 'You have arrived.', begin_shape_index: 2, end_shape_index: 2, length: 0, time: 0 }] }] } });
}
const qOf = u => decodeURIComponent((u.match(/[?&]q=([^&]*)/) || [, ''])[1]).replace(/\+/g, ' ').toLowerCase();
const photonReply = u => JSON.stringify({ features: !u.includes('osm_tag=place') && qOf(u).includes('kape online')
  ? [{ properties: { name: 'Kape Online', osm_key: 'amenity', osm_value: 'cafe', city: 'Quezon City', street: 'Mapagkawanggawa' }, geometry: { coordinates: [P.kape[1], P.kape[0]] } }] : [] });
const nominatimReply = u => JSON.stringify(qOf(u).includes('kape online')
  ? [{ lat: String(P.kape[0]), lon: String(P.kape[1]), name: 'Kape Online', display_name: 'Kape Online, Mapagkawanggawa, Quezon City', category: 'amenity', type: 'cafe', address: { road: 'Mapagkawanggawa', city: 'Quezon City' } }] : []);
let logs = [], valhallaCalls = [];
const clock = { skew: 0 }; const RealDate = Date;
class FakeDate extends RealDate { constructor(...a) { if (a.length) super(...a); else super(RealDate.now() + clock.skew); } static now() { return RealDate.now() + clock.skew; } }
const ctx = { console, Date: FakeDate, Math, JSON, encodeURIComponent, decodeURIComponent, setTimeout, clearTimeout };
ctx.globalThis = ctx;
ctx.NavHost = {
  submit() {}, submitTyped() {}, textWidth(s, z) { return s.length * z * 0.55; }, log(s) { logs.push(s); },
  fetch(u, cb) {
    const host = u.includes('valhalla') ? 'valhalla' : u.includes('photon') ? 'photon' : u.includes('nominatim') ? 'nominatim' : 'other';
    if (host === 'valhalla' && !u.includes('%22osrm%22')) { try { const j = JSON.parse(decodeURIComponent(u.split('json=')[1])); valhallaCalls.push({ at: RealDate.now(), dest: j.locations[j.locations.length - 1] }); } catch (e) {} }
    if (host === 'other') { setTimeout(() => cb(null, 0), 1); return; }
    const mode = net[host], d = net.delay[host] ?? 5;
    if (mode === 'down') { setTimeout(() => cb(null, 0), 5); return; }
    if (mode === 'hang') return;
    if (mode === 'flip') { setTimeout(() => net[host] === 'flip' ? cb(null, 0) : cb(host === 'photon' ? photonReply(u) : nominatimReply(u), 200), d); return; }
    const body = host === 'photon' ? photonReply(u) : host === 'nominatim' ? nominatimReply(u) : valhallaReply(u);
    setTimeout(() => cb(body, body == null ? 0 : 200), d);
  },
  resolve(u, cb) { setTimeout(() => cb(net.resolve === 'down' ? null : u), 5); },
  fileSize(n) { return visibleSize(n); }, deleteFile() { return true; },
  readChunk(n, off, len, inflate) { if (visibleSize(n) < 0) return null; const b = realFile(n).subarray(off, off + len); return (inflate ? zlib.inflateRawSync(b) : b).toString('utf8'); },
  download(u, n, cb) { cb(true, 0, 'offline test'); }, getPref() { return null; }, setPref() {},
};
vm.createContext(ctx);
vm.runInContext(fs.readFileSync(path.join(root, 'phonejs', 'navcore.js'), 'utf8'), ctx);
const PhoneNav = vm.runInContext('navcore.app.pillion.nav.js.PhoneNav', ctx);
const roadsTxt = fs.readFileSync(path.join(root, 'phonejs', 'qc.roads.txt'), 'utf8'), routeTxt = fs.readFileSync(path.join(root, 'phonejs', 'qc.route.txt'), 'utf8');
function freshNav() { const n = new PhoneNav(); n.load(roadsTxt, routeTxt); return n; }
let nav = freshNav();
if (typeof nav.submitRequest !== 'function') { console.log('contract API not present'); process.exit(2); }
const ticker = setInterval(() => { try { nav.frame(FakeDate.now(), 480, 234); } catch (e) {} }, 100);
const QC = [14.676, 121.0437], CEBU = [10.2935, 123.9019], DAVAO = [7.0644, 125.6079];
const R = 6371e3, rad = x => x * Math.PI / 180;
const dist = (a, b) => { const x = rad(b[1] - a[1]) * Math.cos(rad((a[0] + b[0]) / 2)), y = rad(b[0] - a[0]); return Math.sqrt(x * x + y * y) * R; };
const sleep = ms => new Promise(r => setTimeout(r, ms));
function resetNet() { Object.assign(net, { photon: 'ok', nominatim: 'ok', valhalla: 'ok', resolve: 'ok', delay: { photon: 5, nominatim: 5, valhalla: 5 } }); gate.mode = 'all'; clock.skew += 61000; }
const info = () => { try { return JSON.parse(nav.destinationInfo()); } catch (e) { return {}; } };
const selOf = i => { const s = (i.candidates || []).find(c => c.id === i.selected); return s ? [s.lat, s.lon] : null; };
let reqN = 0;
async function settle(id, waitMs = 15000) { const t0 = RealDate.now(); let i = {};
  while (RealDate.now() - t0 < waitMs) { await sleep(40); i = info(); if (i.reqId === id && !['idle', 'resolving'].includes(i.state)) break; } return i; }
async function submit(text, at = QC, acc = 10, source = 'share', waitMs = 15000) {
  const id = `q${++reqN}`; logs = [];
  nav.submitRequest(id, text, at ? at[0] : NaN, at ? at[1] : NaN, at ? acc : NaN, source);
  const i = await settle(id, waitMs); return { id, i, sel: selOf(i) };
}
const brief = i => ({ reqId: i.reqId, state: i.state, cls: i.classification, err: i.error && i.error.code, sel: selOf(i), n: (i.candidates || []).length });

const results = [];
function check(name, ok, detail) { results.push({ name, result: ok ? 'PASS' : 'FAIL', detail: ok ? '' : detail }); console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${ok ? '' : '  -- ' + detail}`); }
const T = []; const test = (name, fn) => T.push([name, fn]);

// 1. request before the packs are there (first launch, nothing downloaded), airplane mode
test('request before packs are downloaded (airplane): error is initializing/network_unavailable, never not_found; same reqId retried after the packs arrive resolves',
  async () => { nav = freshNav(); resetNet(); gate.mode = 'none'; net.photon = net.nominatim = 'down';
    const a = await submit('SM Megamall'); const e1 = a.i.error && a.i.error.code;
    gate.mode = 'all'; await sleep(1500); const auto = brief(info());          // contract: "initializing ... the request stays queued"
    net.photon = net.nominatim = 'down'; nav.submitRequest(a.id, 'SM Megamall', QC[0], QC[1], 10, 'share'); const b = await settle(a.id);
    const ok = ['initializing', 'network_unavailable'].includes(e1) && !!selOf(b);
    return [ok, JSON.stringify({ first: brief(a.i), afterPacksArrive_noResubmit: auto, retry: brief(b) })]; });
test('contract: a request made before the offline index is ready reports "initializing" and resumes by itself when it is ready',
  async () => { nav = freshNav(); resetNet(); gate.mode = 'none'; net.photon = net.nominatim = 'down';
    const a = await submit('SM Megamall'); gate.mode = 'all'; await sleep(2500); const after = info();
    return [a.i.error?.code === 'initializing' && after.reqId === a.id && !!selOf(after), JSON.stringify({ first: brief(a.i), later: brief(after) })]; });
// 2. pack download in progress (files partially written)
// [confidence, wave 4] real packs: area labels, stated town, misplaced copies, initializing resumes
test('barangay-name areas are never labelled as the requested place ("Santo Niño Basilica" is no barangay)',
  async () => { nav = freshNav(); resetNet(); net.photon = net.nominatim = 'down'; const a = await submit('Santo Niño Basilica\nCebu City');
    const bad = (a.i.candidates || []).filter(c => c.kind === 'area' && /basilica/i.test(c.name));
    return [bad.length === 0, JSON.stringify({ st: a.i.state, c: (a.i.candidates || []).map(c => c.name + '/' + c.kind) }).slice(0, 300)]; });
test('block / lot address with a stated town: nothing outside that town is selected or offered',
  async () => { nav = freshNav(); resetNet(); net.photon = net.nominatim = 'down'; const a = await submit('Blk 3 Lot 7 Phase 1, Brgy. Balibago, Santa Rosa, Laguna');
    const far = (a.i.candidates || []).filter(c => dist([c.lat, c.lon], [14.2843, 121.0889]) > 12000);
    return [far.length === 0 && a.i.classification !== 'VERIFIED', JSON.stringify(brief(a.i)) + ' far=' + far.map(c => c.name).join('|')]; });
test('pack download in progress (data files half written): no crash, no not_found for a pack place, no wrong VERIFIED',
  async () => { nav = freshNav(); resetNet(); gate.mode = 'partial'; net.photon = net.nominatim = 'down';
    const a = await submit('SM Megamall'); const e = a.i.error && a.i.error.code;
    return [e !== 'not_found' && !(a.i.classification === 'VERIFIED' && a.sel && dist(a.sel, [14.58445, 121.05677]) > 400), JSON.stringify(brief(a.i))]; });
// 3. three rapid different shares, then cancel the last
test('three rapid different shares + cancel the newest: state idle for that reqId, nothing routes afterwards, older ones never revive',
  // [perf agent] wait for the previous test's route (a second Valhalla call ~5 ms after its first) before counting:
  // that tail of the old PhoneNav instance was counted here when the previous decision landed just before a poll.
  async () => { await sleep(300); nav = freshNav(); resetNet(); net.delay = { photon: 400, nominatim: 400, valhalla: 5 }; valhallaCalls = [];
    nav.onLocation(FakeDate.now(), QC[0], QC[1], 0, 0, 10);
    nav.submitRequest('x1', 'SM Megamall', QC[0], QC[1], 10, 'share'); await sleep(20);
    nav.submitRequest('x2', 'Quezon Memorial Circle', QC[0], QC[1], 10, 'share'); await sleep(20);
    nav.submitRequest('x3', 'TriNoma', QC[0], QC[1], 10, 'share'); await sleep(20);
    nav.cancelDestination('x3'); await sleep(5000); const i = info();
    return [i.reqId === 'x3' && i.state === 'idle' && valhallaCalls.length === 0, JSON.stringify({ i: brief(i), routes: valhallaCalls.length })]; });
// 4. confirm with a stale reqId
test('confirmDestination with a stale reqId: ignored (no route to the old place; newer request untouched)',
  async () => { nav = freshNav(); resetNet(); valhallaCalls = [];
    const a = await submit('Kape Online'); const b = await submit('Jollibee'); nav.confirmDestination(a.id, QC[0], QC[1]); await sleep(1200); const i = info();
    return [i.reqId === b.id && i.state === b.i.state && valhallaCalls.length === 0, JSON.stringify({ a: brief(a.i), now: brief(i), routes: valhallaCalls.map(v => v.dest) })]; });
// 5. chooseCandidate for an old reqId
test('chooseCandidate for an old reqId: ignored',
  async () => { nav = freshNav(); resetNet(); const a = await submit('Jollibee'); const b = await submit('Kape Online');
    const cid = (a.i.candidates || [])[1]?.id || 'c2'; nav.chooseCandidate(a.id, cid); await sleep(300); const i = info();
    return [i.reqId === b.id && i.selected === b.i.selected && i.state === b.i.state, JSON.stringify({ a: brief(a.i), b: brief(b.i), now: brief(i) })]; });
test('chooseCandidate with an unknown candidate id / confirm while needs_choice with nothing chosen: no route',
  async () => { nav = freshNav(); resetNet(); valhallaCalls = []; const a = await submit('Jollibee');
    nav.chooseCandidate(a.id, 'nope'); nav.confirmDestination(a.id, QC[0], QC[1]); await sleep(1200); const i = info();
    return [a.i.state === 'needs_choice' && i.state === 'needs_choice' && valhallaCalls.length === 0, JSON.stringify({ a: brief(a.i), now: brief(i), routes: valhallaCalls.length })]; });
test('confirmDestination while still resolving: does not route to a half-built candidate',
  async () => { nav = freshNav(); resetNet(); valhallaCalls = []; net.delay = { photon: 1500, nominatim: 1500, valhalla: 5 };
    nav.submitRequest('cr1', 'Kape Online', QC[0], QC[1], 10, 'share'); await sleep(50); const mid = info(); nav.confirmDestination('cr1', QC[0], QC[1]); await sleep(200);
    const early = valhallaCalls.length; await settle('cr1'); await sleep(500);
    return [mid.state === 'resolving' && early === 0, JSON.stringify({ mid: brief(mid), routesRightAfterConfirm: early, end: brief(info()) })]; });
// 6. manual pin, then GPS fixes improve
test('setManualPin then GPS fix improves (100 m -> 5 m, rider moves): the pin stays the destination; confirm routes to the pin',
  async () => { nav = freshNav(); resetNet(); valhallaCalls = []; const a = await submit('SM Megamall'); const pin = [14.5851, 121.0571];
    nav.setManualPin(a.id, pin[0], pin[1]); await sleep(200);
    for (const [k, acc] of [[0, 100], [1, 30], [2, 5]]) { nav.onLocation(FakeDate.now(), QC[0] - k * 0.002, QC[1], 3, 0, acc); await sleep(150); }
    const i = info(); nav.confirmDestination(a.id, NaN, NaN); await sleep(1500); const last = valhallaCalls[valhallaCalls.length - 1];
    return [dist(selOf(i), pin) < 5 && !!last && dist([last.dest.lat, last.dest.lon], pin) < 60, JSON.stringify({ i: brief(i), route: last && last.dest })]; });
test('a better GPS fix after a destination was selected and confirmed never changes the destination',
  async () => { nav = freshNav(); resetNet(); valhallaCalls = []; const a = await submit('Quezon Memorial Circle', QC, 3000); const s0 = a.sel;
    nav.confirmDestination(a.id, QC[0], QC[1]); await sleep(1200);
    for (const acc of [500, 50, 5]) { nav.onLocation(FakeDate.now(), QC[0] + 0.01, QC[1] - 0.01, 0, 0, acc); await sleep(200); }
    const i = info(); const dests = valhallaCalls.map(v => [v.dest.lat, v.dest.lon]);
    return [!!s0 && dist(selOf(i), s0) < 1 && dests.every(d => dist(d, dests[0]) < 60), JSON.stringify({ s0, now: selOf(i), dests })]; });
// 7. network comes back mid-request
test('network returns mid-request (no connection for the first 300 ms, then OK): the online-only place is found or network_unavailable (never not_found)',
  async () => { nav = freshNav(); resetNet(); net.photon = net.nominatim = 'flip'; net.delay = { photon: 600, nominatim: 600, valhalla: 5 };
    nav.submitRequest('nb1', 'Kape Online', QC[0], QC[1], 10, 'share'); setTimeout(() => { net.photon = net.nominatim = 'ok'; }, 300);
    const i = await settle('nb1');
    return [(!!selOf(i) && dist(selOf(i), P.kape) < 80) || i.error?.code === 'network_unavailable', JSON.stringify(brief(i))]; });
test('network down for the whole first request, then back: a retry (same reqId) finds the place',
  async () => { nav = freshNav(); resetNet(); net.photon = net.nominatim = 'down'; const a = await submit('Kape Online'); resetNet();
    nav.submitRequest(a.id, 'Kape Online', QC[0], QC[1], 10, 'share'); const b = await settle(a.id);
    return [a.i.error?.code === 'network_unavailable' && !!selOf(b) && dist(selOf(b), P.kape) < 80, JSON.stringify({ a: brief(a.i), b: brief(b) })]; });
// 8. same text, different rider positions: WHICH place must not change for unambiguous queries
const SAME = ['SM Megamall', 'Quezon Memorial Circle', "Magellan's Cross", 'SM Lanang Premier', 'Abreeza', 'University of Santo Tomas', 'Ayala Center Cebu'];
for (const q of SAME) test(`same text from QC / Cebu / Davao / no GPS -> same place and classification: "${q}"`,
  async () => { resetNet(); net.photon = net.nominatim = 'down';     // offline: the packs decide
    // same state, classification, selected place (or none) and the same candidate set (a choice list must not depend on the rider either)
    const rs = []; for (const at of [QC, CEBU, DAVAO, null]) { const r = await submit(q, at);
      rs.push({ at: at ? at.join(',') : 'none', ...brief(r.i), set: (r.i.candidates || []).map(c => `${c.name}@${c.lat.toFixed(3)},${c.lon.toFixed(3)}`).sort().join(';') }); }
    const s = rs.map(r => r.sel), sameSel = s.every(x => !x) || (s.every(x => x) && s.every(x => dist(x, s[0]) < 50));
    const ok = sameSel && rs.every(r => r.state === rs[0].state && r.cls === rs[0].cls && r.set === rs[0].set);
    return [ok, JSON.stringify(rs.map(r => ({ ...r, set: r.set.slice(0, 160) })))]; });
// 9. cancel while resolving, the answer arrives later
test('cancel while resolving; the late answer arrives -> stays idle, no route',
  async () => { nav = freshNav(); resetNet(); valhallaCalls = []; net.delay = { photon: 800, nominatim: 800, valhalla: 5 };
    nav.submitRequest('cx1', 'Kape Online', QC[0], QC[1], 10, 'share'); await sleep(100); nav.cancelDestination('cx1'); await sleep(2500); const i = info();
    return [i.reqId === 'cx1' && i.state === 'idle' && valhallaCalls.length === 0, JSON.stringify({ i: brief(i), routes: valhallaCalls.length })]; });
// 10. setManualPin for an old reqId
test('setManualPin for an old reqId: ignored',
  async () => { nav = freshNav(); resetNet(); const a = await submit('SM Megamall'); const b = await submit('Quezon Memorial Circle');
    nav.setManualPin(a.id, 14.5, 121.0); await sleep(200); const i = info();
    return [i.reqId === b.id && dist(selOf(i), b.sel) < 1, JSON.stringify({ b: brief(b.i), now: brief(i) })]; });

(async () => {
  console.log(`lifecycle adversarial test (contract API, real packs: ${packDirs.join(', ')})`);
  for (const [name, fn] of T) {
    if (process.env.ONLY && !name.includes(process.env.ONLY)) continue;
    try { const [ok, detail] = await fn(); check(name, ok, detail); } catch (e) { check(name, false, 'threw: ' + (e && e.stack || e)); }
    if (process.env.V) for (const l of logs.filter(l => /nav:/.test(l))) console.log('      ', l.slice(0, 200));
  }
  clearInterval(ticker);
  const f = results.filter(r => r.result === 'FAIL').length, p = results.length - f;
  console.log(`\n${p} passed, ${f} failed`);
  if (jsonOut) fs.writeFileSync(jsonOut, JSON.stringify({ date: new RealDate().toISOString(), passed: p, failed: f, results }, null, 1));
  process.exit(f ? 1 : 0);
})();
