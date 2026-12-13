#!/usr/bin/env python3
"""Manifeste final : réunit les manifestes de chaque jeu et calcule les passages de frontière.

Usage : merge_manifest.py <dossier des parties> <étiquette> <version Valhalla> <sortie manifest.json>
Un passage = un grand axe présent dans deux jeux (Geofabrik garde les chemins complets qui franchissent la frontière).
"""
import glob, json, math, os, sys, datetime

parts_dir, tag, valhalla, out = sys.argv[1:5]
manifest = {"format": 1, "tag": tag, "built": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%MZ"),
            "valhalla": valhalla, "datasets": {}, "packs": {}, "crossings": []}
for f in sorted(glob.glob(os.path.join(parts_dir, "**", "manifest-*.json"), recursive=True)):
    m = json.load(open(f))
    manifest["datasets"].update(m["datasets"])
    manifest["packs"].update(m["packs"])

ways = {}
for f in sorted(glob.glob(os.path.join(parts_dir, "**", "ways-*.tsv"), recursive=True)):
    ds = os.path.basename(f)[5:-4]
    for line in open(f):
        wid, cls, lat, lon = line.rstrip("\n").split("\t")
        ways.setdefault(wid, []).append((ds, cls, float(lat), float(lon)))

rank = {"motorway": 0, "trunk": 1, "primary": 2, "secondary": 3}
found = []
for wid, lst in ways.items():
    dss = sorted({d for d, *_ in lst})
    if len(dss) < 2:
        continue
    _, cls, lat, lon = lst[0]
    for i in range(len(dss)):
        for j in range(i + 1, len(dss)):
            found.append({"a": dss[i], "b": dss[j], "lat": lat, "lon": lon, "cls": cls})

# Un passage par tranche de 3 km (le plus grand axe)
found.sort(key=lambda c: rank.get(c["cls"], 9))
kept = []
for c in found:
    if any(k["a"] == c["a"] and k["b"] == c["b"] and
           math.hypot((k["lat"] - c["lat"]) * 111, (k["lon"] - c["lon"]) * 111 * math.cos(math.radians(c["lat"]))) < 3
           for k in kept):
        continue
    kept.append(c)
manifest["crossings"] = kept
json.dump(manifest, open(out, "w"), ensure_ascii=False, indent=1)
print(f"{len(manifest['packs'])} paquets, {len(kept)} passages de frontière")
