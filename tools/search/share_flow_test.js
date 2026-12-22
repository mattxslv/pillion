// Deterministic share-flow test: the real phonejs/navcore.js (as the iPhone runs it), a small offline places
// pack and a FAKE network (no internet needed). Covers what a Google Maps share can meet: dropped pins,
// name-only links, no internet, a server that never answers, HTTP 500, the wrong branch, Unicode, two shares
// in a row, address-only fallback, malformed and unsupported links.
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
};
const text = ['#cities\tQuezon City\tMakati', '#cats\trestaurant\tmotorcycle dealer\tspa',
  L('Wing2X Korean Chicken', 'North Road', 0, 0, 7, ...PLACES.wing),
  L('SEC Motosupply - FPJ Avenue', 'Roosevelt 237', 0, 1, 5, ...PLACES.fpj),
  L('Marugame Udon', 'G/F SM City North EDSA', 0, 0, 8, ...PLACES.udon),
  L('Turquesa Massage and SPA', '103 Perea', 1, 2, 6, ...PLACES.turq),
  L('Vikings The Alley UP Town Center', '2nd Level, Phase 2, U.P. Town Center', 0, 0, 9, 14.62717, 121.07397),   // Overture copy, 2.7 km off
].join('\n') + '\n';
const bin = zlib.deflateRawSync(Buffer.from(text, 'latin1'));
const files = {
  'map-places-manifest.json': Buffer.from(JSON.stringify({ file: 'places.bin', size: bin.length, count: 4, release: 'test', bbox: [minLon, minLat, 121.3, 14.95] })),
  'map-places.bin': bin,
};

// ---- fake network ----
const net = { mode: 'ok', calls: [], delayMs: {}, finals: {} };
const ANCHORS = { davao: { name: 'Davao City', type: 'city', lat: 7.07, lon: 125.61 } };
const STREETS = { 'congressional avenue': { name: 'Congressional Avenue', lat: 14.6672, lon: 121.0391 } };
// OpenStreetMap has the same brand somewhere else (the Overture copy is misplaced): must come back "not sure".
const OSM_POIS = { vikings: { name: 'Vikings UP Town Center', lat: 14.6514, lon: 121.0757, city: 'Quezon City' } };
function photonReply(u) {
  const q = decodeURIComponent((u.match(/[?&]q=([^&]*)/) || [, ''])[1]).toLowerCase();
  const feats = [];
  if (u.includes('osm_tag=place')) {
    const a = ANCHORS[q];
    if (a) feats.push({ properties: { name: a.name, osm_key: 'place', osm_value: a.type }, geometry: { coordinates: [a.lon, a.lat] } });
  } else {
    for (const [k, p] of Object.entries(OSM_POIS)) if (q.includes(k))
      feats.push({ properties: { name: p.name, osm_key: 'amenity', osm_value: 'restaurant', city: p.city }, geometry: { coordinates: [p.lon, p.lat] } });
    for (const [k, s] of Object.entries(STREETS)) if (q.includes(k))
    feats.push({ properties: { name: s.name, osm_key: 'highway', osm_value: 'primary', city: 'Quezon City' }, geometry: { coordinates: [s.lon, s.lat] } });
  }
  return JSON.stringify({ features: feats });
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
    const body = u.includes('photon') ? photonReply(u) : u.includes('nominatim') ? '[]' : null;
    setTimeout(() => cb(body, body == null ? 0 : 200), delay);
  },
  resolve(u, cb) { setTimeout(() => cb(net.mode === 'down' ? null : (net.finals[u] ?? u)), 5); },
  fileSize(n) { return files[n] ? files[n].length : -1; }, deleteFile() { return true; },
  readChunk(n, off, len, inflate) { const b = files[n].subarray(off, off + len); return (inflate ? zlib.inflateRawSync(b) : b).toString('latin1'); },
  download(u, n, cb) { cb(true, 0, 'offline test'); }, getPref() { return null; }, setPref() {},
};
vm.createContext(ctx);
vm.runInContext(fs.readFileSync(jsFile, 'utf8'), ctx);
const nav = new (vm.runInContext('navcore.app.pillion.nav.js.PhoneNav', ctx))();
nav.load(fs.readFileSync(path.join(root, 'phonejs', 'qc.roads.txt'), 'utf8'), fs.readFileSync(path.join(root, 'phonejs', 'qc.route.txt'), 'utf8'));
const ticker = setInterval(() => { try { nav.frame(Date.now(), 480, 234); } catch (e) {} }, 200);   // deadlines run from the frame loop

