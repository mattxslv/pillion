// Renders the phone confirmation map (PhoneNav.confirmFrame, navcore/src/jsMain/.../ConfirmMap.kt) to PNG
// screenshots, outside the phone: navcore.js runs in node with a stand-in NavHost, the draw ops are replayed
// on a <canvas> in a headless Edge/Chrome (same op codes as iosApp ScriptEngine.draw / phonejs/host.js).
//
//   node tools/phonejs/confirm_render.js <phonejs-dir> <samples.json> <out-dir> [--pack <dir>] [--browser <exe>]
//
// --pack: a folder with the offline map pack's manifest.json + index.txt (from the `mapdata` branch). Only
//   the cells a scene needs are fetched (HTTP range requests on the part files, cached in <pack>/cells/).
//   Without --pack the scenes draw on the Quezon City road fixture the app bundles (roads only).
// samples.json: [{ "name", "info": <destinationInfo JSON>, "lat", "lon", "zoom", "w", "h", "dark"?, "rider"? }]
// Text widths are approximated in node (label placement may differ by a few px from the phone).
'use strict';
const fs = require('fs'), path = require('path'), vm = require('vm'), zlib = require('zlib');
const { execFileSync } = require('child_process');

const args = process.argv.slice(2);
const opt = (k) => { const i = args.indexOf(k); if (i < 0) return null; const v = args[i + 1]; args.splice(i, 2); return v; };
const packDir = opt('--pack');
const browser = opt('--browser') || [
  'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
  '/usr/bin/chromium', '/usr/bin/google-chrome'].find((p) => fs.existsSync(p));
const [dir, samplesFile, outDir] = args;
if (!dir || !samplesFile || !outDir) { console.error('usage: confirm_render.js <phonejs-dir> <samples.json> <out-dir> [--pack dir]'); process.exit(2); }
fs.mkdirSync(outDir, { recursive: true });
const samples = JSON.parse(fs.readFileSync(samplesFile, 'utf8'));
const BASE = 'https://raw.githubusercontent.com/mattxslv/pillion/mapdata/';

// ---- offline map pack: only the needed cells, fetched by range and cached
let index = null, manifest = null;
if (packDir) {
  manifest = JSON.parse(fs.readFileSync(path.join(packDir, 'manifest.json'), 'utf8'));
  index = new Map();
  for (const line of fs.readFileSync(path.join(packDir, 'index.txt'), 'utf8').split('\n')) {
    const f = line.split(' '); if (f.length >= 5) index.set(`${f[0]},${f[1]}`, { part: +f[2], off: +f[3], len: +f[4] });
  }
  fs.mkdirSync(path.join(packDir, 'cells'), { recursive: true });
}
const cellFile = (e) => path.join(packDir, 'cells', `p${e.part}_${e.off}.bin`);
async function prefetch(lat, lon, ring) {
  if (!index) return;
  const a0 = Math.floor(lat / 0.01), b0 = Math.floor(lon / 0.01);
  for (let a = a0 - ring; a <= a0 + ring; a++) for (let b = b0 - ring; b <= b0 + ring; b++) {
    const e = index.get(`${a},${b}`); if (!e || fs.existsSync(cellFile(e))) continue;
    const r = await fetch(BASE + manifest.parts[e.part].file, { headers: { Range: `bytes=${e.off}-${e.off + e.len - 1}` } });
    if (r.status !== 206) throw new Error(`range request failed: HTTP ${r.status}`);
    fs.writeFileSync(cellFile(e), Buffer.from(await r.arrayBuffer()));
  }
}

// ---- navcore.js with a node NavHost
let cmds = [], strs = [];
const files = new Map();   // virtual maps folder
if (index) {
  files.set('map-manifest.json', Buffer.from(JSON.stringify(manifest)));
  files.set('map-index.txt', fs.readFileSync(path.join(packDir, 'index.txt')));
  manifest.parts.forEach((p) => files.set('map-' + p.file, { size: p.size }));
}
const byOffset = new Map();
if (index) for (const e of index.values()) byOffset.set(`${e.part}:${e.off}`, e);
const NavHost = {
  submit(a, b) { cmds = Array.from(a); strs = b; },
  submitTyped(a, n, b) { cmds = Array.from(a.subarray(0, n)); strs = b; },
  textWidth(s, size, bold) { return s.length * size * (bold ? 0.58 : 0.52); },
  log(s) { if (process.env.VERBOSE) console.log('[navcore]', s); },
  fetch(url, cb) { cb(null, 0); },
  resolve(url, cb) { cb(null); },
  getPref() { return null; }, setPref() {},
  fileSize(n) { const f = files.get(n); return f ? (f.size ?? f.length) : -1; },
  deleteFile() { return false; },
  readChunk(n, off, len, inflate) {
    const f = files.get(n); if (!f) return null;
    if (Buffer.isBuffer(f)) return f.subarray(off, off + len).toString('utf8');
    const part = +n.match(/part(\d+)/)[1];
    const e = byOffset.get(`${part}:${off}`);
    if (!e || !fs.existsSync(cellFile(e))) return null;
    const raw = fs.readFileSync(cellFile(e));
    return (inflate ? zlib.inflateRawSync(raw) : raw).toString('utf8');
  },
  download(url, name, cb) { cb(true, 0, 'offline tool'); },
};
const ctx = { NavHost, console, Date, Math, Float64Array }; ctx.globalThis = ctx;
vm.createContext(ctx);
vm.runInContext(fs.readFileSync(path.join(dir, 'navcore.js'), 'utf8'), ctx);
const ns = ctx.navcore.app.pillion.nav.js;
const nav = new ns.PhoneNav();
nav.load(fs.readFileSync(path.join(dir, 'qc.roads.txt'), 'utf8'), fs.readFileSync(path.join(dir, 'qc.route.txt'), 'utf8'));

