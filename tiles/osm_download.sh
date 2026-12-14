#!/usr/bin/env bash
# Télécharge un extrait OpenStreetMap : Geofabrik, sinon le miroir d'OpenStreetMap France
# (certains serveurs de GitHub Actions sont refusés par Geofabrik : « Could not connect to server »).
# Usage : tiles/osm_download.sh <source Geofabrik, ex. europe/france/corse> <fichier>
set -uo pipefail
SRC="$1"; OUT="$2"
get() { curl -sSfL --retry "$2" --retry-all-errors --retry-delay 30 --connect-timeout 30 -o "$OUT" "$1"; }
for round in 1 2 3; do
  get "https://download.geofabrik.de/${SRC}-latest.osm.pbf" 3 && exit 0
  echo "Geofabrik injoignable (essai $round), miroir OpenStreetMap France…"
  # Le miroir nomme les régions avec « _ » au lieu de « - » (provence_alpes_cote_d_azur…)
  get "https://download.openstreetmap.fr/extracts/${SRC//-/_}-latest.osm.pbf" 2 && exit 0
  get "https://download.openstreetmap.fr/extracts/${SRC}-latest.osm.pbf" 2 && exit 0
  sleep 120
done
echo "Téléchargement impossible : $SRC" >&2
exit 7
