// Parity check: the name keys build_admin.py precomputed (tools/places/ph_names.py) must equal what the Kotlin code
// (PhAddress.adminKey / normalize, via navcore.js) computes, for every barangay and district of a built admin pack.
//   node tools/places/admin_key_parity.js <navcore.js> <folder with admin-areas.bin + admin-manifest.json>
const fs = require('fs'), vm = require('vm'), zlib = require('zlib'), path = require('path');
const [jsFile, dir] = process.argv.slice(2);
const ctx = { console, Date, Math, JSON, encodeURIComponent, decodeURIComponent, setTimeout };
ctx.globalThis = ctx; ctx.NavHost = { log() {}, fileSize() { return -1 }, readChunk() { return null }, getPref() { return null }, setPref() {} };
vm.createContext(ctx); vm.runInContext(fs.readFileSync(jsFile, 'utf8'), ctx);
const G = vm.runInContext('navcore.app.pillion.nav.js.OfflineGeo', ctx);
const man = JSON.parse(fs.readFileSync(path.join(dir, 'admin-manifest.json')));
const lens = man.blocks.split(',').map(x => parseInt(x, 36)); const buf = fs.readFileSync(path.join(dir, man.file));
const block = i => { let o = 0; for (let k = 0; k < i; k++) o += lens[k]; return zlib.inflateRawSync(buf.subarray(o, o + lens[i])).toString('utf8'); };
let n = 0, bad = 0;
function check(name, alts, stored) {
  const want = []; for (const k of [G.adminKey(name), G.normalize(name), ...alts.map(a => G.adminKey(a))]) if (k && !want.includes(k)) want.push(k);
  n++; if (want.join('|') !== stored) { bad++; if (bad <= 10) console.log(`MISMATCH ${name} [${alts}] kotlin=${want.join('|')} pack=${stored}`); }
}
for (const l of block(1).split('\n')) { if (!l) continue; const f = l.split('\t'); check(f[2], f[3] ? f[3].split('|') : [], f[4]); }
for (const l of block(2).split('\n')) { if (!l) continue; const f = l.split('\t'); check(f[1], f[2] ? f[2].split('|') : [], f[6]); }
console.log(`${n} names, ${bad} mismatches`); process.exit(bad ? 1 : 0);
