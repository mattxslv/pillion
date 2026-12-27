// Downloads benchmark ground-truth candidates from Wikidata (CC0 1.0) via the public SPARQL endpoint.
// Politely: one query at a time, 3 s apart. Output is raw candidate JSON per category (untrusted data;
// build_dataset.js filters and samples it).
//   node tools/search/bench/fetch_wikidata.js <outDir>
const fs = require('fs'), path = require('path');
const out = process.argv[2]; fs.mkdirSync(out, { recursive: true });
// region items: the item's admin chain (P131+) must reach one of these
const REGIONS = { Q1475: 'QC', Q13580: 'Metro Manila', Q13785: 'Cavite', Q13840: 'Laguna', Q13755: 'Bulacan', Q13874: 'Rizal',
  Q13870: 'Pampanga', Q13865: 'Nueva Ecija', Q13786: 'Cebu', Q1473: 'Davao' };
const CATS = {
  mall: ['Q31374404', 'Q11315'], university: ['Q3918', 'Q189004', 'Q38723'], hospital: ['Q16917'], airport: ['Q1248784', 'Q644371'],
  church: ['Q16970', 'Q2977', 'Q120560'], tourist: ['Q570116', 'Q33506', 'Q22698', 'Q4989906', 'Q23413'], school: ['Q3914', 'Q9826'],
  barangay: ['Q61878'], district: ['Q104157', 'Q24764', 'Q29946056', 'Q2914565'], stadium: ['Q483110', 'Q641226'],
};
const sleep = ms => new Promise(r => setTimeout(r, ms));
async function q(sparql) {
  const r = await fetch('https://query.wikidata.org/sparql?query=' + encodeURIComponent(sparql), {
    headers: { 'User-Agent': 'WaypointNMAX-QA/0.1 (personal navigation benchmark; nmax-nav@localhost)', Accept: 'application/sparql-results+json' } });
  if (!r.ok) throw new Error(r.status + ' ' + (await r.text()).slice(0, 200));
  return (await r.json()).results.bindings;
}
(async () => {
  for (const [cat, classes] of Object.entries(CATS)) {
    const f = path.join(out, cat + '.json'); if (fs.existsSync(f)) continue;
    const rows = [];
    for (const [rq, region] of Object.entries(REGIONS)) {
      const sparql = `SELECT DISTINCT ?i ?label ?coord ?adminLabel ?addr WHERE {
        VALUES ?cls { ${classes.map(c => 'wd:' + c).join(' ')} }
        ?i wdt:P31 ?cls; wdt:P17 wd:Q928; wdt:P625 ?coord; wdt:P131+ wd:${rq}.
        FILTER NOT EXISTS { ?i wdt:P576 [] } FILTER NOT EXISTS { ?i wdt:P5817 wd:Q56556915 }
        ?i rdfs:label ?label FILTER(lang(?label)="en")
        OPTIONAL { ?i wdt:P131 ?admin. ?admin rdfs:label ?adminLabel FILTER(lang(?adminLabel)="en") }
        OPTIONAL { ?i wdt:P6375 ?addr }
      } LIMIT 400`;
      try { let b; try { b = await q(sparql); } catch (e) { await sleep(15000); b = await q(sparql); }   // one retry (endpoint timeouts)
         for (const x of b) rows.push({ qid: x.i.value.split('/').pop(), label: x.label.value, coord: x.coord.value, admin: x.adminLabel?.value, addr: x.addr?.value, region, regionQid: rq }); console.log(cat, region, b.length); }
      catch (e) { console.log(cat, region, 'ERR', e.message); }
      await sleep(3000);
    }
    fs.writeFileSync(f, JSON.stringify(rows, null, 1));
  }
})();
