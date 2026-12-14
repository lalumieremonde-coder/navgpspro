#!/usr/bin/env python3
"""Paquets de tuiles Valhalla par région (NavGPS Pro).

Usage : make_packs.py <jeu> <dossier tuiles> <regions_builtin.json> <datasets.json> <dossier sortie> <version> <date OSM>

Pour chaque région de l'application dont les extraits Geofabrik appartiennent au jeu, on garde toutes les tuiles
(niveaux 0, 1 et 2) qui touchent le contour Geofabrik de la région élargi d'environ 5 km, dans un .tar.gz.
Écrit aussi manifest-<jeu>.json (version du jeu, paquets, tailles, sommes SHA-256).
"""
import hashlib, json, os, sys, tarfile, time, urllib.request
from shapely.geometry import Polygon, box
from shapely.ops import unary_union
from shapely.prepared import prep

LEVELS = {0: 4.0, 1: 1.0, 2: 0.25}


def tile_bbox(level, tid):
    size = LEVELS[level]
    ncols = int(360 / size)
    row, col = divmod(tid, ncols)
    w = -180 + col * size
    s = -90 + row * size
    return box(w, s, w + size, s + size)


def parse_poly(text):
    """Format .poly d'Osmosis : anneaux extérieurs et trous (« ! »)."""
    lines = [l.strip() for l in text.splitlines()]
    outers, holes, i = [], [], 1
    while i < len(lines):
        head = lines[i]; i += 1
        if head == "END" or head == "":
            continue
        ring = []
        while lines[i] != "END":
            x, y = lines[i].split()[:2]
            ring.append((float(x), float(y))); i += 1
        i += 1
        if len(ring) >= 3:
            (holes if head.startswith("!") else outers).append(Polygon(ring).buffer(0))
    g = unary_union(outers)
    if holes:
        g = g.difference(unary_union(holes))
    return g


def poly_of(src, cache):
    path = os.path.join(cache, src.replace("/", "_") + ".poly")
    if not os.path.exists(path):
        # Geofabrik refuse parfois certains serveurs de GitHub : nouveaux essais, puis miroir d'OpenStreetMap France
        urls = [f"https://download.geofabrik.de/{src}.poly"] * 3 + [
            f"https://download.openstreetmap.fr/polygons/{src.replace('-', '_')}.poly",
            f"https://download.openstreetmap.fr/polygons/{src}.poly"]
        for k, u in enumerate(urls):
            try:
                urllib.request.urlretrieve(u, path); break
            except Exception as e:
                print(f"  contour {src} : {e}")
                if k == len(urls) - 1: raise
                time.sleep(20)
    return parse_poly(open(path).read())


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def main():
    ds, tiles_dir, regions_file, datasets_file, out, version, osm_date = sys.argv[1:8]
    datasets = json.load(open(datasets_file))
    sources = datasets[ds]["sources"]
    regions = json.load(open(regions_file))["regions"]
    os.makedirs(out, exist_ok=True)
    cache = os.path.join(out, "poly"); os.makedirs(cache, exist_ok=True)

    tiles = []
    for root, _, files in os.walk(tiles_dir):
        for f in files:
            if not f.endswith(".gph"):
                continue
            rel = os.path.relpath(os.path.join(root, f), tiles_dir)
            parts = rel[:-4].split(os.sep)
            level = int(parts[0]); tid = int("".join(parts[1:]))
            if level in LEVELS:
                tiles.append((rel, tile_bbox(level, tid)))
    print(f"{len(tiles)} tuiles dans le jeu {ds}")

    def in_dataset(src):
        return any(src == s or src.startswith(s + "/") for s in sources)

    packs = {}
    for r in regions:
        srcs = r.get("sources", [])
        if not srcs or not all(in_dataset(s) for s in srcs):
            continue
        area = prep(unary_union([poly_of(s, cache) for s in srcs]).buffer(0.05))
        chosen = sorted(rel for rel, bb in tiles if area.intersects(bb))
        if not chosen:
            print(f"  {r['id']} : aucune tuile, ignorée"); continue
        name = f"{r['id']}.tar.gz"
        path = os.path.join(out, name)
        unpacked = 0
        with tarfile.open(path, "w:gz", compresslevel=6) as tar:
            for rel in chosen:
                full = os.path.join(tiles_dir, rel)
                unpacked += os.path.getsize(full)
                tar.add(full, arcname=rel.replace(os.sep, "/"))
        packs[r["id"]] = {"dataset": ds, "file": name, "bytes": os.path.getsize(path), "sha256": sha256(path),
                          "tiles": len(chosen), "unpacked": unpacked}
        print(f"  {r['id']} : {len(chosen)} tuiles, {os.path.getsize(path) >> 20} Mo")

    manifest = {"datasets": {ds: {"version": version, "osmDate": osm_date, "name": datasets[ds].get("name", ds)}}, "packs": packs}
    json.dump(manifest, open(os.path.join(out, f"manifest-{ds}.json"), "w"), ensure_ascii=False, indent=1)


if __name__ == "__main__":
    main()
