// Offline geocoding check + benchmark on a REAL format-3 places pack (with the admin pack), through the real navcore.js
// as the phone runs it (NavHost.readChunk over the pack folder; no network).
//
//   node [--expose-gc] tools/places/geocode_check.js <navcore.js> <pack folder>
//
// Checks (exit code 1 when one fails): nationwide search does not depend on the rider's position (Davao / Cebu malls
// found from Quezon City and with no GPS fix), admin point-in-polygon on positions taken from the pack itself, admin
// name lookup with duplicate names, address parsing with the admin pack. Then prints timings: init, nationwide query
// latency (median / p90 over the queries below plus a deterministic sample of pack names), locate() latency, memory.
const fs = require('fs'), vm = require('vm'), zlib = require('zlib'), path = require('path');
const [jsFile, pack] = process.argv.slice(2);
if (!jsFile || !pack) { console.log('usage: node tools/places/geocode_check.js <navcore.js> <pack folder>'); process.exit(2); }
const gc = global.gc || (() => {});
const cache = {};
const file = n => { n = String(n).replace(/^map-/, ''); if (!(n in cache)) { const f = path.join(pack, n); cache[n] = fs.existsSync(f) ? fs.readFileSync(f) : null; } return cache[n]; };
const stats = { reads: 0, inflated: 0 };
const ctx = { console, Date, Math, JSON, encodeURIComponent, decodeURIComponent, setTimeout, performance };
ctx.globalThis = ctx;
ctx.NavHost = {
  submit() {}, submitTyped() {}, textWidth(s, z) { return s.length * z * 0.55 }, log() {},
  fetch(u, cb) { setTimeout(() => cb(null, 0), 1) }, resolve(u, cb) { setTimeout(() => cb(null), 1) },
  fileSize(n) { const b = file(n); return b ? b.length : -1 }, deleteFile() { return true },
  readChunk(n, off, len, inflate) { stats.reads++; const b = file(n).subarray(off, off + len); const o = inflate ? zlib.inflateRawSync(b) : b; stats.inflated += o.length; return o.toString('utf8'); },
  download(u, n, cb) { cb(true, 0, 'offline test') }, getPref() { return null }, setPref() {},
};
gc(); const heap0 = process.memoryUsage().heapUsed;
vm.createContext(ctx);
vm.runInContext(fs.readFileSync(jsFile, 'utf8'), ctx);
const nav = new (vm.runInContext('navcore.app.pillion.nav.js.PhoneNav', ctx))();
const G = vm.runInContext('navcore.app.pillion.nav.js.OfflineGeo', ctx);
let t = performance.now();
const ready = JSON.parse(G.ready());
const tInit = performance.now() - t;
if (!ready.nameIndex) { console.log('FAIL: no nationwide index in this pack (format 3 needed)'); process.exit(1); }
let fails = 0;
const ok = (cond, what) => { console.log(`${cond ? 'PASS' : 'FAIL'}  ${what}`); if (!cond) fails++; };
const QC = [14.676, 121.0437];
const cityAt = (la, lo) => { const l = JSON.parse(G.locate(la, lo)); return l && l.city ? l.city.name : null; };
const sugg = (q, la, lo) => JSON.parse(nav.suggest(q, la, lo));

// 1. Nationwide search, whatever the rider's position.
for (const [q, city] of [['SM Lanang Davao', 'Davao City'], ['SM Seaside Cebu', 'Cebu City'], ['Abreeza Mall', 'Davao City'], ['Robinsons Place Iloilo', 'Iloilo City'], ['SM City General Santos', 'General Santos City']]) {
  for (const [label, la, lo] of [['rider in QC', ...QC], ['no GPS fix', NaN, NaN]]) {
    const r = sugg(q, la, lo);
    const where = r.map(x => cityAt(x.lat, x.lon));
    if (ready.admin) ok(where.slice(0, 8).includes(city), `"${q}" (${label}): a result in ${city} in the top 8 (top: ${r[0] ? r[0].name + ' in ' + where[0] : '-'})`);
    else ok(r.length > 0, `"${q}" (${label}): ${r.length} results`);
  }
}
// 2. Admin point-in-polygon at positions of places from the pack itself.
if (ready.admin) {
  for (const [q, near, city] of [['TriNoma', QC, 'Quezon City'], ['SM Lanang Premier', [7.07, 125.61], 'Davao City'], ['Ayala Center Cebu', [10.31, 123.9], 'Cebu City'], ['SM City Dasmariñas', [14.3, 120.95], 'City of Dasmariñas']]) {
    const top = JSON.parse(G.searchNationwide(q, near[0], near[1], 3, false))[0];
    ok(top && cityAt(top.lat, top.lon) === city, `locate(${q} @ ${top ? top.lat.toFixed(4) + ',' + top.lon.toFixed(4) : '-'}) = ${top ? cityAt(top.lat, top.lon) : '-'} (want ${city})`);
  }
  const f = (n, c) => JSON.parse(G.findAdmin(n, c));
  ok(f('San Jose', '').length >= 5, `find("San Jose"): ${f('San Jose', '').length} areas (towns + barangays)`);
  ok(f('San Jose', 'Batangas')[0].chain.includes('Batangas'), 'find("San Jose" | Batangas) -> the Batangas town first');
  ok(f('QC', '')[0].name === 'Quezon City', 'find("QC") = Quezon City');
  ok(/Dasmari/.test(f('Dasma', '')[0].name), 'find("Dasma") = City of Dasmariñas');
  ok(f('Cubao', '')[0].levelName === 'district', 'find("Cubao") is an informal district, not an admin unit');
  const ups = new Set(); for (const q of ['jollibee', 'starbucks', 'mercury drug', 'SM City', '7-eleven', 'petron']) for (const r of JSON.parse(G.searchNationwide(q, NaN, NaN, 40, false))) ups.add(r.upstream);
  ok(ups.has('meta') && !ups.has(''), `upstream dataset exposed on places: ${[...ups].join(', ')}`);
  const p = JSON.parse(G.parseAddress('Tandang Sora Ave, Pasong Tamo, Quezon City, 1107 Metro Manila'));
  ok(p.barangay === 'Pasong Tamo' && p.city === 'Quezon City' && p.zip === '1107', `parseAddress with the admin pack: barangay=${p.barangay} city=${p.city} zip=${p.zip}`);
}

