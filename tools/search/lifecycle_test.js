// Request-lifecycle test (deterministic, FAKE network, fake clock skew; no internet needed): the real
// phonejs/navcore.js against what happens around a request on a phone: cold start without GPS, reduced-accuracy
// (approximate) location, location permission denied, airplane mode, slow internet, one search server down,
// servers that never answer, repeated identical requests, rapid different requests, an older request finishing
// after a newer one, a share while a route is active.
//
// Written against the contract API (docs/DESTINATION_MODEL.md: submitRequest / destinationInfo / confirmDestination).
// When navcore.js does not have it yet (the baseline), each case runs its old-API equivalent (navigateShared /
// navigateTo / onLocation) where one exists, and is reported N/A otherwise.
//   node tools/search/lifecycle_test.js [path/to/navcore.js] [--json out.json]     exit code 1 when a case fails
const fs = require('fs'), vm = require('vm'), zlib = require('zlib'), path = require('path');
const root = path.join(__dirname, '..', '..');
const argv = process.argv.slice(2);
const jsonOut = argv.includes('--json') ? argv[argv.indexOf('--json') + 1] : null;
const jsFile = argv.find((a, i) => !a.startsWith('--') && argv[i - 1] !== '--json') || path.join(root, 'phonejs', 'navcore.js');

// ---- small places pack (build_places.py format 1, latin1) ----
const minLat = 14.30, minLon = 120.85;
const L = (name, street, city, cat, conf, lat, lon) => [name, street, city, cat, conf, Math.round((lat - minLat) * 1e5), Math.round((lon - minLon) * 1e5)].join('\t');
const P = {
  wing: [14.65703, 121.03113], fpj: [14.67233, 121.08244], udon: [14.65646, 121.0307],
  jolA: [14.66900, 121.04100], jolB: [14.64500, 121.05800],          // two branches of a chain, ~3.2 km apart
  kape: [14.66010, 121.04420],                                       // online only (not in the pack)
  kapeN: [14.66040, 121.04450],                                      // Nominatim's copy of the same cafe (~45 m)
};
const text = ['#cities\tQuezon City', '#cats\trestaurant\tmotorcycle dealer',
  L('Wing2X Korean Chicken', 'North Road', 0, 0, 7, ...P.wing),
  L('SEC Motosupply - FPJ Avenue', 'Roosevelt 237', 0, 1, 5, ...P.fpj),
  L('Marugame Udon', 'G/F SM City North EDSA', 0, 0, 8, ...P.udon),
  L('Jollibee', 'Congressional Avenue', 0, 0, 8, ...P.jolA),
  L('Jollibee', 'Visayas Avenue', 0, 0, 8, ...P.jolB),
].join('\n') + '\n';
const bin = zlib.deflateRawSync(Buffer.from(text, 'latin1'));
const files = {
  'map-places-manifest.json': Buffer.from(JSON.stringify({ file: 'places.bin', size: bin.length, count: 5, release: 'test', bbox: [minLon, minLat, 121.3, 14.95] })),
  'map-places.bin': bin,
};

