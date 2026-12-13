#!/usr/bin/env python3
"""
Construit l'index de recherche hors ligne (search.db, SQLite FTS4) d'une région.

Sources :
  - OpenStreetMap (.osm.pbf) : villes/villages, rues, adresses (addr:*), points d'intérêt
  - Base Adresse Nationale (optionnel, France) : fichiers adresses-XX.csv.gz
    https://adresse.data.gouv.fr/data/ban/adresses/latest/csv/

Usage :
  python3 build_search_index.py region.osm.pbf search.db [--ban adresses-75.csv.gz ...]

Dépendance : pip install osmium
"""
import argparse, csv, gzip, io, math, os, re, sqlite3, sys, unicodedata
from collections import defaultdict

import osmium


def normalize(s: str) -> str:
    """Doit correspondre à SearchRepository.normalize() côté application."""
    s = s.lower()
    s = unicodedata.normalize("NFD", s)
    s = "".join(c for c in s if unicodedata.category(c) != "Mn")
    s = s.replace("œ", "oe").replace("æ", "ae")
    return re.sub(r"[^a-z0-9]+", " ", s).strip()


# Catégories de POI (codes partagés avec PoiCategory côté application)
def poi_category(tags):
    a = tags.get("amenity"); t = tags.get("tourism"); h = tags.get("historic")
    s = tags.get("shop"); l = tags.get("leisure"); r = tags.get("railway"); hw = tags.get("highway")
    if a in ("restaurant", "fast_food", "food_court", "biergarten"): return "restaurant", a
    if a in ("cafe", "bar", "pub", "ice_cream"): return "cafe", a
    if t in ("museum", "gallery") or a == "arts_centre": return "museum", t or a
    if h or t in ("attraction", "viewpoint", "artwork", "theme_park", "zoo") or a == "place_of_worship": return "monument", h or t or a
    if a == "fuel": return "fuel", a
    if a == "charging_station": return "charging", a
    if a == "parking": return "parking", a
    if t in ("hotel", "motel", "guest_house", "hostel", "camp_site", "chalet", "apartment"): return "hotel", t
    if a in ("hospital", "clinic", "pharmacy", "doctors", "dentist"): return "health", a
    if l in ("park", "garden", "nature_reserve") : return "park", l
    if r in ("station", "halt") or a in ("bus_station", "ferry_terminal"): return "transport", r or a
    if s: return "shop", s
    if a in ("townhall", "library", "theatre", "cinema", "post_office", "police", "school", "university", "marketplace"): return "other", a
    return None


LABELS = {
    "restaurant": "Restaurant", "fast_food": "Restauration rapide", "cafe": "Café", "bar": "Bar", "pub": "Pub",
    "museum": "Musée", "gallery": "Galerie", "castle": "Château", "monument": "Monument", "memorial": "Mémorial",
    "place_of_worship": "Lieu de culte", "viewpoint": "Point de vue", "attraction": "Attraction", "fuel": "Station-service",
    "charging_station": "Borne de recharge", "parking": "Parking", "hotel": "Hôtel", "camp_site": "Camping",
    "hospital": "Hôpital", "pharmacy": "Pharmacie", "park": "Parc", "garden": "Jardin", "station": "Gare",
    "townhall": "Mairie", "library": "Bibliothèque", "theatre": "Théâtre", "cinema": "Cinéma", "supermarket": "Supermarché",
    "bakery": "Boulangerie", "post_office": "Bureau de poste", "zoo": "Zoo", "archaeological_site": "Site archéologique",
}

PLACE_KINDS = {"city", "town", "village", "hamlet", "suburb", "quarter", "neighbourhood", "locality", "isolated_dwelling"}


class Grid:
    """Index spatial simple pour retrouver la localité la plus proche."""
    def __init__(self, cell=0.05):
        self.cell = cell; self.g = defaultdict(list)
    def add(self, lat, lon, item):
        self.g[(int(lat / self.cell), int(lon / self.cell))].append((lat, lon, item))
    def nearest(self, lat, lon, rings=3):
        ci, cj = int(lat / self.cell), int(lon / self.cell); best = None; bd = 1e18
        for di in range(-rings, rings + 1):
            for dj in range(-rings, rings + 1):
                for (a, b, it) in self.g.get((ci + di, cj + dj), ()):
                    d = (a - lat) ** 2 + ((b - lon) * math.cos(math.radians(lat))) ** 2
                    w = d / (it[1] ** 2)  # pondération par importance (ville > village)
                    if w < bd: bd, best = w, it
        return best[0] if best else ""


