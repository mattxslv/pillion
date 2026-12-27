// Destination benchmark runner: drives the REAL phonejs/navcore.js (as the iPhone runs it) over cases.json with the
// real places pack and real Nominatim / Photon / Valhalla, through a record/replay HTTP cache so re-runs are
// deterministic and cheap. Works with the old API (navigateShared / navigateTo) and the contract API
// (submitRequest / destinationInfo, docs/DESTINATION_MODEL.md), picked automatically.
//
//   node tools/search/bench/run.js [--label NAME] [--net record|replay|live] [--repeat N] [--only REGEX]
//        [--split dev|holdout] [--limit N] [--repo DIR] [--pack DIR] [--cases FILE] [--cache FILE] [--out DIR]
//        [--api old|new] [--fast-replay]
//
//   --net record  (default) cache hit -> replayed; miss -> real request (polite), recorded. First run records.
//   --net replay  cache only; a miss is answered as "no connection" and counted (cacheMisses in the report).
//   --net live    no cache at all (measures today's servers).
//   Replayed answers arrive after their recorded latency (so request deadlines behave as recorded);
//   --fast-replay delivers them after 5 ms instead.
// Output: <out>/results.json (every attempt) and <out>/report.md (score.js). Default out: tools/search/bench/results/<label>.
const fs = require('fs'), vm = require('vm'), zlib = require('zlib'), path = require('path');
const { score, toMarkdown } = require('./score.js');

const args = process.argv.slice(2); const opt = (k, d) => { const i = args.indexOf('--' + k); return i < 0 ? d : (args[i + 1] && !args[i + 1].startsWith('--') ? args[i + 1] : true); };
const repo = path.resolve(opt('repo', path.join(__dirname, '..', '..', '..')));
// --pack DIR[,DIR...]: several folders are searched in order (places pack + landmark pack); files are read once.
const packDirs = String(opt('pack', path.join(repo, '..', 'ovt', 'ph'))).split(',').map(d => path.resolve(d));
const packDir = packDirs[0];
const casesFile = path.resolve(opt('cases', path.join(__dirname, 'cases.json')));
// default cache: the shared one next to the worktrees (recorded by the baseline run), else tools/search/bench/cache/
const sharedCache = path.join(repo, '..', 'work-qa', 'bench-cache', 'http-cache.json');
const cacheFile = path.resolve(opt('cache', fs.existsSync(path.dirname(sharedCache)) ? sharedCache : path.join(__dirname, 'cache', 'http-cache.json')));
const label = String(opt('label', 'run'));
const outDir = path.resolve(opt('out', path.join(__dirname, 'results', label)));
const netMode = String(opt('net', 'record'));
const repeat = +opt('repeat', 2);
const fastReplay = !!opt('fast-replay', false);
const UA = 'WaypointNMAX/0.1 (personal navigation benchmark; nmax-nav@localhost)';

// ---- record / replay cache ----
let cache = {}; if (netMode !== 'live' && fs.existsSync(cacheFile)) cache = JSON.parse(fs.readFileSync(cacheFile, 'utf8'));
let cacheDirty = 0; const netStats = { hits: 0, misses: 0, live: 0, liveFail: 0 };
function saveCache() { if (netMode === 'record' && cacheDirty) { fs.mkdirSync(path.dirname(cacheFile), { recursive: true }); fs.writeFileSync(cacheFile, JSON.stringify(cache)); cacheDirty = 0; } }
// polite spacing of live requests per host (Nominatim policy: max 1 request/s)
const lastHit = {}; const SPACING = { 'nominatim.openstreetmap.org': 1100, 'photon.komoot.io': 1000 };   // Photon became unreachable from this PC (2026-12-27, after ~2 h at up to 4 req/s; cause unknown): 1 req/s
function hostOf(u) { try { return new URL(u).host; } catch (e) { return ''; } }
let caseLive = false;

// ---- the app, in a JavaScriptCore-like VM ----
const fileCache = new Map();
const files = new Proxy({}, { get(_, n) { const k = String(n).replace(/^map-/, ''); if (fileCache.has(k)) return fileCache.get(k);
  const d = packDirs.find(d => fs.existsSync(path.join(d, k))); const b = d ? fs.readFileSync(path.join(d, k)) : undefined; fileCache.set(k, b); return b; } });
