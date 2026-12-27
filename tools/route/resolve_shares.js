// Resolves the benchmark share links (tools/search/share_links.tsv) through the real navcore.js + real
// Nominatim / Photon + the offline places pack, exactly like share_eval.js, but STOPS at the route request
// (no Valhalla call) and records the destination the app chose. Output feeds tools/route/arrival_eval.js.
// Google's pin (!3d!4d) is kept only as the oracle field `truth`; it is never an input.
//   node tools/route/resolve_shares.js <repo> <placesPackDir> tools/search/share_links.tsv out.json
const fs = require('fs'), vm = require('vm'), zlib = require('zlib'), path = require('path');
const [repo, packDir, linksFile, outFile] = process.argv.slice(2);
const files = new Proxy({}, { get(_, n) { const f = path.join(packDir, String(n).replace(/^map-/, '')); return fs.existsSync(f) ? fs.readFileSync(f) : undefined; } });
const links = fs.readFileSync(linksFile, 'utf8').split('\n').map(l => l.trim()).filter(l => l && !l.startsWith('#')).map(l => l.split('\t'));
const RIDER = (process.env.RIDER || '14.676,121.0437').split(',').map(Number);
let dest = null, logs = [];
const ctx = { console, Date, Math, JSON, encodeURIComponent, decodeURIComponent, setTimeout, performance };
ctx.globalThis = ctx;
ctx.NavHost = {
  submit() {}, submitTyped() {}, textWidth(s, z) { return s.length * z * 0.55 },
  log(s) { if (/nav:/.test(s)) logs.push(s) },
  fetch(u, cb) {
    if (u.includes('overpass')) { cb(null, 0); return; }
    if (u.includes('valhalla')) {
      if (!u.includes('osrm')) { const j = JSON.parse(decodeURIComponent(u.split('json=')[1] || '{}')); const l = j.locations || []; if (l.length) dest = l[l.length - 1]; }
      cb(null, 0); return;
    }
    fetch(u, { headers: { 'User-Agent': 'WaypointNMAX/0.1 (personal navigation test)' } })
      .then(r => r.text().then(t => cb(t, r.status))).catch(() => cb(null, 0));
  },
  resolve(u, cb) { setTimeout(() => cb(u), 5) },
  fileSize(n) { const b = files[n]; return b ? b.length : -1 }, deleteFile() { return true },
  readChunk(n, off, len, inflate) { const b = files[n].subarray(off, off + len); return (inflate ? zlib.inflateRawSync(b) : b).toString('utf8'); },
  download(u, n, cb) { cb(true, 0, 'offline test') }, getPref() { return null }, setPref() {},
};
vm.createContext(ctx);
vm.runInContext(fs.readFileSync(repo + '/phonejs/navcore.js', 'utf8'), ctx);
const n = new (vm.runInContext('navcore.app.pillion.nav.js.PhoneNav', ctx))();
n.load(fs.readFileSync(repo + '/phonejs/qc.roads.txt', 'utf8'), fs.readFileSync(repo + '/phonejs/qc.route.txt', 'utf8'));
setInterval(() => { try { n.frame(Date.now(), 480, 234); } catch (e) {} }, 200);
const sleep = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  const rows = [];
  for (const [label, url, riderLat, riderLon] of links) {
    const m = url.match(/!3d(-?[\d.]+)!4d(-?[\d.]+)/); const truth = m ? [+m[1], +m[2]] : null;
    const name = decodeURIComponent((url.match(/\/place\/([^/]+)/) || [, ''])[1].replace(/\+/g, ' '));
    dest = null; logs = [];
    n.stopNavigation();
    const t0 = Date.now();
    n.navigateShared(url, +(riderLat || RIDER[0]), +(riderLon || RIDER[1]), true);
    while (Date.now() - t0 < 40000 && !dest && !/no place|not found|failed|couldn|nothing to|took too long/i.test(n.status)) await sleep(50);
    const found = (logs.filter(l => /share (found|APPROX)/.test(l)).pop() || '').replace('nav: share ', '');
    rows.push({ label, name, truth, dest: dest && [dest.lat, dest.lon], found });
    console.log(dest ? 'dest' : 'none', label, name.slice(0, 40), '|', found.slice(0, 70));
    await sleep(1200);
  }
  fs.writeFileSync(outFile, JSON.stringify(rows, null, 1));
  process.exit(0);
})();
