// Dumps real destinationInfo() JSON from the merged navcore.js for the confirmation screen (Swift decoding,
// confirm_render.js scenes): the fake-network harness of tools/search/share_flow_test.js (its setup part is
// reused verbatim, the test cases are replaced by the scenes below). No internet needed.
//   node tools/phonejs/dest_samples.js <out-dir> [path/to/navcore.js]
'use strict';
const fs = require('fs'), path = require('path'), os = require('os');
const outDir = path.resolve(process.argv[2] || 'samples');
const root = path.join(__dirname, '..', '..');
fs.mkdirSync(outDir, { recursive: true });
const src = fs.readFileSync(path.join(root, 'tools', 'search', 'share_flow_test.js'), 'utf8');
const cut = src.indexOf('const results = [];');
if (cut < 0) throw new Error('share_flow_test.js layout changed (no "const results = [];")');
const setup = src.slice(0, cut)
  .replace("path.join(__dirname, '..', '..')", JSON.stringify(root))
  .replace('process.argv[2]', JSON.stringify(process.argv[3] || ''));
const scenes = `
const OUT = ${JSON.stringify(outDir)};
const save = (name, r) => { fs.writeFileSync(path.join(OUT, name + '.json'), JSON.stringify(r.info ?? r, null, 1)); console.log(name.padEnd(22), r.info ? r.info.state : r.state, (r.info ?? r).classification, ((r.info ?? r).reasons || []).map(x => x.code).join(',')); };
(async () => {
  let r;
  net.mode = 'ok';
  net.finals['https://maps.app.goo.gl/V'] = 'https://www.google.com/maps/place/Vikings,+The+Alley+U.P.+Town/@14.65,121.07,17z/data=!8m2!3d14.6514177!4d121.075687';
  net.finals['https://maps.app.goo.gl/W'] = 'https://www.google.com/maps/place/Wing2x+Korean+Chicken/@14.6572,121.0281,17z/data=!3m1!4b1!8m2!3d14.657232!4d121.0307554';
  net.finals['https://maps.app.goo.gl/D'] = 'https://www.google.com/maps/place/SEC+Motosupply+Davao/@7.05,125.6,17z/data=!8m2!3d7.0596!4d125.6054';
  save('chain_needs_choice', await share('Jollibee'));
  save('chain_branch_named', await share('Jollibee\\nVisayas Avenue, Quezon City'));
  save('area', await share('Cubao, Quezon City, Metro Manila'));
  r = await share('Vikings, The Alley U.P. Town\\nhttps://maps.app.goo.gl/V');
  save('conflict', r);
  const pick = r.info.candidates[0];
  nav.chooseCandidate(r.info.reqId, pick.id); await sleep(300);
  save('conflict_chosen', { info: info() });
  nav.setManualPin(r.info.reqId, 14.6512, 121.0755); await sleep(300);
  save('manual_pin', { info: info() });
  save('verified', await share('https://maps.app.goo.gl/W'));
  save('single_source', await share('https://www.google.com/maps?q=Turquesa+Massage+and+SPA,+100+Perea,+Makati'));
  save('not_found', await share('https://maps.app.goo.gl/D'));
  net.mode = 'down';
  save('network_down', await share('Kanto Freestyle Breakfast'));
  net.mode = 'ok';
  nav.setPersonalPlaces(JSON.stringify([{ id: 'p1', name: 'Tito Boy Garage', aliases: ['bahay ni tito'], lat: 14.66, lon: 121.05,
    arrival: { lat: 14.6601, lon: 121.0502 }, verifiedAt: '2026-12-27', address: 'Mabolo St', category: 'garage' }]));
  save('personal', await share('Tito Boy Garage'));
  save('missing_info', await share('https://www.google.com/maps/@14.6,121.0,15z'));
  clearInterval(ticker);
  process.exit(0);
})();
`;
const tmp = path.join(os.tmpdir(), 'waypoint_dest_samples.js');
fs.writeFileSync(tmp, setup + scenes);
require(tmp);