// ---- fake network ----
// per host: 'ok' | 'down' (no connection) | 'hang' (never answers) | '500'; delayMs per host; a request log.
const net = { photon: 'ok', nominatim: 'ok', valhalla: 'ok', resolve: 'ok', delay: { photon: 5, nominatim: 5, valhalla: 5 }, calls: [] };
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
function photonReply(u) {
  const q = qOf(u), f = [];
  if (!u.includes('osm_tag=place') && q.includes('kape online')) f.push({ properties: { name: 'Kape Online', osm_key: 'amenity', osm_value: 'cafe', city: 'Quezon City', street: 'Mapagkawanggawa' }, geometry: { coordinates: [P.kape[1], P.kape[0]] } });
  return JSON.stringify({ features: f });
}
function nominatimReply(u) {
  const q = qOf(u), r = [];
  if (q.includes('kape online')) r.push({ lat: String(P.kapeN[0]), lon: String(P.kapeN[1]), name: 'Kape Online', display_name: 'Kape Online, Mapagkawanggawa, Quezon City', category: 'amenity', type: 'cafe', address: { road: 'Mapagkawanggawa', city: 'Quezon City' } });
  return JSON.stringify(r);
}
let dest = null, logs = [], valhallaCalls = [];
// Fake clock: Date.now() = real time + skew (lets a test jump 31 s ahead without waiting).
const clock = { skew: 0 };
const RealDate = Date;
class FakeDate extends RealDate { constructor(...a) { if (a.length) super(...a); else super(RealDate.now() + clock.skew); } static now() { return RealDate.now() + clock.skew; } }
const ctx = { console, Date: FakeDate, Math, JSON, encodeURIComponent, decodeURIComponent };
ctx.globalThis = ctx;
ctx.NavHost = {
  submit() {}, submitTyped() {}, textWidth(s, z) { return s.length * z * 0.55; },
  log(s) { logs.push(s); },
  fetch(u, cb) {
    net.calls.push(u);
    const host = u.includes('valhalla') ? 'valhalla' : u.includes('photon') ? 'photon' : u.includes('nominatim') ? 'nominatim' : 'other';
    if (host === 'valhalla' && !u.includes('%22osrm%22')) { try { const j = JSON.parse(decodeURIComponent(u.split('json=')[1])); dest = j.locations[j.locations.length - 1]; valhallaCalls.push({ at: RealDate.now(), dest }); } catch (e) {} }
    if (host === 'other') { setTimeout(() => cb(null, 0), 1); return; }
    const mode = net[host], d = net.delay[host] ?? 5;
    if (mode === 'down') { setTimeout(() => cb(null, 0), 5); return; }
    if (mode === 'hang') return;
    if (mode === '500') { setTimeout(() => cb('oops', 500), d); return; }
    const body = host === 'photon' ? photonReply(u) : host === 'nominatim' ? nominatimReply(u) : valhallaReply(u);
    setTimeout(() => cb(body, body == null ? 0 : 200), d);
  },
  // NavHost.resolve contract: null = network failure, "" = opened but not a Maps place (consent page, 404), else the target.
  resolve(u, cb) { setTimeout(() => cb(net.resolve === 'down' ? null : net.resolve === 'notmaps' ? '' : u), 5); },
  fileSize(n) { return files[n] ? files[n].length : -1; }, deleteFile() { return true; },
  readChunk(n, off, len, inflate) { const b = files[n].subarray(off, off + len); return (inflate ? zlib.inflateRawSync(b) : b).toString('latin1'); },
  download(u, n, cb) { cb(true, 0, 'offline test'); }, getPref() { return null; }, setPref() {},
};
vm.createContext(ctx);
vm.runInContext(fs.readFileSync(jsFile, 'utf8'), ctx);
const PhoneNav = vm.runInContext('navcore.app.pillion.nav.js.PhoneNav', ctx);
const roadsTxt = fs.readFileSync(path.join(root, 'phonejs', 'qc.roads.txt'), 'utf8'), routeTxt = fs.readFileSync(path.join(root, 'phonejs', 'qc.route.txt'), 'utf8');
function freshNav() { const n = new PhoneNav(); n.load(roadsTxt, routeTxt); return n; }
let nav = freshNav();
const NEW = typeof nav.submitRequest === 'function';
const ticker = setInterval(() => { try { nav.frame(FakeDate.now(), 480, 234); } catch (e) {} }, 100);
const QC = [14.676, 121.0437];
const R = 6371e3, rad = x => x * Math.PI / 180;
const dist = (a, b) => { const x = rad(b[1] - a[1]) * Math.cos(rad((a[0] + b[0]) / 2)), y = rad(b[0] - a[0]); return Math.sqrt(x * x + y * y) * R; };
const near = (d, p, m = 60) => !!d && dist(d, p) < m;
const sleep = ms => new Promise(r => setTimeout(r, ms));
function resetNet() { Object.assign(net, { photon: 'ok', nominatim: 'ok', valhalla: 'ok', resolve: 'ok', delay: { photon: 5, nominatim: 5, valhalla: 5 } }); clock.skew += 61000; }  // +61 s: server back-off / rate limits expire
const GENERIC = /^no location$|\bno location\b/i;

