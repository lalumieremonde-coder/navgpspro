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
  "$HERE/osm_download.sh" "$src" "$f"
  PARTS+=("$f")
done
OSM_DATE=$(osmium fileinfo -g header.option.osmosis_replication_timestamp "${PARTS[0]}" | cut -c1-10)
[ -n "$OSM_DATE" ] || OSM_DATE=$(date -u +%Y-%m-%d)
# Emprise de la région : en-têtes Geofabrik ; les extraits du miroir OpenStreetMap France n'en ont pas,
# elle est alors calculée sur les données (sinon regionpack s'arrête : « Emprise absente »)
BOXES=()
for f in "${PARTS[@]}"; do
  b=$(osmium fileinfo -g header.boxes "$f" 2>/dev/null | head -1 | tr -d '() ')
  if [ -z "$b" ]; then
    echo "Pas d'emprise dans l'en-tête de $f (miroir) : calcul sur les données"
    b=$(osmium fileinfo -e -g data.bbox "$f" | head -1 | tr -d '() ')
  fi
  BOXES+=("$b")
done
BBOX=$(python3 -c 'import sys; b=[list(map(float,x.split(","))) for x in sys.argv[1:]]; print(",".join(str(v) for v in (min(x[0] for x in b), min(x[1] for x in b), max(x[2] for x in b), max(x[3] for x in b))))' "${BOXES[@]}")
echo "Emprise : $BBOX"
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
  --ban "$BANLIST" --steps "$STEPS" --bbox "$BBOX"
rm -f "${PARTS[@]}" region.osm.pbf adresses-*.csv.gz

# 4. Fichiers publiés : bases compressées (gzip), découpe en morceaux de 1,9 Go (limite GitHub : 2 Go)
python3 "$HERE/region_files.py" "$ID" "$WORK/pack" "$OUT" "$OSM_DATE"
ls -l "$OUT"
