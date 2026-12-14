#!/usr/bin/env python3
"""Index des régions prêtes à télécharger (regions.json), lu par l'application.

Usage : merge_regions.py <dossier des parties> <ancien regions.json ou -> <étiquette> <dépôt> <sortie>
Chaque fichier reconstruit remplace l'ancien ; les autres (fond de carte refait une fois par mois,
région en échec…) restent ceux de la publication précédente.
"""
import datetime, glob, json, os, sys

parts_dir, old_path, tag, repo, out = sys.argv[1:6]
index = {"format": 1, "regions": {}}
if old_path != "-" and os.path.exists(old_path):
    index = json.load(open(old_path))
base = f"https://github.com/{repo}/releases/download/{tag}/"
n = 0
for f in sorted(glob.glob(os.path.join(parts_dir, "**", "region-*.json"), recursive=True)):
    d = json.load(open(f))
    r = index["regions"].setdefault(d["id"], {"files": {}})
    r["bbox"] = d["bbox"]
    r["osmDate"] = d["osmDate"]
    for name, e in d["files"].items():
        e["urls"] = [base + p for p in e.pop("parts")]
        e["version"] = tag
        r["files"][name] = e
    n += 1
index["built"] = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%MZ")
index["tag"] = tag
json.dump(index, open(out, "w"), ensure_ascii=False, indent=1)
used = sorted({u.split("/")[-2] for r in index["regions"].values() for e in r["files"].values() for u in e["urls"]})
open(out + ".used", "w").write("\n".join(used) + "\n")
print(f"{n} régions reconstruites, {len(index['regions'])} dans l'index ; publications utilisées : {used}")