// ---- contract API helpers ----
let reqN = 0;
const info = () => { try { return JSON.parse(nav.destinationInfo()); } catch (e) { return {}; } };
async function submit(textIn, lat = QC[0], lon = QC[1], acc = 10, source = 'share', waitMs = 15000) {
  const id = `r${++reqN}`; dest = null; logs = []; net.calls = [];
  const t0 = RealDate.now(); nav.submitRequest(id, textIn, lat, lon, acc, source);
  let i = {};
  while (RealDate.now() - t0 < waitMs) { await sleep(40); i = info(); if (i.reqId === id && !['idle', 'resolving'].includes(i.state)) break; }
  const sel = (i.candidates || []).find(c => c.id === i.selected);
  return { id, i, sel: sel ? [sel.lat, sel.lon] : null, ms: RealDate.now() - t0 };
}
// ---- old API helpers ----
async function share(textIn, lat = QC[0], lon = QC[1], waitMs = +(process.env.WAIT || 15000), typed = false) {
  dest = null; logs = []; net.calls = [];
  nav.stopNavigation();
  const t0 = RealDate.now();
  if (typed) nav.navigateTo(textIn, lat, lon, true); else nav.navigateShared(textIn, lat, lon, true);
  while (RealDate.now() - t0 < waitMs && !dest && !/couldn|no place|nothing to|not found|took too long|failed|waiting for GPS/i.test(nav.status)) await sleep(40);
  let choices = 0; try { choices = (JSON.parse(nav.shareChoices || '{}').places || []).length; } catch (e) {}
  const flagged = logs.some(l => /NOT SURE|APPROXIMATE|words not in its name/.test(l));
  return { dest: dest && [dest.lat, dest.lon], status: nav.status, ms: RealDate.now() - t0, flagged, choices };
}

const results = [];
function check(name, ok, detail, api) { results.push({ name, api, result: ok === null ? 'N/A' : ok ? 'PASS' : 'FAIL', detail: ok ? '' : detail });
  console.log(`${ok === null ? 'N/A ' : ok ? 'PASS' : 'FAIL'}  [${api}] ${name}${ok ? '' : '  -- ' + detail}`); }
const T = [];   // [name, newFn, oldFn|null]
const test = (name, nw, old) => T.push([name, nw, old]);

// 1. cold start, no GPS yet: the search still runs; routing waits; never the generic "no location"
test('cold start without GPS: destination resolved, routing waits for a fix (gps_unavailable), then routes',
  async () => { nav = freshNav(); const r = await submit('Wing2x Korean Chicken', NaN, NaN, NaN);
    const okResolve = near(r.sel, P.wing) && !['unresolved', 'error'].includes(r.i.state);
    nav.confirmDestination && nav.confirmDestination(r.id, NaN, NaN); await sleep(300);
    const i2 = info(); const waits = i2.error?.code === 'gps_unavailable' && !GENERIC.test(i2.error?.message || '');
    nav.onLocation(FakeDate.now(), QC[0], QC[1], 0, 0, 10); await sleep(1500);
    return [okResolve && waits && near(dest && [dest.lat, dest.lon], P.wing), JSON.stringify({ state: r.i.state, sel: r.sel, err: i2.error, dest })]; },
  async () => { nav = freshNav(); const r = await share('Wing2x Korean Chicken', NaN, NaN);
    const waiting = /waiting for GPS/i.test(r.status) && !GENERIC.test(r.status);
    nav.onLocation(FakeDate.now(), QC[0], QC[1], 0, 0, 10); const t0 = RealDate.now(); while (!dest && RealDate.now() - t0 < 5000) await sleep(40);
    return [waiting && near(dest && [dest.lat, dest.lon], P.wing), JSON.stringify({ status: r.status, dest })]; });

