// Loads navcore.js the way the iPhone host does (plain global script, NavHost installed first)
// and renders a few demo frames. Usage: node tools/phonejs/smoke.js <dir-with-navcore.js-and-fixtures>
const fs = require('fs'), path = require('path'), vm = require('vm');
const dir = process.argv[2];
let ops = 0, texts = 0;
const ctx = { NavHost: {
  submit(c, s) { ops += c.length; texts += s.length; },
  textWidth(s, size, bold) { return s.length * size * (bold ? 0.6 : 0.55); },
  log(s) { console.log('[navcore]', s); } }, console, Date, Math };
ctx.globalThis = ctx;
vm.createContext(ctx);
vm.runInContext(fs.readFileSync(path.join(dir, 'navcore.js'), 'utf8'), ctx);
const PhoneNav = ctx.navcore.app.pillion.nav.js.PhoneNav;
const nav = new PhoneNav();
console.log(nav.load(fs.readFileSync(path.join(dir, 'qc.roads.txt'), 'utf8'), fs.readFileSync(path.join(dir, 'qc.route.txt'), 'utf8')));
nav.startDemo(40);
let t = Date.now(), last = '';
const t0 = process.hrtime.bigint();
for (let i = 0; i < 600; i++) { last = nav.frame(t, 480, 234); t += 200; }   // 2 min of riding at 5 fps
const ms = Number(process.hrtime.bigint() - t0) / 1e6;
console.log(last, `| ${(ms / 600).toFixed(2)} ms/frame | ${(ops / 600).toFixed(0)} numbers/frame | native frames: ${nav.nativeFramesHex(t).length}`);