let valhallaDest = null, route = null, logs = [], pending = 0, lastActivity = Date.now(), attemptNo = 0;
// The app's clock = real time + skew (see the per-attempt jump below). Harness timeouts use real time.
const clock = { skew: 0 }; const RealDate = Date;
class FakeDate extends RealDate { constructor(...a) { if (a.length) super(...a); else super(RealDate.now() + clock.skew); } static now() { return RealDate.now() + clock.skew; } }
const ctx = { console, Date: FakeDate, Math, JSON, encodeURIComponent, decodeURIComponent, setTimeout, clearTimeout, performance };
ctx.globalThis = ctx;
function decodePolyline(s) { let i = 0, la = 0, lo = 0, o = []; while (i < s.length) { for (const k of [0, 1]) { let r = 0, sh = 0, b; do { b = s.charCodeAt(i++) - 63; r |= (b & 31) << sh; sh += 5 } while (b >= 32); const d = r & 1 ? ~(r >> 1) : r >> 1; if (k == 0) la += d; else lo += d } o.push([la / 1e6, lo / 1e6]) } return o }
function onRouteBody(t, status) {
  if (status === 200) try { const j = JSON.parse(t); const leg = j.trip.legs[0]; const pts = decodePolyline(leg.shape);
    route = { km: j.trip.summary.length, min: j.trip.summary.time / 60, end: pts[pts.length - 1] }; } catch (e) { route = { error: String(t).slice(0, 80) }; }
  else route = { error: `HTTP ${status} ${String(t).slice(0, 80)}` };
}
ctx.NavHost = {
  submit() {}, submitTyped() {}, textWidth(s, z) { return s.length * z * 0.55 },
  log(s) { if (/nav:/.test(s)) { logs.push(s); lastActivity = Date.now(); } },
  fetch(u, cb) {
    if (u.includes('overpass')) { setTimeout(() => cb(null, 0), 1); return; }
    const isRoute = u.includes('valhalla') && !u.includes('%22osrm%22') && !u.includes('"osrm"');
    if (isRoute) { try { const j = JSON.parse(decodeURIComponent(u.split('json=')[1] || '{}')); const l = j.locations || []; if (l.length) valhallaDest = l[l.length - 1]; } catch (e) {} }
    pending++; lastActivity = Date.now();
    // (a route answer belongs to the attempt that asked for it: a late answer of the previous case is not this case's route)
    const myAttempt = attemptNo;
    const done = (t, st) => { pending--; lastActivity = Date.now(); if (isRoute && myAttempt === attemptNo) onRouteBody(t, st); try { cb(t, st); } catch (e) { logs.push('nav: HOST callback threw ' + e); } };
    const hit = netMode !== 'live' && cache[u];
    if (hit) { netStats.hits++; setTimeout(() => done(hit.body, hit.status), fastReplay ? 5 : Math.min(hit.ms, 30000)); return; }
    if (netMode === 'replay') { netStats.misses++; (netStats.missHosts ||= {})[hostOf(u)] = (netStats.missHosts[hostOf(u)] || 0) + 1; setTimeout(() => done(null, 0), 5); return; }
    const h = hostOf(u), wait = Math.max(0, (lastHit[h] || 0) + (SPACING[h] || 0) - Date.now());
    lastHit[h] = Date.now() + wait; caseLive = true;
    setTimeout(() => {
      const t0 = Date.now(); netStats.live++;
      fetch(u, { headers: { 'User-Agent': UA }, signal: AbortSignal.timeout(30000) })
        .then(r => r.text().then(t => {
          // failures are never cached (a network failure must not replay as "not found")
          if (netMode === 'record' && r.status >= 200 && r.status < 500 && r.status !== 429) { cache[u] = { status: r.status, body: t, ms: Date.now() - t0 }; cacheDirty++; }
          done(t, r.status);
        }))
        .catch(() => { netStats.liveFail++; done(null, 0); });
    }, wait);
  },
  resolve(u, cb) { setTimeout(() => cb(u), 5) },   // inputs carry no short links
  fileSize(n) { const b = files[n]; return b ? b.length : -1 }, deleteFile() { return true },
  readChunk(n, off, len, inflate) { const b = files[n].subarray(off, off + len); return (inflate ? zlib.inflateRawSync(b) : b).toString('utf8'); },
  download(u, n, cb) { cb(true, 0, 'offline test') }, getPref() { return null }, setPref() {},
};
// --host-timer: the app's NavHost.later(ms, cb) (ScriptEngine.swift, builds after 2026-12-27): search slices also run
// between dash frames. Without it only frames / network callbacks advance the search (older app builds).
if (opt('host-timer', false)) ctx.NavHost.later = (ms, cb) => setTimeout(cb, ms);
vm.createContext(ctx);
vm.runInContext(fs.readFileSync(path.join(repo, 'phonejs', 'navcore.js'), 'utf8'), ctx);
const nav = new (vm.runInContext('navcore.app.pillion.nav.js.PhoneNav', ctx))();
nav.load(fs.readFileSync(path.join(repo, 'phonejs', 'qc.roads.txt'), 'utf8'), fs.readFileSync(path.join(repo, 'phonejs', 'qc.route.txt'), 'utf8'));
const ticker = setInterval(() => { try { nav.frame(FakeDate.now(), 480, 234); } catch (e) {} }, 200);   // deadlines run from the frame loop, as on the phone
const apiMode = opt('api', typeof nav.submitRequest === 'function' ? 'new' : 'old');
const sleep = ms => new Promise(r => setTimeout(r, ms));
const FAIL_RE = /no place|not found|failed|couldn|nothing to|took too long|no route|no GPS/i;
const FLAG_RE = /NOT SURE|words not in its name|APPROXIMATE|lookup failed|could not be checked/;

