// Share benchmark (real network): resolved public Google Maps share links -> the real navcore.js
// (navigateShared, as the iPhone runs it) -> destination -> Valhalla route. Compared with Google's own pin
// (!3d!4d in the link), which is used ONLY here as the test oracle; the app never reads it.
//
//   node tools/search/share_eval.js <repo> <placesPackDir> tools/search/share_links.tsv [url|text] [out.json]
//     url  : only the link is shared            text : "Name\n<link>" as the Google Maps app shares it
//     V=1  : print the resolver's log for every case that is not OK
//     RIDER=lat,lon : the rider's position (default Congressional / Visayas, Quezon City)
//
// Per case: verdict, distance to Google's pin, latency, route length and how far Valhalla had to snap the
// destination to a road. Verdicts:
//   OK            within 250 m of Google's pin, no warning     OK-flagged     within 250 m, "check" warning shown
//   WRONG-flagged > 250 m, warning shown                        WRONG-silent   > 250 m, NO warning (the bad case)
//   NONE          no destination (message shown)                NO-TRUTH       link has no pin to compare
// Destination contract (docs/DESTINATION_MODEL.md): a request left waiting for the rider (state needs_choice /
// needs_confirmation) is "flagged" and has no route; its position is the selected candidate, else the first
// (nearest) one. "inList" = Google's pin is within 250 m of ANY candidate offered.
const fs = require('fs'), vm = require('vm'), zlib = require('zlib'), path = require('path');
const [repo, packDir, linksFile, mode = 'url', outFile] = process.argv.slice(2);
// packDir may list several folders, comma separated (places pack + landmark pack); files are read once.
const fileCache = new Map();
const files = new Proxy({}, { get(_, n) { const k = String(n).replace(/^map-/, ''); if (fileCache.has(k)) return fileCache.get(k);
  const d = packDir.split(',').find(d => fs.existsSync(path.join(d, k))); const b = d ? fs.readFileSync(path.join(d, k)) : undefined; fileCache.set(k, b); return b; } });
