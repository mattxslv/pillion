// Scoring for the destination benchmark (used by run.js; also standalone to re-score saved results):
//   node tools/search/bench/score.js <cases.json> <results.json> [report.md]
// Verdicts per attempt (definitions in docs/BENCHMARK.md):
//   exact / area cases : OK | OK-flagged | WRONG-flagged | WRONG-silent | NONE | CHOICE (asked to choose; unnecessary)
//   needs_choice cases : CHOICE-OK | SINGLE-flagged (one answer + warning/alternatives) | SINGLE-silent | NONE
const fs = require('fs');
const R = 6371e3, rad = x => x * Math.PI / 180;
const dist = (a, b, c, d) => { const x = rad(d - b) * Math.cos(rad((a + c) / 2)), y = rad(c - a); return Math.sqrt(x * x + y * y) * R; };
const pip = (lat, lon, poly) => { let ins = false; for (const ring of poly) for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) { const [xi, yi] = ring[i], [xj, yj] = ring[j]; if ((yi > lat) !== (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) ins = !ins; } return ins; };
const STOP = new Set(['the', 'and', 'of', 'de', 'del', 'ng', 'sa', 'city', 'street', 'avenue', 'road', 'national', 'parish', 'church', 'hospital', 'school', 'high', 'university', 'college', 'center', 'centre', 'mall', 'medical', 'barangay', 'village', 'inc', 'branch']);
const words = s => (s || '').toLowerCase().normalize('NFD').replace(/[̀-ͯ]/g, '').split(/[^a-z0-9]+/).filter(w => w.length >= 3 && !STOP.has(w));
function identityOk(name, found) {
  const w = words(name); if (!w.length || !found) return null;
  const f = new Set(words(found)); return w.filter(x => f.has(x)).length / w.length >= 0.5;
}
const pct = (a, b) => b ? Math.round(1000 * a / b) / 10 : null;
const q = (arr, p) => { if (!arr.length) return null; const s = arr.slice().sort((a, b) => a - b); return s[Math.min(s.length - 1, Math.floor(s.length * p))]; };

function judge(c, r) {
  const t = c.truth, tol = t.tolerance_m;
  const o = { verdict: null, distM: null, inside: null, identity: null, branchOk: null, endpointM: null, endpointOk: null, routed: false, choiceHasTruth: null };
  const pos = r.dest;
  o.routed = !!(pos && r.route && r.route.km != null);
  const candPts = t.any_of || (t.lat != null ? [{ lat: t.lat, lon: t.lon }] : []);
  if (r.state === 'needs_choice') o.choiceHasTruth = candPts.length ? candPts.some(p => (r.choices || []).some(x => dist(x.lat, x.lon, p.lat, p.lon) <= (tol || 250))) : null;
  if (c.expect === 'needs_choice') {
    // [stricter scoring, wave 4] a choice counts only if it holds the truth, or (no truth: a chain) at least one real
    // branch (a choice whose name carries the input's first word); else CHOICE-MISSING.
    const brand = (String(c.input).split('\n')[0].match(/[\p{L}\d]+/u) || [''])[0].toLowerCase();
    const realBranch = (r.choices || []).some(x => (x.name || '').toLowerCase().includes(brand));
    o.verdict = r.state === 'needs_choice' ? ((o.choiceHasTruth === false || (o.choiceHasTruth == null && !realBranch)) ? 'CHOICE-MISSING' : 'CHOICE-OK')
      : !pos ? 'NONE' : (r.flagged ? 'SINGLE-flagged' : 'SINGLE-silent');
    if (pos && t.any_of) o.distM = Math.round(Math.min(...t.any_of.map(p => dist(pos.lat, pos.lon, p.lat, p.lon))));
    return o;
  }
  // [stricter scoring, wave 4] a choice without the truth in it is a failure of its own (CHOICE-MISSING).
  if (r.state === 'needs_choice') { o.verdict = o.choiceHasTruth === false ? 'CHOICE-MISSING' : 'CHOICE'; return o; }
  if (!pos) { o.verdict = 'NONE'; return o; }
  o.distM = Math.round(dist(pos.lat, pos.lon, t.lat, t.lon));
  if (t.polygon) o.inside = pip(pos.lat, pos.lon, t.polygon.poly);
  const within = o.distM <= tol || o.inside === true;
  o.verdict = within ? (r.flagged ? 'OK-flagged' : 'OK') : (r.flagged ? 'WRONG-flagged' : 'WRONG-silent');
  if (c.category !== 'residential address' && c.expect === 'exact') o.identity = identityOk(c.name, r.found);
  if (c.category === 'chain restaurant') o.branchOk = o.distM <= Math.max(tol, 250);
  if (r.route && r.route.end) {
    o.endpointM = Math.round(dist(r.route.end[0], r.route.end[1], t.lat, t.lon));
    o.endpointOk = o.endpointM <= tol + 100 || (t.polygon ? pip(r.route.end[0], r.route.end[1], t.polygon.poly) : false);
  }
  return o;
}
function causeHint(c, r, j) {
  const L = (r.log || []).join('\n');
  if (j.verdict === 'NONE') {
    if (r.endedQuiet) return 'app gave up without a status message';
    if (/gave up|took too long/.test(L + r.status)) return 'search deadline hit (slow servers)';
    if (/rejected .*not in/.test(L)) return 'match rejected by the place-word (town) check';
    if (/nothing named/.test(L)) return 'nothing with that name around the named town';
    if (/skipped \(1 request\/s\)/.test(L)) return 'no match; Nominatim skipped by its own 1 req/s limiter';
    if (/no match/.test(L)) return 'no source had a strict name match';
    return 'unresolved: ' + (r.error?.message || r.status || '').slice(0, 60);
  }
  if (j.verdict === 'SINGLE-silent' || j.verdict === 'SINGLE-flagged') return 'chain/duplicate without branch: one answer picked (nearest) instead of asking';
  if (j.verdict === 'CHOICE') return 'asked to choose although the input names one place';
  if (/WRONG/.test(j.verdict)) {
    if (/APPROXIMATE/.test(L)) return 'fell back to a street/area match (approximate address)';
    if (/area .* \(OpenStreetMap place\)/.test(L)) return 'area centre used';
    const path = c.api === 'typed' ? 'typed search' : 'share resolver';
    if (identityOk(c.name, r.found) === false) return `${path}: different place matched: "${(r.found || '').slice(0, 50)}"`;
    if (j.distM > 5000) return `${path}: same-name place in another town (${(j.distM / 1000).toFixed(1)} km; town in the input not enforced)`;
    if (j.distM > 1000) return `${path}: name matches, ${(j.distM / 1000).toFixed(1)} km off (other branch, or source position error)`;
    return `${path}: name matches, ${j.distM} m off (tolerance ${c.truth.tolerance_m} m; source position / entrance vs centroid)`;
  }
  if (j.verdict === 'OK-flagged') return 'correct, but warned (unnecessary warning)';
  return '';
}

