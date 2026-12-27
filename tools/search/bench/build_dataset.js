// Builds the expanded destination benchmark (tools/search/bench/cases.json) from
//   - Wikidata P625 coordinates (CC0 1.0), fetched by fetch_wikidata.js      -> truth_source "wikidata"
//   - OpenStreetMap (ODbL 1.0), extracted by extract_osm.py                  -> truth_source "osm" (CIRCULAR for an
//     OSM-based app: scored separately; they test search / branch logic, not position accuracy)
// No Google data and no hand-typed coordinates are used. Rider positions are not truth (see RIDERS).
// Deterministic: fixed seed, sorted inputs. Re-running with the same raw files gives the same cases.json.
//
//   node tools/search/bench/build_dataset.js <wikidataDir> <osm_extract.json> [out=tools/search/bench/cases.json]
const fs = require('fs'), path = require('path');
const [wdDir, osmFile, outFile = path.join(__dirname, 'cases.json')] = process.argv.slice(2);
const SEED = 20261227;
function rng(seed) { let a = seed >>> 0; return () => { a |= 0; a = a + 0x6D2B79F5 | 0; let t = Math.imul(a ^ a >>> 15, 1 | a); t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t; return ((t ^ t >>> 14) >>> 0) / 4294967296; }; }
const rand = rng(SEED);
const shuffle = a => { a = a.slice(); for (let i = a.length - 1; i > 0; i--) { const j = Math.floor(rand() * (i + 1)); [a[i], a[j]] = [a[j], a[i]]; } return a; };
const R = 6371e3, rad = x => x * Math.PI / 180;
const dist = (a, b, c, d) => { const x = rad(d - b) * Math.cos(rad((a + c) / 2)), y = rad(c - a); return Math.sqrt(x * x + y * y) * R; };

// Rider start positions (NOT ground truth): the owner rides from Quezon City; for Cebu / Davao the rider is assumed
// to be in that city (a bike is not ridden there from QC). City-hall-level approximations, used only for ordering.
const RIDERS = { home: [14.676, 121.0437], Cebu: [10.2935, 123.9019], Davao: [7.0644, 125.6079] };
const riderFor = region => RIDERS[region] || RIDERS.home;

// Rough region boxes, only a sanity check for OSM addr:city (not a truth source).
const BOX = { QC: [14.59, 120.98, 14.78, 121.14], 'Metro Manila': [14.35, 120.90, 14.79, 121.14], Cavite: [14.05, 120.56, 14.52, 121.06],
  Laguna: [13.90, 121.00, 14.40, 121.70], Bulacan: [14.70, 120.60, 15.30, 121.35], Rizal: [14.20, 121.05, 14.85, 121.50],
  Pampanga: [14.80, 120.35, 15.35, 120.95], 'Nueva Ecija': [15.15, 120.55, 16.20, 121.40], Cebu: [9.40, 123.25, 11.30, 124.10],
  Davao: [6.90, 125.20, 7.60, 125.70] };
