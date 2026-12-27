#!/usr/bin/env bash
# Stage the offline places pack (format 3 + name index + admin pack) and the landmark pack into a commit of the
# `mapdata` branch (served to the app from raw.githubusercontent.com, see OfflineMap.baseUrl). Does NOT push.
#
#   tools/places/publish_packs.sh <places pack dir> <landmarks dir> [stage dir] [remote]
#     places pack dir : output of build_places.py --format 3 --admin ... (places-manifest.json, places3-*.bin,
#                       places-index.bin, admin-areas.bin, PLACES-LICENSE.txt)
#     landmarks dir   : output of osm_landmarks.py (landmarks-manifest.json, landmarks-*.bin, LANDMARKS-LICENSE.txt)
#     stage dir       : git worktree to (re)create for the mapdata commit (default: ../mapdata-stage next to the repo)
#     remote          : remote holding mapdata (default: fork = github.com/mattxslv/pillion)
#
# What it keeps from the current mapdata branch: the map pack (manifest.json, index.txt, part*.bin) and the format-2
# places files (places-*.bin) that older app scripts still read. The new places-manifest.json lists BOTH: "tiles"
# (format 2, old scripts) and "tiles3" + "index" + "admin" (format 3, new scripts), so neither breaks.
# The result is ONE orphan commit (as the mappack workflow does: mapdata is force-pushed, history never grows).
# Push yourself, e.g.:  git -C <stage dir> push -f <remote> HEAD:mapdata
set -euo pipefail
PLACES=${1:?places pack dir}; LANDMARKS=${2:?landmarks dir}
REPO=$(git rev-parse --show-toplevel)
STAGE=${3:-$REPO/../mapdata-stage}; REMOTE=${4:-fork}
PY=${PYTHON:-python}
LIMIT=$((100 * 1000 * 1000))   # GitHub rejects files over 100 MB (warns over 50 MB)

for f in places-manifest.json places-index.bin admin-areas.bin PLACES-LICENSE.txt; do
  [ -f "$PLACES/$f" ] || { echo "missing $PLACES/$f (build with build_places.py --format 3 --admin)"; exit 1; }
done
[ -f "$LANDMARKS/landmarks-manifest.json" ] || { echo "missing $LANDMARKS/landmarks-manifest.json"; exit 1; }

git -C "$REPO" fetch -q "$REMOTE" mapdata
if [ -d "$STAGE" ]; then git -C "$REPO" worktree remove --force "$STAGE"; fi
git -C "$REPO" branch -D mapdata-stage >/dev/null 2>&1 || true
git -C "$REPO" worktree add -q --detach "$STAGE" "$REMOTE/mapdata"
OLD_MANIFEST=$(mktemp); cp "$STAGE/places-manifest.json" "$OLD_MANIFEST" 2>/dev/null || echo '{}' > "$OLD_MANIFEST"

# Places format 3 + admin pack + landmarks (replace previous copies of these; keep part*.bin / places-*.bin).
rm -f "$STAGE"/places3-*.bin "$STAGE"/landmarks-*.bin
cp "$PLACES"/places3-*.bin "$PLACES/places-index.bin" "$PLACES/admin-areas.bin" "$PLACES/PLACES-LICENSE.txt" "$STAGE/"
cp "$LANDMARKS"/landmarks-*.bin "$LANDMARKS/landmarks-manifest.json" "$LANDMARKS/LANDMARKS-LICENSE.txt" "$STAGE/"

"$PY" - "$PLACES/places-manifest.json" "$OLD_MANIFEST" "$STAGE" "$REPO/tools/places" <<'PYEOF'
import json, os, sys
new_path, old_path, stage, tools = sys.argv[1:5]
sys.path.insert(0, tools)
from pack_licenses import LANDMARKS_ADDENDUM, map_license
new = json.load(open(new_path, encoding="utf-8"))
old = json.load(open(old_path, encoding="utf-8"))
# Old app scripts read "tiles" (format 2, places-*.bin): keep them listed while their files are on the branch.
if old.get("tiles") and all(os.path.exists(os.path.join(stage, t["file"])) for t in old["tiles"]):
    new["tiles"] = old["tiles"]
    print(f"kept {len(old['tiles'])} format-2 tiles for older app scripts")
else:
    print("no format-2 tiles kept (none on the branch)")
json.dump(new, open(os.path.join(stage, "places-manifest.json"), "w", encoding="utf-8"), indent=1)
# Landmark licence: make sure the ODbL statement is there.
lp = os.path.join(stage, "LANDMARKS-LICENSE.txt")
txt = open(lp, encoding="utf-8").read()
if "Open Database License" not in txt:
    open(lp, "a", encoding="utf-8").write(LANDMARKS_ADDENDUM)
    print("appended the ODbL statement to LANDMARKS-LICENSE.txt")
# Map pack licence (build_mappack.py writes it from now on; older packs on the branch have none).
mp = os.path.join(stage, "MAP-LICENSE.txt")
if not os.path.exists(mp) and os.path.exists(os.path.join(stage, "manifest.json")):
    m = json.load(open(os.path.join(stage, "manifest.json"), encoding="utf-8"))
    bbox = ",".join(str(v) for v in m.get("bbox", []))
    open(mp, "w", encoding="utf-8").write(map_license(m.get("source", "philippines-latest.osm.pbf"), m.get("built", "?"), bbox))
    print("wrote MAP-LICENSE.txt for the existing map pack")
PYEOF
rm -f "$OLD_MANIFEST"

# Size check (GitHub: 100 MB per file hard limit; raw.githubusercontent.com serves files of any size below it).
cd "$STAGE"
big=$(find . -path ./.git -prune -o -type f -size +${LIMIT}c -print)
[ -z "$big" ] || { echo "files over 100 MB (GitHub would reject): $big"; exit 1; }
find . -path ./.git -prune -o -type f -size +50000000c -print | sed 's/^/note: over 50 MB (GitHub warns): /'
echo "stage: $(find . -path ./.git -prune -o -type f -print | wc -l) files, $(du -sb --exclude=.git . | cut -f1) bytes"
echo "  places format 3: $(ls places3-*.bin | wc -l) tiles + places-index.bin + admin-areas.bin, $(cat places3-*.bin places-index.bin admin-areas.bin | wc -c) bytes"
echo "  landmarks: $(ls landmarks-*.bin | wc -l) tiles, $(cat landmarks-*.bin | wc -c) bytes"

git checkout -q --orphan mapdata-stage
git add -A
git -c user.name="NMAX nav dev (local)" -c user.email="nmax-nav@localhost" commit -q -m "Offline packs: map (OSM, ODbL), places format 3 + name index + admin areas (Overture / COD-AB), landmarks (OSM, ODbL) ($(date -u +%F))"
echo "committed $(git rev-parse --short HEAD) in $STAGE (orphan, NOT pushed). Push with: git -C \"$STAGE\" push -f $REMOTE HEAD:mapdata"
