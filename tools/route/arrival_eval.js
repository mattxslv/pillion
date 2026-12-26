// Arrival evaluation (real Valhalla, polite + cached): current behaviour (route to the place point, plain
// Valhalla location) vs the new arrival selection (Arrival.plan in navcore.js: entrance / parking / driveway /
// roadside with display point + search_filter). Measures per case: snap distance (from the point asked for),
// the road the route ends on (/locate: class, use, motorcycle access, bridge/tunnel), side of street, U-turn
// near the end, route length, and for big properties whether the route enters the property through an allowed
// entrance. Thresholds of the snap tiers are reported from these numbers (docs/ARRIVAL.md).
//
//   node tools/route/arrival_eval.js <repo> <resolved.json> <props.json> <cacheDir> [out.json]
//     resolved.json : tools/route/resolve_shares.js output (app-resolved share destinations; Google pin = oracle only)
//     props.json    : tools/route/osm_properties.py output (OSM big properties + mapped entrances)
//   env NSHARE (default all), NPROPS (default 25), SAMESIDE (default 20: cases also routed with preferred_side=same), RIDER=lat,lon
const fs = require('fs'), vm = require('vm');
const V = require('./valhalla'), { decode6, dist } = V;
const [repo, resolvedFile, propsFile, cacheDir, outFile] = process.argv.slice(2);
const v = V(cacheDir);
const RIDER = (process.env.RIDER || '14.676,121.0437').split(',').map(Number);
const NPROPS = +(process.env.NPROPS || 25), SAMESIDE = +(process.env.SAMESIDE || 20);
const COSTING = { costing: 'motorcycle', costing_options: { motorcycle: { use_highways: 0.3, use_tolls: 0 } }, directions_options: { units: 'kilometers' } };

const ctx = { console, Date, Math, JSON };
ctx.globalThis = ctx;
ctx.NavHost = { log() {}, fetch(u, cb) { cb(null, 0) }, getPref() { return null }, setPref() {}, textWidth(s, z) { return s.length * z * 0.55 } };
vm.createContext(ctx);
vm.runInContext(fs.readFileSync(repo + '/phonejs/navcore.js', 'utf8'), ctx);
const A = vm.runInContext('navcore.app.pillion.nav.js.ArrivalJs', ctx);

