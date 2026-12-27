// QA round 3: longest synchronous JS slices while resolving destinations. On the phone, search runs in the same
// JavaScriptCore context as the 6 fps dash renderer (no JIT for an app's JSContext), so one long slice stalls the
// dash. Run under `node --jitless` for an interpreter-only proxy (PC CPU, not the iPhone's).
//   node --jitless tools/search/perf_slices.js [--cases FILE] [--only REGEX] [--limit N] [--pack DIR,DIR] [--cache FILE] [--json out.json]
// Every entry into navcore code is timed: submitRequest / confirmDestination calls, frame() ticks, network callbacks,
// timers the app sets. Network answers come from the bench record/replay cache (replay only, 5 ms); a miss = no connection.
const fs = require('fs'), vm = require('vm'), zlib = require('zlib'), path = require('path');
const { performance } = require('perf_hooks');
const root = path.join(__dirname, '..', '..');
const argv = process.argv.slice(2), opt = (k, d) => { const i = argv.indexOf('--' + k); return i < 0 ? d : argv[i + 1]; };
const packDirs = String(opt('pack', [path.join(root, '..', 'work-geocode', 'ph3'), path.join(root, '..', 'work-poi', 'landmarks')].join(','))).split(',').map(d => path.resolve(d));
const casesFile = path.resolve(opt('cases', path.join(__dirname, 'bench', 'cases.json')));
const cacheFile = path.resolve(opt('cache', path.join(root, '..', 'work-qa', 'bench-cache', 'http-cache.json')));
const cache = fs.existsSync(cacheFile) ? JSON.parse(fs.readFileSync(cacheFile, 'utf8')) : {};
const jitless = process.execArgv.includes('--jitless');

const slices = [];            // {ms, what, caseId, log}
let curCase = '-', lastLog = '', logsSince = [];
function timed(what, fn) {
  const t0 = performance.now(); logsSince = [];
  try { return fn(); } finally { const ms = performance.now() - t0; if (ms >= 1) slices.push({ ms: +ms.toFixed(1), what, caseId: curCase, log: logsSince.slice(-3).join(' | ').slice(0, 300) }); }
}
const fileCache = new Map();
const file = n => { const k = String(n).replace(/^map-/, ''); if (fileCache.has(k)) return fileCache.get(k);
  const d = packDirs.find(d => fs.existsSync(path.join(d, k))); const b = d ? fs.readFileSync(path.join(d, k)) : undefined; fileCache.set(k, b); return b; };
let route = null;
const ctx = { console, Math, JSON, encodeURIComponent, decodeURIComponent, Date, performance,
  setTimeout: (f, ms, ...a) => setTimeout(() => timed('app timer', () => f(...a)), ms), clearTimeout };
ctx.globalThis = ctx;
ctx.NavHost = {
  submit() {}, submitTyped() {}, textWidth(s, z) { return s.length * z * 0.55; },
  log(s) { lastLog = s; logsSince.push(s.slice(0, 140)); },
  fetch(u, cb) {
    const host = (u.match(/https?:\/\/([^/]+)/) || [])[1] || 'other';
    const hit = cache[u];
    if (u.includes('valhalla') && !u.includes('%22osrm%22')) route = u;
    setTimeout(() => timed('fetch cb ' + host, () => hit ? cb(hit.body, hit.status) : cb(null, 0)), 5);
  },
  resolve(u, cb) { setTimeout(() => timed('resolve cb', () => cb(u)), 5); },
  fileSize(n) { const b = file(n); return b ? b.length : -1; }, deleteFile() { return true; },
  readChunk(n, off, len, inflate) { const b = file(n).subarray(off, off + len); return (inflate ? zlib.inflateRawSync(b) : b).toString('utf8'); },
  download(u, n, cb) { cb(true, 0, 'offline test'); }, getPref() { return null; }, setPref() {},
};
// --host-timer: NavHost.later (app builds after 2026-12-27), each call timed as its own slice.
if (argv.includes('--host-timer')) ctx.NavHost.later = (ms, cb) => setTimeout(() => timed('host later', () => cb()), ms);
vm.createContext(ctx);
let t0 = performance.now();
// --navcore FILE: e.g. navcore/build/dist/js/productionExecutable/navcore.js (same code, with its source map, for --cpu-prof)
const navFile = path.resolve(opt('navcore', path.join(root, 'phonejs', 'navcore.js')));
vm.runInContext(fs.readFileSync(navFile, 'utf8'), ctx, { filename: navFile });
const nav = new (vm.runInContext('navcore.app.pillion.nav.js.PhoneNav', ctx))();
nav.load(fs.readFileSync(path.join(root, 'phonejs', 'qc.roads.txt'), 'utf8'), fs.readFileSync(path.join(root, 'phonejs', 'qc.route.txt'), 'utf8'));
const startupMs = performance.now() - t0;
// frame loop at the phone's dash rate (6 fps); idle frame cost measured before any search
const frameMs = [];
const tick = () => timed('frame (dash render + stepped work)', () => nav.frame(Date.now(), 480, 234));
for (let i = 0; i < 20; i++) { const a = performance.now(); nav.frame(Date.now(), 480, 234); frameMs.push(performance.now() - a); }
const idleFrame = frameMs.sort((a, b) => a - b)[10];
const ticker = setInterval(tick, 167);
const sleep = ms => new Promise(r => setTimeout(r, ms));

