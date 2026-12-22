// Share-link accuracy eval (real network): resolved public Google Maps share links -> navcore.js navigateShared ->
// destination, compared with Google's own pin (!3d!4d). The pin is used ONLY here, as the test oracle; the app never
// reads it. node tools/search/share_eval.js <repo> <placesPackDir> tools/search/share_links.tsv [url|text]   (V=1: logs)
const fs = require('fs'), vm = require('vm'), zlib = require('zlib'), path = require('path');
const [repo, packDir, linksFile, mode = 'url'] = process.argv.slice(2);
const files = { 'map-places-manifest.json': fs.readFileSync(path.join(packDir, 'places-manifest.json')), 'map-places.bin': fs.readFileSync(path.join(packDir, 'places.bin')) };
const links = fs.readFileSync(linksFile, 'utf8').split('\n').map(l => l.trim()).filter(l => l && !l.startsWith('#')).map(l => l.split('\t'));
let dest = null, logs = [];
const ctx = { console, Date, Math, JSON, encodeURIComponent, decodeURIComponent, setTimeout, performance };
ctx.globalThis = ctx;
ctx.NavHost = {
  submit() {}, submitTyped() {}, textWidth(s, z) { return s.length * z * 0.55 },
  log(s) { if (/nav:/.test(s)) logs.push(s) },
  fetch(u, cb) {
    if (u.includes('valhalla')) { const j = JSON.parse(decodeURIComponent(u.split('json=')[1] || '{}')); const l = j.locations || []; if (l.length) dest = l[l.length - 1]; cb(null, 0); return; }
    if (u.includes('overpass')) { cb(null, 0); return; }
    fetch(u, { headers: { 'User-Agent': 'WaypointNMAX/0.1 (personal navigation test)' } }).then(r => r.text().then(t => cb(t, r.status))).catch(() => cb(null, 0));
  },
  resolve(u, cb) { setTimeout(() => cb(u), 5) },
  fileSize(n) { return files[n] ? files[n].length : -1 }, deleteFile() { return true },
  readChunk(n, off, len, inflate) { const b = files[n].subarray(off, off + len); return (inflate ? zlib.inflateRawSync(b) : b).toString('utf8'); },
  download(u, n, cb) { cb(true, 0, 'offline test') }, getPref() { return null }, setPref() {},
};
vm.createContext(ctx);
vm.runInContext(fs.readFileSync(repo + '/phonejs/navcore.js', 'utf8'), ctx);
const n = new (vm.runInContext('navcore.app.pillion.nav.js.PhoneNav', ctx))();
n.load(fs.readFileSync(repo + '/phonejs/qc.roads.txt', 'utf8'), fs.readFileSync(repo + '/phonejs/qc.route.txt', 'utf8'));
setInterval(() => { try { n.frame(Date.now(), 480, 234); } catch (e) {} }, 200);   // request deadlines run from the frame loop, as on the phone
const R = 6371e3, rad = x => x * Math.PI / 180;
const dist = (a, b, c, d) => { const x = rad(d - b) * Math.cos(rad((a + c) / 2)), y = rad(c - a); return Math.sqrt(x * x + y * y) * R; };
(async () => {
  const c = { OK: 0, 'OK-flagged': 0, 'WRONG-flagged': 0, 'WRONG-silent': 0, NONE: 0, 'no-truth': 0 };
  for (const [label, url, riderLat, riderLon] of links) {
    const m = url.match(/!3d(-?[\d.]+)!4d(-?[\d.]+)/); const truth = m ? [+m[1], +m[2]] : null;
    const name = decodeURIComponent((url.match(/\/place\/([^/]+)/) || [, ''])[1].replace(/\+/g, ' '));
    dest = null; logs = [];
    const text = mode === 'text' ? `${name}\n${url}` : url;
    n.navigateShared(text, +(riderLat || 14.676), +(riderLon || 121.0437), true);
    for (let i = 0; i < 150 && !dest && !/no place|not found|failed|couldn|nothing to/i.test(n.status); i++) await new Promise(r => setTimeout(r, 200));
    const flagged = logs.some(l => /NOT SURE|words not in its name|APPROXIMATE|lookup failed/.test(l));
    let res, cat;
    if (!dest) { cat = 'NONE'; res = 'NONE  ' + n.status.slice(0, 60); }
    else if (!truth) { cat = 'no-truth'; res = 'NO-TRUTH' + (flagged ? ' flagged' : ''); }
    else {
      const d = dist(dest.lat, dest.lon, truth[0], truth[1]);
      if (d < 250) { cat = flagged ? 'OK-flagged' : 'OK'; res = `${cat} ${d.toFixed(0)} m`; }
      else { cat = flagged ? 'WRONG-flagged' : 'WRONG-silent'; res = `${cat} ${(d / 1000).toFixed(2)} km`; }
    }
    c[cat]++;
    console.log(res.padEnd(30), label.padEnd(18), name.slice(0, 44).padEnd(44), '|', (logs.filter(l => /share (found|APPROX)/.test(l)).pop() || '').replace('nav: share ', '').slice(0, 90));
    if (process.env.V && !res.startsWith('OK')) for (const l of logs.filter(l => /share|Photon|Nominatim/.test(l))) console.log('        ', l.slice(0, 190));
    n.stopNavigation();
    await new Promise(r => setTimeout(r, 1200));   // Nominatim 1 req/s
  }
  console.log('\n' + Object.entries(c).map(([k, v]) => `${k} ${v}`).join('  ') + `  (of ${links.length})`);
  process.exit(0);
})();
