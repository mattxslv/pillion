// App screens test: home.html?appsim&test runs the page on the app bridge (appbridge.js: the same requests the
// iPhone app answers) and walks the main flows. Results: window.APPTEST = { done, passed, total, results } and a
// panel on the page. Headless: node tools/phonejs/apptest.js (Chromium via playwright-core).
(async () => {
  const R = [], sleep = ms => new Promise(r => setTimeout(r, ms));
  const check = (n, ok, got) => R.push({ n, ok: !!ok, got: ok ? '' : String(got) });
  const wait = async (cond, ms = 15000) => { const t = Date.now(); while (Date.now() - t < ms) { try { if (cond()) return true; } catch (e) {} await sleep(100); } return false; };
  const fake = WP.fake;
  try {
    check('page starts on the app bridge', await wait(() => engine && nav && WP.stats.calls > 5 && document.body.classList.contains('app')), WP.stats.calls);

    $('gear').click();
    check('gear opens the app Settings (bike, offline map, key, mirroring)', fake.settingsOpened === 1, fake.settingsOpened);
    $('settings').classList.remove('open');

    pkKind = 'home'; savePicked('Quezon Memorial Circle', '14.6515,121.0493');
    check('Home is saved in the app (dash "Go home" uses it)', fake.places.home === '14.6515,121.0493' && fake.places.homeLabel === 'Quezon Memorial Circle', JSON.stringify(fake.places));
    pkKind = 'saved'; $('pkname').value = 'Test cafe'; savePicked('Somewhere, QC', '14.6400,121.0400');
    check('saved place goes to the app list', fake.places.saved.some(p => p.name === 'Test cafe' && p.spot === '14.6400,121.0400'), JSON.stringify(fake.places.saved));

    const t0 = fake.routeOpts.tolls; $('optTolls').click();
    check('Avoid tolls switch changes the app setting', fake.routeOpts.tolls === !t0, JSON.stringify(fake.routeOpts));
    $('optTolls').click();

    let got = null; nav.searchPlaces('zzqqxx nothing here', 14.6518, 121.0493, json => { got = json; });
    check('script callbacks come back over the bridge', await wait(() => got !== null, 20000), got);

    engine.submitRequest('share-test-1', 'Eton Centris\nhttps://www.google.com/maps/place/Eton+Centris/@14.64,121.03,17z/data=!3m1!4b1!4m6!3m5!1s0x1:0x2!8m2!3d14.64363!4d121.03718',
      14.6518, 121.0493, 10, 'share');
    check('a share from Google Maps (through the app) opens the place card', await wait(() => pv && Math.abs(pv.lat - 14.64363) < 1e-4, 15000), JSON.stringify(pv));

    closePlace(); await sleep(300);
    $('sharetext').value = "Chickey's\nhttps://www.google.com/maps/place/Chickey's/@14.632,121.035,17z/data=!3m1!4b1!4m6!3m5!1s0x1:0x2!8m2!3d14.63218!4d121.03528";
    $('sharebtn').click();
    check('the Share to Waypoint box (phone share sheet stand-in) opens the place card', await wait(() => pv && Math.abs(pv.lat - 14.63218) < 1e-4, 15000), JSON.stringify(pv));

    closePlace(); setQuery('14.6400,121.0400'); go();
    check('typed coordinates show the route choice', await wait(() => routeActive && overlay.choice, 40000), JSON.stringify({ routeActive, choice: overlay.choice }));
    await wait(() => $('dstart').style.display !== 'none', 5000);
    $('dstart').click();
    check('Start opens the navigation screen', await wait(() => navMode, 20000), nav.status);
    check('the dash is guiding (script navigating)', JSON.parse(nav.navInfo()).nav === true, nav.status);
    $('nvend') ? $('nvend').click() : nav.command('stop');
    check('ending the trip leaves the navigation screen', await wait(() => !navMode, 10000), nav.status);

    fake.web.wpTheme = 'dark'; fake.routeOpts.tolls = false; WP.settingsClosed();
    check('changes made in the app Settings show when it closes (dark look, route options)', document.body.classList.contains('dark') && !routeOpts.tolls, document.body.className + ' tolls=' + routeOpts.tolls);
    fake.web.wpTheme = 'light'; fake.routeOpts.tolls = true; WP.settingsClosed();

    check('no bridge errors', WP.stats.errors === 0, WP.stats.errors);
    check('bridge calls are fast (< 2 ms each)', WP.stats.ms / WP.stats.calls < 2, (WP.stats.ms / WP.stats.calls).toFixed(2) + ' ms');
  } catch (e) { check('test ran without a crash', false, e && e.stack || e); }
  const passed = R.filter(r => r.ok).length;
  window.APPTEST = { done: true, passed, total: R.length, results: R };
  const box = document.createElement('div');
  box.style.cssText = 'position:fixed;right:8px;top:8px;z-index:99;background:#111;color:#eee;font:12px monospace;padding:8px 10px;border-radius:8px;max-width:520px;white-space:pre-wrap';
  box.textContent = `${passed}/${R.length} app checks passed\n` + R.map(r => (r.ok ? 'PASS ' : 'FAIL ') + r.n + (r.ok ? '' : '  (got: ' + r.got.slice(0, 200) + ')')).join('\n');
  document.body.appendChild(box);
})();
