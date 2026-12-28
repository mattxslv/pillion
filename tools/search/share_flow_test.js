// Deterministic share-flow test: the real phonejs/navcore.js (as the iPhone runs it), a small offline places
// pack and a FAKE network (no internet needed). Covers what a Google Maps share can meet: dropped pins,
// name-only links, no internet, a server that never answers, HTTP 500, the wrong branch, Unicode, two shares
// in a row, address-only fallback, malformed and unsupported links; and the destination contract
// (docs/DESTINATION_MODEL.md): chains without a branch, areas, disagreeing sources, network failures that are
// not "not found", newest request wins, identical inputs -> identical JSON, no GPS, upstream counting,
// confirmation / choice / manual pin, personal places.
//   node tools/search/share_flow_test.js [path/to/navcore.js]      exit code 1 when a case fails
const fs = require('fs'), vm = require('vm'), zlib = require('zlib'), path = require('path');
const root = path.join(__dirname, '..', '..');
const jsFile = process.argv[2] || path.join(root, 'phonejs', 'navcore.js');

// ---- small places pack (build_places.py format) ----
const minLat = 14.30, minLon = 120.85;
const L = (name, street, city, cat, conf, lat, lon) =>
  [name, street, city, cat, conf, Math.round((lat - minLat) * 1e5), Math.round((lon - minLon) * 1e5)].join('\t');
const PLACES = {
  wing: [14.65703, 121.03113], fpj: [14.67233, 121.08244], udon: [14.65646, 121.0307], turq: [14.55443, 121.02168],
  jbCong: [14.6640, 121.0410], jbVis: [14.6530, 121.0350], jbComm: [14.6950, 121.0870],
};
const text = ['#cities\tQuezon City\tMakati', '#cats\trestaurant\tmotorcycle dealer\tspa\tfast food restaurant',
  L('Wing2X Korean Chicken', 'North Road', 0, 0, 7, ...PLACES.wing),
  L('SEC Motosupply - FPJ Avenue', 'Roosevelt 237', 0, 1, 5, ...PLACES.fpj),
  L('Marugame Udon', 'G/F SM City North EDSA', 0, 0, 8, ...PLACES.udon),
  L('Turquesa Massage and SPA', '103 Perea', 1, 2, 6, ...PLACES.turq),
  L('Vikings The Alley UP Town Center', '2nd Level, Phase 2, U.P. Town Center', 0, 0, 9, 14.62717, 121.07397),   // Overture copy, 2.7 km off
  L('Jollibee', 'Congressional Avenue', 0, 3, 8, ...PLACES.jbCong),       // a chain: three branches
  L('Jollibee', 'Visayas Avenue', 0, 3, 8, ...PLACES.jbVis),
  L('Jollibee', 'Commonwealth Avenue', 0, 3, 8, ...PLACES.jbComm),
].join('\n') + '\n';
const bin = zlib.deflateRawSync(Buffer.from(text, 'latin1'));
const files = {
  'map-places-manifest.json': Buffer.from(JSON.stringify({ file: 'places.bin', size: bin.length, count: 8, release: 'test', bbox: [minLon, minLat, 121.3, 14.95] })),
  'map-places.bin': bin,
};

