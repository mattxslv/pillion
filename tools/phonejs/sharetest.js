// Share tests: what Google Maps on the iPhone shares -> where Waypoint puts the pin, through phonejs/navcore.js,
// offline (the short link, Google's answer and the place search are stand-ins). Usage: node tools/phonejs/sharetest.js
const fs = require('fs'), path = require('path'), vm = require('vm');
const dir = process.argv[2] || path.join(__dirname, '..', '..', 'phonejs');

function app({ key, resolveTo, google, geocode, noFix }) {
  const prefs = new Map(key ? [['googleKey', key]] : []), posts = [], logs = [], geos = [];
  const later = f => setTimeout(f, 0);
  const ctx = { NavHost: {
    submit() {}, submitTyped() {}, textWidth: (s, z) => s.length * z * 0.55,
    log(s) { logs.push(s); },
    fetch(url, cb) { if (url.includes('/geocode/json') && geocode) { geos.push(url); later(() => geocode(cb)); } else later(() => cb(null, 0)); },   // no open-data search (offline)
    post(url, body, headers, cb) { posts.push({ url, body: JSON.parse(body), headers: JSON.parse(headers) }); later(() => google(cb, posts.at(-1))); },
    resolve(url, cb) { later(() => cb(Array.isArray(resolveTo) ? resolveTo.shift() : resolveTo)); },
    getPref: k => prefs.has(k) ? prefs.get(k) : null, setPref: (k, v) => prefs.set(k, v),
    fileSize: () => -1, deleteFile: () => false, readChunk: () => null, download: (u, n, cb) => later(() => cb(true, 0, 'offline')),
  }, console, Date, Math, setTimeout, clearTimeout };
  ctx.globalThis = ctx; vm.createContext(ctx);
  vm.runInContext(fs.readFileSync(path.join(dir, 'navcore.js'), 'utf8'), ctx);
  const nav = new ctx.navcore.app.pillion.nav.js.PhoneNav();
  nav.load(fs.readFileSync(path.join(dir, 'qc.roads.txt'), 'utf8'), fs.readFileSync(path.join(dir, 'qc.route.txt'), 'utf8'));
  if (!noFix) nav.onLocation(Date.now(), 14.6760, 121.0437, 0, -1, 10, -1);          // rider near Quezon Memorial Circle
  return { nav, posts, logs, geos };
}
const settle = async (nav, n = 40) => { for (let i = 0; i < n; i++) { await new Promise(r => setTimeout(r, 5)); nav.frame(Date.now(), 480, 234); } };
const info = nav => JSON.parse(nav.destinationInfo() || '{}');
const googleAt = (lat, lon) => (cb) => cb(JSON.stringify({ routes: [{ legs: [{ endLocation: { latLng: { latitude: lat, longitude: lon } } }] }] }), 200);
const near = (a, b, m) => a != null && b != null && Math.hypot((a[0] - b[0]) * 110574, (a[1] - b[1]) * 107550) <= m;
const pos = i => { const cs = i.candidates || []; const c = cs.find(x => x.id === i.selected) || cs[0]; return c ? [c.lat, c.lon] : null; };

