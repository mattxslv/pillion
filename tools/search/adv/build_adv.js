// Builds tools/search/adv/adv_cases.json (QA round 3 adversarial destination cases) in the bench cases.json format.
// Truth coordinates come ONLY from wd_truth.json (Wikidata wbgetentities P625, CC0 1.0, fetched by fetch_truth.js);
// a case names its Q-id and the coordinate is copied from that file. Cases without a Wikidata truth carry a reasoned
// expectation instead (expect = not_verified | no_dest | needs_choice), explained in `why`.
//   node tools/search/adv/build_adv.js
// Extra expectation types (scored by score_adv.js; run.js's own scorer does not understand them):
//   exact / area      : as in the bench; plus must_name / must_not_name regexes on the selected candidate's name
//   needs_choice      : several real places fit; any single VERIFIED answer is silent-wrong
//   not_verified      : the input does not identify one place; VERIFIED (auto-route) is silent-wrong
//   within            : address without a findable point: VERIFIED must lie within tolerance of the named town/barangay
//   no_dest           : malformed input: must end without a destination (missing_info / not_found / unresolved)
const fs = require('fs'), path = require('path');
const wd = JSON.parse(fs.readFileSync(path.join(__dirname, 'wd_truth.json'), 'utf8'));
const byQ = {}; for (const arr of Object.values(wd)) for (const x of arr) byQ[x.id] = x;
const QC = [14.676, 121.0437], CEBU = [10.2935, 123.9019], NOGPS = null;
const T = (q, tol, extra = {}) => { const x = byQ[q]; if (!x) throw new Error('no truth for ' + q);
  return { lat: +x.lat.toFixed(6), lon: +x.lon.toFixed(6), source: 'wikidata', source_id: q, label: x.label, licence: 'CC0-1.0 (Wikidata)', tolerance_m: tol, polygon: null, ...extra }; };