// ---- fake network ----
const net = { mode: 'ok', calls: [], delayMs: {}, finals: {}, resolved: [] };
const ANCHORS = { davao: { name: 'Davao City', type: 'city', lat: 7.07, lon: 125.61 }, cubao: { name: 'Cubao', type: 'suburb', lat: 14.6195, lon: 121.0537 } };
const STREETS = { 'congressional avenue': { name: 'Congressional Avenue', lat: 14.6672, lon: 121.0391 } };
// OpenStreetMap (Photon AND Nominatim serve the same objects): Vikings elsewhere than Overture's copy, Wing2x where
// Overture has it (two upstreams agree -> VERIFIED), Kanto only in OpenStreetMap (one upstream, two servers).
const OSM_POIS = {
  vikings: { name: 'Vikings UP Town Center', lat: 14.6514, lon: 121.0757, city: 'Quezon City', id: 101 },
  wing2x: { name: 'Wing2x Korean Chicken', lat: 14.6572, lon: 121.0310, city: 'Quezon City', id: 102 },
  kanto: { name: 'Kanto Freestyle Breakfast', lat: 14.6380, lon: 121.0300, city: 'Quezon City', id: 777 },
};
const qOf = u => decodeURIComponent((u.match(/[?&]q=([^&]*)/) || [, ''])[1]).toLowerCase();
function photonReply(u) {
  const q = qOf(u);
  const feats = [];
  if (u.includes('osm_tag=place')) {
    const a = ANCHORS[q];
    if (a) feats.push({ properties: { name: a.name, osm_key: 'place', osm_value: a.type }, geometry: { coordinates: [a.lon, a.lat] } });
  } else {
    for (const [k, p] of Object.entries(OSM_POIS)) if (q.includes(k))
      feats.push({ properties: { name: p.name, osm_key: 'amenity', osm_value: 'restaurant', city: p.city, osm_type: 'N', osm_id: p.id }, geometry: { coordinates: [p.lon, p.lat] } });
    for (const [k, s] of Object.entries(STREETS)) if (q.includes(k))
      feats.push({ properties: { name: s.name, osm_key: 'highway', osm_value: 'primary', city: 'Quezon City' }, geometry: { coordinates: [s.lon, s.lat] } });
  }
  return JSON.stringify({ features: feats });
}
function nominatimReply(u) {
  const q = qOf(u);
  const out = [];
  for (const [k, p] of Object.entries(OSM_POIS)) if (q.includes(k))
    out.push({ name: p.name, display_name: p.name + ', ' + p.city, lat: String(p.lat), lon: String(p.lon), category: 'amenity', type: 'restaurant',
      osm_type: 'node', osm_id: p.id, address: { city: p.city } });
  return JSON.stringify(out);
}
let dest = null, logs = [];
const ctx = { console, Date, Math, JSON, encodeURIComponent, decodeURIComponent };
ctx.globalThis = ctx;
ctx.NavHost = {
  submit() {}, submitTyped() {}, textWidth(s, z) { return s.length * z * 0.55; },
  log(s) { logs.push(s); },
  fetch(u, cb) {
    net.calls.push(u);
    if (u.includes('valhalla')) {
      const j = JSON.parse(decodeURIComponent(u.split('json=')[1] || '{}'));
      const l = j.locations || []; if (l.length) dest = l[l.length - 1];
      setTimeout(() => cb(null, 0), 1); return;
    }
    if (net.mode === 'down') { setTimeout(() => cb(null, 0), 5); return; }
    if (net.mode === 'hang') return;                                   // never answers
    if (net.mode === '500') { setTimeout(() => cb('oops', 500), 5); return; }
    const delay = Object.entries(net.delayMs).find(([k]) => decodeURIComponent(u).toLowerCase().includes(k))?.[1] || 5;
    const body = u.includes('photon') ? photonReply(u) : u.includes('nominatim') ? nominatimReply(u) : null;
    setTimeout(() => cb(body, body == null ? 0 : 200), delay);
  },
  resolve(u, cb) { net.resolved.push(u); setTimeout(() => cb(net.mode === 'down' ? null : (net.finals[u] ?? u)), 5); },
  fileSize(n) { return files[n] ? files[n].length : -1; }, deleteFile() { return true; },
  readChunk(n, off, len, inflate) { const b = files[n].subarray(off, off + len); return (inflate ? zlib.inflateRawSync(b) : b).toString('latin1'); },
  download(u, n, cb) { cb(true, 0, 'offline test'); }, getPref() { return null; }, setPref() {},
};
vm.createContext(ctx);
vm.runInContext(fs.readFileSync(jsFile, 'utf8'), ctx);
const nav = new (vm.runInContext('navcore.app.pillion.nav.js.PhoneNav', ctx))();
nav.load(fs.readFileSync(path.join(root, 'phonejs', 'qc.roads.txt'), 'utf8'), fs.readFileSync(path.join(root, 'phonejs', 'qc.route.txt'), 'utf8'));
// These cases check the whole pipeline down to the route; the app itself pins a confirmed share and waits for
// Directions (autoRouteShares false, covered by tools/phonejs/sharetest.js).
nav.autoRouteShares = true;
let ticker2 = null;
const ticker = setInterval(() => { try { nav.frame(Date.now(), 480, 234); } catch (e) {} }, 200);   // deadlines run from the frame loop