const CITY_REGION = {
  'quezon city': 'QC',
  manila: 'Metro Manila', makati: 'Metro Manila', taguig: 'Metro Manila', pasig: 'Metro Manila', mandaluyong: 'Metro Manila', 'san juan': 'Metro Manila',
  pasay: 'Metro Manila', 'parañaque': 'Metro Manila', 'las piñas': 'Metro Manila', muntinlupa: 'Metro Manila', marikina: 'Metro Manila',
  caloocan: 'Metro Manila', valenzuela: 'Metro Manila', malabon: 'Metro Manila', navotas: 'Metro Manila', pateros: 'Metro Manila',
  imus: 'Cavite', bacoor: 'Cavite', 'dasmariñas': 'Cavite', 'general trias': 'Cavite', kawit: 'Cavite', tagaytay: 'Cavite', silang: 'Cavite',
  carmona: 'Cavite', tanza: 'Cavite', 'trece martires': 'Cavite', 'cavite city': 'Cavite', rosario: 'Cavite',
  'san pablo': 'Laguna', 'los baños': 'Laguna', 'biñan': 'Laguna', calamba: 'Laguna', 'san pedro': 'Laguna', 'santa rosa': 'Laguna', bay: 'Laguna', cabuyao: 'Laguna',
  malolos: 'Bulacan', meycauayan: 'Bulacan', marilao: 'Bulacan', 'san jose del monte': 'Bulacan', baliwag: 'Bulacan', bocaue: 'Bulacan', guiguinto: 'Bulacan',
  antipolo: 'Rizal', 'antipolo city': 'Rizal', cainta: 'Rizal', taytay: 'Rizal', binangonan: 'Rizal', 'san mateo': 'Rizal', rodriguez: 'Rizal',
  angeles: 'Pampanga', 'angeles city': 'Pampanga', mabalacat: 'Pampanga', guagua: 'Pampanga',
  cabanatuan: 'Nueva Ecija', gapan: 'Nueva Ecija', 'san jose city': 'Nueva Ecija', palayan: 'Nueva Ecija',
  'cebu city': 'Cebu', mandaue: 'Cebu', 'lapu-lapu': 'Cebu', 'lapu-lapu city': 'Cebu', consolacion: 'Cebu', talisay: 'Cebu',
  'davao city': 'Davao',
};
function osmRegion(p) {
  const r = CITY_REGION[(p.city || '').toLowerCase().trim()];
  if (!r) return null;
  const b = BOX[r]; return p.lat >= b[0] && p.lat <= b[2] && p.lon >= b[1] && p.lon <= b[3] ? r : null;
}

const LIC = { wikidata: 'CC0-1.0 (Wikidata)', osm: 'ODbL-1.0 (c) OpenStreetMap contributors' };
// Tolerances (m), by category: a shop door vs a campus.
const TOL = { mall: 300, university: 400, school: 250, hospital: 250, airport: 1500, church: 150, tourist: 400, barangay: 1500, district: 3000,
  'chain restaurant': 75, 'independent restaurant': 75, 'small business': 75, fuel: 75, 'residential address': 75, subdivision: 400,
  walled: 400, 'divided highway': 75, 'motorcycle parking': 150 };

