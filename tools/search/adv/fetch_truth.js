// Looks up ground-truth coordinates for the adversarial cases on Wikidata (CC0 1.0): wbsearchentities by label,
// keep items with country = Philippines (P17 Q928) and a coordinate (P625). Politely: 3 s between requests, honours 429 Retry-After.
// Output is a candidate list per search term; the Q-id used in adv_cases.json is picked from it BY HAND (the
// description is checked) and written into adv_cases.json together with the coordinate copied from this file.
//   node tools/search/adv/fetch_truth.js <out.json> "term1" "term2" ...
const fs = require('fs');
const UA = 'WaypointNMAX-QA/0.1 (personal navigation benchmark; nmax-nav@localhost)';
const sleep = ms => new Promise(r => setTimeout(r, ms));
async function api(params) {
  for (let i = 0; i < 5; i++) {
    await sleep(3000);
    const r = await fetch('https://www.wikidata.org/w/api.php?format=json&' + new URLSearchParams(params), { headers: { 'User-Agent': UA } });
    if (r.status === 429) { const ra = +(r.headers.get('retry-after') || 30); console.log('429, waiting', ra, 's'); await sleep(ra * 1000); continue; }
    if (!r.ok) throw new Error(r.status); return r.json();
  }
  throw new Error('rate limited');
}
(async () => {
  const [outFile, ...terms] = process.argv.slice(2);
  const out = fs.existsSync(outFile) ? JSON.parse(fs.readFileSync(outFile, 'utf8')) : {};
  for (const t of terms) {
    if (out[t]) continue;
    const s = await api({ action: 'wbsearchentities', search: t, language: 'en', limit: 8, type: 'item' });
    const ids = (s.search || []).map(x => x.id); if (!ids.length) { out[t] = []; continue; }
    const e = await api({ action: 'wbgetentities', ids: ids.join('|'), props: 'claims|labels|descriptions', languages: 'en' });
    out[t] = ids.map(id => e.entities[id]).filter(Boolean).map(it => {
      const c = it.claims || {}; const p = c.P625?.[0]?.mainsnak?.datavalue?.value; const cty = (c.P17 || []).map(x => x.mainsnak?.datavalue?.value?.id);
      return { id: it.id, label: it.labels?.en?.value, desc: it.descriptions?.en?.value, lat: p?.latitude, lon: p?.longitude, ph: cty.includes('Q928') };
    }).filter(x => x.ph && x.lat != null);
    console.log(t, '->', out[t].map(x => `${x.id} ${x.label} (${x.desc}) ${x.lat?.toFixed(5)},${x.lon?.toFixed(5)}`).join(' | '));
    fs.writeFileSync(outFile, JSON.stringify(out, null, 1));
  }
})();