async function runOld(c) {
  valhallaDest = null; route = null; logs = []; attemptNo++;
  nav.stopNavigation();
  const [rl, ro] = c.rider; const t0 = Date.now();
  if (c.api === 'typed') nav.navigateTo(c.input, rl, ro, true); else nav.navigateShared(c.input, rl, ro, true);
  let endedQuiet = false;
  while (Date.now() - t0 < 40000 && !valhallaDest && !FAIL_RE.test(nav.status)) {
    await sleep(50);
    // the app gave up without a status message (e.g. fail() without say()): network idle and nothing new for 4 s
    if (pending === 0 && Date.now() - lastActivity > 4000 && Date.now() - t0 > 4000) { endedQuiet = true; break; }
  }
  const latencyMs = valhallaDest ? Date.now() - t0 : (endedQuiet ? lastActivity - t0 : Date.now() - t0);
  const dest = valhallaDest && { lat: valhallaDest.lat, lon: valhallaDest.lon };
  if (dest) { const t1 = Date.now(); while (Date.now() - t1 < 25000 && !route) await sleep(50); }
  let info = {}; try { info = JSON.parse(nav.destinationInfo()); } catch (e) {}
  let choices = []; try { choices = (JSON.parse(nav.shareChoices || '{}').places || []).map(p => ({ name: p.name, lat: p.lat, lon: p.lon })); } catch (e) {}
  const flagged = logs.some(l => FLAG_RE.test(l)) || info.verified === false;
  const found = (logs.filter(l => /share (found|APPROX|ADDRESS MATCH)/.test(l)).pop() || '').replace('nav: share ', '')
    || ((nav.status.match(/(?:routing to|routes? to) (.*?)(?:…| — |$)/) || [])[1] || '');
  return { state: dest ? (flagged ? 'needs_confirmation' : 'verified') : 'unresolved', dest, flagged, found, choices, latencyMs, endedQuiet,
    status: nav.status, error: dest ? null : { code: endedQuiet ? 'silent_end' : (FAIL_RE.test(nav.status) ? 'message' : 'timeout'), message: nav.status },
    route: route && route.km != null ? { km: +route.km.toFixed(2), min: Math.round(route.min), end: route.end } : (dest ? { error: route ? route.error : 'no route answer' } : null),
    log: logs.filter(l => /share|Photon|Nominatim|timed out|skipped|dropped/.test(l)).map(l => l.slice(0, 220)) };
}

async function runNew(c, rep) {
  valhallaDest = null; route = null; logs = []; attemptNo++;
  const reqId = `${c.id}-${rep}-${Date.now()}`;
  const [rl, ro] = c.rider || [NaN, NaN]; const t0 = Date.now();   // rider null = no GPS fix (QA adversarial cases)
  try { nav.cancelDestination && nav.cancelDestination('') } catch (e) {}
  nav.submitRequest(reqId, c.input, rl, ro, 10, c.api === 'typed' ? 'typed' : 'share');
  let info = {};
  while (Date.now() - t0 < 40000) {
    await sleep(50);
    try { info = JSON.parse(nav.destinationInfo()); } catch (e) { info = {}; }
    if (info.reqId === reqId && !['idle', 'resolving'].includes(info.state)) break;
  }
  const latencyMs = Date.now() - t0;
  const cands = (info.candidates || []).map(x => ({ id: x.id, name: x.name, lat: x.lat, lon: x.lon, classification: x.classification }));
  const sel = cands.find(x => x.id === info.selected) || null;
  let dest = null;
  if (['needs_confirmation', 'confirmed', 'navigating'].includes(info.state) && sel) dest = { lat: sel.lat, lon: sel.lon };
  // the rider confirms (benchmark): route from the rider position
  if (dest && info.state === 'needs_confirmation' && nav.confirmDestination) nav.confirmDestination(reqId, rl, ro);
  if (dest && !route && !valhallaDest && info.state !== 'navigating') { /* VERIFIED may route by itself */ }
  if (dest && c.rider) { const t1 = Date.now(); while (Date.now() - t1 < 25000 && !route) await sleep(50); }   // no fix: no route to wait for
  let after = info; try { after = JSON.parse(nav.destinationInfo()); } catch (e) {}
  const flagged = info.classification !== 'VERIFIED';
  return { state: info.state || 'none', classification: info.classification, reasons: (info.reasons || []).map(r => r.code), confidence: info.confidence,
    dest, arrival: after.arrival ? { lat: after.arrival.lat, lon: after.arrival.lon, type: after.arrival.type } : null,
    flagged, found: sel ? sel.name : '', choices: info.state === 'needs_choice' ? cands : cands.filter(x => x !== sel), latencyMs, error: info.error || null,
    route: route && route.km != null ? { km: +route.km.toFixed(2), min: Math.round(route.min), end: route.end } : (dest ? { error: route ? route.error : 'no route answer' } : null),
    log: logs.filter(l => /share|Photon|Nominatim|timed out|skipped|dropped/.test(l)).map(l => l.slice(0, 220)) };
}

