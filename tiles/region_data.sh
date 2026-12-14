#!/usr/bin/env bash
# Prépare toutes les données d'une région de l'application (sauf le réseau routier, cf. build_dataset.sh) :
# index des adresses et des lieux, carrefours/panneaux/radars/stations/aires/péages, fond de carte, relief.
# Le téléphone n'a plus qu'à télécharger ces fichiers.
# Usage : tiles/region_data.sh <id région> <étapes : search,junctions[,map,relief]> <dossier de travail> <dossier de sortie>
# Besoins : osmium-tool, pigz, l'outil tools/regionpack (REGIONPACK=chemin du lanceur), python3.
set -euo pipefail
ID="$1"; STEPS="$2"; WORK="$3"; OUT="$4"
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/.." && pwd)"
REGIONPACK="${REGIONPACK:-$ROOT/tools/regionpack/build/install/regionpack/bin/regionpack}"
mkdir -p "$WORK" "$OUT"
cd "$WORK"

read -r SOURCES BAN < <(python3 - "$ROOT/app/src/main/assets/regions_builtin.json" "$ID" <<'PY'
import json, sys
r = next(r for r in json.load(open(sys.argv[1]))["regions"] if r["id"] == sys.argv[2])
print(",".join(r["sources"]), ",".join(r.get("ban", [])) or "-")
PY
)
echo "== Région $ID : $SOURCES (adresses : $BAN) ; étapes $STEPS"

dl() { curl -sSfL --retry 10 --retry-all-errors --retry-delay 60 --connect-timeout 30 -o "$1" "$2"; }

# 1. Données OpenStreetMap (Geofabrik)
PARTS=()
for src in ${SOURCES//,/ }; do
  f="part-$(echo "$src" | tr '/' '_').osm.pbf"
  dl "$f" "https://download.geofabrik.de/${src}-latest.osm.pbf"
  PARTS+=("$f")
done
OSM_DATE=$(osmium fileinfo -g header.option.osmosis_replication_timestamp "${PARTS[0]}" | cut -c1-10)
if [ "${#PARTS[@]}" -gt 1 ]; then osmium merge "${PARTS[@]}" -o region.osm.pbf --overwrite; else cp "${PARTS[0]}" region.osm.pbf; fi
ls -l region.osm.pbf

# 2. Adresses (Base Adresse Nationale, France)
BANFILES=()
if [ "$BAN" != "-" ]; then
  for d in ${BAN//,/ }; do
    dl "adresses-$d.csv.gz" "https://adresse.data.gouv.fr/data/ban/adresses/latest/csv/adresses-$d.csv.gz"
    BANFILES+=("$WORK/adresses-$d.csv.gz")
  done
fi

# 3. Fichiers de la région
PARTLIST=$(printf "%s," "${PARTS[@]/#/$WORK/}"); PARTLIST=${PARTLIST%,}
BANLIST=$(printf "%s," "${BANFILES[@]:-}"); BANLIST=${BANLIST%,}
JAVA_OPTS="-Xmx$(( $(free -g | awk '/Mem:/{print $2}') * 3 / 4 ))g" \
  "$REGIONPACK" --out "$WORK/pack" --work "$WORK/tmp" --pbf "$WORK/region.osm.pbf" --parts "$PARTLIST" \
  --ban "$BANLIST" --steps "$STEPS"
rm -f "${PARTS[@]}" region.osm.pbf adresses-*.csv.gz

# 4. Fichiers publiés : bases compressées (gzip), découpe en morceaux de 1,9 Go (limite GitHub : 2 Go)
python3 "$HERE/region_files.py" "$ID" "$WORK/pack" "$OUT" "$OSM_DATE"
ls -l "$OUT"
