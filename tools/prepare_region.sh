#!/usr/bin/env bash
# Prépare un paquet de région NavGPS (carte + routage + recherche) à partir d'OpenStreetMap.
#
# Usage : ./prepare_region.sh <id> "<Nom affiché>" <chemin(s) Geofabrik séparés par des virgules> [départements BAN…]
# Plus simple : ./prepare_known_region.sh <id>  (régions de la liste intégrée à l'appli)
# Exemple : ./prepare_region.sh ile-de-france "Île-de-France" europe/france/ile-de-france 75 77 78 91 92 93 94 95
#
# Prérequis (gratuits) : Java 21+, Python 3 + « pip install osmium », curl, zip,
#                        osmium-tool (« apt install osmium-tool ») pour les régions en plusieurs morceaux.
# Sortie : work/<id>.zip, à copier sur le téléphone (Cartes hors ligne › Importer)
#          ou à publier sur un serveur web avec regions.json (voir regions.example.json).
set -euo pipefail
ID="$1"; NAME="$2"; GEOFABRIK="$3"; shift 3; DEPTS=("$@")
HERE="$(cd "$(dirname "$0")" && pwd)"
WORK="$HERE/work/$ID"; mkdir -p "$WORK"; cd "$WORK"
PLANETILER_VERSION="0.10.1"

echo "== 1/5 Téléchargement OSM (Geofabrik)"
if [ ! -f region.osm.pbf ]; then
  IFS=',' read -r -a PARTS <<< "$GEOFABRIK"
  if [ ${#PARTS[@]} -eq 1 ]; then
    curl -fL -o region.osm.pbf "https://download.geofabrik.de/${PARTS[0]}-latest.osm.pbf"
  else
    # Nouvelle région = plusieurs anciennes régions Geofabrik : on les fusionne
    FILES=()
    for p in "${PARTS[@]}"; do
      f="part-$(basename "$p").osm.pbf"
      [ -f "$f" ] || curl -fL -o "$f" "https://download.geofabrik.de/${p}-latest.osm.pbf"
      FILES+=("$f")
    done
    osmium merge "${FILES[@]}" -o region.osm.pbf --overwrite
  fi
fi
DATE="$(date -u +%Y-%m-%d)"

echo "== 2/5 Tuiles vectorielles (Planetiler -> PMTiles)"
[ -f "$HERE/work/planetiler.jar" ] || curl -fL -o "$HERE/work/planetiler.jar" \
  "https://github.com/onthegomap/planetiler/releases/download/v${PLANETILER_VERSION}/planetiler.jar"
mkdir -p pkg
if [ ! -f pkg/map.pmtiles ]; then
  java -Xmx6g -jar "$HERE/work/planetiler.jar" --osm-path=region.osm.pbf --output=pkg/map.pmtiles \
       --download --languages=fr,en --maxzoom=14 --force
fi

echo "== 3/5 Graphe de routage GraphHopper (voiture + piéton)"
if [ ! -d pkg/graph ]; then
  ( cd "$HERE/graph-builder" && ./gradlew -q installDist )
  "$HERE/graph-builder/build/install/graph-builder/bin/graph-builder" region.osm.pbf pkg/graph
fi

echo "== 4/5 Index de recherche (adresses + lieux)"
BAN_FILES=()
for d in "${DEPTS[@]:-}"; do
  [ -z "$d" ] && continue
  f="adresses-$d.csv.gz"
  [ -f "$f" ] || curl -fL -o "$f" "https://adresse.data.gouv.fr/data/ban/adresses/latest/csv/$f"
  BAN_FILES+=("$f")
done
rm -f pkg/search.db
if [ ${#BAN_FILES[@]} -gt 0 ]; then
  python3 "$HERE/build_search_index.py" region.osm.pbf pkg/search.db --ban "${BAN_FILES[@]}"
else
  python3 "$HERE/build_search_index.py" region.osm.pbf pkg/search.db
fi

echo "== 5/5 Paquet"
BBOX="$(python3 - <<PY
import osmium
h = osmium.io.Reader("region.osm.pbf", osmium.osm.osm_entity_bits.NOTHING).header()
b = h.box()
print(f"[{b.bottom_left.lon:.4f}, {b.bottom_left.lat:.4f}, {b.top_right.lon:.4f}, {b.top_right.lat:.4f}]" if b.valid() else "[]")
PY
)"
cat > pkg/region.json <<JSON
{"id": "$ID", "name": "$NAME", "bbox": $BBOX, "date": "$DATE"}
JSON
rm -f "../$ID.zip"
( cd pkg && zip -r -0 -q "../../$ID.zip" region.json map.pmtiles search.db graph )
SIZE=$(( $(stat -c %s "../$ID.zip") / 1000000 ))
echo "OK : $HERE/work/$ID.zip (${SIZE} Mo, bbox $BBOX, date $DATE)"
echo "Entrée pour regions.json :"
echo "  {\"id\": \"$ID\", \"name\": \"$NAME\", \"url\": \"$ID.zip\", \"sizeMb\": $SIZE, \"bbox\": $BBOX, \"date\": \"$DATE\"}"