// 2. reduced-accuracy (approximate) location: a chain without branch must not be decided by proximity
test('approximate location (5 km accuracy) + chain without branch -> needs_choice, not the "nearest" branch',
  async () => { const r = await submit('Jollibee', 14.668, 121.041, 5000); return [r.i.state === 'needs_choice' && (r.i.candidates || []).length >= 2, JSON.stringify({ state: r.i.state, n: (r.i.candidates || []).length })]; },
  async () => { const r = await share('Jollibee', 14.668, 121.041); return [!r.dest, `old API routed to one branch ${JSON.stringify(r.dest)} (flagged=${r.flagged}, choices=${r.choices})`]; });
test('approximate location: a uniquely named place gives the same result as a precise fix',
  async () => { const a = await submit('Wing2x Korean Chicken', QC[0], QC[1], 10); const b = await submit('Wing2x Korean Chicken', QC[0] + 0.02, QC[1] - 0.02, 5000);
    return [near(a.sel, P.wing) && near(b.sel, P.wing) && a.i.classification === b.i.classification, JSON.stringify([a.sel, b.sel, a.i.classification, b.i.classification])]; },
  async () => { const a = await share('Wing2x Korean Chicken'); const b = await share('Wing2x Korean Chicken', QC[0] + 0.02, QC[1] - 0.02); return [near(a.dest, P.wing) && near(b.dest, P.wing), JSON.stringify([a.dest, b.dest])]; });

// 3. location permission denied (no fix ever): the destination stays known, the error says why
test('location permission denied (NaN, never a fix): destination kept, error location_denied/gps_unavailable, not generic',
  async () => { nav = freshNav(); const r = await submit('Wing2x Korean Chicken', NaN, NaN, NaN); nav.confirmDestination && nav.confirmDestination(r.id, NaN, NaN);
    clock.skew += 31000; await sleep(400); const i2 = info();
    return [near(r.sel, P.wing) && ['location_denied', 'gps_unavailable'].includes(i2.error?.code) && (i2.candidates || []).length > 0, JSON.stringify({ state: i2.state, err: i2.error, n: (i2.candidates || []).length })]; },
  async () => { nav = freshNav(); const r = await share('Wing2x Korean Chicken', NaN, NaN); clock.skew += 31000; await sleep(400);
    const di = JSON.parse(nav.destinationInfo());
    return [!GENERIC.test(nav.status) && di.state !== 'none', `after 31 s without a fix: status "${nav.status}", destinationInfo ${JSON.stringify(di).slice(0, 120)} (destination dropped)`]; });

// 4. airplane mode: every request fails
test('airplane mode: a place in the offline pack still resolves',
  async () => { nav = freshNav(); nav.onLocation(FakeDate.now(), QC[0], QC[1], 0, 0, 10); resetNet(); net.photon = net.nominatim = net.valhalla = net.resolve = 'down';
    const r = await submit('Marugame Udon'); return [near(r.sel, P.udon), JSON.stringify({ state: r.i.state, sel: r.sel, err: r.i.error })]; },
  async () => { nav = freshNav(); resetNet(); net.photon = net.nominatim = net.valhalla = net.resolve = 'down'; const r = await share('Marugame Udon'); return [near(r.dest, P.udon), JSON.stringify(r)]; });
test('airplane mode: an online-only place -> network_unavailable (never "not found")',
  async () => { resetNet(); net.photon = net.nominatim = 'down'; const r = await submit('Kape Online');
    return [r.i.error?.code === 'network_unavailable' && r.i.state !== 'navigating', JSON.stringify({ state: r.i.state, err: r.i.error })]; },
  async () => { resetNet(); net.photon = net.nominatim = 'down'; const r = await share('Kape Online');
    return [!r.dest && /internet|connection|offline/i.test(r.status), `status "${r.status}"`]; });
// [lifecycle 2026-12-27] a bare short link that can't be opened asks the rider to type the place (GOOGLE_SHARE_REVIEW §5.5)
test('airplane mode: a short link only -> network_unavailable (retried), offers typing the place',
  async () => { resetNet(); net.resolve = net.photon = net.nominatim = 'down'; const r = await submit('https://maps.app.goo.gl/abc');
    return [r.i.error?.code === 'network_unavailable' && /type the place/i.test(r.i.error?.message || ''), JSON.stringify({ state: r.i.state, err: r.i.error })]; },
  async () => { resetNet(); net.resolve = net.photon = net.nominatim = 'down'; const r = await share('https://maps.app.goo.gl/abc'); return [!r.dest && /internet/i.test(r.status), `status "${r.status}"`]; });

