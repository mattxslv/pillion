// Case-by-case comparison of two benchmark runs (e.g. baseline vs integrated branch).
//   node tools/search/bench/compare.js <before/results.json> <after/results.json> [--split holdout]
// Prints headline deltas, then every case whose first-attempt verdict changed (fixed / regressed / changed),
// and the destination agreement between the runs (same verdict and destination within 30 m).
const fs = require('fs');
const [fa, fb] = process.argv.slice(2).filter(a => !a.startsWith('--') && !['dev', 'holdout'].includes(a));
const split = process.argv.includes('--split') ? process.argv[process.argv.indexOf('--split') + 1] : null;
const A = JSON.parse(fs.readFileSync(fa, 'utf8')), B = JSON.parse(fs.readFileSync(fb, 'utf8'));
const rank = v => ({ OK: 5, 'CHOICE-OK': 5, 'OK-flagged': 4, CHOICE: 3, 'SINGLE-flagged': 2, 'WRONG-flagged': 2, NONE: 1, 'WRONG-silent': 0, 'SINGLE-silent': 0 })[v] ?? 0;
const pa = new Map(A.scored.perCase.map(p => [p.id, p])), pb = new Map(B.scored.perCase.map(p => [p.id, p]));
const ids = [...pa.keys()].filter(id => pb.has(id) && (!split || pa.get(id).split === split));
const cnt = (m, v) => ids.filter(id => m.get(id).verdict === v).length;
console.log(`before: ${A.meta.label} (${A.meta.api}, ${A.meta.navcoreSha256})  after: ${B.meta.label} (${B.meta.api}, ${B.meta.navcoreSha256})  cases: ${ids.length}${split ? ' ' + split : ''}`);
for (const v of ['OK', 'OK-flagged', 'WRONG-flagged', 'WRONG-silent', 'NONE', 'CHOICE', 'CHOICE-OK', 'SINGLE-flagged', 'SINGLE-silent'])
  console.log(`  ${v.padEnd(15)} ${String(cnt(pa, v)).padStart(4)} -> ${String(cnt(pb, v)).padStart(4)}`);
let same = 0; const rows = [];
for (const id of ids) {
  const a = pa.get(id), b = pb.get(id);
  if (a.verdict === b.verdict && (a.distM == null) === (b.distM == null) && (a.distM == null || Math.abs(a.distM - b.distM) <= 30)) same++;
  if (a.verdict !== b.verdict) rows.push([rank(b.verdict) - rank(a.verdict), id, a, b]);
}
console.log(`  identical outcome: ${same}/${ids.length}`);
rows.sort((x, y) => x[0] - y[0]);
for (const [d, id, a, b] of rows) console.log(`${d > 0 ? 'FIXED    ' : d < 0 ? 'REGRESSED' : 'CHANGED  '} ${id} ${a.split.padEnd(7)} ${a.category.padEnd(22)} ${a.verdict} -> ${b.verdict}  ${a.input.replace(/\n/g, ' / ').slice(0, 50)}`);
