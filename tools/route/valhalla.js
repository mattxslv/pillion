// Polite, cached client for the public Valhalla server (FOSSGIS, valhalla1.openstreetmap.de), for the
// arrival test harnesses in tools/route. At most 1 request per 1.1 s; every answer (also errors) is cached
// on disk by request so re-runs cost nothing.
//   const v = require('./valhalla')(cacheDir);  const { code, json } = await v.get('route', reqObject)
const fs = require('fs'), path = require('path'), crypto = require('crypto');
const BASE = process.env.VALHALLA || 'https://valhalla1.openstreetmap.de/';
const UA = 'WaypointNMAX/0.1 (personal motorcycle navigation research; arrival tests)';
module.exports = function (cacheDir) {
  fs.mkdirSync(cacheDir, { recursive: true });
  let last = 0, sent = 0;
  async function get(action, req) {
    const body = JSON.stringify(req);
    const key = crypto.createHash('sha1').update(action + '|' + body).digest('hex').slice(0, 20);
    const f = path.join(cacheDir, `${action}-${key}.json`);
    if (fs.existsSync(f)) return JSON.parse(fs.readFileSync(f, 'utf8'));
    const wait = last + 1100 - Date.now();
    if (wait > 0) await new Promise(r => setTimeout(r, wait));
    last = Date.now(); sent++;
    let out;
    try {
      const r = await fetch(`${BASE}${action}?json=${encodeURIComponent(body)}`, { headers: { 'User-Agent': UA } });
      const t = await r.text();
      let json = null; try { json = JSON.parse(t); } catch (e) { json = { raw: t.slice(0, 300) }; }
      out = { code: r.status, json };
    } catch (e) { return { code: 0, json: { error: String(e) } }; }   // network failures are not cached
    fs.writeFileSync(f, JSON.stringify(out));
    return out;
  }
  return { get, sent: () => sent };
};

// Google-format polyline, precision 6 (Valhalla shapes).
module.exports.decode6 = function (s) {
  const pts = []; let i = 0, lat = 0, lon = 0;
  while (i < s.length) {
    for (const k of [0, 1]) {
      let b, shift = 0, res = 0;
      do { b = s.charCodeAt(i++) - 63; res |= (b & 0x1f) << shift; shift += 5; } while (b >= 0x20);
      const d = (res & 1) ? ~(res >> 1) : (res >> 1);
      if (k === 0) lat += d; else lon += d;
    }
    pts.push([lat / 1e6, lon / 1e6]);
  }
  return pts;
};
module.exports.dist = function (a, b, c, d) {
  const R = 6371000, r = Math.PI / 180, x = (d - b) * r * Math.cos((a + c) / 2 * r), y = (c - a) * r;
  return Math.sqrt(x * x + y * y) * R;
};