// 5. slow internet
test('slow internet (3 s per answer): same destination as on a fast connection, within 13 s',
  async () => { resetNet(); const fast = await submit('Kape Online'); resetNet(); net.delay = { photon: 3000, nominatim: 3000, valhalla: 3000 }; const slow = await submit('Kape Online', QC[0], QC[1], 10, 'share', 20000);
    return [!!fast.sel && !!slow.sel && dist(fast.sel, slow.sel) < 30 && slow.ms < 13000, JSON.stringify({ fast: fast.sel, slow: slow.sel, ms: slow.ms })]; },
  async () => { resetNet(); const fast = await share('Kape Online'); resetNet(); net.delay = { photon: 3000, nominatim: 3000, valhalla: 3000 }; const slow = await share('Kape Online', QC[0], QC[1], 20000);
    return [!!fast.dest && !!slow.dest && dist(fast.dest, slow.dest) < 30 && slow.ms < 13000, JSON.stringify({ fast: fast.dest, slow: slow.dest, ms: slow.ms })]; });

// 6. one search server down
test('Nominatim down (HTTP 500): Photon still finds the online-only place',
  async () => { resetNet(); net.nominatim = '500'; const r = await submit('Kape Online'); return [near(r.sel, P.kape), JSON.stringify({ state: r.i.state, sel: r.sel })]; },
  async () => { resetNet(); net.nominatim = '500'; const r = await share('Kape Online'); return [near(r.dest, P.kape), JSON.stringify(r)]; });
test('Photon down (no connection): Nominatim still finds the online-only place',
  async () => { resetNet(); net.photon = 'down'; const r = await submit('Kape Online'); return [near(r.sel, P.kapeN), JSON.stringify({ state: r.i.state, sel: r.sel })]; },
  async () => { resetNet(); net.photon = 'down'; const r = await share('Kape Online'); return [near(r.dest, P.kapeN), JSON.stringify(r)]; });

// 7. timeouts; a network failure is not remembered as "not found"
test('search servers never answer: offline place within 6 s',
  async () => { resetNet(); net.photon = net.nominatim = 'hang'; const r = await submit('Marugame Udon'); return [near(r.sel, P.udon) && r.ms < 6000, JSON.stringify({ sel: r.sel, ms: r.ms })]; },
  async () => { resetNet(); net.photon = net.nominatim = 'hang'; const r = await share('Marugame Udon'); return [near(r.dest, P.udon) && r.ms < 6000, JSON.stringify(r)]; });
test('timeout on an online-only place -> network error (not not_found); retry after the network is back -> found',
  async () => { resetNet(); net.photon = net.nominatim = 'hang'; const a = await submit('Kape Online', QC[0], QC[1], 10, 'share', 20000); resetNet(); const b = await submit('Kape Online');
    return [a.i.error?.code === 'network_unavailable' && near(b.sel, P.kape, 80), JSON.stringify({ first: a.i.error, second: b.sel })]; },
  async () => { resetNet(); net.photon = net.nominatim = 'hang'; const a = await share('Kape Online', QC[0], QC[1], 20000); resetNet(); const b = await share('Kape Online');
    return [!a.dest && !/no place found|not found/i.test(a.status) && near(b.dest, P.kape, 80), JSON.stringify({ first: a.status, second: b.dest })]; });

// 8. repeated identical requests (answer order varies) -> identical result
test('same request twice, sources answering in opposite order -> same destination and classification',
  async () => { resetNet(); net.delay = { photon: 5, nominatim: 400, valhalla: 5 }; const a = await submit('Kape Online'); resetNet(); net.delay = { photon: 400, nominatim: 5, valhalla: 5 }; const b = await submit('Kape Online');
    return [!!a.sel && !!b.sel && dist(a.sel, b.sel) < 1 && a.i.classification === b.i.classification, JSON.stringify([a.sel, b.sel, a.i.classification, b.i.classification])]; },
  async () => { resetNet(); net.delay = { photon: 5, nominatim: 400, valhalla: 5 }; const a = await share('Kape Online'); resetNet(); net.delay = { photon: 400, nominatim: 5, valhalla: 5 }; const b = await share('Kape Online');
    return [!!a.dest && !!b.dest && dist(a.dest, b.dest) < 1 && a.flagged === b.flagged, JSON.stringify([a.dest, b.dest, a.flagged, b.flagged])]; });
