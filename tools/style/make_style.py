#!/usr/bin/env python3
"""Génère app/src/main/assets/style/navgps-dark.json (schéma OpenMapTiles produit par Planetiler).
La source vectorielle s'appelle "omt" ; l'application la duplique pour chaque région installée."""
import json, os, sys

C = dict(
    bg="#0B1631", land="#0D1A38", water="#071D3D", water_line="#0E3366", wood="#0E2A33", grass="#10293A",
    park="#0F2C35", residential="#101E40", industrial="#121C3A", building="#17284F", building_top="#1E3463",
    minor="#1E3159", minor_case="#0A1430", secondary="#2A4677", primary="#3A5F9C", trunk="#4C79C2",
    motorway="#FF9F43", motorway_case="#7A3E0D", path="#2C4A73", rail="#33415F",
    label="#D4E1FF", label_dim="#8FA6D6", halo="#081127", water_label="#4C86C9", boundary="#3C5A8F",
    aeroway="#22355E", city="#FFFFFF", city_halo="#0E2F66", building_hi="#2A4C8A", housenumber="#6E86B8",
    poi=["#FF9F43", "#C084FC", "#38BDF8", "#F87171", "#34D399", "#F472B6", "#A3E635", "#94A3B8"],
)
# Thème clair (par défaut dans l'application) : python3 make_style*.py <sortie> light
if len(sys.argv) > 2 and sys.argv[2] == "light":
    C = dict(
        bg="#E9EEF4", land="#F2F4F7", water="#9FCBF2", water_line="#7DB4E6", wood="#CBE5C4", grass="#DCEFD2",
        park="#C3E5BB", residential="#ECEEF3", industrial="#E7E3EF", building="#DADDE5", building_top="#C4C9D4",
        minor="#FFFFFF", minor_case="#C3CAD6", secondary="#FFF1B8", primary="#FFDF8A", trunk="#FFC46B",
        motorway="#F59A3C", motorway_case="#C46A1A", path="#8E9AAD", rail="#9AA3B2",
        label="#1F2937", label_dim="#4B5563", halo="#FFFFFF", water_label="#1D5FA8", boundary="#9C7BD6",
        aeroway="#D3D8E2", city="#111827", city_halo="#FFFFFF", building_hi="#B7BECC", housenumber="#6B7280",
        poi=["#C2410C", "#7E22CE", "#0369A1", "#DC2626", "#15803D", "#BE185D", "#4D7C0F", "#64748B"],
    )

F_REG = ["NotoSans-Regular"]; F_BOLD = ["NotoSans-Bold"]; F_IT = ["NotoSans-Italic"]
NAME = ["coalesce", ["get", "name:fr"], ["get", "name:latin"], ["get", "name"]]
S = "omt"

def width(stops):
    return ["interpolate", ["exponential", 1.5], ["zoom"], *sum(([z, w] for z, w in stops), [])]

layers = [
    {"id": "background", "type": "background", "paint": {"background-color": C["bg"]}},
    {"id": "landuse-residential", "type": "fill", "source": S, "source-layer": "landuse",
     "filter": ["in", ["get", "class"], ["literal", ["residential", "suburb", "neighbourhood"]]],
     "paint": {"fill-color": C["residential"], "fill-opacity": ["interpolate", ["linear"], ["zoom"], 10, 0.6, 15, 1]}},
    {"id": "landuse-industrial", "type": "fill", "source": S, "source-layer": "landuse",
     "filter": ["in", ["get", "class"], ["literal", ["industrial", "commercial", "retail", "railway"]]],
     "paint": {"fill-color": C["industrial"]}},
    {"id": "landcover-wood", "type": "fill", "source": S, "source-layer": "landcover",
     "filter": ["in", ["get", "class"], ["literal", ["wood", "forest"]]], "paint": {"fill-color": C["wood"], "fill-opacity": 0.9}},
    {"id": "landcover-grass", "type": "fill", "source": S, "source-layer": "landcover",
     "filter": ["in", ["get", "class"], ["literal", ["grass", "farmland", "wetland", "scrub"]]], "paint": {"fill-color": C["grass"], "fill-opacity": 0.6}},
    {"id": "park", "type": "fill", "source": S, "source-layer": "park", "paint": {"fill-color": C["park"], "fill-opacity": 0.85}},
    {"id": "water", "type": "fill", "source": S, "source-layer": "water", "paint": {"fill-color": C["water"]}},
    {"id": "water-edge", "type": "line", "source": S, "source-layer": "water", "minzoom": 10,
     "paint": {"line-color": C["water_line"], "line-width": 1.2, "line-blur": 1.5}},
    {"id": "waterway", "type": "line", "source": S, "source-layer": "waterway",
     "paint": {"line-color": C["water_line"], "line-width": width([(8, 0.5), (14, 2), (18, 6)])}},
    {"id": "aeroway", "type": "line", "source": S, "source-layer": "aeroway", "minzoom": 11,
     "filter": ["in", ["get", "class"], ["literal", ["runway", "taxiway"]]],
     "paint": {"line-color": C["aeroway"], "line-width": width([(11, 2), (17, 40)])}},
    {"id": "boundary", "type": "line", "source": S, "source-layer": "boundary",
     "filter": ["<=", ["get", "admin_level"], 6],
     "paint": {"line-color": C["boundary"], "line-dasharray": [3, 2], "line-width": width([(4, 0.6), (12, 1.6)])}},
]

