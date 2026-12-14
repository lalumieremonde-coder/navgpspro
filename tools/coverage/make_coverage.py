#!/usr/bin/env python3
"""Génère app/src/main/assets/region_coverage.json : contours simplifiés de chaque région
de la liste intégrée, pour savoir quelle carte couvre un lieu (avertissement « carte manquante »).

Sources (domaine public / licence ouverte) :
  départements : https://raw.githubusercontent.com/gregoiredavid/france-geojson/master/departements-avec-outre-mer.geojson
  pays         : https://raw.githubusercontent.com/nvkelso/natural-earth-vector/master/geojson/ne_10m_admin_0_countries.geojson
  Länder       : https://raw.githubusercontent.com/nvkelso/natural-earth-vector/master/geojson/ne_10m_admin_1_states_provinces.geojson
Usage : make_coverage.py <departements.geojson> <ne_countries.geojson> <regions_builtin.json> <sortie.json> [<ne_admin1.geojson>]
"""
import json, sys

TOL = 0.01  # ~1 km

def dp(pts, tol):
    if len(pts) < 3: return pts
    keep = [False] * len(pts); keep[0] = keep[-1] = True
    stack = [(0, len(pts) - 1)]
    while stack:
        a, b = stack.pop()
        ax, ay = pts[a]; bx, by = pts[b]
        dx, dy = bx - ax, by - ay; n = (dx * dx + dy * dy) ** 0.5
        best, idx = 0.0, -1
        for i in range(a + 1, b):
            px, py = pts[i]
            d = abs(dy * (px - ax) - dx * (py - ay)) / n if n else ((px - ax) ** 2 + (py - ay) ** 2) ** 0.5
            if d > best: best, idx = d, i
        if best > tol:
            keep[idx] = True; stack += [(a, idx), (idx, b)]
    return [p for p, k in zip(pts, keep) if k]

def polys(geom):
    cs = geom["coordinates"]
    return [cs] if geom["type"] == "Polygon" else cs

def simplify(poly):
    out = []
    for i, ring in enumerate(poly):
        r = [[round(x, 4), round(y, 4)] for x, y in dp([tuple(p) for p in ring], TOL)]
        if len(r) >= 4: out.append(r)
        elif i == 0: return None
    return out or None

COUNTRY = {"belgique": "BEL", "luxembourg": "LUX", "suisse": "CHE", "monaco": "MCO", "andorre": "AND",
           "portugal": "PRT", "espagne": "ESP", "italie": "ITA", "pays-bas": "NLD"}

# Régions allemandes : Länder (codes ISO 3166-2) d'après les extraits Geofabrik
LAND = {"baden-wuerttemberg": "DE-BW", "bayern": "DE-BY", "berlin": "DE-BE", "brandenburg": "DE-BB", "bremen": "DE-HB",
        "hamburg": "DE-HH", "hessen": "DE-HE", "mecklenburg-vorpommern": "DE-MV", "niedersachsen": "DE-NI",
        "nordrhein-westfalen": "DE-NW", "rheinland-pfalz": "DE-RP", "saarland": "DE-SL", "sachsen": "DE-SN",
        "sachsen-anhalt": "DE-ST", "schleswig-holstein": "DE-SH", "thueringen": "DE-TH"}

def main(dep_path, ne_path, builtin_path, out_path, admin1_path=None):
    deps = {f["properties"]["code"]: f["geometry"] for f in json.load(open(dep_path))["features"]}
    ne = {f["properties"]["ADM0_A3"]: f["geometry"] for f in json.load(open(ne_path))["features"]}
    regions = json.load(open(builtin_path))["regions"]
    adm1 = {}
    if admin1_path:
        for f in json.load(open(admin1_path))["features"]:
            code = f["properties"].get("iso_3166_2")
            if code and code.startswith("DE-"): adm1[code] = f["geometry"]
    out = {}
    for r in regions:
        geoms = []
        if r["id"] in COUNTRY:
            geoms = [ne[COUNTRY[r["id"]]]]
        elif r["id"].startswith("de-"):
            geoms = [adm1[LAND[s.rsplit("/", 1)[1]]] for s in r["sources"]]
        else:
            for code in r["ban"]:
                geoms.append(deps[code])
        ps = []
        for g in geoms:
            for p in polys(g):
                s = simplify(p)
                if s: ps.append(s)
        if not ps: sys.exit("aucun contour pour " + r["id"])
        out[r["id"]] = ps
    json.dump({"version": 1, "regions": out}, open(out_path, "w"), separators=(",", ":"))

if __name__ == "__main__":
    main(*sys.argv[1:6])
