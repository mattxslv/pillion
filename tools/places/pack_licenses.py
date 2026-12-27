"""
Licence files for the published packs (see docs/DATA_SOURCES.md §2):

  PLACES-LICENSE.txt     Overture Places (per-source lines, the full CDLA-Permissive-2.0 text as its §2.1 requires,
                         the full Apache-2.0 text and Foursquare's NOTICE.txt as Apache-2.0 §4(a)/(d) require),
                         plus the admin pack: COD-AB (CC BY 3.0 IGO) and OpenStreetMap districts (ODbL).
  MAP-LICENSE.txt        the OpenStreetMap map pack (ODbL 1.0 §4.2 notice), written by tools/mappack/build_mappack.py.
  LANDMARKS addendum     ODbL statement appended to LANDMARKS-LICENSE.txt when publishing (publish_packs.sh).

Licence texts in tools/places/licenses/: CDLA-Permissive-2.0.txt and Apache-2.0.txt from the SPDX licence list
(github.com/spdx/license-list-data, text/), foursquare-NOTICE.txt from
https://fsq-os-places-us-east-1.s3.amazonaws.com/NOTICE.txt (all fetched 2026-12-27).
"""
import os

_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "licenses")

ODBL_URL = "https://opendatacommons.org/licenses/odbl/1-0/"
OSM_COPYRIGHT = "https://www.openstreetmap.org/copyright"

SOURCE_LINES = {
    "meta": "Data from Meta. Available under CDLA Permissive 2.0.",
    "microsoft": "Data from Microsoft. Available under CDLA Permissive 2.0.",
    "foursquare": "Data from Foursquare. Copyright 2024 Foursquare Labs, Inc. All rights reserved. Available under "
                  "Apache 2.0. Foursquare data was transformed to the Overture schema. Its NOTICE follows below.",
    "alltheplaces": "Data from AllThePlaces. Available under CC0 1.0.",
}


def _text(name):
    with open(os.path.join(_DIR, name), encoding="utf-8") as f:
        return f.read().strip() + "\n"


def _source_line(dataset, licence):
    k = (dataset or "").lower()
    return SOURCE_LINES.get(k, f"Data from {dataset}. Available under {licence.replace('-', ' ')}.")


ADMIN_TEXT = f"""
== Administrative areas (admin-areas.bin) ==

Boundaries: National Mapping and Resource Information Authority (NAMRIA) and Philippine Statistics Authority (PSA),
via OCHA "Philippines - Subnational Administrative Boundaries" (COD-AB, https://data.humdata.org/dataset/cod-ab-phl),
licensed under Creative Commons Attribution 3.0 IGO (CC BY 3.0 IGO):
https://creativecommons.org/licenses/by/3.0/igo/legalcode . Changes: polygons simplified (Douglas-Peucker, 8-100 m),
names normalised, re-encoded; PSGC codes kept. No endorsement by NAMRIA, PSA or OCHA is implied.

Informal district points (block 2 of admin-areas.bin): (c) OpenStreetMap contributors ({OSM_COPYRIGHT}). That part
is made available under the Open Database License 1.0: {ODBL_URL} . Extract: Geofabrik philippines-latest.osm.pbf;
changes: place=suburb/quarter/neighbourhood/locality nodes, name fields only. The boundary data in the same file
stay under CC BY 3.0 IGO (independent contents of a collective database, ODbL 4.5).
"""


def places_license(release, bbox, min_conf, lic_list, admin=False, upstream_kept=False):
    """lic_list: [((dataset, licence), count), ...]."""
    lines = [f"Places data: (c) Overture Maps Foundation, https://overturemaps.org (Overture Maps Places, release {release}).",
             "Each record keeps its source's licence:", ""]
    for (ds, lic), n in lic_list:
        lines.append(f"  - {_source_line(ds, lic)} ({n} places; {lic})")
    lines += ["",
              f"Changes: filtered to the box {bbox}, confidence >= {min_conf}, not permanently closed, duplicates within",
              "~60 m merged, fields reduced to name, street, city, category, confidence, position"
              + (" and source dataset" if upstream_kept else "") + "; re-encoded as text tiles and a name index.",
              "",
              "Licence texts: CDLA-Permissive-2.0 and Apache-2.0 are reproduced in full below (CDLA-Permissive-2.0 2.1",
              "requires the agreement text with shared data; Apache-2.0 4(a) a copy of the License). CC0-1.0:",
              "https://creativecommons.org/publicdomain/zero/1.0/ .",
              "", "== Foursquare NOTICE.txt (reproduced in full, Apache-2.0 4(d)) ==", "",
              _text("foursquare-NOTICE.txt").rstrip(),
              "",
              "Changes to the Foursquare records: transformed by Overture to its schema, then filtered and reduced as above."]
    out = "\n".join(lines) + "\n"
    if admin:
        out += ADMIN_TEXT
    out += "\n== Community Data License Agreement - Permissive - Version 2.0 (full text) ==\n\n" + _text("CDLA-Permissive-2.0.txt")
    out += "\n== Apache License, Version 2.0 (full text) ==\n\n" + _text("Apache-2.0.txt")
    return out


def map_license(source, built, bbox):
    return (f"Map data (c) OpenStreetMap contributors ({OSM_COPYRIGHT}).\n"
            f"Contains information from OpenStreetMap, which is made available here under the Open Database License (ODbL)\n"
            f"1.0: {ODBL_URL}\n"
            f"Source: Geofabrik extract {source} (Geofabrik GmbH download of OpenStreetMap data), built {built}.\n"
            f"Changes: cut to the box {bbox} (south,west,north,east), filtered to roads, areas, railways and waterways,\n"
            f"re-encoded into 0.01-degree cells by tools/mappack/build_mappack.py (public, in this repository).\n"
            f"The places files (places*, PLACES-LICENSE.txt) and the admin pack on the same branch are separate databases\n"
            f"with their own licence file; ODbL does not extend to them.\n")


LANDMARKS_ADDENDUM = f"""
Licence: the landmark pack (landmarks-*.bin, landmarks-manifest.json) contains information from OpenStreetMap, which
is made available here under the Open Database License (ODbL) 1.0: {ODBL_URL} . (c) OpenStreetMap contributors,
{OSM_COPYRIGHT} . The Overture-derived suspect-coordinate table is covered by PLACES-LICENSE.txt (Overture source
licences, CDLA-Permissive-2.0 and Apache-2.0 texts, Foursquare NOTICE).
"""