function score(data, result) {
  const byId = new Map(data.cases.map(c => [c.id, c]));
  const per = [];
  for (const a of result.attempts) {
    const c = byId.get(a.id); if (!c) continue;
    const js = a.reps.map(r => judge(c, r));
    const j0 = js[0], r0 = a.reps[0];
    // consistency: every repetition gave the same verdict and the same destination (within 30 m) / same choice state
    let consistent = null;
    if (a.reps.length > 1) consistent = a.reps.every((r, i) => js[i].verdict === j0.verdict && (!!r.dest === !!r0.dest) && (!r.dest || dist(r.dest.lat, r.dest.lon, r0.dest.lat, r0.dest.lon) <= 30));
    per.push({ id: c.id, category: c.category, region: c.region, split: c.split, source: c.truth.source, expect: c.expect, input: c.input,
      ...j0, consistent, latencyMs: r0.latencyMs, found: r0.found, state: r0.state, reasons: r0.reasons, hint: causeHint(c, r0, j0),
      repVerdicts: js.map(x => x.verdict) });
  }
  const group = (rows) => {
    const n = rows.length, cnt = v => rows.filter(x => x.verdict === v).length;
    const pos = rows.filter(x => x.expect !== 'needs_choice'), nc = rows.filter(x => x.expect === 'needs_choice');
    const resolved = rows.filter(x => x.distM != null || ['OK', 'OK-flagged', 'WRONG-flagged', 'WRONG-silent', 'SINGLE-flagged', 'SINGLE-silent'].includes(x.verdict));
    const idn = pos.filter(x => x.identity != null), br = pos.filter(x => x.branchOk != null), ins = pos.filter(x => x.inside != null);
    const ep = pos.filter(x => x.endpointM != null), cons = rows.filter(x => x.consistent != null), lat = rows.map(x => x.latencyMs).filter(x => x != null);
    const correct = cnt('OK') + cnt('OK-flagged');
    return {
      n, OK: cnt('OK'), 'OK-flagged': cnt('OK-flagged'), 'WRONG-flagged': cnt('WRONG-flagged'), 'WRONG-silent': cnt('WRONG-silent'), NONE: cnt('NONE'), CHOICE: cnt('CHOICE'), 'CHOICE-MISSING': cnt('CHOICE-MISSING'),
      'CHOICE-OK': cnt('CHOICE-OK'), 'SINGLE-flagged': cnt('SINGLE-flagged'), 'SINGLE-silent': cnt('SINGLE-silent'),
      positionCases: pos.length, correctPct: pct(correct, pos.length), wrongSilentPct: pct(cnt('WRONG-silent') + cnt('SINGLE-silent'), n),
      unnecessaryWarningPct: pct(cnt('OK-flagged'), correct), unresolvedPct: pct(cnt('NONE'), n),
      needsChoiceCases: nc.length, needsChoiceCorrectPct: pct(cnt('CHOICE-OK'), nc.length),
      identityPct: pct(idn.filter(x => x.identity).length, idn.length), identityN: idn.length,
      branchPct: pct(br.filter(x => x.branchOk).length, br.length), branchN: br.length,
      containmentPct: pct(ins.filter(x => x.inside).length, ins.length), containmentN: ins.length,
      firstAttemptPct: pct(rows.filter(x => x.verdict === 'OK' || x.verdict === 'CHOICE-OK').length, n),
      consistencyPct: pct(cons.filter(x => x.consistent).length, cons.length), consistencyN: cons.length,
      routedPct: pct(resolved.filter(x => x.routed).length, resolved.length), routedN: `${resolved.filter(x => x.routed).length}/${resolved.length}`,
      endpointMedianM: q(ep.map(x => x.endpointM), 0.5), endpointOkPct: pct(ep.filter(x => x.endpointOk).length, ep.length),
      latencyP50: q(lat, 0.5), latencyP90: q(lat, 0.9), latencyP95: q(lat, 0.95),
    };
  };
  const by = (k, rows = per) => { const o = {}; for (const r of rows) (o[r[k]] ||= []).push(r); return Object.fromEntries(Object.entries(o).sort().map(([kk, v]) => [kk, group(v)])); };
  const out = { all: group(per), bySplit: by('split'), bySource: by('source'), byCategory: by('category'), byRegion: by('region'), split_source: {} };
  for (const s of ['dev', 'holdout']) out.split_source[s] = by('source', per.filter(x => x.split === s));
  out.perCase = per;
  return out;
}