const links = fs.readFileSync(linksFile, 'utf8').split('\n').map(l => l.trim()).filter(l => l && !l.startsWith('#')).map(l => l.split('\t'));
const RIDER = (process.env.RIDER || '14.676,121.0437').split(',').map(Number);
let dest = null, route = null, logs = [];
const ctx = { console, Date, Math, JSON, encodeURIComponent, decodeURIComponent, setTimeout, performance };
ctx.globalThis = ctx;
ctx.NavHost = {
  submit() {}, submitTyped() {}, textWidth(s, z) { return s.length * z * 0.55 },
  log(s) { if (/nav:/.test(s)) logs.push(s) },
  fetch(u, cb) {
    if (u.includes('overpass')) { cb(null, 0); return; }
    // The route request (not the lane-info request in OSRM format that follows a chosen route).
    const isRoute = u.includes('valhalla') && !u.includes('%22osrm%22') && !u.includes('"osrm"');
    if (isRoute) {
      const j = JSON.parse(decodeURIComponent(u.split('json=')[1] || '{}'));
      const l = j.locations || []; if (l.length) dest = l[l.length - 1];
    }
    fetch(u, { headers: { 'User-Agent': 'WaypointNMAX/0.1 (personal navigation test)' } })
      .then(r => r.text().then(t => {
        if (isRoute && r.status === 200) try {
          const j = JSON.parse(t); const leg = j.trip.legs[0]; const pts = decodePolyline(leg.shape);
          route = { km: j.trip.summary.length, min: j.trip.summary.time / 60, end: pts[pts.length - 1], maneuvers: leg.maneuvers.length };
        } catch (e) { route = { error: t.slice(0, 80) }; }
        else if (isRoute) route = { error: `HTTP ${r.status} ${t.slice(0, 80)}` };
        cb(t, r.status);
      })).catch(() => cb(null, 0));
  },
  resolve(u, cb) { setTimeout(() => cb(u), 5) },
  fileSize(n) { const b = files[n]; return b ? b.length : -1 }, deleteFile() { return true },
  readChunk(n, off, len, inflate) { const b = files[n].subarray(off, off + len); return (inflate ? zlib.inflateRawSync(b) : b).toString('utf8'); },   // the phone decodes UTF-8
  download(u, n, cb) { cb(true, 0, 'offline test') }, getPref() { return null }, setPref() {},
};
function decodePolyline(s) { let i = 0, la = 0, lo = 0, o = []; while (i < s.length) { for (const k of [0, 1]) { let r = 0, sh = 0, b; do { b = s.charCodeAt(i++) - 63; r |= (b & 31) << sh; sh += 5 } while (b >= 32); const d = r & 1 ? ~(r >> 1) : r >> 1; if (k == 0) la += d; else lo += d } o.push([la / 1e6, lo / 1e6]) } return o }
vm.createContext(ctx);
vm.runInContext(fs.readFileSync(repo + '/phonejs/navcore.js', 'utf8'), ctx);
const n = new (vm.runInContext('navcore.app.pillion.nav.js.PhoneNav', ctx))();
n.load(fs.readFileSync(repo + '/phonejs/qc.roads.txt', 'utf8'), fs.readFileSync(repo + '/phonejs/qc.route.txt', 'utf8'));
setInterval(() => { try { n.frame(Date.now(), 480, 234); } catch (e) {} }, 200);   // request deadlines run from the frame loop, as on the phone
const R = 6371e3, rad = x => x * Math.PI / 180;
const dist = (a, b, c, d) => { const x = rad(d - b) * Math.cos(rad((a + c) / 2)), y = rad(c - a); return Math.sqrt(x * x + y * y) * R; };
const sleep = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  const c = { OK: 0, 'OK-flagged': 0, 'WRONG-flagged': 0, 'WRONG-silent': 0, NONE: 0, 'NO-TRUTH': 0 };
  const rows = []; const lat = []; let routed = 0, routeFail = 0, snapFar = 0, inListN = 0; const states = {};
  for (const [label, url, riderLat, riderLon] of links) {
    const m = url.match(/!3d(-?[\d.]+)!4d(-?[\d.]+)/); const truth = m ? [+m[1], +m[2]] : null;
    const name = decodeURIComponent((url.match(/\/place\/([^/]+)/) || [, ''])[1].replace(/\+/g, ' '));
    dest = null; route = null; logs = [];
    n.stopNavigation();
    const text = mode === 'text' ? `${name}\n${url}` : url;
    const t0 = Date.now();
    n.navigateShared(text, +(riderLat || RIDER[0]), +(riderLon || RIDER[1]), true);
    const st = () => { try { return JSON.parse(n.destinationInfo()) } catch (e) { return {} } };
    while (Date.now() - t0 < 40000 && !dest && !['needs_choice', 'needs_confirmation', 'unresolved', 'error'].includes(st().state) &&
      !/no place|not found|failed|couldn|nothing to|took too long/i.test(n.status)) await sleep(50);
    const tResolved = Date.now() - t0;
    if (dest) { const t1 = Date.now(); while (Date.now() - t1 < 25000 && !route) await sleep(50); }
    const info = st();
    const cands = info.candidates || [];
    const sel = cands.find(c => c.id === info.selected) || cands[0];
    const waiting = info.state === 'needs_choice' || info.state === 'needs_confirmation';
    const pos = dest || (sel && { lat: sel.lat, lon: sel.lon });
    const flagged = waiting || logs.some(l => /NOT SURE|words not in its name|APPROXIMATE|lookup failed|could not be checked/.test(l));
    const inList = !!truth && cands.some(c => dist(c.lat, c.lon, truth[0], truth[1]) < 250);
    let cat, d = null;
    if (!pos) cat = 'NONE';
    else if (!truth) cat = 'NO-TRUTH';
    else { d = dist(pos.lat, pos.lon, truth[0], truth[1]); cat = d < 250 ? (flagged ? 'OK-flagged' : 'OK') : (flagged ? 'WRONG-flagged' : 'WRONG-silent'); }
    states[info.state] = (states[info.state] || 0) + 1; if (inList) inListN++;
    c[cat]++; lat.push(tResolved);
    let snap = null;
    if (dest && route && route.end) { snap = dist(dest.lat, dest.lon, route.end[0], route.end[1]); routed++; if (snap > 150) snapFar++; }
    else if (dest) routeFail++;
    const found = (logs.filter(l => /share (found|APPROX)/.test(l)).pop() || '').replace('nav: share ', '');
    rows.push({ label, name, cat, state: info.state, classification: info.classification, kind: info.kind, reasons: (info.reasons || []).map(r => r.code),
      candidates: cands.length, inList, distM: d && Math.round(d), latencyMs: tResolved, route: route && route.km != null ? { km: +route.km.toFixed(1), min: Math.round(route.min), snapM: Math.round(snap) } : route, status: n.status, found });
    console.log(`${(info.state || '').slice(0, 11).padEnd(11)} ${cat.padEnd(13)} ${d == null ? '      ' : (d < 1000 ? `${Math.round(d)} m`.padStart(6) : `${(d / 1000).toFixed(1)}km`.padStart(6))} ${String(tResolved).padStart(5)} ms ${route && route.km != null ? `${route.km.toFixed(1)} km snap ${Math.round(snap)} m` : dest ? 'ROUTE FAIL ' + JSON.stringify(route) : ''}`.padEnd(60),
      label.padEnd(18), name.slice(0, 40).padEnd(40), '|', (found || n.status).slice(0, 80));
    if (process.env.V && !cat.startsWith('OK')) for (const l of logs.filter(l => /share|Photon|Nominatim|timed out/.test(l))) console.log('        ', l.slice(0, 190));
    await sleep(1200);   // Nominatim 1 req/s
  }
  lat.sort((a, b) => a - b);
  const summary = { ...c, total: links.length, states: JSON.stringify(states), truthInCandidates: inListN, routed, routeFail, snapOver150m: snapFar, latencyMedianMs: lat[lat.length >> 1], latencyP90Ms: lat[Math.floor(lat.length * 0.9)], mode, date: new Date().toISOString().slice(0, 10) };
  console.log('\n' + Object.entries(summary).map(([k, v]) => `${k} ${v}`).join('  '));
  if (outFile) fs.writeFileSync(outFile, JSON.stringify({ summary, rows }, null, 1));
  process.exit(0);
})();