// ---- Wikidata ----
const wd = {};
for (const f of fs.readdirSync(wdDir).filter(f => f.endsWith('.json')).sort()) {
  const rows = JSON.parse(fs.readFileSync(path.join(wdDir, f), 'utf8'));
  const byQ = new Map();
  for (const r of rows) {
    const m = r.coord.match(/Point\((-?[\d.]+) (-?[\d.]+)\)/); if (!m) continue;
    if (/^Q\d+$/.test(r.label) || r.label.length < 4) continue;
    const prev = byQ.get(r.qid);
    // QC beats Metro Manila (QC is inside it); keep the first admin label.
    if (prev && !(prev.region === 'Metro Manila' && r.region === 'QC')) continue;
    byQ.set(r.qid, { qid: r.qid, label: r.label, lat: +m[2], lon: +m[1], admin: r.admin || prev?.admin, region: r.region, wdcat: f.replace('.json', '') });
  }
  wd[f.replace('.json', '')] = [...byQ.values()].sort((a, b) => a.qid.localeCompare(b.qid, 'en', { numeric: true }));
}
const osm = JSON.parse(fs.readFileSync(osmFile, 'utf8'));
const areaByQ = new Map(); for (const a of osm.areas) if (!areaByQ.has(a.wikidata)) areaByQ.set(a.wikidata, a);
const pip = (lat, lon, poly) => { let ins = false; for (const ringPts of poly) for (let i = 0, j = ringPts.length - 1; i < ringPts.length; j = i++) { const [xi, yi] = ringPts[i], [xj, yj] = ringPts[j]; if ((yi > lat) !== (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) ins = !ins; } return ins; };

// round-robin sample over regions so every region gets cases
function sampleByRegion(items, n) {
  const by = {}; for (const it of shuffle(items)) (by[it.region] ||= []).push(it);
  const regs = Object.keys(by).sort(); const out = [];
  while (out.length < n && regs.some(r => by[r].length)) for (const r of regs) if (by[r].length && out.length < n) out.push(by[r].shift());
  return out;
}
const cases = []; const used = new Set();
function styleFor(label, admin, i) {
  // inputs as the app receives them: Google-share-style "Name\nAddress", name only, or a typed query
  const k = i % 5;
  if (k === 0 || k === 1) return { input: admin && !label.includes(admin) ? `${label}\n${admin}` : label, input_style: 'share_text', api: 'share' };
  if (k === 2 || k === 3) return { input: label, input_style: 'share_name_only', api: 'share' };
  return { input: admin && !label.includes(admin) ? `${label} ${admin}`.toLowerCase() : label.toLowerCase(), input_style: 'typed', api: 'typed' };
}
function addWd(it, category, expect, extra = {}) {
  if (used.has(it.qid)) return; used.add(it.qid);
  const area = areaByQ.get(it.qid);
  const polygon = area && pip(it.lat, it.lon, area.poly) ? { osm: area.osm, poly: area.poly } : null;   // only polygons that contain the Wikidata point
  const st = extra.style || styleFor(it.label, it.admin, cases.length);
  cases.push({ category, region: it.region, ...st, expect,
    truth: { lat: it.lat, lon: it.lon, source: 'wikidata', source_id: it.qid, licence: LIC.wikidata, tolerance_m: TOL[category],
      polygon, polygon_source: polygon ? 'osm (ODbL), matched by wikidata tag; containment only' : null },
    name: it.label, rider: riderFor(it.region) });
}
const WD_PLAN = [['mall', 'mall', 22], ['university', 'school/university', 22], ['school', 'school/university', 10], ['hospital', 'hospital', 20],
  ['airport', 'tourist', 4], ['church', 'tourist', 10], ['tourist', 'tourist', 14], ['stadium', 'tourist', 5]];
for (const [src, cat, n] of WD_PLAN) for (const it of sampleByRegion(wd[src] || [], n))
  addWd(it, cat === 'school/university' ? 'school/university' : cat, 'exact', {});
// tolerance by source class (airport / church / university differ from generic tourist)
for (const c of cases) { const src = Object.entries(wd).find(([, v]) => v.some(x => x.qid === c.truth.source_id))?.[0];
  c.truth.tolerance_m = TOL[src] || TOL[c.category]; c.subcategory = src; }

// barangays and districts (areas): "Bagong Silangan, Quezon City"
// A barangay name without its town is ambiguous (dozens of "San Isidro"): only barangays with a town label are used.
// A municipality without an admin label gets its province (the region name) appended.
for (const [src, n] of [['barangay', 22], ['district', 12]]) for (const it of sampleByRegion((wd[src] || []).filter(x => src !== 'barangay' || x.admin || x.label.includes(',')), n)) {
  const label = it.label.split(',')[0].trim();
  const admin = it.admin || (src === 'district' && !['QC', 'Metro Manila'].includes(it.region) ? it.region : null);
  const input = admin && !it.label.includes(',') ? `${label}, ${admin}` : it.label;
  addWd(it, src === 'barangay' ? 'barangay' : 'district/area', 'area', { style: { input, input_style: 'typed_area', api: 'typed' } });
  const c = cases[cases.length - 1]; if (c && c.truth.source_id === it.qid) { c.truth.tolerance_m = TOL[src]; c.subcategory = src; }
}

// duplicate names: the same label at places > 5 km apart, shared with no town -> needs_choice
{
  const groups = {};
  for (const src of ['church', 'school', 'barangay', 'hospital', 'university', 'mall', 'tourist'])
    for (const it of wd[src] || []) (groups[it.label.toLowerCase()] ||= []).push(it);
  const dups = Object.values(groups).filter(g => g.length >= 2 && g.some(a => g.some(b => dist(a.lat, a.lon, b.lat, b.lon) > 5000)))
    .sort((a, b) => a[0].label.localeCompare(b[0].label));
  for (const g of shuffle(dups).slice(0, 10)) {
    cases.push({ category: 'duplicate name', region: g[0].region, input: g[0].label, input_style: 'share_name_only', api: 'share', expect: 'needs_choice',
      truth: { any_of: g.map(x => ({ lat: x.lat, lon: x.lon, source_id: x.qid, region: x.region })), source: 'wikidata', licence: LIC.wikidata, tolerance_m: TOL[g[0].wdcat] || 400 },
      name: g[0].label, rider: RIDERS.home, subcategory: g[0].wdcat });
  }
}

// ---- OSM (circular) ----
const pois = osm.pois.map(p => ({ ...p, region: osmRegion(p) })).filter(p => p.region);
function addOsm(p, category, input, input_style, api, expect = 'exact', extra = {}) {
  if (used.has(p.osm)) return false; used.add(p.osm);
  cases.push({ category, region: p.region, input, input_style, api, expect,
    truth: { lat: p.lat, lon: p.lon, source: 'osm', source_id: p.osm, licence: LIC.osm, tolerance_m: TOL[category],
      polygon: p.poly ? { osm: p.osm, poly: p.poly } : null, polygon_source: p.poly ? 'osm (same object)' : null },
    name: p.name || `${p.hn} ${p.street}`, rider: riderFor(p.region), ...extra });
  return true;
}
const streetCity = p => [p.hn && p.street && !p.street.startsWith(p.hn) ? `${p.hn} ${p.street}` : p.street, p.city].filter(Boolean).join(', ');
const good = p => p.name && p.name.length >= 4 && !/^(motorcycle|parking|store|shop|restaurant|sari-sari store)$/i.test(p.name) && !/^barangay\b/i.test(p.name);
// chain with branch named (street + city): the specific branch is expected
for (const p of sampleByRegion(pois.filter(p => p.chain && p.street && good(p) && ['restaurant', 'pharmacy', 'bank', 'shop'].includes(p.kind)), 16))
  addOsm(p, 'chain restaurant', `${p.name}\n${streetCity(p)}`, 'share_text', 'share', 'exact', { subcategory: p.kind });
for (const p of sampleByRegion(pois.filter(p => p.kind === 'restaurant' && !p.chain && !p.brand && p.street && good(p)), 14))
  addOsm(p, 'independent restaurant', `${p.name}\n${streetCity(p)}`, 'share_text', 'share');
for (const p of sampleByRegion(pois.filter(p => p.kind === 'shop' && !p.chain && !p.brand && p.street && good(p)), 14))
  addOsm(p, 'small business', `${p.name}\n${streetCity(p)}`, 'share_text', 'share');
for (const p of sampleByRegion(pois.filter(p => p.kind === 'fuel' && p.chain && good(p) && p.street), 10))
  addOsm(p, 'fuel', `${p.name}\n${streetCity(p)}`, 'share_text', 'share');
for (const p of sampleByRegion(pois.filter(p => p.kind === 'address' && p.hn && /^\d+[A-Za-z]?$/.test(p.hn) && p.street), 10))
  addOsm(p, 'residential address', `${p.hn} ${p.street}, ${p.city}`, 'typed', 'typed');
for (const p of sampleByRegion(pois.filter(p => p.kind === 'subdivision' && p.poly && good(p) && !/village/i.test(p.name)), 8))
  addOsm(p, 'subdivision', `${p.name}, ${p.city}`, 'typed_area', 'typed', 'area');
// "walled": gated villages (Philippine "... Village" residential areas are as a rule gated) - a heuristic, recorded
for (const p of sampleByRegion(pois.filter(p => p.kind === 'subdivision' && p.poly && good(p) && /village/i.test(p.name)), 6))
  addOsm(p, 'walled', `${p.name}\n${p.city}`, 'share_text', 'share', 'area', { notes: 'gated-village heuristic (name contains Village)' });
for (const p of sampleByRegion(pois.filter(p => p.divided && !p.chain && good(p) && ['restaurant', 'shop', 'bank', 'pharmacy'].includes(p.kind)), 10))
  addOsm(p, 'divided highway', `${p.name}\n${streetCity(p)}`, 'share_text', 'share', 'exact', { notes: 'on a divided road: arrival side matters' });
// motorcycle parking at a Wikidata landmark (truth = the OSM parking node; input = "<landmark> motorcycle parking")
{
  const lm = [...(wd.mall || []), ...(wd.university || []), ...(wd.hospital || []), ...(wd.stadium || [])];
  const mp = osm.pois.filter(p => p.kind === 'motorcycle_parking').sort((a, b) => a.osm.localeCompare(b.osm));
  let n = 0;
  for (const p of mp) {
    const near = lm.map(l => [l, dist(l.lat, l.lon, p.lat, p.lon)]).filter(x => x[1] < 600).sort((a, b) => a[1] - b[1])[0];
    if (!near || n >= 6) continue;
    if (addOsm({ ...p, region: near[0].region, name: `${near[0].label} motorcycle parking` }, 'motorcycle parking', `${near[0].label} motorcycle parking`, 'typed', 'typed', 'exact',
      { notes: `parking node ${Math.round(near[1])} m from ${near[0].qid}` })) n++;
  }
}
// chains with NO branch in the input: must come back needs_choice, never one answer (no truth position)
const CHAIN_ONLY = [['Jollibee', 'home'], ["McDonald's", 'home'], ['Mang Inasal', 'home'], ['Mercury Drug', 'home'], ['7-Eleven', 'home'],
  ['Petron', 'home'], ['Shell', 'home'], ['Chowking', 'home'], ['Puregold', 'home'], ['BDO', 'home'], ['Starbucks', 'home'], ['Watsons', 'home'],
  ['Jollibee', 'Cebu'], ['Mercury Drug', 'Davao']];
for (const [brand, where] of CHAIN_ONLY)
  cases.push({ category: 'chain restaurant', subcategory: 'chain_no_branch', region: where === 'home' ? 'QC' : where, input: brand, input_style: 'share_name_only', api: 'share',
    expect: 'needs_choice', truth: { source: 'none', licence: null, tolerance_m: null, note: 'chain without branch: any single answer is wrong' },
    name: brand, rider: riderFor(where === 'home' ? 'QC' : where) });

// ---- ids + split (>= 30% holdout, fixed seed, stratified by category) ----
cases.sort((a, b) => (a.category + a.input).localeCompare(b.category + b.input));
const byCat = {}; cases.forEach(c => (byCat[c.category] ||= []).push(c));
for (const cat of Object.keys(byCat).sort()) shuffle(byCat[cat]).forEach((c, i) => { c.split = (i % 3 === 0) ? 'holdout' : 'dev'; });
cases.forEach((c, i) => { c.id = `b${String(i + 1).padStart(3, '0')}`; });
const ordered = cases.map(({ id, ...rest }) => ({ id, ...rest }));
fs.writeFileSync(outFile, JSON.stringify({ version: 1, seed: SEED, built: new Date().toISOString().slice(0, 10),
  sources: { wikidata: 'Wikidata P625 via query.wikidata.org, CC0-1.0', osm: 'Geofabrik philippines-latest.osm.pbf, ODbL-1.0 (c) OpenStreetMap contributors' },
  riders: RIDERS, cases: ordered }, null, 1));
const tally = (k) => ordered.reduce((m, c) => (m[c[k]] = (m[c[k]] || 0) + 1, m), {});
console.log(ordered.length, 'cases', tally('split'), tally('category'), tally('region'), ordered.reduce((m, c) => (m[c.truth.source] = (m[c.truth.source] || 0) + 1, m), {}));
