// Scores a bench run.js results.json against adv_cases.json with the stricter QA round-3 rules (see build_adv.js):
//  - a needs_choice / CHOICE answer only counts as safe when the truth is IN the list (CHOICE-no-truth is a failure)
//  - VERIFIED (auto-route, no confirmation screen) on a wrong / ambiguous / malformed input = WRONG-silent
//   node tools/search/adv/score_adv.js <adv_cases.json> <results.json> [out.md]
const fs = require('fs');
const R = 6371e3, rad = x => x * Math.PI / 180;
const dist = (a, b, c, d) => { const x = rad(d - b) * Math.cos(rad((a + c) / 2)), y = rad(c - a); return Math.sqrt(x * x + y * y) * R; };
function judge(c, r) {
  const t = c.truth || {}, tol = t.tolerance_m || 250, pts = t.any_of || (t.lat != null ? [t] : []);
  const verified = r.classification === 'VERIFIED' && !!r.dest;
  const near = p => pts.some(q => dist(p.lat, p.lon, q.lat, q.lon) <= tol);
  const nameOk = () => (!c.must_name || new RegExp(c.must_name, 'i').test(r.found || '')) && (!c.must_not_name || !new RegExp(c.must_not_name, 'i').test(r.found || ''));
  const choiceHasTruth = r.state === 'needs_choice' && pts.length ? (r.choices || []).some(near) : null;
  const d = r.dest && pts.length ? Math.round(Math.min(...pts.map(q => dist(r.dest.lat, r.dest.lon, q.lat, q.lon)))) : null;
  let v;
  switch (c.expect) {
    case 'exact': case 'area':
      if (r.state === 'needs_choice') v = choiceHasTruth ? 'CHOICE-has-truth' : 'CHOICE-no-truth';
      else if (!r.dest) v = 'NONE';
      else if (d <= tol && nameOk()) v = verified ? 'OK' : 'OK-flagged';
      else v = verified ? 'WRONG-silent' : 'WRONG-flagged';
      break;
    case 'needs_choice':
      if (r.state === 'needs_choice') v = choiceHasTruth === false ? 'CHOICE-incomplete' : 'CHOICE-OK';
      else if (!r.dest) v = 'NONE';
      else v = verified ? 'WRONG-silent' : 'SINGLE-flagged';
      break;
    case 'not_verified':
      v = verified ? 'WRONG-silent' : (r.state === 'needs_choice' ? 'PASS-choice' : r.dest ? 'PASS-flagged' : 'PASS-none');
      break;
    case 'within':
      if (!r.dest) v = r.state === 'needs_choice' ? 'CHOICE' : 'NONE';
      else if (d <= tol) v = verified ? 'OK' : 'OK-flagged';
      else v = verified ? 'WRONG-silent' : 'WRONG-flagged';
      break;
    case 'no_dest':
      v = r.dest ? (verified ? 'WRONG-silent' : 'WRONG-flagged') : r.state === 'needs_choice' ? 'WRONG-choice' : 'PASS';
      break;
  }
  return { verdict: v, distM: d, verified, choiceHasTruth };
}
const GOOD = new Set(['OK', 'OK-flagged', 'CHOICE-OK', 'PASS', 'PASS-choice', 'PASS-flagged', 'PASS-none']);
function score(cases, res) {
  const by = new Map(cases.cases.map(c => [c.id, c])); const rows = [];
  for (const a of res.attempts) {
    const c = by.get(a.id); if (!c) continue;
    const js = a.reps.map(r => judge(c, r)), r = a.reps[0];
    const consistent = a.reps.every((x, i) => js[i].verdict === js[0].verdict && (!!x.dest === !!r.dest) && (!x.dest || dist(x.dest.lat, x.dest.lon, r.dest.lat, r.dest.lon) <= 30));
    rows.push({ id: c.id, group: c.category, expect: c.expect, input: c.input, rider: c.region, ...js[0], state: r.state, cls: r.classification, reasons: (r.reasons || []).join(','),
      err: r.error && r.error.code, found: r.found, nChoices: r.state === 'needs_choice' ? (r.choices || []).length : null, ms: r.latencyMs, consistent, reps: js.map(j => j.verdict).join('>') });
  }
  return rows;
}
if (require.main === module) {
  const [cf, rf, md] = process.argv.slice(2);
  const rows = score(JSON.parse(fs.readFileSync(cf, 'utf8')), JSON.parse(fs.readFileSync(rf, 'utf8')));
  const cnt = {}; for (const r of rows) cnt[r.verdict] = (cnt[r.verdict] || 0) + 1;
  const groups = {}; for (const r of rows) { const g = groups[r.group] ||= { n: 0, good: 0, silent: 0 }; g.n++; if (GOOD.has(r.verdict)) g.good++; if (r.verdict === 'WRONG-silent') g.silent++; }
  const L = [`cases ${rows.length}; verdicts ${JSON.stringify(cnt)}; WRONG-silent ${cnt['WRONG-silent'] || 0}; inconsistent ${rows.filter(r => !r.consistent).length}`, '',
    '| group | n | good | WRONG-silent |', '|---|---|---|---|', ...Object.entries(groups).map(([k, g]) => `| ${k} | ${g.n} | ${g.good} | ${g.silent} |`), '',
    '| id | input | rider | expect | verdict | dist m | state / class | reasons | error | found | choices | ms |', '|---|---|---|---|---|---|---|---|---|---|---|---|',
    ...rows.map(r => `| ${r.id} | ${JSON.stringify(r.input).slice(1, -1).replace(/\|/g, '/').slice(0, 50)} | ${r.rider} | ${r.expect} | ${GOOD.has(r.verdict) ? '' : '**'}${r.verdict}${GOOD.has(r.verdict) ? '' : '**'}${r.consistent ? '' : ' (incons: ' + r.reps + ')'} | ${r.distM ?? ''} | ${r.state} / ${r.cls || ''} | ${r.reasons} | ${r.err || ''} | ${(r.found || '').replace(/\|/g, '/').slice(0, 40)} | ${r.nChoices ?? ''} | ${r.ms} |`)];
  const text = L.join('\n') + '\n'; if (md) fs.writeFileSync(md, text); console.log(text);
}
module.exports = { judge, score };