function insideRings(rings, [lat, lon]) {
  let hit = false;
  for (const r of rings) for (let i = 0, j = r.length - 1; i < r.length; j = i++) {
    const [yi, xi] = r[i], [yj, xj] = r[j];
    if ((yi > lat) !== (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) hit = !hit;
  }
  return hit;
}
function edgeOf(loc, end) {
  if (loc.code !== 200 || !Array.isArray(loc.json) || !loc.json[0].edges) return null;
  let best = null, bd = 1e9;
  for (const e of loc.json[0].edges) { const d = dist(end[0], end[1], e.correlated_lat, e.correlated_lon); if (d < bd) { bd = d; best = e; } }
  if (!best || !best.edge) return null;
  const c = best.edge.classification || {};
  return { roadClass: c.classification, use: c.use, link: !!c.link, motorcycleAccess: !(best.edge.access && best.edge.access.motorcycle === false),
    bridge: !!best.edge.bridge, tunnel: !!best.edge.tunnel, destinationOnly: !!best.edge.destination_only, names: (best.edge_info || {}).names || [], matchM: Math.round(bd) };
}
async function routeTo(locStr, asked) {
  const loc = JSON.parse(locStr);
  const r = await v.get('route', { locations: [{ lat: RIDER[0], lon: RIDER[1] }, loc], ...COSTING });
  if (r.code !== 200 || !r.json.trip) return { error: r.json.error || r.code, code: r.code };
  const leg = r.json.trip.legs[0], pts = decode6(leg.shape), end = pts[pts.length - 1], ms = leg.maneuvers;
  const last = ms[ms.length - 1];
  let uIdx = -1; ms.forEach((m, i) => { if (m.type === 12 || m.type === 13) uIdx = i; });
  const uturnBeforeEndM = uIdx < 0 ? -1 : Math.round(ms.slice(uIdx).reduce((s, m) => s + (m.length || 0), 0) * 1000);
  const edge = edgeOf(await v.get('locate', { locations: [loc], costing: 'motorcycle', verbose: true }), end);
  return { km: r.json.trip.summary.length, end, pts, snapM: Math.round(dist(asked[0], asked[1], end[0], end[1])),
    side: last.type === 5 ? 'right' : last.type === 6 ? 'left' : '', uturnBeforeEndM, edge };
}
function grade(inputJson, r) {
  if (r.error) return null;
  const e = r.edge ? JSON.stringify(r.edge) : '';
  return JSON.parse(A.check(inputJson, r.snapM, r.side, r.uturnBeforeEndM, e));
}
// Where the route first enters the property, and the nearest accepted / rejected feature to that point.
function entry(rings, pts, accepted, rejected) {
  for (let i = 1; i < pts.length; i++) {
    if (!insideRings(rings, pts[i - 1]) && insideRings(rings, pts[i])) {
      const p = pts[i];
      const near = fs_ => fs_.length ? Math.round(Math.min(...fs_.map(f => dist(p[0], p[1], f.lat, f.lon)))) : null;
      return { at: p, acceptedM: near(accepted), rejectedM: near(rejected) };
    }
  }
  return null;
}
const plainLoc = ([lat, lon]) => JSON.stringify({ lat, lon });

(async () => {
  const resolved = JSON.parse(fs.readFileSync(resolvedFile, 'utf8')).filter(x => x.dest).slice(0, +(process.env.NSHARE || 1e9));
  const allProps = JSON.parse(fs.readFileSync(propsFile, 'utf8'));
  // Big properties in Metro Manila with at least one vehicle-relevant feature; round-robin over kinds, largest first.
  const core = allProps.filter(p => p.centre[0] > 14.40 && p.centre[0] < 14.78 && p.centre[1] > 120.95 && p.centre[1] < 121.12 && p.areaM2 >= 30000
    && p.features.some(f => f.type !== 'entrance' || /main|yes/.test(f.tags.entrance || '')));
  const byKind = {}; for (const p of core) (byKind[p.kind] = byKind[p.kind] || []).push(p);
  const kinds = ['mall', 'hospital', 'university', 'college', 'retail'];
  const props = [];
  for (let i = 0; props.length < NPROPS && i < 100; i++) for (const k of kinds) if (byKind[k] && byKind[k][i] && props.length < NPROPS) props.push(byKind[k][i]);

  const rows = [];
  let n = 0;
  for (const s of resolved) {
    const input = JSON.stringify({ place: s.dest, name: s.name });
    const plan = JSON.parse(A.plan(input, false));
    const old = await routeTo(plainLoc(s.dest), s.dest);
    const neu = await routeTo(plan.chosen.location, [plan.chosen.lat, plan.chosen.lon]);
    const row = { set: 'share', name: s.name, place: s.dest, oracleM: s.truth ? Math.round(dist(s.dest[0], s.dest[1], s.truth[0], s.truth[1])) : null,
      arrival: { type: plan.chosen.type, description: plan.chosen.description },
      old: strip(old), oldGrade: grade(input, old), new: strip(neu), newGrade: grade(input, neu) };
    if (n++ < SAMESIDE) {
      const same = JSON.parse(A.plan(input, true)).chosen.location;
      const ss = await routeTo(same, s.dest);
      row.sameSide = strip(ss);
    }
    rows.push(row); log(row);
  }
  for (const p of props) {
    const feats = p.features.map(f => ({ id: f.id, lat: f.lat, lon: f.lon, type: f.type, tags: f.tags, label: f.label || '' }));
    const input = JSON.stringify({ place: p.centre, name: p.name, rings: p.rings, features: feats });
    const plan = JSON.parse(A.plan(input, false));
    const acceptedIds = new Set(plan.candidates.map(c => c.id)), rejectedIds = new Set(plan.rejected.map(r => r.id));
    const accepted = feats.filter(f => acceptedIds.has(f.id)), rejected = feats.filter(f => rejectedIds.has(f.id));
    const old = await routeTo(plainLoc(p.centre), p.centre);
    const neu = await routeTo(plan.chosen.location, [plan.chosen.lat, plan.chosen.lon]);
    const row = { set: 'property', name: p.name, kind: p.kind, areaM2: p.areaM2, osm: p.id, place: p.centre,
      features: feats.length, accepted: accepted.length, rejected: plan.rejected.map(r => r.why),
      arrival: { type: plan.chosen.type, description: plan.chosen.description, id: plan.chosen.id },
      old: strip(old), oldGrade: grade(input, old), new: strip(neu), newGrade: grade(input, neu) };
    for (const [k, r] of [['old', old], ['new', neu]]) if (!r.error) {
      row[k].endInside = insideRings(p.rings, r.end);
      row[k].entry = entry(p.rings, r.pts, accepted, rejected);
      row[k].fromCentreM = Math.round(dist(p.centre[0], p.centre[1], r.end[0], r.end[1]));
    }
    rows.push(row); log(row);
  }
  const summary = summarize(rows);
  console.log('\n' + JSON.stringify(summary, null, 1));
  console.log('Valhalla requests sent this run:', v.sent());
  if (outFile) fs.writeFileSync(outFile, JSON.stringify({ date: new Date().toISOString().slice(0, 10), summary, rows }, null, 1));
})();

function strip(r) { if (!r || r.error) return r; const { pts, ...rest } = r; return { ...rest, end: r.end.map(x => +x.toFixed(6)) }; }
function log(r) {
  const f = x => x && !x.error ? `${String(x.snapM).padStart(4)}m ${(x.edge ? x.edge.roadClass + '/' + x.edge.use + (x.edge.bridge ? '/BRIDGE' : '') + (x.edge.tunnel ? '/TUNNEL' : '') : '?').padEnd(28)} ${(x.side || '-').padEnd(5)} ${x.uturnBeforeEndM >= 0 ? 'U' + x.uturnBeforeEndM : ''}` : 'ERR ' + JSON.stringify(x && x.error);
  console.log(r.set.padEnd(8), r.name.slice(0, 34).padEnd(34), '| old', f(r.old).padEnd(52), '| new', f(r.new).padEnd(52), r.newGrade ? r.newGrade.tier : '', r.arrival.type);
}
function stats(a) {
  a = a.filter(x => x != null).sort((x, y) => x - y);
  if (!a.length) return null;
  const q = p => a[Math.min(a.length - 1, Math.floor(a.length * p))];
  return { n: a.length, median: q(0.5), p75: q(0.75), p90: q(0.9), max: a[a.length - 1], over25: a.filter(x => x >= 25).length, over75: a.filter(x => x >= 75).length, over150: a.filter(x => x >= 150).length };
}
function summarize(rows) {
  const out = {};
  for (const set of ['share', 'property']) {
    const rs = rows.filter(r => r.set === set);
    const s = out[set] = { cases: rs.length };
    for (const k of ['old', 'new']) {
      const ok = rs.filter(r => r[k] && !r[k].error);
      const t = {}; for (const r of rs) { const g = r[k + 'Grade']; if (g) t[g.tier] = (t[g.tier] || 0) + 1; }
      const cls = {}; for (const r of ok) { const c = r[k].edge ? r[k].edge.roadClass + '/' + r[k].edge.use : 'unknown'; cls[c] = (cls[c] || 0) + 1; }
      s[k] = { routed: ok.length, errors: rs.length - ok.length, snapM: stats(ok.map(r => r[k].snapM)), tiers: t, endEdge: cls,
        bridgeOrTunnel: ok.filter(r => r[k].edge && (r[k].edge.bridge || r[k].edge.tunnel)).length,
        noMotorcycle: ok.filter(r => r[k].edge && !r[k].edge.motorcycleAccess).length,
        motorwayOrLink: ok.filter(r => r[k].edge && (r[k].edge.roadClass === 'motorway' || r[k].edge.link)).length,
        uturnLast300m: ok.filter(r => r[k].uturnBeforeEndM >= 0 && r[k].uturnBeforeEndM <= 300).length,
        arriveLeft: ok.filter(r => r[k].side === 'left').length, arriveRight: ok.filter(r => r[k].side === 'right').length,
        kmTotal: +ok.reduce((x, r) => x + r[k].km, 0).toFixed(1) };
      if (set === 'property') {
        s[k].endInside = ok.filter(r => r[k].endInside).length;
        s[k].enteredNearAccepted30m = ok.filter(r => r[k].entry && r[k].entry.acceptedM != null && r[k].entry.acceptedM <= 30).length;
        s[k].enteredNearRejected30m = ok.filter(r => r[k].entry && r[k].entry.rejectedM != null && r[k].entry.rejectedM <= 30 && !(r[k].entry.acceptedM != null && r[k].entry.acceptedM <= 30)).length;
        s[k].fromCentreM = stats(ok.map(r => r[k].fromCentreM));
      }
    }
    if (set === 'property') { const ty = {}; for (const r of rs) ty[r.arrival.type] = (ty[r.arrival.type] || 0) + 1; s.arrivalTypes = ty;
      s.rejectedReasons = {}; for (const r of rs) for (const w of r.rejected) { const k = w.replace(/\(.*\)/, '').trim(); s.rejectedReasons[k] = (s.rejectedReasons[k] || 0) + 1; } }
    const same = rs.filter(r => r.sameSide && !r.sameSide.error && r.new && !r.new.error);
    if (same.length) s.preferredSideSame = { n: same.length, changedSide: same.filter(r => r.sameSide.side !== r.new.side).length,
      extraKm: stats(same.map(r => +(r.sameSide.km - r.new.km).toFixed(3))), leftBefore: same.filter(r => r.new.side === 'left').length,
      leftAfter: same.filter(r => r.sameSide.side === 'left').length, snapM: stats(same.map(r => r.sameSide.snapM)) };
  }
  return out;
}