class Handler(osmium.SimpleHandler):
    def __init__(self):
        super().__init__()
        self.places, self.pois, self.addrs = [], [], []
        self.streets = defaultdict(list)  # nom -> [(lat, lon)]

    def _common(self, tags, lat, lon):
        name = tags.get("name:fr") or tags.get("name")
        place = tags.get("place")
        if name and place in PLACE_KINDS:
            pc = tags.get("addr:postcode") or tags.get("postal_code") or ""
            self.places.append((name, place, pc, lat, lon))
            return
        hn = tags.get("addr:housenumber"); st = tags.get("addr:street")
        if hn and st:
            self.addrs.append((f"{hn} {st}", tags.get("addr:city", ""), tags.get("addr:postcode", ""), lat, lon))
        if name:
            c = poi_category(tags)
            if c:
                self.pois.append((name, c[0], LABELS.get(c[1], ""), lat, lon))

    def node(self, n):
        if not n.tags or not n.location.valid(): return
        self._common(n.tags, n.location.lat, n.location.lon)

    def way(self, w):
        tags = w.tags
        hw = tags.get("highway"); name = tags.get("name")
        try:
            nodes = [nd for nd in w.nodes if nd.location.valid()]
        except Exception:
            return
        if not nodes: return
        mid = nodes[len(nodes) // 2]
        if hw and name and hw not in ("bus_stop", "platform", "proposed", "construction"):
            self.streets[name].append((mid.lat, mid.lon))
        elif tags.get("building") or tags.get("amenity") or tags.get("tourism") or tags.get("leisure") or tags.get("historic") or tags.get("shop"):
            lat = sum(n.lat for n in nodes) / len(nodes); lon = sum(n.lon for n in nodes) / len(nodes)
            self._common(tags, lat, lon)


def read_ban(paths):
    """Adresses BAN : numero, rep, nom_voie, code_postal, nom_commune, lon, lat."""
    for p in paths:
        op = gzip.open if p.endswith(".gz") else open
        with op(p, "rt", encoding="utf-8") as f:
            for row in csv.DictReader(f, delimiter=";"):
                try:
                    lat = float(row["lat"]); lon = float(row["lon"])
                except (KeyError, ValueError):
                    continue
                num = (row.get("numero") or "") + (row.get("rep") or "")
                yield num, row.get("nom_voie", ""), row.get("code_postal", ""), row.get("nom_commune", ""), lat, lon


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("pbf"); ap.add_argument("out"); ap.add_argument("--ban", nargs="*", default=[])
    a = ap.parse_args()
    if os.path.exists(a.out): os.remove(a.out)

    h = Handler()
    print("Lecture OSM…", file=sys.stderr)
    h.apply_file(a.pbf, locations=True, idx="flex_mem")

    weight = {"city": 6, "town": 4, "suburb": 2.5, "village": 2, "quarter": 1.5}
    grid = Grid()
    for name, kind, pc, lat, lon in h.places:
        grid.add(lat, lon, (name, weight.get(kind, 1)))

    db = sqlite3.connect(a.out)
    db.executescript("""
        PRAGMA journal_mode=OFF; PRAGMA synchronous=OFF;
        CREATE TABLE places(id INTEGER PRIMARY KEY, name TEXT NOT NULL, detail TEXT, kind TEXT NOT NULL,
                            category TEXT, lat REAL NOT NULL, lon REAL NOT NULL);
        CREATE VIRTUAL TABLE places_fts USING fts4(search, tokenize=simple);
        CREATE TABLE android_metadata(locale TEXT); INSERT INTO android_metadata VALUES('fr_FR');
    """)
    rows = []

    def add(name, detail, kind, cat, lat, lon, extra=""):
        rows.append((name, detail, kind, cat, lat, lon, normalize(f"{name} {detail} {extra}")))

    for name, kind, pc, lat, lon in h.places:
        add(name, " ".join(x for x in (pc, {"city": "Ville", "town": "Ville", "village": "Village"}.get(kind, "")) if x),
            "city", None, lat, lon)

    # Rues OSM (regroupées par nom + localité)
    seen = set()
    for name, pts in h.streets.items():
        groups = defaultdict(list)
        for lat, lon in pts:
            groups[grid.nearest(lat, lon)].append((lat, lon))
        for city, gp in groups.items():
            lat = sum(p[0] for p in gp) / len(gp); lon = sum(p[1] for p in gp) / len(gp)
            add(name, city, "street", None, lat, lon)
            seen.add((normalize(name), normalize(city)))

    n_ban = 0
    if a.ban:
        print("Lecture BAN…", file=sys.stderr)
        streets_ban = defaultdict(list)
        for num, voie, cp, commune, lat, lon in read_ban(a.ban):
            if num:
                add(f"{num} {voie}", f"{cp} {commune}".strip(), "address", None, lat, lon); n_ban += 1
            streets_ban[(voie, cp, commune)].append((lat, lon))
        for (voie, cp, commune), pts in streets_ban.items():
            if (normalize(voie), normalize(commune)) in seen: continue
            lat = sum(p[0] for p in pts) / len(pts); lon = sum(p[1] for p in pts) / len(pts)
            add(voie, f"{cp} {commune}".strip(), "street", None, lat, lon)
    else:
        for label, city, pc, lat, lon in h.addrs:
            add(label, f"{pc} {city or grid.nearest(lat, lon)}".strip(), "address", None, lat, lon)

    for name, cat, label, lat, lon in h.pois:
        city = grid.nearest(lat, lon)
        add(name, city, "poi", cat, lat, lon, extra=label)

    db.executemany("INSERT INTO places(name, detail, kind, category, lat, lon) VALUES (?,?,?,?,?,?)", [r[:6] for r in rows])
    db.execute("INSERT INTO places_fts(docid, search) SELECT id, '' FROM places")
    db.executemany("UPDATE places_fts SET search=? WHERE docid=?", [(r[6], i + 1) for i, r in enumerate(rows)])
    db.executescript("""
        CREATE INDEX idx_cat ON places(category, lat, lon);
        INSERT INTO places_fts(places_fts) VALUES('optimize');
        VACUUM;
    """)
    db.close()
    print(f"OK : {len(h.places)} localités, {len(h.streets)} noms de rues, {n_ban or len(h.addrs)} adresses, {len(h.pois)} POI -> {a.out}", file=sys.stderr)


if __name__ == "__main__":
    main()
