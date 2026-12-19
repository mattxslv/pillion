# Offline map

The phone keeps an OpenStreetMap pack of Metro Manila and the nearby towns (about 55 MB). Once it's downloaded,
the map works with no signal and doesn't depend on the busy public map servers.

- **Download:** NAV TEST › Offline map › *Download / update map* (Wi-Fi, keep the app open).
  *Delete* removes it. Outside the pack area the app falls back to the online map.
- **Build:** `.github/workflows/mappack.yml` runs `tools/mappack/build_mappack.py` on the Geofabrik
  Philippines extract. It runs automatically when the builder changes, and the result is force-pushed as a single commit
  to the `mapdata` branch. To change the area, edit the default bbox in the workflow.
- **Format:** 0.01° cells (roads, buildings, parks, water), raw-DEFLATE blobs + `index.txt` + `manifest.json`
  (see the builder's docstring). The app's file functions (`NavHost.download / readChunk / fileSize / deleteFile`)
  are generic. Reading and drawing happen in navcore.js, so format changes arrive with *Reload script*.
- **PC simulator:** `sim.html` › Offline map › *Download (in this page)* keeps the pack in browser memory.
- Data © OpenStreetMap contributors (ODbL).
