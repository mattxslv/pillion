// Offline map download test: Settings status and progress (PhoneNav.mapStatus / downloadProgress) with a fake
// map server that sends files in chunks, and a size check that never answers. Usage: node tools/phonejs/downloadtest.js
const fs = require('fs'), path = require('path'), vm = require('vm');
const dir = process.argv[2] || path.join(__dirname, '..', '..', 'phonejs');

let fakeNow = Date.UTC(2026, 11, 28, 12);
class FakeDate extends Date { constructor(...a) { a.length ? super(...a) : super(fakeNow); } static now() { return fakeNow; } }

const MAP = { format: 1, name: 'Luzon (test)', built: '2026-12-27', compressed: true, attribution: 'OSM', cellDeg: 0.01,
  index: { file: 'index.txt', size: 1000 }, parts: [{ file: 'part0.bin', size: 40e6 }, { file: 'part1.bin', size: 20e6 }], totalBytes: 60e6 + 1000 };

function app({ peekHangs, failAt }) {
  const files = new Map(), queue = [];
  const sizeOf = url => url.endsWith('manifest.json') ? JSON.stringify(MAP).length
    : url.endsWith('index.txt') ? 1000 : url.endsWith('part0.bin') ? 40e6 : url.endsWith('part1.bin') ? 20e6 : -1;
  const ctx = { NavHost: {
    submit() {}, submitTyped() {}, textWidth: (s, z) => s.length * z * 0.55, log() {},
    fetch(url, cb) { if (peekHangs) return; queue.push(() => cb(url.endsWith('/manifest.json') ? JSON.stringify(MAP) : null, url.endsWith('/manifest.json') ? 200 : 404)); },
    post(u, b, h, cb) { queue.push(() => cb(null, 0)); }, resolve(u, cb) { queue.push(() => cb(null)); },
    getPref: () => null, setPref() {},
    fileSize: n => files.has(n) ? files.get(n).size : -1,
    deleteFile: n => files.delete(n),
    readChunk: (n, off, len) => files.has(n) && files.get(n).text != null ? files.get(n).text.substr(off, len) : null,
    download(url, name, cb) {
      const size = sizeOf(url);
      if (size < 0) { queue.push(() => cb(true, 0, 'HTTP 404')); return; }
      // 10 progress calls, then done (a failure halfway through when asked)
      for (let k = 1; k <= 10; k++) queue.push(() => {
        if (failAt && url.endsWith(failAt) && k === 6) { cb(true, 0, 'The network connection was lost.'); return 'stop'; }
        if (k < 10) cb(false, size * k / 10, null);
        else { files.set(name, { size, text: url.endsWith('.json') ? JSON.stringify(MAP) : null }); cb(true, size, null); }
      });
    },
  }, console, Date: FakeDate, Math, setTimeout, clearTimeout };
  ctx.globalThis = ctx; vm.createContext(ctx);
  vm.runInContext(fs.readFileSync(path.join(dir, 'navcore.js'), 'utf8'), ctx);
  const nav = new ctx.navcore.app.pillion.nav.js.PhoneNav();
  nav.load(fs.readFileSync(path.join(dir, 'qc.roads.txt'), 'utf8'), fs.readFileSync(path.join(dir, 'qc.route.txt'), 'utf8'));
  // run queued network events one at a time, skipping the rest of a failed transfer
  const pump = (n = 1) => { for (let i = 0; i < n && queue.length; i++) { const r = queue.shift()(); if (r === 'stop') { while (queue.length && queue[0].toString().includes('failAt')) queue.shift(); } } };
  return { nav, pump, queue };
}

let failed = 0, total = 0;
const check = (name, ok, got) => { total++; if (!ok) failed++; console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${ok ? '' : `  (got: ${got})`}`); };

console.log('\nSize check never answers (no signal)');
{
  const { nav } = app({ peekHangs: true });
  const s1 = nav.mapStatus.split('\n')[0];
  check('says "Not downloaded" right away (not "checking")', /^Not downloaded/.test(s1), s1);
  fakeNow += 25000;
  const s2 = nav.mapStatus.split('\n')[0];
  check('still a clear status after 25 s', /^Not downloaded/.test(s2) && !/checking/i.test(s2), s2);
  check('no progress bar while nothing downloads', nav.downloadProgress === -1, nav.downloadProgress);
}

console.log('\nDownload: progress bar and percent');
{
  const { nav, pump, queue } = app({});
  nav.mapStatus;
  pump(5);
  nav.downloadMap();
  const seen = [], texts = [];
  for (let i = 0; i < 400 && queue.length; i++) { pump(); const p = nav.downloadProgress; if (p >= 0) seen.push(p); texts.push(nav.mapStatus.split('\n')[0]); }
  const mono = seen.every((p, i) => i === 0 || p >= seen[i - 1] - 1e-9);
  check('progress reported while downloading', seen.length > 20, seen.length);
  check('progress only goes up', mono, seen.slice(0, 12).map(x => x.toFixed(2)).join(' '));
  check('reaches 100 %', seen.length && Math.max(...seen) > 0.99, Math.max(...seen));
  check('status shows MB and percent', texts.some(t => /Map: downloading \d+ of 60 MB \(\d+ %\)/.test(t)), texts.find(t => /download/i.test(t)));
  check('progress bar gone when finished', nav.downloadProgress === -1, nav.downloadProgress);
}

console.log('\nConnection lost halfway');
{
  const { nav, pump, queue } = app({ failAt: 'part0.bin' });
  nav.downloadMap();
  for (let i = 0; i < 400 && queue.length; i++) pump();
  const s = nav.mapStatus.split('\n')[0];
  check('says it stopped and how to continue', /stopped .*Tap Download to continue/.test(s), s);
}

console.log(`\n${total - failed}/${total} download checks passed`);
process.exit(failed ? 1 : 0);