(async () => {
  const data = JSON.parse(fs.readFileSync(casesFile, 'utf8'));
  let cases = data.cases;
  const only = opt('only', null); if (only) { const re = new RegExp(only, 'i'); cases = cases.filter(c => re.test(c.id) || re.test(c.category) || re.test(c.region) || re.test(c.input)); }
  const split = opt('split', null); if (split) cases = cases.filter(c => c.split === split);
  const limit = +opt('limit', 0); if (limit) cases = cases.slice(0, limit);
  let jsHash = require('crypto').createHash('sha256').update(fs.readFileSync(path.join(repo, 'phonejs', 'navcore.js'))).digest('hex').slice(0, 12);
  let gitHead = ''; try { gitHead = require('child_process').execSync('git rev-parse --short HEAD', { cwd: repo }).toString().trim(); } catch (e) {}
  console.log(`bench "${label}": ${cases.length} cases x ${repeat}, api=${apiMode}, net=${netMode}, navcore.js ${jsHash}, git ${gitHead}`);
  const attempts = [];
  for (const c of cases) {
    const reps = [];
    for (let rep = 0; rep < repeat; rep++) {
      caseLive = false;
      // Isolate attempts: the app's clock jumps 31 s, so its Nominatim 1 req/s skip and its 30 s "server down"
      // back-off from the previous case do not leak into this one (replayed runs are faster than live ones and
      // would otherwise see different sources). Real requests stay polite (host spacing above).
      clock.skew += 31000;
      const r = apiMode === 'new' ? await runNew(c, rep) : await runOld(c);
      reps.push(r);
      if (caseLive) await sleep(1000);   // polite pause between live cases
    }
    attempts.push({ id: c.id, reps });
    const r = reps[0];
    const d = r.dest && c.truth.lat != null ? Math.round(dist(r.dest.lat, r.dest.lon, c.truth.lat, c.truth.lon)) : null;
    console.log(`${c.id} ${c.split.padEnd(7)} ${c.category.slice(0, 16).padEnd(16)} ${r.state.padEnd(18)} ${d == null ? '' : d + ' m'}`.padEnd(70),
      `${String(r.latencyMs).padStart(5)} ms`, JSON.stringify(c.input).slice(0, 48).padEnd(48), '|', (r.found || r.status || '').slice(0, 60));
    if (attempts.length % 10 === 0) saveCache();
  }
  saveCache(); clearInterval(ticker);
  const meta = { label, date: new Date().toISOString(), api: apiMode, net: netMode, repeat, fastReplay, navcoreSha256: jsHash, gitHead, cases: casesFile, net_stats: netStats };
  const result = { meta, attempts };
  const scored = score(data, result);
  fs.mkdirSync(outDir, { recursive: true });
  fs.writeFileSync(path.join(outDir, 'results.json'), JSON.stringify({ ...result, scored }, null, 1));
  fs.writeFileSync(path.join(outDir, 'report.md'), toMarkdown(data, result, scored));
  console.log('\n' + fs.readFileSync(path.join(outDir, 'report.md'), 'utf8').split('\n').slice(0, 40).join('\n'));
  console.log(`\nwritten ${outDir}/results.json, report.md; net ${JSON.stringify(netStats)}`);
  process.exit(0);
})();
const R = 6371e3, rad = x => x * Math.PI / 180;
function dist(a, b, c, d) { const x = rad(d - b) * Math.cos(rad((a + c) / 2)), y = rad(c - a); return Math.sqrt(x * x + y * y) * R; }