// 3. Timings.
const man = JSON.parse(file('places-manifest.json').toString());
const sample = [];
for (const tl of (man.tiles3 || man.tiles)) {
  if (!tl.blocks) continue;
  const lens = tl.blocks.split(',').map(x => parseInt(x, 36)); const buf = file(tl.file);
  let off = lens[0];
  for (let b = 1; b < lens.length; b++) {
    const lines = zlib.inflateRawSync(buf.subarray(off, off + lens[b])).toString('utf8').split('\n'); off += lens[b];
    for (let i = 0; i < lines.length; i++) { const id = tl.first + (b - 1) * man.lpb + i; if (lines[i] && id % 7919 === 13) sample.push(lines[i].split('\t')[0]); }
  }
}
const queries = ['SM Lanang Davao', 'Abreeza Mall', 'Ayala Center Cebu', 'SM Seaside Cebu', 'IT Park Cebu', 'Robinsons Place Iloilo', 'SM City Bacolod',
  'Limketkai Center CDO', 'Centrio Mall', 'KCC Mall de Zamboanga', 'SM City General Santos', 'Gaisano Mall Tagum', 'Vigan Cathedral', 'Burnham Park Baguio',
  'SM City Baguio', 'Puerto Princesa airport', 'Jollibee Dumaguete', 'Mercury Drug Tacloban', 'Ayala Malls Legazpi', 'SM City Naga', 'jollibee', 'mercury drug',
  '7-eleven', 'petron', 'shell', 'puregold', 'hardware', 'dental clinic', 'sta. lucia mall'].concat(sample.slice(0, 100));
function lat(label, fn, list) {
  const r0 = stats.reads, i0 = stats.inflated, times = [];
  for (const q of list) { const s = performance.now(); fn(q); times.push(performance.now() - s); }
  times.sort((a, b) => a - b); const p = f => times[Math.min(times.length - 1, Math.floor(times.length * f))].toFixed(1);
  console.log(`${label}: ${list.length} calls, median ${p(.5)} ms, p90 ${p(.9)} ms, max ${p(1)} ms; ${((stats.inflated - i0) / list.length / 1e3).toFixed(0)} kB inflated per call`);
}
console.log(`\ninit (index directory + admin table) ${tInit.toFixed(0)} ms`);
lat('nationwide name search (cold), rider QC', q => G.searchNationwide(q, QC[0], QC[1], 8, false), queries);
lat('nationwide name search (warm), rider QC', q => G.searchNationwide(q, QC[0], QC[1], 8, false), queries);
lat('nationwide name search, no GPS fix', q => G.searchNationwide(q, NaN, NaN, 8, false), queries);
if (ready.admin) {
  const pts = []; for (let i = 0; i < 500; i++) pts.push([5.5 + (i * 7919 % 1000) / 1000 * 13, 117.5 + (i * 104729 % 1000) / 1000 * 8.5]);
  const mm = []; for (let i = 0; i < 300; i++) mm.push([14.40 + (i * 7919 % 1000) / 1000 * 0.35, 120.95 + (i * 104729 % 1000) / 1000 * 0.15]);
  lat('locate(), 300 points in Metro Manila', ([a, b]) => G.locate(a, b), mm);
  lat('locate(), 500 points across the country box', ([a, b]) => G.locate(a, b), pts);
}
gc(); console.log(`heap +${((process.memoryUsage().heapUsed - heap0) / 1e6).toFixed(1)} MB after all of the above (includes the tiles suggest() loaded around QC, index and admin caches)`);
console.log(`\n${fails ? fails + ' check(s) FAILED' : 'all checks passed'}`);
process.exit(fails ? 1 : 0);
