// Runs every ride test (phonejs/ridetest.js) through phonejs/navcore.js, offline, in a few seconds.
// Usage: node tools/phonejs/ridetest.js [phonejs dir] [--only id[,id]] [--log]
// Exit code 1 when a check fails. Watch the same rides in the browser: http://localhost:8765/ride-test.html
const fs = require('fs'), path = require('path'), vm = require('vm');
const args = process.argv.slice(2);
const onlyAt = args.indexOf('--only');
const only = onlyAt >= 0 ? (args[onlyAt + 1] || '').split(',').filter(Boolean) : [];
const dir = args.find((a, i) => !a.startsWith('--') && i !== onlyAt + 1) || path.join(__dirname, '..', '..', 'phonejs');
const showLog = args.includes('--log');

function loadNav() {
  const prefs = new Map(), logs = [];
  const ctx = { NavHost: {
    submit() {}, submitTyped() {},
    textWidth(s, size, bold) { return s.length * size * (bold ? 0.6 : 0.55); },
    log(s) { logs.push(s); if (showLog) console.log('   [navcore]', s); },
    fetch(url, cb) { setTimeout(() => cb(null, 0), 0); },          // offline: same result every run
    post(url, body, headers, cb) { setTimeout(() => cb(null, 0), 0); },
    resolve(url, cb) { setTimeout(() => cb(null), 0); },
    getPref(k) { return prefs.has(k) ? prefs.get(k) : null; }, setPref(k, v) { prefs.set(k, v); },
    fileSize() { return -1; }, deleteFile() { return false; }, readChunk() { return null; },
    download(url, name, cb) { setTimeout(() => cb(true, 0, 'offline'), 0); },
  }, console, Date, Math, setTimeout, clearTimeout };
  ctx.globalThis = ctx;
  vm.createContext(ctx);
  vm.runInContext(fs.readFileSync(path.join(dir, 'navcore.js'), 'utf8'), ctx);
  const nav = new ctx.navcore.app.pillion.nav.js.PhoneNav();
  nav.load(fs.readFileSync(path.join(dir, 'qc.roads.txt'), 'utf8'), fs.readFileSync(path.join(dir, 'qc.route.txt'), 'utf8'));
  return nav;
}

const RT = require(path.join(dir, 'ridetest.js'));
const baseRoute = fs.readFileSync(path.join(dir, 'qc.route.txt'), 'utf8');
let failed = 0, total = 0;
const t0 = Date.now();
for (const sc of RT.SCENARIOS) {
  if (only.length && !only.includes(sc.id)) continue;
  const nav = loadNav();                       // a fresh app for every ride
  const ride = new RT.Ride(nav, sc, baseRoute);
  const checks = ride.runToEnd();
  console.log(`\n${sc.name} (${sc.id}): ${(ride.path.length / 1000).toFixed(1)} km, ${(ride.samples.length / 60).toFixed(1)} min ridden`);
  for (const c of checks) {
    if (c.pass !== null) { total++; if (!c.pass) failed++; }
    console.log(`  ${c.pass === null ? 'info' : c.pass ? 'PASS' : 'FAIL'}  ${c.name}: ${c.detail}`);
  }
  if (showLog || checks.some(c => c.pass === false))
    console.log('  events: ' + ride.events.map(e => `${Math.round(e.t)}s ${e.what}`).join(', '));
}
console.log(`\n${total - failed}/${total} checks passed (${((Date.now() - t0) / 1000).toFixed(1)} s)`);
process.exit(failed ? 1 : 0);
