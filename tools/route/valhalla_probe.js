// Checks which location-correlation options the public Valhalla server really honours, by sending the same
// motorcycle route with one option changed at a time and comparing where the route ends / how it arrives.
//   node tools/route/valhalla_probe.js <cacheDir> [out.json]
// ~40 requests on the first run (cached afterwards).
const V = require('./valhalla'), { decode6, dist } = V;
const [cacheDir = '../work-arrival/cache', outFile] = process.argv.slice(2);
const v = V(cacheDir);
const COSTING = { costing: 'motorcycle', costing_options: { motorcycle: { use_highways: 0.3, use_tolls: 0 } }, directions_options: { units: 'kilometers' } };
const FROM = { lat: 14.676, lon: 121.0437 };              // Congressional Ave / Visayas Ave, Quezon City
// Probe destinations (public places; points picked on the map by hand, no Google data):
const P = {
  mallCentre: { lat: 14.6566, lon: 121.0297 },            // middle of the SM North EDSA block
  edsaBeside: { lat: 14.6540, lon: 121.0322 },            // just beside EDSA (trunk) near North Ave
  underFlyover: { lat: 14.6413, lon: 121.0383 },          // EDSA / Quezon Ave interchange (flyover + underpass)
  divided: { lat: 14.6535, lon: 121.0478 },               // building on the far (east) side of a divided avenue
};
function summary(r) {
  if (r.code !== 200 || !r.json.trip) return { code: r.code, error: r.json.error || r.json.raw, error_code: r.json.error_code };
  const leg = r.json.trip.legs[0], pts = decode6(leg.shape), end = pts[pts.length - 1];
  const ms = leg.maneuvers, last = ms[ms.length - 1], prev = ms[ms.length - 2] || {};
  return { code: 200, km: r.json.trip.summary.length, end: end.map(x => +x.toFixed(6)), lastType: last.type, lastInstr: last.instruction,
    prevType: prev.type, prevStreet: (prev.street_names || []).join('/'), uturns: ms.filter(m => [12, 13].includes(m.type)).length,
    sideOfStreet: r.json.trip.locations[r.json.trip.locations.length - 1].side_of_street };
}
async function route(dest, extra = {}, top = {}) {
  const req = { locations: [FROM, { ...dest, ...extra }], ...COSTING, ...top };
  return summary(await v.get('route', req));
}
(async () => {
  const out = { status: (await v.get('status', { verbose: true })).json };
  const t = out.tests = {};
  const d = P.mallCentre;
  t.base = await route(d);
  t.radius0 = await route(d, { radius: 0 });
  t.radius100 = await route(d, { radius: 100 });
  t.minReach = await route(d, { minimum_reachability: 50 });
  t.rankFalse = await route(d, { rank_candidates: false });
  t.nodeSnap = await route(d, { node_snap_tolerance: 30 });
  t.sst0 = await route(d, { street_side_tolerance: 0 });
  t.sstMax = await route(d, { street_side_max_distance: 2000 });
  t.typeBreak = await route(d, { type: 'break' });
  t.typeThrough = await route(d, { type: 'through' });
  t.typeBogus = await route(d, { type: 'bogus' });
  t.headingDest = await route(d, { heading: 0, heading_tolerance: 30 });
  t.unknownKey = await route(d, { no_such_option: 1 });
  // Road class filter: a point beside EDSA (trunk) should snap to EDSA, or elsewhere with max_road_class.
  const e = P.edsaBeside;
  t.edsaBase = await route(e);
  t.edsaMaxResidential = await route(e, { search_filter: { max_road_class: 'residential' } });
  t.edsaMinPrimary = await route(e, { search_filter: { min_road_class: 'primary' } });
  t.edsaBogusClass = await route(e, { search_filter: { max_road_class: 'bogus' } });
  t.edsaClosures = await route(e, { search_filter: { exclude_closures: true } });
  // Bridge / tunnel / ramp exclusion at an interchange.
  const f = P.underFlyover;
  t.flyBase = await route(f);
  t.flyNoBridge = await route(f, { search_filter: { exclude_bridge: true } });
  t.flyNoTunnel = await route(f, { search_filter: { exclude_tunnel: true } });
  t.flyNoRamp = await route(f, { search_filter: { exclude_ramp: true } });
  t.flyNoAll = await route(f, { search_filter: { exclude_bridge: true, exclude_tunnel: true, exclude_ramp: true } });
  // Side of street on a divided road.
  const s = P.divided;
  t.sideBase = await route(s);
  t.sideSame = await route(s, { preferred_side: 'same' });
  t.sideOpposite = await route(s, { preferred_side: 'opposite' });
  t.sideEither = await route(s, { preferred_side: 'either' });
  t.sideBogus = await route(s, { preferred_side: 'bogus' });
  t.sideDisplay = await route({ lat: s.lat, lon: s.lon - 0.0006 }, { display_lat: s.lat, display_lon: s.lon });
  t.sideSameDisplay = await route({ lat: s.lat, lon: s.lon - 0.0006 }, { display_lat: s.lat, display_lon: s.lon, preferred_side: 'same' });
  // /locate: edges near a point with their attributes.
  const loc = await v.get('locate', { locations: [d, e], costing: 'motorcycle', verbose: true });
  out.locate = loc.code === 200 ? loc.json.map(l => ({ input: [l.input_lat, l.input_lon], edges: (l.edges || []).slice(0, 3).map(x => ({
    dist: x.distance, corr: [x.correlated_lat, x.correlated_lon], side: x.side_of_street, pct: x.percent_along,
    names: x.edge_info && x.edge_info.names, cls: x.edge && x.edge.classification, use: x.edge && x.edge.use,
    access: x.edge && x.edge.access, bridge: x.edge && x.edge.bridge, tunnel: x.edge && x.edge.tunnel, toll: x.edge && x.edge.toll,
    keys: x.edge ? Object.keys(x.edge).join(',') : null })) })) : loc;
  const locMoto = await v.get('locate', { locations: [{ lat: 14.6563, lon: 121.0311 }], costing: 'motorcycle', verbose: false });
  out.locateCompact = locMoto.json;
  // Motorway handling: a route that would naturally use the Skyway / NLEX.
  t.nlexBase = summary(await v.get('route', { locations: [FROM, { lat: 14.8433, lon: 120.8114 }], ...COSTING }));     // Malolos
  t.nlexAuto = summary(await v.get('route', { locations: [FROM, { lat: 14.8433, lon: 120.8114 }], costing: 'auto', directions_options: { units: 'kilometers' } }));
  for (const [k, x] of Object.entries(t)) console.log(k.padEnd(18), JSON.stringify(x));
  console.log('locate', JSON.stringify(out.locate, null, 1).slice(0, 4000));
  console.log('requests sent:', v.sent());
  if (outFile) require('fs').writeFileSync(outFile, JSON.stringify(out, null, 1));
})();
