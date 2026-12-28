// Browser stand-in for the Swift host (iosApp ScriptEngine.swift), shared by sim.html and explore.html.
// Expects the page to define `g` (canvas 2D context) and `log(text)` before calling anything here.
let cmds = [], strs = [];
const font = (b, z) => `${b ? 'bold ' : ''}${z}px -apple-system, "Segoe UI", system-ui, sans-serif`;
const col = v => { v = v >>> 0; return `rgba(${(v >> 16) & 255},${(v >> 8) & 255},${v & 255},${((v >>> 24) & 255) / 255})`; };

// Browser stand-in for the Swift host in iosApp ScriptEngine.swift.
globalThis.NavHost = {
  submit(a, b) { cmds = a; strs = b; },
  submitTyped(a, n, b) { cmds = a.subarray(0, n); strs = b; },   // newer scripts: Float64Array + count
  textWidth(s, z, b) { g.font = font(b, z); return g.measureText(s).width; },
  log(s) { log(s); },
  resolve(url, cb) {   // the phone follows redirects natively; here the local server does it
    fetch('/resolve?url=' + encodeURIComponent(url)).then(r => r.text()).then(t => cb(t || null)).catch(() => cb(null));
  },
  fetch(url, cb) {
    fetch(url).then(async r => cb(await r.text(), r.status)).catch(e => { log('fetch error ' + e); cb(null, 0); });
  },
  post(url, body, headers, cb) {
    fetch(url, { method: 'POST', body, headers: JSON.parse(headers) }).then(async r => cb(await r.text(), r.status)).catch(e => { log('post error ' + e); cb(null, 0); });
  },
  // Settings kept across reloads (the phone keeps them in UserDefaults).
  getPref(k) { return localStorage.getItem('wpPref.' + k); },
  setPref(k, v) { localStorage.setItem('wpPref.' + k, v); },
  // Offline map files, kept in memory for this page (the phone keeps them on disk). Compressed cells are
  // unpacked when a part finishes downloading, because the browser has no synchronous inflate.
  fileSize(n) { return mapFiles.has(n) ? mapFiles.get(n).byteLength : -1; },
  deleteFile(n) { return mapFiles.delete(n); },
  readChunk(n, off, len, inflate) {
    if (inflate) return mapCells.get(n + ':' + off) ?? null;
    const b = mapFiles.get(n); return b ? new TextDecoder().decode(new Uint8Array(b, off, len)) : null;
  },
  download(url, name, cb) {
    fetch(url).then(async r => {
      if (r.status !== 200) return cb(true, 0, 'HTTP ' + r.status);
      const total = +r.headers.get('content-length') || 0, reader = r.body.getReader(), chunks = []; let got = 0;
      for (;;) { const { done, value } = await reader.read(); if (done) break; chunks.push(value); got += value.length; cb(false, got, null); }
      const buf = new Uint8Array(got); let o = 0; for (const c of chunks) { buf.set(c, o); o += c.length; }
      mapFiles.set(name, buf.buffer);
      const idx = mapFiles.get('map-index.txt');
      if (/part\d+\.bin$/.test(name) && idx) {
        const part = +name.match(/part(\d+)/)[1];
        for (const line of new TextDecoder().decode(idx).split('\n')) {
          const f = line.split(' '); if (f.length < 5 || +f[2] !== part) continue;
          const blob = new Blob([buf.subarray(+f[3], +f[3] + +f[4])]);
          mapCells.set(name + ':' + f[3], await new Response(blob.stream().pipeThrough(new DecompressionStream('deflate-raw'))).text());
        }
      }
      cb(true, got, null);
    }).catch(e => cb(true, 0, String(e)));
  },
};
const mapFiles = new Map(), mapCells = new Map();

// Tile cache (the Swift host does the same with URLSession + CGImage).
const tiles = new Map();
function tile(url) {
  let t = tiles.get(url);
  if (!t) { t = new Image(); t.crossOrigin = 'anonymous'; t.src = url; tiles.set(url, t); if (tiles.size > 300) tiles.delete(tiles.keys().next().value); }
  return t.complete && t.naturalWidth ? t : null;
}
function draw() {   // same op codes as ScriptEngine.draw()
  const c = cmds; let i = 0, clip = 0;
  const n = () => c[i++], pts = k => { const p = []; for (let j = 0; j < k; j++) p.push([n(), n()]); return p; };
  const path = (p, close) => { g.beginPath(); p.forEach(([x, y], j) => j ? g.lineTo(x, y) : g.moveTo(x, y)); if (close) g.closePath(); };
  while (i < c.length) {
    const op = n();
    if (op === 1) { const x = n(), y = n(), w = n(), h = n(); g.fillStyle = col(n()); g.fillRect(x, y, w, h); }
    else if (op === 2) { const x = n(), y = n(), w = n(), h = n(), r = n(); g.fillStyle = col(n()); g.beginPath(); g.roundRect(x, y, w, h, r); g.fill(); }
    else if (op === 3) { const k = n(), w = n(), cl = n(); const p = pts(k); g.lineWidth = w; g.lineCap = g.lineJoin = 'round'; g.strokeStyle = col(cl); path(p); g.stroke(); }
    else if (op === 4) { const k = n(), cl = n(); const p = pts(k); g.fillStyle = col(cl); path(p, true); g.fill(); }
    else if (op === 5) { const x = n(), y = n(), r = n(); g.fillStyle = col(n()); g.beginPath(); g.arc(x, y, r, 0, 7); g.fill(); }
    else if (op === 6) { const x = n(), y = n(), r = n(), w = n(); g.strokeStyle = col(n()); g.lineWidth = w; g.beginPath(); g.arc(x, y, r, 0, 7); g.stroke(); }
    else if (op === 7) { const s = strs[n()] || '', x = n(), y = n(), z = n(), cl = n(), b = n(), al = n();
      g.font = font(b, z); g.fillStyle = col(cl); g.textBaseline = 'alphabetic'; g.textAlign = ['left', 'center', 'right'][al]; g.fillText(s, x, y); }
    else if (op === 8) { if (clip) { g.restore(); clip--; } const x = n(), y = n(), w = n(), h = n(); g.save(); clip++; g.beginPath(); g.rect(x, y, w, h); g.clip(); }
    else if (op === 9) { while (clip) { g.restore(); clip--; } }
    else if (op === 10) { const url = strs[n()], quad = n(), u0 = n(), v0 = n(), u1 = n(), v1 = n(), u2 = n(), v2 = n();
      const a = n(), b = n(), c2 = n(), d = n(), e = n(), f = n(); const img = tile(url);
      if (img) { g.save(); g.transform(a, b, c2, d, e, f); g.beginPath(); g.moveTo(u0, v0); g.lineTo(u1, v1);
        if (quad) g.lineTo(u1 + u2 - u0, v1 + v2 - v0); g.lineTo(u2, v2); g.closePath(); g.clip();
        g.drawImage(img, 0, 0, 256, 256); g.restore(); } }
    else if (op === 11) { const s = strs[n()] || '', x = n(), y = n(), z = n(), cl = n(), b = n(), ang = n(), halo = n();
      g.save(); g.translate(x, y); g.rotate(ang); g.font = font(b, z); g.textAlign = 'center'; g.textBaseline = 'middle';
      g.lineJoin = 'round'; g.lineWidth = 3; g.strokeStyle = col(halo); g.strokeText(s, 0, 0); g.fillStyle = col(cl); g.fillText(s, 0, 0); g.restore(); }
    else { log('unknown op ' + op); break; }
  }
  while (clip) { g.restore(); clip--; }
}

