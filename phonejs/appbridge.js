// App bridge: home.html inside the iPhone app (iosApp WebShell.swift) uses the app's own navigation script (the
// one that draws the dash and keeps going with the phone locked) through a synchronous bridge, so the page code is
// the same as in the browser: `nav.destinationInfo()`, `nav.theme = ...`, callbacks and all.
//   page -> app:  prompt('wp', json)  answered at once by the app (WKUIDelegate text input panel)
//   app -> page:  WP.cb(id, [args])   (callbacks the page passed to a script call)
// Browser test: home.html?appsim runs the SAME bridge against a script in the page; fakeNative below is a copy of
// what the app does (ScriptEngine.bridgeJS + WebShellHost.handle), so what passes there is what runs on the phone.
// Ops: get / set / call (the script), pref / setpref (script settings), webpref / setwebpref (page storage),
// native (settings, places, route options, start / stop, reload ...).
(function () {
  const real = !!(window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.wp);
  const sim = !real && /[?&]appsim\b/.test(location.search);
  if (!real && !sim) return;
  const cbs = new Map(); let cbSeq = 0, send = null;

  const WP = window.WP = {
    real, sim,
    stats: { calls: 0, ms: 0, errors: 0 },
    req(o) {
      const t0 = performance.now();
      const r = send(JSON.stringify(o));
      WP.stats.calls++; WP.stats.ms += performance.now() - t0;
      let a; try { a = JSON.parse(r || '{}'); } catch (e) { a = { err: 'bad answer: ' + String(r).slice(0, 80) }; }
      if (a.err) { WP.stats.errors++; throw new Error('app bridge ' + (o.k || o.op) + ': ' + a.err); }
      return a;
    },
    cb(id, args) {
      const f = cbs.get(id); if (!f) return;
      if (typeof args === 'string') args = JSON.parse(args);
      try { f(...args); } catch (e) { console.error(e); }
    },
    native(k, v) { return WP.req({ op: 'native', k, v: v == null ? null : typeof v === 'string' ? v : JSON.stringify(v) }).v; },
    pref(k) { const v = WP.req({ op: 'pref', k }).v; return v == null ? null : v; },
    setPref(k, v) { WP.req({ op: 'setpref', k, v: String(v) }); },
    /** The app downloaded a newer page: reload now unless a trip or a search is on screen (then on the next launch). */
    updated() { if (!WP.busy || !WP.busy()) location.reload(); else WP.pendingReload = true; },
  };

  // nav: the script's PhoneNav in the app. Methods are looked up once; properties are read each time.
  const fns = new Map();
  WP.nav = new Proxy({}, {
    get(_, k) {
      if (typeof k !== 'string' || k === 'then' || k === 'toJSON') return undefined;
      if (fns.has(k)) return fns.get(k);
      const a = WP.req({ op: 'get', k });
      if (!a.fn) return a.v;
      const f = (...args) => WP.req({ op: 'call', k, args: args.map(x => {
        if (typeof x !== 'function') return x === undefined ? null : x;
        cbs.set(++cbSeq, x); if (cbs.size > 300) cbs.delete(cbs.keys().next().value);
        return { __wpcb: cbSeq };
      }) }).v;
      fns.set(k, f); return f;
    },
    set(_, k, v) { WP.req({ op: 'set', k, v }); return true; },
    has(_, k) { try { return WP.req({ op: 'get', k }).fn || WP.req({ op: 'get', k }).v != null; } catch (e) { return false; } },
  });

  // Page storage (localStorage in the browser) kept by the app, so it survives reinstalls of the page.
  WP.storage = new Proxy({}, {
    get(_, k) { if (typeof k !== 'string') return undefined; const v = WP.req({ op: 'webpref', k }).v; return v == null ? undefined : v; },
    set(_, k, v) { WP.req({ op: 'setwebpref', k, v: v == null ? null : String(v) }); return true; },
    deleteProperty(_, k) { WP.req({ op: 'setwebpref', k, v: null }); return true; },
  });

  if (real) { send = j => window.prompt('wp', j); return; }

  // ---- browser test (?appsim): a stand-in for the app. engine = the PhoneNav home.html created (the "app's" script).
  let engine = null;
  const fake = { prefs: {}, web: {}, places: { home: '', homeLabel: '', work: '', workLabel: '', saved: [] },
    routeOpts: { tolls: true, highways: true }, running: false, settingsOpened: 0, log: [] };
  WP.fake = fake;
  WP.useEngine = e => { engine = e; };
  // = ScriptEngine.bridgeJS (Swift); keep identical
  const bridgeJS = function (nav, mk, s) {
    try {
      var q = JSON.parse(s), v;
      if (q.op === 'get') { v = nav[q.k]; return JSON.stringify(typeof v === 'function' ? { fn: true } : { v: v === undefined ? null : v }); }
      if (q.op === 'set') { nav[q.k] = q.v; return '{}'; }
      if (q.op === 'call') {
        var a = (q.args || []).map(function (x) { return x && typeof x === 'object' && x.__wpcb != null ? mk(x.__wpcb) : x; });
        v = nav[q.k].apply(nav, a); return JSON.stringify({ v: v === undefined ? null : v });
      }
      return JSON.stringify({ err: 'bad op ' + q.op });
    } catch (e) { return JSON.stringify({ err: String(e) }); }
  };
  // the app answers callbacks later on the main thread (DispatchQueue.main.async -> evaluateJavaScript)
  const mk = id => function () { const json = JSON.stringify(Array.prototype.slice.call(arguments)); setTimeout(() => WP.cb(id, JSON.parse(json)), 0); };
  const J = v => JSON.stringify({ v: v === undefined ? null : v });
  // = WebShellHost.handle (Swift)
  send = json => {
    const o = JSON.parse(json), k = o.k || '', v = o.v;
    fake.log.push(o.op + ' ' + k);
    switch (o.op) {
      case 'pref': return J(fake.prefs[k] == null ? null : fake.prefs[k]);
      case 'setpref': fake.prefs[k] = v; return '{}';
      case 'webpref': return J(fake.web[k] == null ? null : fake.web[k]);
      case 'setwebpref': if (v == null) delete fake.web[k]; else fake.web[k] = v; return '{}';
      case 'native':
        switch (k) {
          case 'settings': fake.settingsOpened++; if (WP.onFakeSettings) WP.onFakeSettings(); return '{}';
          case 'builtin': case 'reload': case 'openurl': case 'haptic': return '{}';
          case 'routeopts': return J(fake.routeOpts);
          case 'setrouteopts': { const r = JSON.parse(v); if ('tolls' in r) fake.routeOpts.tolls = r.tolls; if ('highways' in r) fake.routeOpts.highways = r.highways;
            if (engine) engine.setRouteOptions(fake.routeOpts.tolls, fake.routeOpts.highways); return '{}'; }
          case 'places': return J(fake.places);
          case 'saveplaces': Object.assign(fake.places, JSON.parse(v)); if (engine) { engine.homeQuery = fake.places.home; engine.workQuery = fake.places.work; } return '{}';   // = ScriptEngine.setPlaces
          case 'status': return J({ running: fake.running, status: fake.running ? 'navigation on' : 'navigation off' });
          case 'start': fake.running = true; return '{}';
          case 'stop': fake.running = false; return '{}';
          default: return JSON.stringify({ err: 'unknown native op ' + k });
        }
      default:
        if (!engine) return '{"err":"script not loaded"}';
        return bridgeJS(engine, mk, json);
    }
  };
})();
