// Phone-script render benchmark: runs phonejs/navcore.js the way ScriptEngine.swift does and prints the
// script time per frame() plus the draw-op count. `node --jitless` approximates the iPhone, where
// JavaScriptCore runs without a JIT (the phone is still a few times slower than a PC core).
// Usage: node [--jitless] tools/perf/bench.cjs [frames] [kmh]
//   PACK=<dir with map-manifest.json etc>  live ride over the offline map (else: bundled demo ride)
//   LAT,LON,COURSE  start of the live ride (default Quiapo, heading east)   TILT=1  3D view
//   DETAIL=0..2  map detail   DT=ms between frames   VERBOSE=1  script log
const fs = require('fs'), path = require('path'), zlib = require('zlib');
const root = path.join(__dirname, '..', '..');
const frames = +(process.argv[2] || 80), kmh = +(process.argv[3] || 30);
const pack = process.env.PACK || (fs.existsSync(path.join(__dirname, '.packdir')) ? fs.readFileSync(path.join(__dirname, '.packdir'), 'utf8').trim() : '');
let cmds = [], strs = [], ops = 0;
const fds = new Map();
const fd = n => { if (!fds.has(n)) fds.set(n, fs.openSync(path.join(pack, n), 'r')); return fds.get(n); };
globalThis.NavHost = {
  submit(a, b) { cmds = a; strs = b; },
  submitTyped(a, n, b) { cmds = { length: n }; strs = b; },
  textWidth(s, z, b) { return s.length * z * (b ? 0.6 : 0.55); },
  log(s) { if (process.env.VERBOSE) console.error('js:', s); },
  fetch(url, cb) { setTimeout(() => cb(null, 0), 0); },
  resolve(url, cb) { setTimeout(() => cb(null), 0); },
  fileSize(n) { try { return pack ? fs.statSync(path.join(pack, n)).size : -1; } catch { return -1; } },
  deleteFile() { return false; },
  readChunk(n, off, len, inflate) {
    const b = Buffer.alloc(len); fs.readSync(fd(n), b, 0, len, off);
    return (inflate ? zlib.inflateRawSync(b) : b).toString('utf8');
  },
  download(u, n, cb) { cb(true, 0, 'offline'); },
};
const navcore = require(process.env.JS ? path.resolve(process.env.JS) : path.join(root, 'phonejs', 'navcore.js'));   // JS=<dev build> for readable profiles
const nav = new navcore.app.pillion.nav.js.PhoneNav();
const rd = f => fs.readFileSync(path.join(root, 'phonejs', f), 'utf8');
console.log(nav.load(rd('qc.roads.txt'), rd('qc.route.txt')), pack ? `pack ${pack}` : 'demo');
nav.layout = 'full'; nav.autoDetail = false; nav.mapDetail = +(process.env.DETAIL || 2);
if (process.env.TILT) nav.command('view');
let lat = +(process.env.LAT || 14.5986), lon = +(process.env.LON || 120.9842); const course = +(process.env.COURSE || 90);
const dtMs = +(process.env.DT || 150), mps = kmh / 3.6;
if (pack) nav.startLive(); else nav.startDemo(kmh);
let now = Date.now(), lastFix = 0;
const times = [], warm = pack ? +(process.env.WARM || 300) : 10;
let loadMs = 0;
for (let i = 0; i < frames + warm; i++) {
  now += dtMs;
  if (pack && now - lastFix >= 1000) {
    const d = mps * (lastFix ? (now - lastFix) / 1000 : 0), r = course * Math.PI / 180;
    lat += d * Math.cos(r) / 111320; lon += d * Math.sin(r) / (111320 * Math.cos(lat * Math.PI / 180));
    nav.onLocation(now, lat, lon, mps, course, 5); lastFix = now;
  }
  const t0 = process.hrtime.bigint();
  const st = nav.frame(now, 480, 234);
  const ms = Number(process.hrtime.bigint() - t0) / 1e6;
  if (i < warm) loadMs += ms; else { times.push(ms); ops += cmds.length; }
  if (i === frames + warm - 1 && process.env.VERBOSE) console.error(st, nav.mapInfo ? nav.mapInfo() : '');
}
times.sort((a, b) => a - b);
const avg = times.reduce((a, b) => a + b, 0) / times.length;
console.log(`warm-up ${warm} frames ${loadMs.toFixed(0)} ms · measured ${times.length}: script ms avg ${avg.toFixed(1)} p50 ${times[times.length >> 1].toFixed(1)} p90 ${times[Math.floor(times.length * 0.9)].toFixed(1)} max ${times[times.length - 1].toFixed(1)} · numbers/frame ${(ops / times.length).toFixed(0)} · strings ${strs.length}`);
