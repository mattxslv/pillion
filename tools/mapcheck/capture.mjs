// Headless map-accuracy capture: opens phonejs/compare.html in Chrome for each spot and saves a PNG
// (ours | openstreetmap.org | satellite | ours over satellite).
// Needs serve-phone-js running (http://localhost:8765). Usage:
//   node tools/mapcheck/capture.mjs tools/mapcheck/spots.txt out_dir [zoom]
// spots.txt: one "name lat,lon" per line (# comments).
import { spawn } from 'node:child_process';
import { readFileSync, writeFileSync, mkdirSync, mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const [spotsFile, outDir, zoomArg] = process.argv.slice(2);
const zoom = zoomArg ?? '1';
const extra = (process.env.PACK ? '&pack=1' : '') + (process.env.EXTRA || '');   // EXTRA='&tilt=1&speed=40'
mkdirSync(outDir, { recursive: true });
const spots = readFileSync(spotsFile, 'utf8').split('\n').map(l => l.trim()).filter(l => l && !l.startsWith('#'))
  .map(l => { const [name, ll] = l.split(/\s+/); const [lat, lon] = ll.split(',').map(Number); return { name, lat, lon }; });

const chromePath = process.env.CHROME || 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const port = 9333;
const chrome = spawn(chromePath, ['--headless=new', `--remote-debugging-port=${port}`, '--window-size=1130,860',
  `--user-data-dir=${mkdtempSync(join(tmpdir(), 'mapcheck-'))}`, '--no-first-run', 'about:blank'], { stdio: 'ignore' });
const sleep = ms => new Promise(r => setTimeout(r, ms));

async function target() {
  for (let i = 0; i < 50; i++) {
    try { const l = await (await fetch(`http://127.0.0.1:${port}/json`)).json(); const p = l.find(t => t.type === 'page'); if (p) return p; } catch {}
    await sleep(200);
  }
  throw new Error('chrome did not start');
}
const t = await target();
const ws = new WebSocket(t.webSocketDebuggerUrl);
await new Promise(r => ws.addEventListener('open', r));
let id = 0; const waits = new Map();
ws.addEventListener('message', e => { const m = JSON.parse(e.data); if (m.id && waits.has(m.id)) { waits.get(m.id)(m); waits.delete(m.id); } });
const cmd = (method, params = {}) => new Promise(r => { const i = ++id; waits.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
const evalJs = async x => (await cmd('Runtime.evaluate', { expression: x, returnByValue: true })).result?.result?.value;

await cmd('Emulation.setDeviceMetricsOverride', { width: 1130, height: 860, deviceScaleFactor: 1, mobile: false });
const results = [];
for (const s of spots) {
  await cmd('Page.navigate', { url: `http://localhost:8765/compare.html?lat=${s.lat}&lon=${s.lon}&zoom=${zoom}${extra}` });
  let ok = false, info = '';
  for (let i = 0; i < +(process.env.WAIT || 240) && !ok; i++) { await sleep(500); ok = await evalJs('window.ready'); info = await evalJs('window.info'); }
  const shot = await cmd('Page.captureScreenshot', { format: 'png', clip: { x: 0, y: 0, width: 1128, height: 830, scale: 1 } });
  const file = join(outDir, `${s.name}.png`);
  writeFileSync(file, Buffer.from(shot.result.data, 'base64'));
  results.push(`${s.name}\t${ok ? 'ok' : 'TIMEOUT'}\t${info}`);
  console.log(results.at(-1));
  await sleep(1500);   // be gentle with Overpass and the tile servers
}
writeFileSync(join(outDir, 'results.tsv'), results.join('\n') + '\n');
ws.close(); chrome.kill();