const QC = [14.676, 121.0437];
const R = 6371e3, rad = x => x * Math.PI / 180;
const dist = (a, b) => { const x = rad(b[1] - a[1]) * Math.cos(rad((a[0] + b[0]) / 2)), y = rad(b[0] - a[0]); return Math.sqrt(x * x + y * y) * R; };
const sleep = ms => new Promise(r => setTimeout(r, ms));
async function share(t, waitMs = 6000) {
  dest = null; logs = []; net.calls = [];
  nav.stopNavigation();                      // status "navigation stopped": the last case's message is gone
  nav.navigateShared(t, QC[0], QC[1], true);
  const t0 = Date.now();
  while (Date.now() - t0 < waitMs && !dest && !/couldn|no place|nothing to|not found/i.test(nav.status)) await sleep(50);
  return { dest: dest && [dest.lat, dest.lon], status: nav.status, ms: Date.now() - t0 };
}
const results = [];
function check(name, ok, detail) { results.push([ok, name, detail]); console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${ok ? '' : '  -- ' + detail}`); if (!ok) for (const l of logs.filter(l => /nav: share|Photon|Nominatim/.test(l))) console.log('        ', l.slice(0, 160)); }
const near = (d, p, m = 30) => !!d && dist(d, p) < m;

(async () => {
  let r;
  net.mode = 'ok';
  r = await share('Dropped pin\nhttps://www.google.com/maps/search/14.653100,+121.049000?entry=tts');
  check('dropped pin (/maps/search/lat,+lon) uses its coordinates', near(r.dest, [14.6531, 121.049], 5), JSON.stringify(r));
  check('dropped pin: no name search sent', !net.calls.some(u => /photon|nominatim/.test(u)), net.calls.join(' '));

  net.finals['https://maps.app.goo.gl/V'] = 'https://www.google.com/maps/place/Vikings,+The+Alley+U.P.+Town/@14.65,121.07,17z/data=!8m2!3d14.6514177!4d121.075687';
  net.finals['https://maps.app.goo.gl/W'] = 'https://www.google.com/maps/place/Wing2x+Korean+Chicken/@14.6572,121.0281,17z/data=!3m1!4b1!8m2!3d14.657232!4d121.0307554';
  r = await share('https://maps.app.goo.gl/W');
  check('name-only Google link -> offline pack place (not Google coordinates)', near(r.dest, PLACES.wing), JSON.stringify(r));

  net.mode = 'ok';
  net.finals['https://maps.app.goo.gl/D'] = 'https://www.google.com/maps/place/SEC+Motosupply+Davao/@7.05,125.6,17z/data=!8m2!3d7.0596!4d125.6054';
  r = await share('https://maps.app.goo.gl/D');
  check('other-town branch (Davao) is NOT replaced by the QC branch', !r.dest && /davao/i.test(r.status), JSON.stringify(r));
  r = await share('SEC Motosupply Davao\nhttps://maps.app.goo.gl/D');
  check('same, shared with the name line (the bare brand must not be tried after the town was rejected)', !r.dest && /davao/i.test(r.status), JSON.stringify(r));

  r = await share('https://www.google.com/maps?q=Turquesa+Massage+and+SPA,+100+Perea,+Makati,+1229+Metro+Manila,+%E3%83%95%E3%82%A3%E3%83%AA%E3%83%94%E3%83%B3&ftid=0x1:0x2');
  check('Unicode (Japanese) in the link -> place found', near(r.dest, PLACES.turq), JSON.stringify(r));

  // Two shares in a row; the first one's search is slow. The second must win.
  net.delayMs = { marugame: 2500 };
  net.finals['https://maps.app.goo.gl/U'] = 'https://www.google.com/maps/place/Marugame+Udon/@14.65,121.03,17z';
  dest = null; logs = [];
  nav.navigateShared('https://maps.app.goo.gl/U', QC[0], QC[1], true);
  await sleep(100);
  nav.navigateShared('Wing2x Korean Chicken\nhttps://maps.app.goo.gl/W', QC[0], QC[1], true);
  await sleep(4000);
  check('two shares in a row: the newer one wins (slow older result dropped)', near(dest && [dest.lat, dest.lon], PLACES.wing), JSON.stringify(dest));
  net.delayMs = {};

  r = await share('Lola Nena Eatery\nCongressional Avenue, Quezon City');
  check('place not in any data -> marked approximate address, not a random shop',
    near(r.dest, [14.6672, 121.0391], 50) && logs.some(l => /APPROXIMATE/.test(l)), JSON.stringify(r));

  r = await share('https://maps.app.goo.gl/');
  check('malformed link -> clear message', !r.dest && /no place|couldn.t/i.test(r.status), JSON.stringify(r));
  r = await share('https://www.google.com/maps/reviews/data=!4m8!14m7!1m6!2m5!1sCi9DQUlR');
  check('review-page link -> clear message', !r.dest && /no place/i.test(r.status), JSON.stringify(r));

  // (Before the no-connection cases: a server that failed is skipped for 30 s, by design.)
  net.mode = 'ok';
  r = await share('Vikings, The Alley U.P. Town\nhttps://maps.app.goo.gl/V');
  check('two sources disagree on the spot -> routed but marked NOT SURE (did-you-mean list)',
    !!r.dest && logs.some(l => /NOT SURE/.test(l)) && JSON.parse(nav.shareChoices || '{}').places?.length >= 2, JSON.stringify(r) + ' ' + (nav.shareChoices || '').slice(0, 80));

  net.mode = 'down';
  r = await share('Wing2x Korean Chicken\nhttps://maps.app.goo.gl/W');
  check('no internet, name in share text -> offline place', near(r.dest, PLACES.wing), JSON.stringify(r));
  r = await share('https://maps.app.goo.gl/W');
  check('no internet, link only -> clear message', !r.dest && /couldn.t open that link/i.test(r.status), JSON.stringify(r));

  net.mode = 'hang';
  r = await share('Wing2x Korean Chicken\nhttps://maps.app.goo.gl/W', 20000);
  check('search servers never answer -> offline place within 6 s', near(r.dest, PLACES.wing) && r.ms < 6000, JSON.stringify(r));

  net.mode = '500';
  r = await share('Wing2x Korean Chicken\nhttps://maps.app.goo.gl/W');
  check('HTTP 500 from search servers -> offline place', near(r.dest, PLACES.wing), JSON.stringify(r));

  // No connection: the town word can't be looked up, but "Davao" is a known place: the QC branch is not used.
  net.mode = 'down';
  r = await share('SEC Motosupply Davao');
  check('no connection, other-town branch -> not routed to the QC branch', !r.dest && /couldn.t check|no place|davao/i.test(r.status), JSON.stringify(r));
  r = await share('Marugame Udon - Udon and Tempura');
  check('no connection, descriptive extra word -> place still found', near(r.dest, PLACES.udon), JSON.stringify(r));

  net.mode = 'ok';
  r = await share('Check out Wing2x Korean Chicken on Google Maps\nhttps://maps.app.goo.gl/W');
  check('share-sheet wording ("Check out X on Google Maps") stripped', near(r.dest, PLACES.wing), JSON.stringify(r));
  r = await share('Wing2x Korean Chicken · Google Maps\nhttps://maps.app.goo.gl/W?g_st=com.google.maps.preview.copy');
  check('"X · Google Maps" and g_st query stripped', near(r.dest, PLACES.wing), JSON.stringify(r));

  clearInterval(ticker);
  const failed = results.filter(x => !x[0]).length;
  console.log(`\n${results.length - failed} passed, ${failed} failed`);
  process.exit(failed ? 1 : 0);
})();