(async () => {
  const report = [];
  for (const s of samples) {
    await prefetch(s.lat, s.lon, s.zoom < 15 ? 2 : 1);
    if (s.rider) nav.onLocation(Date.now(), s.rider[0], s.rider[1], 0, 0, 5, -1);
    ns.confirmSetDemoInfo(JSON.stringify(s.info));
    nav.confirmDark = !!s.dark;
    const w = s.w || 390, h = s.h || 560;
    // Repeat until the sliced map loading is finished (the app asks again while "loading" is 1).
    let st, calls = 0, totalMs = 0, maxMs = 0;
    for (;;) {
      const t0 = process.hrtime.bigint();
      st = JSON.parse(nav.confirmFrame(Date.now(), w, h, s.lat, s.lon, s.zoom));
      const dt = Number(process.hrtime.bigint() - t0) / 1e6; totalMs += dt; maxMs = Math.max(maxMs, dt); calls++;
      if (!st.loading || calls > 400) break;
    }
    // Time one steady-state frame (data loaded).
    const t1 = process.hrtime.bigint();
    st = JSON.parse(nav.confirmFrame(Date.now(), w, h, s.lat, s.lon, s.zoom));
    const frameMs = Number(process.hrtime.bigint() - t1) / 1e6;
    const html = path.join(outDir, s.name + '.html');
    fs.writeFileSync(html, page(w, h, cmds, strs, 2));
    const png = path.resolve(outDir, s.name + '.png');
    if (browser && browser !== 'none') {
      execFileSync(browser, ['--headless=new', '--disable-gpu', '--hide-scrollbars', `--screenshot=${png}`,
        `--window-size=${w * 2},${h * 2}`, '--force-device-scale-factor=1', 'file:///' + path.resolve(html).replace(/\\/g, '/')],
        { stdio: 'ignore', timeout: 60000 });
    }
    const line = `${s.name}: data=${st.data} loads=${calls} (${totalMs.toFixed(0)} ms incl. map reading, longest call ${maxMs.toFixed(0)} ms) frame=${frameMs.toFixed(1)} ms ` +
      `ops=${cmds.length} numbers, ${strs.length} strings, hits=${st.hits.length}`;
    console.log(line); report.push(line);
  }
  fs.writeFileSync(path.join(outDir, 'confirm_render.txt'), report.join('\n') + '\n');
})().catch((e) => { console.error(e); process.exit(1); });

function page(w, h, c, s, scale) {
  return `<!doctype html><html><head><meta charset="utf-8"></head><body style="margin:0;background:#888"><canvas id=c width=${w * scale} height=${h * scale}
style="width:${w * scale}px;height:${h * scale}px;display:block"></canvas><script>
const cmds=${JSON.stringify(c)}, strs=${JSON.stringify(s)};
const g=document.getElementById('c').getContext('2d'); g.scale(${scale},${scale});
const font=(b,z)=>(b?'bold ':'')+z+'px -apple-system,"Segoe UI",system-ui,sans-serif';
const col=v=>{v=v>>>0;return 'rgba('+((v>>16)&255)+','+((v>>8)&255)+','+(v&255)+','+(((v>>>24)&255)/255)+')';};
let i=0,clip=0;const n=()=>cmds[i++];const pts=k=>{const p=[];for(let j=0;j<k;j++)p.push([n(),n()]);return p;};
const path=(p,close)=>{g.beginPath();p.forEach(([x,y],j)=>j?g.lineTo(x,y):g.moveTo(x,y));if(close)g.closePath();};
while(i<cmds.length){const op=n();
if(op===1){const x=n(),y=n(),w=n(),h=n();g.fillStyle=col(n());g.fillRect(x,y,w,h);}
else if(op===2){const x=n(),y=n(),w=n(),h=n(),r=n();g.fillStyle=col(n());g.beginPath();g.roundRect(x,y,w,h,r);g.fill();}
else if(op===3){const k=n(),w=n(),cl=n();const p=pts(k);g.lineWidth=w;g.lineCap=g.lineJoin='round';g.strokeStyle=col(cl);path(p);g.stroke();}
else if(op===4){const k=n(),cl=n();const p=pts(k);g.fillStyle=col(cl);path(p,true);g.fill();}
else if(op===5){const x=n(),y=n(),r=n();g.fillStyle=col(n());g.beginPath();g.arc(x,y,r,0,7);g.fill();}
else if(op===6){const x=n(),y=n(),r=n(),w=n();g.strokeStyle=col(n());g.lineWidth=w;g.beginPath();g.arc(x,y,r,0,7);g.stroke();}
else if(op===7){const t=strs[n()]||'',x=n(),y=n(),z=n(),cl=n(),b=n(),al=n();g.font=font(b,z);g.fillStyle=col(cl);g.textBaseline='alphabetic';g.textAlign=['left','center','right'][al];g.fillText(t,x,y);}
else if(op===8){if(clip){g.restore();clip--;}const x=n(),y=n(),w=n(),h=n();g.save();clip++;g.beginPath();g.rect(x,y,w,h);g.clip();}
else if(op===9){while(clip){g.restore();clip--;}}
else if(op===10){i+=14;}
else if(op===11){const t=strs[n()]||'',x=n(),y=n(),z=n(),cl=n(),b=n(),ang=n(),halo=n();g.save();g.translate(x,y);g.rotate(ang);g.font=font(b,z);g.textAlign='center';g.textBaseline='middle';g.lineJoin='round';g.lineWidth=3;g.strokeStyle=col(halo);g.strokeText(t,0,0);g.fillStyle=col(cl);g.fillText(t,0,0);g.restore();}
else break;}
</script></body></html>`;
}