test('the same reqId submitted twice is idempotent',
  async () => { resetNet(); const a = await submit('Marugame Udon'); nav.submitRequest(a.id, 'Marugame Udon', QC[0], QC[1], 10, 'share'); await sleep(800); const i2 = info();
    return [i2.reqId === a.id && i2.selected === a.i.selected && i2.state === a.i.state, JSON.stringify({ before: a.i.state, after: i2.state })]; },
  null);

// 9. rapid different requests: only the newest may set the destination
test('three different requests 30 ms apart -> the last one wins, earlier ones never route afterwards',
  async () => { resetNet(); net.delay = { photon: 300, nominatim: 300, valhalla: 5 }; valhallaCalls = [];
    nav.submitRequest('ra', 'Marugame Udon', QC[0], QC[1], 10, 'share'); await sleep(30); nav.submitRequest('rb', 'Kape Online', QC[0], QC[1], 10, 'share'); await sleep(30);
    nav.submitRequest('rc', 'Wing2x Korean Chicken', QC[0], QC[1], 10, 'share'); await sleep(3000); const i = info(); const sel = (i.candidates || []).find(c => c.id === i.selected);
    return [i.reqId === 'rc' && near(sel && [sel.lat, sel.lon], P.wing), JSON.stringify({ reqId: i.reqId, sel })]; },
  async () => { resetNet(); net.delay = { photon: 300, nominatim: 300, valhalla: 5 }; valhallaCalls = []; nav.stopNavigation(); const t0 = RealDate.now();
    nav.navigateShared('Marugame Udon', QC[0], QC[1], true); await sleep(30); nav.navigateShared('Kape Online', QC[0], QC[1], true); await sleep(30);
    nav.navigateShared('Wing2x Korean Chicken', QC[0], QC[1], true); await sleep(3000);
    const last = valhallaCalls[valhallaCalls.length - 1]; const stray = valhallaCalls.filter(v => !near([v.dest.lat, v.dest.lon], P.wing));
    return [!!last && near([last.dest.lat, last.dest.lon], P.wing) && stray.length === 0, JSON.stringify({ calls: valhallaCalls.map(v => [v.dest.lat, v.dest.lon, v.at - t0]) })]; });

// 10. an older request completing after a newer one
test('older slow request completes after the newer one -> newer stays',
  async () => { resetNet(); net.delay = { photon: 2500, nominatim: 2500, valhalla: 5 };
    nav.submitRequest('old1', 'Kape Online', QC[0], QC[1], 10, 'share'); await sleep(100); net.delay = { photon: 5, nominatim: 5, valhalla: 5 };
    nav.submitRequest('new1', 'Wing2x Korean Chicken', QC[0], QC[1], 10, 'share'); await sleep(4000); const i = info(); const sel = (i.candidates || []).find(c => c.id === i.selected);
    return [i.reqId === 'new1' && near(sel && [sel.lat, sel.lon], P.wing), JSON.stringify({ reqId: i.reqId, sel })]; },
  async () => { resetNet(); net.delay = { photon: 2500, nominatim: 2500, valhalla: 5 }; nav.stopNavigation(); dest = null;
    nav.navigateShared('Kape Online', QC[0], QC[1], true); await sleep(100); net.delay = { photon: 5, nominatim: 5, valhalla: 5 };
    nav.navigateShared('Wing2x Korean Chicken', QC[0], QC[1], true); await sleep(4000);
    return [near(dest && [dest.lat, dest.lon], P.wing), JSON.stringify(dest)]; });