ROADS = [
    # id, classes, minzoom, color, casing, stops
    ("path", ["path", "track"], 14, C["path"], None, [(14, 0.8), (18, 3)]),
    ("service", ["service"], 14, C["minor"], C["minor_case"], [(14, 1), (18, 10)]),
    ("minor", ["minor"], 12, C["minor"], C["minor_case"], [(12, 0.6), (14, 2.5), (18, 18)]),
    ("tertiary", ["tertiary"], 10, C["secondary"], C["minor_case"], [(10, 0.6), (14, 3.5), (18, 22)]),
    ("secondary", ["secondary"], 8, C["secondary"], C["minor_case"], [(8, 0.6), (14, 4.5), (18, 26)]),
    ("primary", ["primary"], 7, C["primary"], C["minor_case"], [(7, 0.7), (14, 5.5), (18, 30)]),
    ("trunk", ["trunk"], 5, C["trunk"], C["minor_case"], [(5, 0.7), (14, 6), (18, 32)]),
    ("motorway", ["motorway"], 4, C["motorway"], C["motorway_case"], [(4, 0.8), (14, 6.5), (18, 34)]),
]
# Tunnels en transparence, puis casings, puis routes
for rid, classes, mz, color, case, stops in ROADS:
    if case:
        layers.append({"id": f"road-{rid}-case", "type": "line", "source": S, "source-layer": "transportation", "minzoom": max(mz, 11),
                       "filter": ["all", ["in", ["get", "class"], ["literal", classes]], ["!=", ["get", "brunnel"], "tunnel"]],
                       "layout": {"line-cap": "round", "line-join": "round"},
                       "paint": {"line-color": case, "line-width": width([(z, w * 1.6 + 1) for z, w in stops])}})
for rid, classes, mz, color, case, stops in ROADS:
    paint = {"line-color": color, "line-width": width(stops)}
    if rid == "path":
        paint["line-dasharray"] = [1.5, 1.2]
    if rid == "motorway":
        # Lueur orangée sous les autoroutes
        layers.append({"id": "road-motorway-glow", "type": "line", "source": S, "source-layer": "transportation", "minzoom": mz,
                       "filter": ["==", ["get", "class"], "motorway"],
                       "paint": {"line-color": C["motorway"], "line-opacity": 0.25, "line-blur": 6,
                                 "line-width": width([(z, w * 3) for z, w in stops])}})
    layers.append({"id": f"road-{rid}", "type": "line", "source": S, "source-layer": "transportation", "minzoom": mz,
                   "filter": ["all", ["in", ["get", "class"], ["literal", classes]]],
                   "layout": {"line-cap": "round", "line-join": "round"},
                   "paint": {**paint, "line-opacity": ["case", ["==", ["get", "brunnel"], "tunnel"], 0.45, 1]}})
layers.append({"id": "railway", "type": "line", "source": S, "source-layer": "transportation", "minzoom": 11,
               "filter": ["==", ["get", "class"], "rail"],
               "paint": {"line-color": C["rail"], "line-width": width([(11, 0.8), (18, 3)]), "line-dasharray": [3, 3]}})

# Bâtiments : 2D à zoom moyen, extrusion 3D au‑delà (couche commutée par l'application)
layers.append({"id": "building-flat", "type": "fill", "source": S, "source-layer": "building", "minzoom": 13, "maxzoom": 15.5,
               "paint": {"fill-color": C["building"], "fill-outline-color": C["building_top"]}})
layers.append({"id": "building-3d", "type": "fill-extrusion", "source": S, "source-layer": "building", "minzoom": 15,
               "paint": {"fill-extrusion-color": ["interpolate", ["linear"], ["coalesce", ["get", "render_height"], 8],
                                                  0, C["building"], 40, C["building_top"], 120, C["building_hi"]],
                         "fill-extrusion-height": ["interpolate", ["linear"], ["zoom"], 15, 0, 15.6, ["coalesce", ["get", "render_height"], 8]],
                         "fill-extrusion-base": ["coalesce", ["get", "render_min_height"], 0],
                         "fill-extrusion-opacity": 0.88}})

