// Headless run of the app screens test (phonejs/apptest.js): serves phonejs/, opens home.html?appsim&test in
// Chromium (playwright-core) at the iPhone's size, prints the checks. Usage: node tools/phonejs/apptest.js
// Needs: npm i --no-save playwright-core && npx playwright-core install chromium  (or CHROMIUM=<path to chrome>)
const { spawn } = require('child_process'), path = require('path');
let pw; try { pw = require('playwright-core'); } catch (e) { try { pw = require('playwright'); } catch (e2) {
  console.error('playwright-core missing: npm i --no-save playwright-core && npx playwright-core install chromium'); process.exit(2); } }
const root = path.join(__dirname, '..', '..'), port = 8790 + Math.floor(Math.random() * 100);

(async () => {
  const srv = spawn(process.env.PYTHON || (process.platform === 'win32' ? 'python' : 'python3'), ['-I', path.join('tools', 'phonejs', 'serve.py'), String(port)], { cwd: root, stdio: 'ignore' });
  let code = 1;
  try {
    for (let i = 0; i < 50; i++) { try { await fetch(`http://127.0.0.1:${port}/home.html`); break; } catch (e) { await new Promise(r => setTimeout(r, 200)); } }
    const browser = await pw.chromium.launch(process.env.CHROMIUM ? { executablePath: process.env.CHROMIUM } : {});
    const page = await browser.newPage({ viewport: { width: 1280, height: 900 }, deviceScaleFactor: 1 });
    const errors = [];
    page.on('pageerror', e => errors.push(String(e)));
    await page.goto(`http://127.0.0.1:${port}/home.html?appsim&test`);
    await page.waitForFunction(() => window.APPTEST && window.APPTEST.done, null, { timeout: 180000 });
    const r = await page.evaluate(() => window.APPTEST);
    console.log('\nApp screens on the app bridge (home.html?appsim)');
    for (const c of r.results) console.log(`  ${c.ok ? 'PASS' : 'FAIL'}  ${c.n}${c.ok ? '' : `  (got: ${c.got.slice(0, 300)})`}`);
    const pageErr = errors.filter(e => !/ResizeObserver/.test(e));
    console.log(`  ${pageErr.length ? 'FAIL' : 'PASS'}  no page errors${pageErr.length ? '  (got: ' + pageErr.slice(0, 3).join(' | ') + ')' : ''}`);
    await page.screenshot({ path: path.join(root, 'apptest.png') });
    console.log(`\n${r.passed + (pageErr.length ? 0 : 1)}/${r.total + 1} app checks passed (screenshot: apptest.png)`);
    code = r.passed === r.total && !pageErr.length ? 0 : 1;
    await browser.close();
  } catch (e) { console.error(e); }
  srv.kill();
  process.exit(code);
})();