const geoAt = (lat, lon, types = ['establishment', 'point_of_interest']) => cb => cb(JSON.stringify({ status: 'OK', results: [{ types, geometry: { location: { lat, lng: lon } } }] }), 200);
const ETON = [14.64363, 121.03718], CHICKEYS = [14.63218, 121.03528], PABLO = [14.44205, 121.01102];
const tests = [
  { name: 'Address-only share with Geocoding on: Google\'s exact pin, no Routes request',
    share: 'https://maps.app.goo.gl/pablo1',
    opts: { key: 'test-key', resolveTo: 'https://maps.google.com?q=73+Pablo+Roman,+Executive+Village,+Las+Pi%C3%B1as,+1740+Metro+Manila&ftid=0x1:0x2&entry=gps',
      google: googleAt(14.4425, 121.0115), geocode: geoAt(...PABLO, ['street_address']) },
    check: (i, a) => [
      ['state confirmed', i.state === 'confirmed', i.state],
      ['pin within 5 m of Google\'s geocode', near(pos(i), PABLO, 5), JSON.stringify(pos(i))],
      ['one geocoding request with the address', a.geos.length === 1 && decodeURIComponent(a.geos[0]).includes('73 Pablo Roman'), a.geos[0]],
      ['no Routes request', a.posts.length === 0, a.posts.length],
    ] },
  { name: 'Cold start from the share (no GPS fix yet): still Google\'s pin, not "Not found"',
    share: 'Eton Centris\nhttps://maps.app.goo.gl/eton7', submit: true,
    opts: { key: 'test-key', noFix: true, resolveTo: 'https://maps.google.com/?q=Eton+Centris,+EDSA,+Diliman,+Quezon+City&ftid=0x1:0x2&entry=gps',
      google: googleAt(...ETON), geocode: geoAt(...ETON) },
    check: (i, a) => [
      ['state confirmed', i.state === 'confirmed', i.state + ' ' + JSON.stringify(i.error)],
      ['pin within 5 m of Google\'s geocode', near(pos(i), ETON, 5), JSON.stringify(pos(i))],
      ['one geocoding request', a.geos.length === 1, a.geos.length],
    ] },
  { name: 'Route shared with 2 stops; the link 404s at first (ride 2026-12-30): retried, and Directions keeps both stops',
    share: 'https://maps.app.goo.gl/tanay1', submit: true, settle: 600, after: a => { const i = info(a.nav), c = (i.candidates || [])[0]; if (c) a.nav.navigateToPlace(c.name, c.lat, c.lon, 14.6760, 121.0437, false); },
    opts: { key: 'test-key', resolveTo: ['', 'https://maps.google.com/?daddr=Pico+de+Pino+Cafe+and+Restaurant,+Brgy.+Cuyambay,+Marikina-Infanta+Hwy,+Tanay,+Rizal+to:BNK+Cafe+%26+Resto+-+Budbod+ni+Nanay+Kaling,+Marikina-Infanta+Hwy,+Tanay,+Rizal+to:Natividad,+H9C9+W42,+Marikina-Infanta+Hwy,+Tanay,+Rizal'],
      google: googleAt(14.5736, 121.3686),
      geocode: (() => { const pts = [[14.6105, 121.2602], [14.5951, 121.3002], [14.57364, 121.36864]]; return cb => geoAt(...pts.shift())(cb); })() },
    check: (i, a) => { const st = JSON.parse(a.nav.stopsInfo() || '[]'); return [
      ['link tried again after the 404', a.logs.some(l => /short link not ready yet/.test(l)), a.logs.filter(l => /short|link/.test(l)).join(' | ')],
      ['both stops kept for the route', st.length === 2, JSON.stringify(st)],
      ['stop names from the share', st[0] && /Pico de Pino/.test(st[0].name) && st[1] && /BNK/.test(st[1].name), JSON.stringify(st.map(x => x.name))],
    ]; } },
  { name: 'Geocoding not enabled for the key: Routes road spot instead',
    share: 'Eton Centris\nhttps://maps.app.goo.gl/eton9',
    opts: { key: 'test-key', resolveTo: 'https://maps.google.com/?q=Eton+Centris,+EDSA,+Quezon+City&ftid=0x1:0x2', google: googleAt(...ETON),
      geocode: cb => cb('{"status":"REQUEST_DENIED","error_message":"This API project is not authorized to use this API."}', 200) },
    check: (i, a) => [['pin from Routes', near(pos(i), ETON, 5), JSON.stringify(pos(i))], ['one Routes request', a.posts.length === 1, a.posts.length]] },
  { name: 'Geocoding gives only a town centre: not used as the pin (Routes instead)',
    share: 'Eton Centris\nhttps://maps.app.goo.gl/eton8',
    opts: { key: 'test-key', resolveTo: 'https://maps.google.com/?q=Eton+Centris,+Quezon+City&ftid=0x1:0x2', google: googleAt(...ETON),
      geocode: geoAt(14.676, 121.0437, ['locality', 'political']) },
    check: (i, a) => [['pin from Routes, not the town centre', near(pos(i), ETON, 5), JSON.stringify(pos(i))]] },
  { name: 'Eton Centris share (link has no position): pin on Google\'s spot, no "Which one?"',
    share: 'Eton Centris\nhttps://maps.app.goo.gl/eton123',
    opts: { key: 'test-key', resolveTo: 'https://maps.google.com/?q=Eton+Centris,+EDSA,+Diliman,+Quezon+City&ftid=0x3397b7c1:0x1234&entry=gps', google: googleAt(...ETON) },
    check: (i, a) => [
      ['state confirmed', i.state === 'confirmed', i.state],
      ['pin within 5 m of Google\'s', near(pos(i), ETON, 5), JSON.stringify(pos(i))],
      ['one Google request (no route request: the app waits for Directions)', a.posts.length === 1, a.posts.length],
      ['asked Google for the link text', (a.posts[0]?.body?.destination?.address || '').includes('Eton Centris'), a.posts[0]?.body?.destination?.address],
      ['cheapest tier (DRIVE, no traffic)', a.posts[0]?.body?.travelMode === 'DRIVE' && a.posts[0]?.body?.routingPreference === 'TRAFFIC_UNAWARE', a.posts[0]?.body?.travelMode],
      ['only the end point asked for', a.posts[0]?.headers?.['X-Goog-FieldMask'] === 'routes.legs.endLocation', a.posts[0]?.headers?.['X-Goog-FieldMask']],
      ['named "Eton Centris"', (i.label || i.displayName || '').includes('Eton'), i.label || i.displayName],
    ] },
  { name: 'Chickey\'s share: pin on Google\'s spot',
    share: "Chickey's\nhttps://maps.app.goo.gl/ch1",
    opts: { key: 'test-key', resolveTo: "https://maps.google.com/?q=Chickey's,+Sct.+Rallos+51,+Quezon+City&ftid=0x1:0x2", google: googleAt(...CHICKEYS) },
    check: (i, a) => [['state confirmed', i.state === 'confirmed', i.state], ['pin within 5 m of Google\'s', near(pos(i), CHICKEYS, 5), JSON.stringify(pos(i))]] },
  { name: 'Link WITH a position (!3d!4d): used directly, no Google request',
    share: 'Eton Centris\nhttps://maps.app.goo.gl/eton2',
    opts: { key: 'test-key', resolveTo: 'https://www.google.com/maps/place/Eton+Centris/@14.64,121.03,17z/data=!3m1!4b1!4m6!3m5!1s0x1:0x2!8m2!3d14.64363!4d121.03718', google: googleAt(0, 0) },
    check: (i, a) => [['state confirmed', i.state === 'confirmed', i.state], ['pin from the link', near(pos(i), ETON, 5), JSON.stringify(pos(i))], ['no Google request', a.posts.length === 0, a.posts.length]] },
  { name: 'No Google key: no Google request (open-data search as before)',
    share: 'Eton Centris\nhttps://maps.app.goo.gl/eton3',
    opts: { key: null, resolveTo: 'https://maps.google.com/?q=Eton+Centris,+Quezon+City&ftid=0x1:0x2', google: googleAt(0, 0) },
    check: (i, a) => [['no Google request', a.posts.length === 0, a.posts.length], ['not pinned on a made-up spot', i.state !== 'confirmed' || !near(pos(i), [0, 0], 1000), i.state]] },
  { name: 'Google fails (HTTP 403): falls back to the open-data search, no crash',
    share: 'Eton Centris\nhttps://maps.app.goo.gl/eton4',
    opts: { key: 'bad-key', resolveTo: 'https://maps.google.com/?q=Eton+Centris,+Quezon+City&ftid=0x1:0x2', google: cb => cb('{"error":{"status":"PERMISSION_DENIED"}}', 403) },
    check: (i, a) => [['one Google request', a.posts.length === 1, a.posts.length], ['fell back (log)', a.logs.some(l => l.includes('Google lookup failed')), ''], ['not confirmed on a wrong spot', i.state !== 'confirmed', i.state]] },
  { name: 'Google answer 400 km away: ignored',
    share: 'Eton Centris\nhttps://maps.app.goo.gl/eton5',
    opts: { key: 'test-key', resolveTo: 'https://maps.google.com/?q=Eton+Centris&ftid=0x1:0x2', google: googleAt(10.3, 123.9) },
    check: (i, a) => [['not pinned in Cebu', !(i.state === 'confirmed' && near(pos(i), [10.3, 123.9], 1000)), JSON.stringify(pos(i))]] },
];

(async () => {
  let failed = 0, total = 0;
  for (const t of tests) {
    const a = app(t.opts);
    if (t.submit) a.nav.submitRequest('r1', t.share, NaN, NaN, NaN, 'url');   // what the app does (no fix: NaN)
    else a.nav.navigateShared(t.share, 14.6760, 121.0437, false);
    await settle(a.nav, t.settle);
    if (t.after) { t.after(a); await settle(a.nav); }
    const i = info(a.nav);
    console.log('\n' + t.name);
    for (const [n, ok, v] of t.check(i, a)) { total++; if (!ok) failed++; console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${n}${ok ? '' : `  (got: ${v})`}`); }
    if (t.check(i, a).some(c => !c[1])) console.log('  log: ' + a.logs.filter(l => /share|Google|nav: /.test(l)).slice(-8).join(' | '));
  }
  console.log(`\n${total - failed}/${total} share checks passed`);
  process.exit(failed ? 1 : 0);
})();
