#!/usr/bin/env python3
"""
Philippine landmarks from Wikidata (CC0 1.0): malls, hospitals, universities / colleges, airports, with their
coordinates (P625, plus how that coordinate is referenced), OpenStreetMap ids (P402 relation, P10689 way,
P11693 node), brand (P1716), operator (P137) and the admin unit they are located in (P131).

One SPARQL query per class at query.wikidata.org (a handful in total, run sequentially with a pause and a
descriptive User-Agent per the Wikidata query service policy). Raw answers are cached under --cache; a second
run reads the cache and does not touch the network unless --refresh.

Note: Wikidata coordinates are often imported from other wikis or copied from maps (P143 "imported from"
references, or none at all). They are kept as independent-ish evidence only; `ref` records the reference kind.

Usage: python -I tools/places/wikidata_landmarks.py --cache ../work-poi/data/wikidata --out ../work-poi/data/wikidata/landmarks.json
"""
import argparse, json, os, time, urllib.parse, urllib.request

ENDPOINT = "https://query.wikidata.org/sparql"
UA = "WaypointNavLandmarks/0.1 (personal offline motorcycle navigation research; contact: nmax-nav@localhost)"
CLASSES = {          # category -> Wikidata class (instances of it or of any subclass)
    "mall": "Q11315",          # shopping center
    "hospital": "Q16917",
    "university": "Q3918",
    "college": "Q189004",
    "hei": "Q38723",           # higher education institution
    "airport": "Q1248784",
}
QUERY = """
SELECT ?item (SAMPLE(?label) AS ?name) (GROUP_CONCAT(DISTINCT ?alt; separator="|") AS ?alts)
       (SAMPLE(?coord) AS ?c) (GROUP_CONCAT(DISTINCT ?refkind; separator="|") AS ?refs)
       (GROUP_CONCAT(DISTINCT ?rel; separator="|") AS ?rels) (GROUP_CONCAT(DISTINCT ?way; separator="|") AS ?ways)
       (GROUP_CONCAT(DISTINCT ?node; separator="|") AS ?nodes)
       (SAMPLE(?brandL) AS ?brand) (SAMPLE(?brandQ) AS ?brandq) (SAMPLE(?adminL) AS ?admin) (SAMPLE(?opL) AS ?operator)
WHERE {
  hint:Query hint:optimizer "None" .
  { SELECT DISTINCT ?item WHERE { ?item wdt:P17 wd:Q928 ; wdt:P31 ?t . ?t wdt:P279?/wdt:P279? wd:%s . } }
  ?item rdfs:label ?label . FILTER(LANG(?label) = "en")
  OPTIONAL { ?item skos:altLabel ?alt . FILTER(LANG(?alt) = "en") }
  OPTIONAL { ?item p:P625 ?cs . ?cs ps:P625 ?coord .
    OPTIONAL { ?cs prov:wasDerivedFrom ?r .
      OPTIONAL { ?r pr:P143 ?imp } OPTIONAL { ?r pr:P248 ?st } OPTIONAL { ?r pr:P854 ?url }
      BIND(IF(BOUND(?imp), "imported", IF(BOUND(?st), "stated", IF(BOUND(?url), "url", "other"))) AS ?refkind) } }
  OPTIONAL { ?item wdt:P402 ?rel } OPTIONAL { ?item wdt:P10689 ?way } OPTIONAL { ?item wdt:P11693 ?node }
  OPTIONAL { ?item wdt:P1716 ?brandQ . ?brandQ rdfs:label ?brandL . FILTER(LANG(?brandL) = "en") }
  OPTIONAL { ?item wdt:P131 ?adm . ?adm rdfs:label ?adminL . FILTER(LANG(?adminL) = "en") }
  OPTIONAL { ?item wdt:P137 ?op . ?op rdfs:label ?opL . FILTER(LANG(?opL) = "en") }
}
GROUP BY ?item
"""


def fetch(cls):
    body = urllib.parse.urlencode({"query": QUERY % cls, "format": "json"}).encode()
    req = urllib.request.Request(ENDPOINT, data=body, headers={"User-Agent": UA, "Accept": "application/sparql-results+json",
                                                               "Content-Type": "application/x-www-form-urlencoded"})
    with urllib.request.urlopen(req, timeout=120) as r:
        return json.loads(r.read().decode("utf-8"))


def parse_point(wkt):
    # "Point(lon lat)"
    if not wkt or not wkt.startswith("Point("):
        return None, None
    lon, lat = wkt[6:-1].split()
    return float(lat), float(lon)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--cache", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--refresh", action="store_true")
    a = ap.parse_args()
    os.makedirs(a.cache, exist_ok=True)
    items = {}
    for cat, cls in CLASSES.items():
        path = os.path.join(a.cache, f"{cat}.json")
        if a.refresh or not os.path.exists(path):
            print(f"query {cat} ({cls})...", flush=True)
            try:
                data = fetch(cls)
            except Exception as e:      # one polite retry (the service answers 502/504 when busy)
                print(f"  {e}; retrying in 30 s", flush=True)
                time.sleep(30)
                data = fetch(cls)
            with open(path, "w", encoding="utf-8") as f:
                json.dump(data, f)
            time.sleep(5)
        data = json.load(open(path, encoding="utf-8"))
        n = 0
        for b in data["results"]["bindings"]:
            v = lambda k: b.get(k, {}).get("value", "")
            q = v("item").rsplit("/", 1)[-1]
            lat, lon = parse_point(v("c"))
            osm = [f"r{x}" for x in v("rels").split("|") if x] + [f"w{x}" for x in v("ways").split("|") if x] + \
                  [f"n{x}" for x in v("nodes").split("|") if x]
            refs = sorted(set(x for x in v("refs").split("|") if x))
            it = items.get(q)
            if it is None:
                cat2 = {"hei": "university"}.get(cat, cat)
                it = items[q] = {"q": q, "name": v("name"), "alt": [x for x in v("alts").split("|") if x][:6], "cat": cat2,
                                 "lat": lat, "lon": lon, "osm": osm, "brand": v("brand"), "brandq": v("brandq").rsplit("/", 1)[-1],
                                 "admin": v("admin"), "operator": v("operator"), "ref": "+".join(refs) or "none"}
                n += 1
        print(f"{cat}: {len(data['results']['bindings'])} items ({n} new)")
    out = sorted(items.values(), key=lambda it: it["q"])
    with open(a.out, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False, indent=0)
    withc = [it for it in out if it["lat"] is not None]
    print(json.dumps({"items": len(out), "with_coord": len(withc), "with_osm_id": sum(1 for it in out if it["osm"]),
                      "coord_ref": {k: sum(1 for it in withc if it["ref"] == k) for k in sorted(set(it["ref"] for it in withc))},
                      "per_cat": {c: sum(1 for it in out if it["cat"] == c) for c in sorted(set(it["cat"] for it in out))}}, indent=1))


if __name__ == "__main__":
    main()
