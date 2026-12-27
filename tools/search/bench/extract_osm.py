r'''Extract benchmark candidates from an OpenStreetMap PBF (ODbL 1.0, (c) OpenStreetMap contributors).
OSM-derived truth is CIRCULAR for an OSM-based app: build_dataset.js marks such cases truth_source=osm and the
report scores them separately (they test search/branch logic, not position accuracy).
Also exports the outlines of every area that carries a wikidata=Q tag, so that Wikidata (CC0) truth points
can be checked for property containment.

  python -I tools/search/bench/extract_osm.py <philippines-latest.osm.pbf> <out.json>
'''
import json, sys, osmium

CHAINS = {'jollibee', "mcdonald's", 'mang inasal', 'chowking', 'greenwich', '7-eleven', 'mercury drug', 'kfc',
          'shakey\'s', 'max\'s', 'red ribbon', 'goldilocks', 'puregold', 'ministop', 'starbucks', 'petron', 'shell',
          'caltex', 'seaoil', 'phoenix', 'cleanfuel', 'unioil', 'total', 'bdo', 'bpi', 'metrobank', 'watsons',
          'south star drug', 'the generics pharmacy', 'savemore', 'alfamart', 'dali', 'uncle john\'s', 'family mart'}
DIVIDED = ('epifanio de los santos', 'edsa', 'commonwealth avenue', 'quezon avenue', 'c-5', 'carlos p. garcia',
           'ortigas avenue', 'aurora boulevard', 'marcos highway', 'roxas boulevard', 'españa', 'espana boulevard',
           'macarthur highway', 'aguinaldo highway', 'marcos alvarez', 'governor\'s drive', 'national highway',
           'north avenue', 'east avenue', 'katipunan avenue', 'circumferential road', 'shaw boulevard', 'taft avenue',
           'south luzon expressway', 'mindanao avenue', 'congressional avenue', 'visayas avenue', 'quirino highway')

out = {'pois': [], 'areas': []}

def ring(coords, maxn=120):
    if len(coords) <= maxn: return coords
    step = len(coords) / maxn
    r = [coords[int(i * step)] for i in range(maxn)]
    r.append(coords[-1]); return r

def kind(t):
    a, s = t.get('amenity'), t.get('shop')
    if a == 'fuel': return 'fuel'
    if a == 'motorcycle_parking': return 'motorcycle_parking'
    if a in ('restaurant', 'fast_food', 'cafe'): return 'restaurant'
    if a in ('pharmacy', 'bank'): return a
    if s == 'mall': return 'mall'
    if s: return 'shop'
    if t.get('place') in ('neighbourhood', 'quarter') or (t.get('landuse') == 'residential' and t.get('name')): return 'subdivision'
    if 'addr:housenumber' in t and 'addr:street' in t and 'name' not in t: return 'address'
    return None

class H(osmium.SimpleHandler):
    def poi(self, t, lat, lon, typ, oid, poly=None):
        k = kind(t)
        if not k: return
        name = t.get('name')
        if k != 'address' and not name: return
        if k == 'subdivision' and not any(w in name.lower() for w in ('village', 'subdivision', 'homes', 'heights', 'hills', 'estate', 'park')):
            return
        brand = (t.get('brand') or '').lower()
        rec = {'osm': f'{typ}/{oid}', 'kind': k, 'name': name, 'brand': t.get('brand'), 'branch': t.get('branch'),
               'chain': brand in CHAINS or (name or '').lower() in CHAINS or any((name or '').lower().startswith(c + ' ') for c in CHAINS),
               'lat': round(lat, 6), 'lon': round(lon, 6), 'hn': t.get('addr:housenumber'), 'street': t.get('addr:street'),
               'city': t.get('addr:city'), 'province': t.get('addr:province'), 'access': t.get('access')}
        st = (rec['street'] or '').lower()
        rec['divided'] = any(d in st for d in DIVIDED)
        if poly: rec['poly'] = poly
        out['pois'].append(rec)

    def node(self, n):
        if not n.tags or not n.location.valid(): return
        t = {tg.k: tg.v for tg in n.tags}
        self.poi(t, n.location.lat, n.location.lon, 'node', n.id)

    def area(self, a):
        t = {tg.k: tg.v for tg in a.tags}
        wd = t.get('wikidata'); k = kind(t)
        if not wd and not k: return
        try:
            outers = [[(round(nd.lon, 6), round(nd.lat, 6)) for nd in o] for o in a.outer_rings()]
        except Exception:
            return
        if not outers: return
        big = max(outers, key=len)
        lat = sum(p[1] for p in big) / len(big); lon = sum(p[0] for p in big) / len(big)
        oid = a.orig_id(); typ = 'way' if a.from_way() else 'relation'
        poly = [ring(o) for o in outers]
        if wd:
            out['areas'].append({'wikidata': wd, 'osm': f'{typ}/{oid}', 'name': t.get('name'), 'poly': poly,
                                 'tags': {k2: t[k2] for k2 in ('amenity', 'shop', 'leisure', 'tourism', 'aeroway', 'building', 'landuse', 'boundary', 'admin_level', 'place') if k2 in t}})
        if k: self.poi(t, lat, lon, typ, oid, poly if k in ('mall', 'subdivision') else None)

H().apply_file(sys.argv[1], locations=True, idx='flex_mem')
json.dump(out, open(sys.argv[2], 'w', encoding='utf-8'), ensure_ascii=False)
print(len(out['pois']), 'pois', len(out['areas']), 'wikidata areas')