# --- Étiquettes (l'application insère l'itinéraire sous "label-first") ---
layers.append({"id": "label-first", "type": "background", "paint": {"background-opacity": 0}})
layers += [
    {"id": "water-name", "type": "symbol", "source": S, "source-layer": "water_name",
     "layout": {"text-field": NAME, "text-font": F_IT, "text-size": 12},
     "paint": {"text-color": C["water_label"], "text-halo-color": C["halo"], "text-halo-width": 1.2}},
    {"id": "road-name", "type": "symbol", "source": S, "source-layer": "transportation_name", "minzoom": 13,
     "filter": ["!=", ["get", "class"], "motorway"],
     "layout": {"text-field": NAME, "text-font": F_REG, "symbol-placement": "line", "text-size": ["interpolate", ["linear"], ["zoom"], 13, 10, 18, 14],
                "text-max-angle": 30, "symbol-spacing": 350},
     "paint": {"text-color": C["label_dim"], "text-halo-color": C["halo"], "text-halo-width": 1.5}},
    {"id": "road-shield", "type": "symbol", "source": S, "source-layer": "transportation_name", "minzoom": 7,
     "filter": ["all", ["has", "ref"], ["in", ["get", "class"], ["literal", ["motorway", "trunk", "primary"]]]],
     "layout": {"text-field": ["get", "ref"], "text-font": F_BOLD, "text-size": 11, "symbol-placement": "line", "symbol-spacing": 500,
                "text-rotation-alignment": "viewport"},
     "paint": {"text-color": "#FFFFFF", "text-halo-color": "#B45A12", "text-halo-width": 2.5}},
    {"id": "housenumber", "type": "symbol", "source": S, "source-layer": "housenumber", "minzoom": 17,
     "layout": {"text-field": ["get", "housenumber"], "text-font": F_REG, "text-size": 10},
     "paint": {"text-color": C["housenumber"], "text-halo-color": C["halo"], "text-halo-width": 1}},
]
POI_COLORS = ["match", ["get", "class"],
              ["restaurant", "fast_food", "cafe", "bar", "pub", "ice_cream", "bakery"], C["poi"][0],
              ["museum", "art_gallery", "theatre", "cinema", "attraction", "castle", "monument", "memorial", "place_of_worship"], C["poi"][1],
              ["fuel", "parking", "car", "charging_station"], C["poi"][2],
              ["hospital", "pharmacy", "doctors", "dentist"], C["poi"][3],
              ["park", "garden", "campsite", "playground"], C["poi"][4],
              ["lodging", "hotel"], C["poi"][5],
              ["railway", "bus", "airport", "ferry_terminal"], C["poi"][6],
              C["poi"][7]]
layers += [
    {"id": "poi-dot", "type": "circle", "source": S, "source-layer": "poi", "minzoom": 15,
     "filter": ["<=", ["coalesce", ["get", "rank"], 99], 30],
     "paint": {"circle-color": POI_COLORS, "circle-radius": ["interpolate", ["linear"], ["zoom"], 15, 3, 18, 6],
               "circle-stroke-color": C["halo"], "circle-stroke-width": 1.5}},
    {"id": "poi-label", "type": "symbol", "source": S, "source-layer": "poi", "minzoom": 15,
     "filter": ["<=", ["coalesce", ["get", "rank"], 99], 30],
     "layout": {"text-field": NAME, "text-font": F_REG, "text-size": 11, "text-offset": [0, 0.9], "text-anchor": "top",
                "text-max-width": 8, "text-optional": True},
     "paint": {"text-color": POI_COLORS, "text-halo-color": C["halo"], "text-halo-width": 1.3}},
    {"id": "place-minor", "type": "symbol", "source": S, "source-layer": "place",
     "filter": ["in", ["get", "class"], ["literal", ["suburb", "quarter", "neighbourhood", "hamlet", "village"]]],
     "layout": {"text-field": NAME, "text-font": F_REG, "text-size": ["interpolate", ["linear"], ["zoom"], 10, 10, 15, 14],
                "text-transform": "uppercase", "text-letter-spacing": 0.08, "text-max-width": 8},
     "paint": {"text-color": C["label_dim"], "text-halo-color": C["halo"], "text-halo-width": 1.5}},
    {"id": "place-town", "type": "symbol", "source": S, "source-layer": "place",
     "filter": ["==", ["get", "class"], "town"],
     "layout": {"text-field": NAME, "text-font": F_BOLD, "text-size": ["interpolate", ["linear"], ["zoom"], 8, 11, 14, 17]},
     "paint": {"text-color": C["label"], "text-halo-color": C["halo"], "text-halo-width": 1.6}},
    {"id": "place-city", "type": "symbol", "source": S, "source-layer": "place",
     "filter": ["==", ["get", "class"], "city"],
     "layout": {"text-field": NAME, "text-font": F_BOLD, "text-size": ["interpolate", ["linear"], ["zoom"], 5, 12, 12, 22]},
     "paint": {"text-color": C["city"], "text-halo-color": C["city_halo"], "text-halo-width": 2}},
]

style = {
    "version": 8, "name": "NavGPS Nuit",
    "glyphs": "asset://fonts/{fontstack}/{range}.pbf",
    "sources": {},  # ajoutées par l'application : "omt" (ou omt-<région>) en pmtiles://file://…
    "layers": layers,
}
out = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), "../../app/src/main/assets/style/navgps-dark.json")
os.makedirs(os.path.dirname(out), exist_ok=True)
json.dump(style, open(out, "w"), ensure_ascii=False, indent=1)
print("style écrit :", out, len(layers), "couches")
