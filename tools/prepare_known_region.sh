#!/usr/bin/env bash
# Prépare le paquet d'une région de la liste intégrée à l'application
# (app/src/main/assets/regions_builtin.json). Exemple : ./prepare_known_region.sh occitanie
# Sans argument : affiche les identifiants disponibles.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
LIST="$HERE/../app/src/main/assets/regions_builtin.json"
if [ $# -eq 0 ]; then
  python3 - "$LIST" <<'PY'
import json, sys
for r in json.load(open(sys.argv[1]))["regions"]:
    print(f"{r['id']:28} {r['name']}")
PY
  exit 0
fi
mapfile -t ARGS < <(python3 - "$LIST" "$1" <<'PY'
import json, sys
r = next((r for r in json.load(open(sys.argv[1]))["regions"] if r["id"] == sys.argv[2]), None)
if r is None:
    sys.exit(f"Région inconnue : {sys.argv[2]}")
print(r["id"]); print(r["name"]); print(",".join(r["sources"]))
for d in r.get("ban", []): print(d)
PY
)
[ ${#ARGS[@]} -ge 3 ] || exit 1
exec "$HERE/prepare_region.sh" "${ARGS[@]}"