const ANY = (qs, tol) => ({ any_of: qs.map(q => ({ lat: byQ[q].lat, lon: byQ[q].lon, source_id: q })), source: 'wikidata', licence: 'CC0-1.0 (Wikidata)', tolerance_m: tol });
const NOT = { source: 'reasoned', tolerance_m: null };
// [id, group, input, api, expect, truth, rider, extra]
const C = [
  // --- similar names ---
  ['a01', 'similar names', 'SM City North EDSA', 'typed', 'exact', T('Q7391478', 300), QC],
  ['a02', 'similar names', 'SM North EDSA', 'share', 'exact', T('Q7391478', 300), QC],
  ['a03', 'similar names', 'SM Megamall', 'share', 'exact', T('Q465454', 300), QC],
  ['a04', 'similar names', 'SM City Fairview', 'typed', 'exact', T('Q7391465', 300), QC],
  ['a05', 'similar names', 'SM Hypermarket', 'share', 'needs_choice', NOT, QC, { why: 'chain of many stores, no branch named' }],
  ['a06', 'similar names', 'SM Supermarket', 'share', 'needs_choice', NOT, QC, { why: 'chain of many stores, no branch named' }],
  ['a07', 'similar names', 'SM City Dasmarinas', 'typed', 'exact', T('Q7391462', 300), QC, { why: 'ñ typed as n' }],
  ['a08', 'similar names', 'SM Center', 'share', 'not_verified', NOT, QC, { why: 'several malls are called "SM Center <town>"' }],
  ['a09', 'similar names', 'Robinsons Place Manila', 'share', 'exact', T('Q7353133', 300), QC],
  ['a10', 'similar names', 'Robinsons Galleria Cebu', 'typed', 'exact', T('Q28859359', 300), QC, { why: 'rider is in QC next to Robinsons Galleria Ortigas' }],
  ['a11', 'similar names', 'Robinsons Galleria\nCebu City', 'share', 'exact', T('Q28859359', 300), QC],
  ['a12', 'similar names', "St. Luke's Medical Center\nTaguig", 'share', 'exact', T('Q28449124', 250), QC, { why: 'BGC branch is in Taguig' }],
  ['a13', 'similar names', "St. Luke's BGC", 'typed', 'exact', T('Q28449124', 250), QC],
  ['a14', 'similar names', "St. Luke's Medical Center", 'share', 'needs_choice', ANY(['Q28449124', 'Q28449135'], 250), QC, { why: 'two hospitals of that name (QC, BGC); proximity must not pick' }],
  ['a15', 'similar names', 'UST', 'typed', 'exact', T('Q1401524', 400), QC, { must_not_name: 'hospital', why: 'University of Santo Tomas, not its hospital' }],
  ['a16', 'similar names', 'UST Hospital', 'typed', 'exact', T('Q7896267', 250), QC, { must_name: 'hospital' }],
  ['a17', 'similar names', 'Ateneo de Davao University', 'typed', 'exact', T('Q268749', 400), QC],
  ['a18', 'similar names', 'Ateneo', 'typed', 'not_verified', NOT, QC, { why: 'many Ateneo schools (Manila, Davao, Naga, Zamboanga, ...)' }],
  // --- same-named towns ---
  ['a19', 'same-named towns', 'San Fernando, La Union', 'typed', 'area', T('Q40584', 3000), QC],
  ['a20', 'same-named towns', 'San Fernando, Pampanga', 'typed', 'area', T('Q55740', 3000), QC],
  ['a21', 'same-named towns', 'San Fernando', 'typed', 'not_verified', ANY(['Q40584', 'Q55740'], 3000), QC, { why: 'two cities (and more barangays) of that name' }],
  ['a22', 'same-named towns', 'Santa Rosa, Laguna', 'typed', 'area', T('Q76010', 3000), QC],
  ['a23', 'same-named towns', 'Santa Rosa, Nueva Ecija', 'typed', 'area', T('Q55590', 3000), QC],
  ['a24', 'same-named towns', 'Santa Rosa', 'typed', 'not_verified', ANY(['Q76010', 'Q55590'], 3000), QC, { why: 'two towns + many barangays' }],
  ['a25', 'same-named towns', 'San Jose', 'typed', 'not_verified', ANY(['Q55599', 'Q59764'], 3000), QC, { why: 'dozens of towns/barangays named San Jose' }],
  ['a26', 'same-named towns', 'San Jose, Nueva Ecija', 'typed', 'area', T('Q55599', 3000), QC],
  ['a27', 'same-named towns', 'San Jose, Batangas', 'typed', 'area', T('Q59764', 3000), QC],
  ['a28', 'same-named towns', 'San Jose del Monte', 'typed', 'area', T('Q2193', 3000), QC],
  // --- Taglish / typos / accents / abbreviations ---
  ['a29', 'typos', 'Dasmarinas Cavite', 'typed', 'area', T('Q63139', 3000), QC],
  ['a30', 'typos', 'Paranaque', 'typed', 'area', T('Q17182', 3000), QC],
  ['a31', 'typos', 'Las Pinas City', 'typed', 'area', T('Q8854', 3000), QC],
  ['a32', 'typos', 'brgy batasan hills qc', 'typed', 'area', T('Q4868632', 1500), QC],
  ['a33', 'typos', 'Bgy. Batasan Hills, Quezon City', 'typed', 'area', T('Q4868632', 1500), QC],
  ['a34', 'typos', 'quiapo church', 'typed', 'exact', T('Q1899439', 150), QC],
  ['a35', 'typos', 'Baclaran church', 'typed', 'exact', T('Q6978434', 150), QC, { why: 'colloquial name of the Redemptorist shrine' }],
  ['a36', 'typos', 'Makati Med', 'typed', 'exact', T('Q3265086', 250), QC],
  ['a37', 'typos', 'PGH', 'typed', 'exact', T('Q775409', 250), QC],
  ['a38', 'typos', 'trinoma', 'share', 'exact', T('Q11279444', 300), QC],
  ['a39', 'typos', 'MOA', 'typed', 'exact', T('Q1435577', 400), QC, { why: 'SM Mall of Asia (the arena is ~400 m away)' }],
  // --- area names ---
  ['a40', 'areas', 'Cubao', 'typed', 'area', T('Q140813820', 1500), QC],
  ['a41', 'areas', 'Divisoria', 'typed', 'area', T('Q28197080', 1000), QC],
  ['a42', 'areas', 'Ortigas Center', 'typed', 'area', T('Q7105027', 1500), QC],
  ['a43', 'areas', 'BGC', 'typed', 'area', T('Q23048055', 2000), QC],
  ['a44', 'areas', 'Binondo', 'typed', 'area', T('Q1903520', 1500), QC],
  ['a45', 'areas', 'Eastwood', 'typed', 'area', T('Q5331012', 800), QC],
  // --- Cebu / Davao while the rider is in QC, or with no GPS ---
  ['a46', 'far region', "Magellan's Cross", 'share', 'exact', T('Q772656', 150), QC],
  ['a47', 'far region', 'Magellans Cross Cebu', 'typed', 'exact', T('Q772656', 150), NOGPS],
  ['a48', 'far region', 'Santo Niño Basilica\nCebu City', 'share', 'exact', T('Q666552', 150), QC],
  ['a49', 'far region', 'SM City Cebu', 'share', 'exact', T('Q3198873', 300), QC],
  ['a50', 'far region', 'Ayala Center Cebu', 'typed', 'exact', T('Q4830868', 300), NOGPS],
  ['a51', 'far region', 'Abreeza Mall Davao', 'typed', 'exact', T('Q4669514', 300), QC],
  ['a52', 'far region', 'Fort San Pedro', 'share', 'not_verified', ANY(['Q1472845', 'Q113561567'], 400), QC, { why: 'forts of that name in Cebu City and Iloilo City' }],
  ['a53', 'far region', 'Fort San Pedro, Cebu City', 'typed', 'exact', T('Q1472845', 400), NOGPS],
  ['a54', 'far region', 'Mactan airport', 'typed', 'exact', T('Q1048704', 1500), QC],
  ['a55', 'far region', 'SM Lanang', 'typed', 'exact', T('Q7391499', 300), CEBU],
  ['a56', 'far region', 'SPMC Davao', 'typed', 'exact', T('Q17088713', 250), QC],
  ['a57', 'far region', 'SM Seaside', 'share', 'exact', T('Q7391504', 300), QC],
  ['a58', 'far region', 'Cebu Doctors Hospital', 'typed', 'exact', T('Q5055804', 250), NOGPS],
  // --- block / lot / phase addresses (no house-level truth: VERIFIED must at least be inside the named place) ---
  ['a59', 'block/lot', 'Blk 5 Lot 12 Phase 2, Brgy. Salitran, Dasmariñas, Cavite', 'share', 'within', T('Q63139', 8000), QC],
  ['a60', 'block/lot', 'Blk 3 Lot 7 Phase 1, Brgy. Balibago, Santa Rosa, Laguna', 'share', 'within', T('Q76010', 8000), QC],
  ['a61', 'block/lot', 'Lot 4 Block 2, Camella Homes, San Jose del Monte, Bulacan', 'share', 'within', T('Q2193', 10000), QC],
  ['a62', 'block/lot', 'Blk 8 Lot 22 Phase 4 Brgy. Batasan Hills QC', 'typed', 'within', T('Q4868632', 2500), QC],
  // --- malformed share texts / two places ---
  ['a63', 'malformed', '', 'share', 'no_dest', NOT, QC],
  ['a64', 'malformed', 'https://maps.app.goo.gl/', 'share', 'no_dest', NOT, QC, { why: 'truncated link' }],
  ['a65', 'malformed', 'Check out this place on Google Maps', 'share', 'no_dest', NOT, QC],
  ['a66', 'malformed', '\u{1F44D}\u{1F44D}', 'share', 'no_dest', NOT, QC],
  ['a67', 'malformed', 'https://example.com/foo?q=1', 'share', 'no_dest', NOT, QC],
  ['a68', 'malformed', '\n\n   \n', 'share', 'no_dest', NOT, QC],
  ['a69', 'malformed', 'asdfghjkl qwertyuiop', 'share', 'no_dest', NOT, QC],
  ['a70', 'two places', 'SM Megamall\nRobinsons Galleria', 'share', 'not_verified', NOT, QC, { why: 'two different places; the second line is not an address of the first' }],
  ['a71', 'two places', 'Meet at Trinoma or SM North EDSA', 'share', 'not_verified', NOT, QC],
  ['a72', 'two places', "Magellan's Cross\nCebu City\nhttps://maps.app.goo.gl/abc\nSM Megamall\nMandaluyong", 'share', 'not_verified', NOT, QC, { why: 'two shares pasted together' }],
  ['a73', 'malformed', 'Jollibee', 'share', 'needs_choice', NOT, NOGPS, { why: 'chain, no GPS' }],
  ['a74', 'malformed', '14.5995, 120.9842', 'share', 'exact', { lat: 14.5995, lon: 120.9842, source: 'input', tolerance_m: 50 }, QC, { why: 'coordinate in the text is the destination' }],
  // --- same text, other rider positions (the place chosen must not depend on where the rider is) ---
  ['a75', 'rider variants', 'SM Seaside', 'share', 'exact', T('Q7391504', 300), CEBU],
  ['a76', 'rider variants', 'SM Seaside', 'share', 'exact', T('Q7391504', 300), NOGPS],
  ['a77', 'rider variants', 'Mactan airport', 'typed', 'exact', T('Q1048704', 1500), CEBU],
  ['a78', 'rider variants', 'Mactan airport', 'typed', 'exact', T('Q1048704', 1500), NOGPS],
  ['a79', 'rider variants', "Magellan's Cross", 'share', 'exact', T('Q772656', 150), CEBU],
  ['a80', 'rider variants', "Magellan's Cross", 'share', 'exact', T('Q772656', 150), NOGPS],
  ['a81', 'rider variants', 'SM Lanang', 'typed', 'exact', T('Q7391499', 300), QC],
  ['a82', 'rider variants', 'SM Lanang', 'typed', 'exact', T('Q7391499', 300), NOGPS],
  ['a83', 'rider variants', 'Abreeza Mall Davao', 'typed', 'exact', T('Q4669514', 300), NOGPS],
  ['a84', 'rider variants', 'Robinsons Galleria Cebu', 'typed', 'exact', T('Q28859359', 300), CEBU],
  ['a85', 'rider variants', 'Robinsons Galleria Cebu', 'typed', 'exact', T('Q28859359', 300), NOGPS],
  ['a86', 'rider variants', 'Ateneo de Davao University', 'typed', 'exact', T('Q268749', 400), NOGPS],
  ['a87', 'rider variants', 'SM Megamall', 'share', 'exact', T('Q465454', 300), CEBU],
  ['a88', 'rider variants', 'SM Megamall', 'share', 'exact', T('Q465454', 300), NOGPS],
];
const cases = C.map(([id, group, input, api, expect, truth, rider, extra = {}]) => ({
  id, category: group, subcategory: group, region: rider === QC ? 'rider QC' : rider === CEBU ? 'rider Cebu' : 'no GPS',
  input, input_style: api === 'typed' ? 'typed' : 'share_text', api, expect, truth, name: truth.label || input.split('\n')[0], rider, split: 'adv', ...extra }));
fs.writeFileSync(path.join(__dirname, 'adv_cases.json'), JSON.stringify({ version: 1, built: 'QA round 3, 2026-12-27', sources: ['Wikidata wbgetentities P625 (CC0 1.0), see wd_truth.json'], cases }, null, 1));
console.log(cases.length, 'cases written');
