#!/usr/bin/env bash
# Construit les tuiles Valhalla d'un jeu (tiles/datasets.json) et ses paquets par région.
# Usage : tiles/build_dataset.sh <jeu> <dossier de travail> <dossier de sortie>
# Besoins : osmium-tool, python3 avec pyvalhalla (mêmes versions que l'application), shapely.
set -euo pipefail
DS="$1"; WORK="$2"; OUT="$3"
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/.." && pwd)"
mkdir -p "$WORK" "$OUT"
cd "$WORK"

SOURCES=$(python3 -c "import json,sys; print(' '.join(json.load(open('$HERE/datasets.json'))['$DS']['sources']))")
echo "== Jeu $DS : $SOURCES"

# 1. Données OpenStreetMap (Geofabrik)
PBFS=()
for src in $SOURCES; do
  f="$(echo "$src" | tr '/' '_').osm.pbf"
  "$HERE/osm_download.sh" "$src" "$f"
  ls -l "$f"
  PBFS+=("$f")
done
# Date des données : celle du premier extrait (le plus gros)
OSM_DATE=$(osmium fileinfo -g header.option.osmosis_replication_timestamp "${PBFS[0]}" | cut -c1-10)
if [ "${#PBFS[@]}" -gt 1 ]; then
  osmium merge "${PBFS[@]}" -o data.osm.pbf --overwrite
  rm -f "${PBFS[@]}"
else
  mv "${PBFS[0]}" data.osm.pbf
fi
ls -l data.osm.pbf

# 2. Grands axes (passages de frontière entre jeux)
osmium tags-filter data.osm.pbf w/highway=motorway,trunk,primary,secondary -o major.osm.pbf --overwrite
osmium export major.osm.pbf -f geojsonseq --geometry-types=linestring -a id -o major.geojsonseq --overwrite
python3 "$HERE/major_ways.py" major.geojsonseq "$OUT/ways-$DS.tsv"
rm -f major.osm.pbf major.geojsonseq

# 3. Tuiles Valhalla
VBIN=$(python3 -c "import valhalla,os; print(os.path.join(os.path.dirname(valhalla.__file__),'bin'))")
mkdir -p tiles
python3 - <<PY
import json, os
from valhalla import get_config
c = get_config(tile_extract="", tile_dir=os.path.abspath("tiles"))
c["mjolnir"]["admin"] = os.path.abspath("admins.sqlite")
c["mjolnir"]["timezone"] = ""
c["mjolnir"]["concurrency"] = os.cpu_count()
# Altitude (relief SRTM/Tilezen) : pente de chaque tronçon, utilisée par le vélo (plus lent en montée)
c["additional_data"]["elevation"] = os.path.abspath("elevation")
json.dump(c, open("valhalla.json", "w"), indent=1)
PY
"$VBIN/valhalla_build_admins" -c valhalla.json data.osm.pbf
# Graphe d'abord, puis le relief des seules dalles couvertes, puis la suite (pentes calculées)
"$VBIN/valhalla_build_tiles" -c valhalla.json -e build data.osm.pbf
for i in 1 2 3; do
  python3 -c "import sys; from valhalla.valhalla_build_elevation import main; sys.argv=['valhalla_build_elevation','-t','-c','valhalla.json','-o','elevation','-p','8']; main()" && break
  echo "Relief : nouvel essai ($i)"; sleep 30
done
du -sh elevation || true
"$VBIN/valhalla_build_tiles" -c valhalla.json -s enhance data.osm.pbf
rm -rf data.osm.pbf ./*.bin elevation
du -sh tiles

# 4. Paquets par région
VERSION=$(date -u +%Y%m%d%H)
python3 "$HERE/make_packs.py" "$DS" tiles "$ROOT/app/src/main/assets/regions_builtin.json" "$HERE/datasets.json" "$OUT" "$VERSION" "$OSM_DATE"
rm -rf "$OUT/poly"
ls -l "$OUT"
