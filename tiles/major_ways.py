#!/usr/bin/env python3
"""Grands axes d'un jeu (pour trouver les passages de frontière entre jeux de tuiles).

Usage : major_ways.py <geojsonseq des routes> <sortie .tsv> — une ligne par chemin : id, classe, lat, lon (point du milieu).
"""
import json, sys

with open(sys.argv[2], "w") as out:
    for line in open(sys.argv[1]):
        line = line.strip().lstrip("\x1e")
        if not line:
            continue
        f = json.loads(line)
        g = f.get("geometry") or {}
        if g.get("type") != "LineString":
            continue
        p = f.get("properties", {})
        wid = p.get("@id") or f.get("id")
        if isinstance(wid, str):
            wid = wid.lstrip("w")
        c = g["coordinates"]
        lon, lat = c[len(c) // 2]
        out.write(f"{wid}\t{p.get('highway', '')}\t{lat:.6f}\t{lon:.6f}\n")