const QC = [14.676, 121.0437];
const R = 6371e3, rad = x => x * Math.PI / 180;
const dist = (a, b) => { const x = rad(b[1] - a[1]) * Math.cos(rad((a[0] + b[0]) / 2)), y = rad(b[0] - a[0]); return Math.sqrt(x * x + y * y) * R; };
const sleep = ms => new Promise(r => setTimeout(r, ms));
const info = () => JSON.parse(nav.destinationInfo());
const WAITING = ['needs_choice', 'needs_confirmation', 'unresolved', 'error', 'idle'];
// Until the request settled: waiting for the rider, failed, or confirmed and the route asked for.
async function settle(waitMs = 8000) {
  const t0 = Date.now();
  let i = info();
  while (Date.now() - t0 < waitMs) {
    i = info();
    if (WAITING.includes(i.state) && !(i.state === 'idle' && Date.now() - t0 < 300)) break;
    if ((i.state === 'confirmed' || i.state === 'navigating') && (dest || (i.error && i.error.code))) break;
    await sleep(50);
  }
  i = info();
  const sel = i.candidates.find(c => c.id === i.selected) || i.candidates[0];
  return { dest: dest && [dest.lat, dest.lon], found: sel ? [sel.lat, sel.lon] : null, info: i, state: i.state, status: nav.status, ms: Date.now() - t0 };
}
async function share(t, waitMs = 8000) {
  dest = null; logs = []; net.calls = [];
  nav.stopNavigation();                      // status "navigation stopped": the last case's message is gone
  nav.navigateShared(t, QC[0], QC[1], true);
  return settle(waitMs);
}
async function submit(id, t, lat = QC[0], lon = QC[1], waitMs = 8000) {
  dest = null; logs = []; net.calls = [];
  nav.submitRequest(id, t, lat, lon, 10, 'share');
  return settle(waitMs);
}
const results = [];
const brief = r => JSON.stringify({ state: r.state, dest: r.dest, found: r.found, error: r.info.error, cls: r.info.classification, kind: r.info.kind,
  reasons: (r.info.reasons || []).map(x => x.code), n: r.info.candidates.length, status: r.status, ms: r.ms });