(async () => {
  let cases = JSON.parse(fs.readFileSync(casesFile, 'utf8')).cases;
  const only = opt('only', null); if (only) { const re = new RegExp(only, 'i'); cases = cases.filter(c => re.test(c.id) || re.test(c.category) || re.test(c.input)); }
  const limit = +opt('limit', 0); if (limit) cases = cases.slice(0, limit);
  console.log(`perf slices: ${cases.length} cases, ${jitless ? 'JITLESS' : 'JIT (run with node --jitless for the phone proxy)'}; startup ${startupMs.toFixed(0)} ms; idle frame median ${idleFrame.toFixed(1)} ms`);
  const perCase = [];
  for (const c of cases) {
    curCase = c.id; const before = slices.length; const rider = c.rider || [NaN, NaN];
    const reqId = c.id + '-' + Date.now(); route = null;
    timed('submitRequest', () => nav.submitRequest(reqId, c.input, rider[0], rider[1], 10, c.api === 'typed' ? 'typed' : 'share'));
    const s0 = Date.now(); let info = {};
    while (Date.now() - s0 < 20000) { await sleep(30); try { info = JSON.parse(nav.destinationInfo()); } catch (e) {} if (info.reqId === reqId && !['idle', 'resolving'].includes(info.state)) break; }
    if (info.state === 'needs_confirmation') { timed('confirmDestination', () => nav.confirmDestination(reqId, rider[0], rider[1])); await sleep(400); }
    await sleep(200);
    const mine = slices.slice(before); const mx = mine.reduce((a, b) => b.ms > a.ms ? b : a, { ms: 0, what: "-", log: "" });
    perCase.push({ id: c.id, input: c.input.replace(/\n/g, ' / ').slice(0, 40), state: info.state, wallMs: Date.now() - s0, maxSlice: mx.ms, maxWhat: mx.what, maxLog: mx.log, over100: mine.filter(s => s.ms > 100).length, totalBusy: +mine.reduce((a, b) => a + b.ms, 0).toFixed(0) });
    const p = perCase[perCase.length - 1];
    console.log(`${c.id} ${String(p.state).padEnd(18)} max ${String(p.maxSlice).padStart(6)} ms (${p.maxWhat}) >100ms:${p.over100} busy ${p.totalBusy} ms | ${p.input} | ${p.maxLog.slice(0, 120)}`);
    try { nav.cancelDestination(reqId); } catch (e) {}
  }
  clearInterval(ticker);
  const top = slices.slice().sort((a, b) => b.ms - a.ms).slice(0, 25);
  const q = p => { const s = perCase.map(x => x.maxSlice).sort((a, b) => a - b); return s[Math.min(s.length - 1, Math.floor(s.length * p))]; };
  console.log(`\nper-case longest slice: p50 ${q(0.5)} ms, p90 ${q(0.9)} ms, max ${q(1)} ms; cases with a slice > 100 ms: ${perCase.filter(x => x.over100).length}/${perCase.length}`);
  console.log('top slices:'); for (const s of top) console.log(`  ${String(s.ms).padStart(7)} ms  ${s.caseId}  ${s.what}  | ${s.log.slice(0, 200)}`);
  const out = opt('json', null); if (out) fs.writeFileSync(out, JSON.stringify({ jitless, startupMs, idleFrame, perCase, top }, null, 1));
  process.exit(0);
})();