// 11. share while a route is active
test('share while a route is active: new request shown; the active route is not silently replaced by an unconfirmed destination',
  async () => { resetNet(); const a = await submit('Wing2x Korean Chicken'); nav.confirmDestination(a.id, QC[0], QC[1]); await sleep(800);
    const before = info(); const b = await submit('Jollibee');   // ambiguous: must not replace the running route
    const lastRoute = valhallaCalls[valhallaCalls.length - 1];
    return [before.state === 'navigating' && b.i.reqId === b.id && b.i.state === 'needs_choice' && !!lastRoute && near([lastRoute.dest.lat, lastRoute.dest.lon], P.wing),
      JSON.stringify({ before: before.state, after: b.i.state, lastRoute: lastRoute && lastRoute.dest })]; },
  async () => { resetNet(); const a = await share('Wing2x Korean Chicken'); nav.command('start'); await sleep(500); const before = JSON.parse(nav.destinationInfo()).state;
    dest = null; logs = []; nav.navigateShared('Jollibee', QC[0], QC[1], true); const t0 = RealDate.now(); while (!dest && RealDate.now() - t0 < 5000) await sleep(40);
    return [before === 'navigating' && !dest, `active route state "${before}"; ambiguous share then routed to ${JSON.stringify(dest)} (replaces the running route without a choice)`]; });

// [confidence, wave 3] the 30 s wait for a fix ends: Home / Work and picked suggestions get gps_unavailable
test('30 s without a fix after a picked suggestion / Home: the request gets gps_unavailable (not stuck)',
  async () => { nav = freshNav(); resetNet(); nav.navigateToPlace('Wing2X Korean Chicken', P.wing[0], P.wing[1], NaN, NaN, false);
    await sleep(200); clock.skew += 31000; await sleep(400); const a = info();
    nav = freshNav(); nav.homeQuery = 'Wing2x Korean Chicken'; nav.command('home'); await sleep(300); clock.skew += 31000; await sleep(400); const b = info();
    return [a.error?.code === 'gps_unavailable' && b.error?.code === 'gps_unavailable' && b.state === 'error',
      JSON.stringify({ pick: [a.state, a.error], home: [b.state, b.error] })]; },
  null);
// [confidence, wave 3] a short link that opens but leads to no Maps place: missing_info (not retried); offline: network_unavailable
test('short link to a non-Maps page -> missing_info; network failure -> network_unavailable',
  async () => { resetNet(); net.resolve = 'notmaps'; const a = await submit('https://maps.app.goo.gl/abc');
    resetNet(); net.resolve = 'down'; const b = await submit('https://maps.app.goo.gl/abc');
    return [a.i.error?.code === 'missing_info' && b.i.error?.code === 'network_unavailable', JSON.stringify({ notMaps: a.i.error, offline: b.i.error })]; },
  null);

(async () => {
  console.log(`lifecycle test: ${NEW ? 'contract API (submitRequest)' : 'old API (navigateShared) - contract API not present'} — ${jsFile}`);
  for (const [name, nw, old] of T) {
    const fn = NEW ? nw : old; const api = NEW ? 'new' : 'old';
    if (process.env.ONLY && !name.includes(process.env.ONLY)) continue;
    if (!fn) { check(name, null, '', api); continue; }
    try { const [ok, detail] = await fn(); check(name, ok, detail, api); }
    catch (e) { check(name, false, 'threw: ' + (e && e.message), api); }
    if (process.env.V) for (const l of logs.filter(l => /nav:/.test(l))) console.log("      ", l.slice(0, 200));
  }
  clearInterval(ticker);
  const f = results.filter(r => r.result === 'FAIL').length, p = results.filter(r => r.result === 'PASS').length, na = results.filter(r => r.result === 'N/A').length;
  console.log(`\n${p} passed, ${f} failed, ${na} not applicable (${NEW ? 'contract' : 'old'} API)`);
  if (jsonOut) fs.writeFileSync(jsonOut, JSON.stringify({ api: NEW ? 'new' : 'old', date: new RealDate().toISOString(), passed: p, failed: f, na, results }, null, 1));
  process.exit(f ? 1 : 0);
})();