function check(name, ok, detail) { results.push([ok, name, detail]); console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${ok ? '' : '  -- ' + detail}`); if (!ok) for (const l of logs.filter(l => /nav: share|Photon|Nominatim/.test(l))) console.log('        ', l.slice(0, 160)); }
const near = (d, p, m = 30) => !!d && dist(d, p) < m;
const codes = r => (r.info.reasons || []).map(x => x.code);

(async () => {
  let r;
  net.mode = 'ok';
  r = await share('Dropped pin\nhttps://www.google.com/maps/search/14.653100,+121.049000?entry=tts');
  check('dropped pin (/maps/search/lat,+lon) uses its coordinates, VERIFIED, routed', near(r.dest, [14.6531, 121.049], 5) && r.info.classification === 'VERIFIED' && r.info.kind === 'coordinate', brief(r));
  check('dropped pin: no name search sent', !net.calls.some(u => /photon|nominatim/.test(u)), net.calls.join(' '));

  // (2026-12-28) A Google place link with its position (!3d!4d, as maps.app.goo.gl links resolve): exactly there.
  net.calls = [];
  net.finals['https://maps.app.goo.gl/X'] = 'https://www.google.com/maps/place/SEC+Motosupply+Fairview/@14.7286414,121.0566222,17z/data=!4m6!3m5!1s0x3397b10063729d59:0x43f1044a2a182af7!8m2!3d14.7285886!4d121.0565417!16s%2Fg%2F11w2r1j2pg';
  r = await share('SEC Motosupply Fairview\nhttps://maps.app.goo.gl/X');
  check('Google place link with !3d!4d -> exactly Google\'s position, kind coordinate, confirmed, no name search',
    near(r.found, [14.7285886, 121.0565417], 2) && r.info.kind === 'coordinate' && r.state === 'confirmed' && !net.calls.some(u => /photon|nominatim/.test(u)), brief(r));
  check('... named after the shared place', /SEC Motosupply Fairview/.test(JSON.stringify(r.info)), JSON.stringify(r.info).slice(0, 200));

  // (2026-12-28) Links WITH Google's place position (!3d!4d) go straight to it (exact pin, tested below); these
  // links have none, so they test the open-data name search that remains for such links.
  net.finals['https://maps.app.goo.gl/V'] = 'https://www.google.com/maps/place/Vikings,+The+Alley+U.P.+Town/@14.65,121.07,17z';
  net.finals['https://maps.app.goo.gl/W'] = 'https://www.google.com/maps/place/Wing2x+Korean+Chicken/@14.6572,121.0281,17z';
  net.finals['https://maps.app.goo.gl/J'] = 'https://www.google.com/maps/place/Jollibee/@14.66,121.04,17z';
  r = await share('https://maps.app.goo.gl/W');
  check('name-only Google link (no place position) -> open-data place; Overture + OSM agree -> VERIFIED, routed',
    near(r.found, PLACES.wing, 50) && near(r.dest, PLACES.wing, 50) && r.info.classification === 'VERIFIED' && r.info.confidence.independentSources === 2, brief(r));

  net.finals['https://maps.app.goo.gl/D'] = 'https://www.google.com/maps/place/SEC+Motosupply+Davao/@7.05,125.6,17z';
  r = await share('https://maps.app.goo.gl/D');
  check('other-town branch (Davao) is NOT replaced by the QC branch (not_found)', !r.dest && !r.found && /davao/i.test(r.status) && r.info.error?.code === 'not_found', brief(r));
  r = await share('SEC Motosupply Davao\nhttps://maps.app.goo.gl/D');
  check('same, shared with the name line (the bare brand must not be tried after the town was rejected)', !r.dest && !r.found && /davao/i.test(r.status), brief(r));

  r = await share('https://www.google.com/maps?q=Turquesa+Massage+and+SPA,+100+Perea,+Makati,+1229+Metro+Manila,+%E3%83%95%E3%82%A3%E3%83%AA%E3%83%94%E3%83%B3&ftid=0x1:0x2');
  check('Unicode (Japanese) in the link -> place found (one source: needs confirmation, not routed)', near(r.found, PLACES.turq) && r.state === 'needs_confirmation' && !r.dest, brief(r));

  // Two shares in a row; the first one's search is slow. The second must win.
  net.delayMs = { marugame: 2500 };
  net.finals['https://maps.app.goo.gl/U'] = 'https://www.google.com/maps/place/Marugame+Udon/@14.65,121.03,17z';
  dest = null; logs = [];
  nav.navigateShared('https://maps.app.goo.gl/U', QC[0], QC[1], true);
  await sleep(100);
  nav.navigateShared('Wing2x Korean Chicken\nhttps://maps.app.goo.gl/W', QC[0], QC[1], true);
  await sleep(4000);
  r = await settle(100);
  check('two shares in a row: the newer one wins (slow older result dropped)', near(r.found, PLACES.wing, 50) && (!r.dest || near(r.dest, PLACES.wing, 50)) && /wing2x/i.test(r.info.query.name), brief(r));
  // Same with the contract API: an older reqId's late answer never overwrites the newer one.
  dest = null; logs = [];
  nav.submitRequest('old-1', 'Marugame Udon', QC[0], QC[1], 10, 'share');
  await sleep(100);
  nav.submitRequest('new-1', 'Wing2x Korean Chicken', QC[0], QC[1], 10, 'share');
  await sleep(4000);
  r = await settle(100);
  check('submitRequest: slow older request finishing after the newer one -> the newer wins', r.info.reqId === 'new-1' && near(r.found, PLACES.wing, 50) &&
    logs.some(l => /dropped/.test(l)), brief(r));
  net.delayMs = {};

  r = await share('Lola Nena Eatery\nCongressional Avenue, Quezon City');
  check('place not in any data -> approximate street, needs confirmation (approximate_address), not routed',
    near(r.found, [14.6672, 121.0391], 50) && logs.some(l => /APPROXIMATE/.test(l)) && r.state === 'needs_confirmation' && codes(r).includes('approximate_address') && !r.dest, brief(r));

  r = await share('https://maps.app.goo.gl/');
  check('malformed link -> clear message (missing_info)', !r.dest && /no place|couldn.t/i.test(r.status) && r.info.error?.code === 'missing_info', brief(r));
  r = await share('https://www.google.com/maps/reviews/data=!4m8!14m7!1m6!2m5!1sCi9DQUlR');
  check('review-page link -> clear message', !r.dest && /no place/i.test(r.status), brief(r));

  // ---- chains, areas, disagreeing sources ----
  r = await share('https://maps.app.goo.gl/J');
  const jd = r.info.candidates.map(c => c.distanceKm);
  check('chain name without a branch -> needs_choice with every branch, nearest first, NO route',
    r.state === 'needs_choice' && r.info.candidates.length === 3 && !r.dest && r.info.selected == null && r.info.error?.code === 'ambiguous' &&
    codes(r)[0] === 'branch_conflict' && jd.every((d, i) => i === 0 || d >= jd[i - 1]) && /check destination on iphone/i.test(r.status), brief(r));
  check('dash cannot start a route while the rider must choose', /check destination/i.test(nav.command('start')) && !dest, nav.status);
  r = await share('Jollibee\nVisayas Avenue, Quezon City');
  check('chain + street naming the branch -> that branch only (an address alone: branch medium, confirm)',
    r.info.candidates.length === 1 && near(r.found, PLACES.jbVis) && r.info.confidence.branch >= 0.6 && r.info.classification === 'NEEDS_CONFIRMATION', brief(r));

  r = await share('Cubao, Quezon City, Metro Manila');
  check('area -> kind area, NEEDS_CONFIRMATION (area_result, admin_centroid), never routed as exact',
    r.info.kind === 'area' && r.info.classification === 'NEEDS_CONFIRMATION' && r.state === 'needs_confirmation' && codes(r).includes('area_result') &&
    codes(r).includes('admin_centroid') && !r.dest, brief(r));

  // (Before the no-connection cases: a server that failed is skipped for 30 s within one request, by design.)
  r = await share('Vikings, The Alley U.P. Town\nhttps://maps.app.goo.gl/V');
  const vk = r.info;
  check('two sources disagree on the spot -> both candidates, position_conflict, needs_choice, not routed',
    r.state === 'needs_choice' && vk.candidates.length >= 2 && codes(r).includes('position_conflict') && vk.candidates.every(c => c.alternatives.length >= 1) &&
    !r.dest && JSON.parse(nav.shareChoices || '{}').places?.length >= 2, brief(r) + ' ' + (nav.shareChoices || '').slice(0, 80));
  // The rider picks one, then confirms: only now the route is asked for, to the chosen candidate.
  const pick = vk.candidates[1];
  nav.chooseCandidate(vk.reqId, pick.id);
  let i2 = info();
  check('chooseCandidate -> needs_confirmation with that candidate selected, still no route', i2.state === 'needs_confirmation' && i2.selected === pick.id && !dest && !!i2.arrival?.type, JSON.stringify(i2).slice(0, 200));
  nav.confirmDestination(vk.reqId, QC[0], QC[1]);
  await sleep(100);
  check('confirmDestination -> routed to the chosen candidate', near(dest && [dest.lat, dest.lon], [pick.lat, pick.lon], 5) && ['confirmed', 'navigating'].includes(info().state), JSON.stringify(dest));
  dest = null;
  nav.setManualPin(vk.reqId, 14.64, 121.07);
  i2 = info();
  check('setManualPin after confirming -> the rider pin is the destination, re-routed (stays confirmed, arrival manual)',
    i2.selected === 'pin' && i2.kind === 'personal' && i2.arrival?.type === 'manual' && i2.state === 'confirmed' && near(dest && [dest.lat, dest.lon], [14.64, 121.07], 5),
    JSON.stringify(i2).slice(0, 200) + ' ' + JSON.stringify(dest));
  nav.cancelDestination(vk.reqId);
  check('cancelDestination -> idle', info().state === 'idle', nav.destinationInfo().slice(0, 120));

  // Same OSM object from Photon and Nominatim: ONE upstream.
  r = await submit('kanto-1', 'Kanto Freestyle Breakfast');
  check('Photon + Nominatim with the same OSM id -> one candidate, independentSources 1 (single_source)',
    r.info.candidates.length === 1 && r.info.candidates[0].sources.length === 2 && r.info.confidence.independentSources === 1 && codes(r).includes('single_source') && !r.dest, brief(r));

  // Identical inputs twice -> identical JSON (apart from reqId), whichever network answer comes first.
  net.delayMs = { photon: 400 };
  const a1 = (await submit('det-1', 'Vikings, The Alley U.P. Town')).info;
  net.delayMs = { nominatim: 400 };
  const a2 = (await submit('det-2', 'Vikings, The Alley U.P. Town')).info;
  net.delayMs = {};
  delete a1.reqId; delete a2.reqId;
  check('identical inputs twice (network answers in the opposite order) -> identical JSON', JSON.stringify(a1) === JSON.stringify(a2) && a1.candidates.length >= 2,
    JSON.stringify(a1).slice(0, 150) + ' VS ' + JSON.stringify(a2).slice(0, 150));
  const b1 = (await submit('det-3', 'Jollibee')).info; const b2 = (await submit('det-4', 'Jollibee')).info;
  delete b1.reqId; delete b2.reqId;
  check('identical chain inputs twice -> identical JSON', JSON.stringify(b1) === JSON.stringify(b2), '');
  r = await submit('det-4', 'Jollibee');
  check('same reqId again -> ignored (idempotent)', logs.some(l => /already/.test(l)), logs.slice(-3).join(' | '));

  // Network down: network_unavailable (never not_found); the retry works once the network is back.
  net.mode = 'down';
  r = await submit('net-1', 'Kanto Freestyle Breakfast');
  check('network down -> error network_unavailable, not not_found', r.state === 'error' && r.info.error?.code === 'network_unavailable', brief(r));
  net.mode = 'ok';
  r = await submit('net-1', 'Kanto Freestyle Breakfast');
  check('retry (same reqId) once the network is back -> found', near(r.found, [14.6380, 121.0300]) && r.info.error == null, brief(r));

  // [lifecycle 2026-12-27] Only Google short links go over the network (GOOGLE_SHARE_REVIEW §5.1); logs carry no coordinates.
  net.resolved = [];
  await share('Jollibee\nhttps://www.google.com/maps/place/Jollibee/@14.66,121.04,17z/data=!8m2!3d14.664!4d121.041');
  await share('Jollibee\nhttps://maps.apple.com/?q=Jollibee&ll=14.664,121.041');
  check('full Google / Apple Maps URLs are parsed locally, never resolved', net.resolved.length === 0, net.resolved.join(' '));
  net.resolved = [];
  await share('https://maps.app.goo.gl/W');
  check('a short link is resolved once', net.resolved.length === 1 && net.resolved[0] === 'https://maps.app.goo.gl/W', net.resolved.join(' '));
  check('resolved link logged without coordinates', !logs.some(l => /shared link ->.*(14\.65|121\.03|!3d|!4d)/.test(l)),
    logs.filter(l => /shared link/.test(l)).join(' | '));

  net.mode = 'down';
  r = await share('Wing2x Korean Chicken\nhttps://maps.app.goo.gl/W');
  check('no internet, name in share text -> offline place, needs confirmation (single source)', near(r.found, PLACES.wing) && r.state === 'needs_confirmation' && !r.dest, brief(r));
  r = await share('https://maps.app.goo.gl/W');
  // [lifecycle 2026-12-27] link only + short link not opened -> missing_info "type the place" (GOOGLE_SHARE_REVIEW §5.5)
  check('no internet, link only -> clear message, network_unavailable (retried; or type the place)', !r.found && /couldn.t open the shared link/i.test(r.status) && /type the place/i.test(r.status) && r.info.error?.code === 'network_unavailable', brief(r));

  net.mode = 'hang';
  r = await share('Wing2x Korean Chicken\nhttps://maps.app.goo.gl/W', 20000);
  check('search servers never answer -> offline place within 6 s', near(r.found, PLACES.wing) && r.ms < 6000, brief(r));

  net.mode = '500';
  r = await share('Wing2x Korean Chicken\nhttps://maps.app.goo.gl/W');
  check('HTTP 500 from search servers -> offline place', near(r.found, PLACES.wing), brief(r));

  // No connection: the town word can't be looked up, but "Davao" is a known place: the QC branch is not used.
  net.mode = 'down';
  r = await share('SEC Motosupply Davao');
  check('no connection, other-town branch -> not offered, network_unavailable', !r.dest && !r.found && /couldn.t check|davao/i.test(r.status) && r.info.error?.code === 'network_unavailable', brief(r));
  r = await share('Marugame Udon - Udon and Tempura');
  check('no connection, descriptive extra words after " - " -> place still found (its name matches; not verified offline)', near(r.found, PLACES.udon) && r.info.classification !== 'VERIFIED', brief(r));

  net.mode = 'ok';
  r = await share('Check out Wing2x Korean Chicken on Google Maps\nhttps://maps.app.goo.gl/W');
  check('share-sheet wording ("Check out X on Google Maps") stripped -> VERIFIED', near(r.found, PLACES.wing, 50) && r.info.classification === 'VERIFIED', brief(r));
  r = await share('Wing2x Korean Chicken · Google Maps\nhttps://maps.app.goo.gl/W?g_st=com.google.maps.preview.copy');
  check('"X · Google Maps" and g_st query stripped (no unmatched words)', near(r.found, PLACES.wing, 50) && !codes(r).includes('unmatched_words'), brief(r));

  // ---- wave 3 (review fixes) ----
  // #2 / #9: a VERIFIED destination's route choice is on the dash; moving the pin clears it (Go can't start the old one).
  r = await share('https://maps.app.goo.gl/W');
  const w = r.info;
  check('(setup) VERIFIED share -> route choice on the dash', w.classification === 'VERIFIED' && !!dest, brief(r));
  nav.chooseCandidate(w.reqId, w.selected);
  check('#9 chooseCandidate on the already selected candidate -> no change', info().state === w.state && info().selected === w.selected && JSON.stringify(info().arrival) === JSON.stringify(w.arrival), nav.destinationInfo().slice(0, 160));
  dest = null;
  nav.setManualPin(w.reqId, 14.66, 121.04);
  const pinned = info();
  nav.command('start');
  check('#2 setManualPin on an unconfirmed VERIFIED request -> needs_confirmation, old route choice gone (Start does nothing, no route)',
    pinned.state === 'needs_confirmation' && pinned.route == null && !dest, JSON.stringify(pinned).slice(0, 160));
  nav.cancelDestination(w.reqId);

  // #7: a Google business link (?q=lat,lon with ftid) is not a dropped pin: its coordinates are ignored.
  r = await share('Wing2x Korean Chicken\nhttps://maps.google.com/?q=14.6001,121.0002&ftid=0x3397b7:0x1234');
  check('#7 (2026-12-28) ?q=lat,lon + ftid with a name -> Google\'s position used', near(r.found, [14.6001, 121.0002], 2) && r.info.kind === 'coordinate', brief(r));
  r = await share('https://maps.google.com/?q=14.6001,121.0002&ftid=0x3397b7:0x1234');
  check('#7 (2026-12-28) ?q=lat,lon + ftid without a name -> Google\'s position used', near(r.found, [14.6001, 121.0002], 2) && r.info.kind === 'coordinate', brief(r));
  r = await share('https://www.google.com/maps/place/14.6001,121.0002/data=!4m2!3m1!1s0x3397b7:0x1234');
  check('#7 (2026-12-28) /maps/place/<lat,lon> with a !1s0x place id -> that position', near(r.found, [14.6001, 121.0002], 2) && r.info.kind === 'coordinate', brief(r));
  r = await share('https://www.google.com/maps?q=14.6531,121.049');
  check('#7 a genuine ?q=lat,lon pin (no ftid / cid) still works', near(r.dest, [14.6531, 121.049], 5) && r.info.kind === 'coordinate', brief(r));

  // #5: coordinates in links are never logged.
  r = await share('https://www.google.com/maps/place/14.6567,121.0302/@14.6,121.0,17z');
  r = await share('https://www.google.com/maps/search/14.6567,+121.0302');
  r = await share('https://maps.google.com/?q=loc:14.6567%2C121.0302&ftid=0x1:0x2');
  check('#5 no coordinate pair from a link in the log', !logs.concat().some(l => /shared link|searching/.test(l) && /14\.65|121\.03/.test(l)),
    logs.filter(l => /shared link|searching/.test(l)).join(' | ').slice(0, 300));

  // #1: a saved place whose alias is a chain name does not take over a share of that chain.
  nav.setPersonalPlaces(JSON.stringify([{ id: 'pj', name: 'Jollibee Commonwealth', aliases: ['Jollibee'], lat: PLACES.jbComm[0], lon: PLACES.jbComm[1], address: 'Commonwealth Avenue' }]));
  r = await submit('pj-1', 'Jollibee\nCongressional Avenue, Quezon City');
  check('#1 chain alias of a saved place -> no personal VERIFIED take-over', r.info.kind !== 'personal' || r.info.classification !== 'VERIFIED', brief(r));
  r = await submit('pj-2', 'Jollibee');
  check('#1 bare chain with a saved branch -> still a choice (the saved branch only offered)', r.state === 'needs_choice', brief(r));
  nav.setPersonalPlaces(JSON.stringify([{ id: 'pt', name: 'Tito Boy Garage', lat: 14.66, lon: 121.05, address: 'Commonwealth Avenue' }]));
  r = await submit('pt-1', 'Tito Boy Garage\nCongressional Avenue, Quezon City');
  check('#1 saved place name but the share gives another street -> not taken as the saved place (VERIFIED)', !(r.info.kind === 'personal' && r.info.classification === 'VERIFIED'), brief(r));
  nav.setPersonalPlaces('[]');

  // #11: background keep-alive frames (1 s apart, not streaming) do not lower the dash map detail.
  clearInterval(ticker);
  nav.setStreaming(false);
  const d0 = nav.mapDetail; let t = Date.now();
  for (let k = 0; k < 60; k++) { t += 1000; try { nav.frame(t, 480, 234); } catch (e) {} }
  check('#11 frames while not streaming (1 s apart) keep the map detail', nav.mapDetail === d0, `detail ${d0} -> ${nav.mapDetail}`);
  nav.setStreaming(true);
  ticker2 = setInterval(() => { try { nav.frame(Date.now(), 480, 234); } catch (e) {} }, 200);

  // ---- wave 4 (QA accuracy defects) ----
  // two places in one share: never verified
  r = await submit('tp-1', 'Wing2x Korean Chicken\nMarugame Udon');
  check('two places on two lines -> not VERIFIED, reason names the other place', r.info.classification !== 'VERIFIED' && !r.dest &&
    JSON.stringify(r.info.reasons).includes('Marugame'), brief(r));
  r = await submit('tp-2', 'Meet at Wing2x Korean Chicken or Marugame Udon');
  check('"X or Y" -> not VERIFIED', r.info.classification !== 'VERIFIED' && !r.dest, brief(r));
  r = await submit('tp-3', 'Jollibee\nVisayas Avenue, Quezon City');
  check('a chain + its location line is NOT two places', !JSON.stringify(r.info.reasons).includes('also names'), brief(r));
  // junk inputs: no place to search
  for (const [k, t] of [['j1', 'Check out this place on Google Maps'], ['j2', 'https://example.com/foo?q=1'], ['j3', '\u{1F44D}\u{1F44D}']]) {
    r = await submit(k, t);
    check(`junk input ${JSON.stringify(t)} -> missing_info, no candidates`, r.info.error?.code === 'missing_info' && r.info.candidates.length === 0, brief(r));
  }
  // the candidate SET does not depend on where the rider is (only the order)
  const setOf = i => i.candidates.map(c => c.lat.toFixed(5) + ',' + c.lon.toFixed(5)).sort().join(';');
  const s1 = (await submit('pi-1', 'Jollibee', QC[0], QC[1])).info, s2 = (await submit('pi-2', 'Jollibee', 7.07, 125.61)).info, s3 = (await submit('pi-3', 'Jollibee', NaN, NaN)).info;
  check('same chain request from QC / Davao / no GPS -> the same candidate set', setOf(s1) === setOf(s2) && setOf(s2) === setOf(s3) && s1.candidates.length >= 3,
    [setOf(s1), setOf(s2), setOf(s3)].join(' | '));

  // Personal verified places: a name / alias match wins, no network needed.
  check('setPersonalPlaces', nav.setPersonalPlaces(JSON.stringify([{ id: 'p1', name: 'Tito Boy Garage', aliases: ['bahay ni tito'], lat: 14.66, lon: 121.05,
    arrival: { lat: 14.6601, lon: 121.0502 }, verifiedAt: '2026-12-01' }])) === 1 && JSON.parse(nav.personalPlaces()).length === 1, nav.personalPlaces());
  r = await submit('pp-1', 'bahay ni tito');
  check('personal place by alias -> VERIFIED, kind personal, routed to its arrival point, no search sent',
    r.info.classification === 'VERIFIED' && r.info.kind === 'personal' && r.info.personal?.id === 'p1' && near(r.dest, [14.6601, 121.0502], 5) &&
    !net.calls.some(u => /photon|nominatim/.test(u)), brief(r));

  // No GPS at all (keep last: it sends a real fix): the search still resolves; gps_unavailable only for routing.
  r = await submit('nogps-1', 'Wing2x Korean Chicken', NaN, NaN);
  check('no GPS -> still resolves (distance null), VERIFIED waits with gps_unavailable, no route yet',
    near(r.found, PLACES.wing, 50) && r.info.candidates[0].distanceKm == null && r.info.error?.code === 'gps_unavailable' && r.state === 'confirmed' && !r.dest, brief(r));
  nav.onLocation(Date.now(), QC[0], QC[1], 0, -1, 10);
  await sleep(100);
  check('the first fix then routes it (error cleared)', near(dest && [dest.lat, dest.lon], PLACES.wing, 50) && info().error?.code !== 'gps_unavailable', JSON.stringify(dest) + nav.destinationInfo().slice(0, 100));

  clearInterval(ticker); clearInterval(ticker2);
  const failed = results.filter(x => !x[0]).length;
  console.log(`\n${results.length - failed} passed, ${failed} failed`);
  process.exit(failed ? 1 : 0);
})();