function toMarkdown(data, result, s) {
  const m = result.meta, L = [];
  const COLS = ['n', 'OK', 'OK-flagged', 'WRONG-flagged', 'WRONG-silent', 'NONE', 'CHOICE', 'CHOICE-MISSING', 'CHOICE-OK', 'SINGLE-flagged', 'SINGLE-silent', 'correctPct', 'wrongSilentPct', 'unnecessaryWarningPct', 'needsChoiceCorrectPct', 'identityPct', 'containmentPct', 'consistencyPct', 'routedN', 'endpointMedianM', 'latencyP50', 'latencyP90', 'latencyP95'];
  const HDR = ['n', 'OK', 'OK flag', 'WRONG flag', '**WRONG silent**', 'NONE', 'choice (unneeded)', '**choice missing truth**', 'choice OK', 'single+flag', 'single silent', 'correct %', 'silent-wrong %', 'unneeded warn %', 'needs_choice %', 'identity %', 'inside polygon %', 'consistent %', 'routed', 'endpoint med m', 'p50 ms', 'p90 ms', 'p95 ms'];
  const table = (title, obj) => { L.push(`\n### ${title}\n`, '| group | ' + HDR.join(' | ') + ' |', '|---|' + HDR.map(() => '---').join('|') + '|');
    for (const [k, g] of Object.entries(obj)) L.push(`| ${k} | ` + COLS.map(c => g[c] == null ? '–' : g[c]).join(' | ') + ' |'); };
  L.push(`# Destination benchmark: ${m.label}`, '', `${m.date} · api **${m.api}** · net ${m.net}${m.fastReplay ? ' (fast replay)' : ''} · repeat ${m.repeat} · navcore.js sha256 ${m.navcoreSha256} · git ${m.gitHead} · HTTP ${JSON.stringify(m.net_stats)}`, '',
    'Holdout is scored separately; tune only on dev. `osm` truth is circular for this OSM-based app (search/branch logic only, not position accuracy). `none` = chains with no branch (needs_choice).');
  table('Headline (all cases)', { all: s.all });
  table('Dev vs holdout', s.bySplit);
  for (const sp of Object.keys(s.split_source)) table(`${sp} by truth source`, s.split_source[sp]);
  table('By category', s.byCategory);
  table('By region', s.byRegion);
  L.push('\n### Failures (first attempt; anything other than OK / CHOICE-OK)\n', '| id | split | src | category | region | input | verdict | dist m | found | cause (auto hint) |', '|---|---|---|---|---|---|---|---|---|---|');
  for (const r of s.perCase.filter(x => !['OK', 'CHOICE-OK'].includes(x.verdict)))
    L.push(`| ${r.id} | ${r.split} | ${r.source} | ${r.category} | ${r.region} | ${r.input.replace(/\n/g, ' / ').replace(/\|/g, '/').slice(0, 60)} | ${r.verdict} | ${r.distM ?? ''} | ${(r.found || '').replace(/\|/g, '/').slice(0, 50)} | ${r.hint} |`);
  const inc = s.perCase.filter(x => x.consistent === false);
  L.push(`\n### Inconsistent across repetitions (${inc.length})\n`);
  for (const r of inc) L.push(`- ${r.id} ${r.input.replace(/\n/g, ' / ').slice(0, 60)}: ${r.repVerdicts.join(' → ')}`);
  return L.join('\n') + '\n';
}
module.exports = { score, toMarkdown, judge };
if (require.main === module) {
  const [cf, rf, md] = process.argv.slice(2);
  const data = JSON.parse(fs.readFileSync(cf, 'utf8')), result = JSON.parse(fs.readFileSync(rf, 'utf8'));
  const s = score(data, result); const text = toMarkdown(data, result, s);
  if (md) fs.writeFileSync(md, text); else console.log(text);
}
