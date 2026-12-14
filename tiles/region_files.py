#!/usr/bin/env python3
"""Prépare les fichiers publiés d'une région et leur description (region-<id>.json).

Usage : region_files.py <id> <dossier pack> <dossier sortie> <date OSM>
search.db et junctions.db sont compressés (gzip) ; tout fichier de plus de 1,9 Go est découpé
en morceaux (.p00, .p01…) que l'application remet bout à bout.
"""
import gzip, hashlib, json, os, shutil, subprocess, sys

PART = 1_900_000_000
ident, pack, out, osm_date = sys.argv[1:5]
os.makedirs(out, exist_ok=True)


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


desc = {"id": ident, "osmDate": osm_date, "files": {}}
bbox = open(os.path.join(pack, "bbox.txt")).read().strip()
desc["bbox"] = [float(x) for x in bbox.split(",")]
for name, gz in (("search.db", True), ("junctions.db", True), ("map.pmtiles", False), ("terrain.pmtiles", False)):
    src = os.path.join(pack, name)
    if not os.path.exists(src):
        continue
    entry = {"bytes": os.path.getsize(src), "sha256": sha256(src), "gzip": gz}
    pub = os.path.join(out, f"{ident}.{name}" + (".gz" if gz else ""))
    if gz:
        gz_tool = shutil.which("pigz") or "gzip"
        subprocess.run(f"{gz_tool} -6 -c '{src}' > '{pub}'", shell=True, check=True)
    else:
        shutil.move(src, pub)
    size = os.path.getsize(pub)
    entry["download"] = size
    if size > PART:
        parts = []
        with open(pub, "rb") as f:
            k = 0
            while True:
                chunk = f.read(PART)
                if not chunk:
                    break
                p = f"{pub}.p{k:02d}"
                open(p, "wb").write(chunk)
                parts.append(os.path.basename(p)); k += 1
        os.remove(pub)
        entry["parts"] = parts
    else:
        entry["parts"] = [os.path.basename(pub)]
    desc["files"][name] = entry
    print(f"  {name} : {size >> 20} Mo en {len(entry['parts'])} morceau(x)")
json.dump(desc, open(os.path.join(out, f"region-{ident}.json"), "w"), ensure_ascii=False, indent=1)
