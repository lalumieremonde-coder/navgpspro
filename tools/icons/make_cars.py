#!/usr/bin/env python3
"""Génère les icônes vectorielles des véhicules (vue de dessus, avant vers le haut)."""
import os, sys
OUT = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), "../../app/src/main/res/drawable")

def vec(paths, w=64, h=128):
    body = "\n".join(
        f'    <path android:fillColor="{c}" android:fillAlpha="{a}" android:pathData="{d}"/>' if not st else
        f'    <path android:strokeColor="{c}" android:strokeAlpha="{a}" android:strokeWidth="{st}" android:fillColor="#00000000" android:pathData="{d}"/>'
        for d, c, a, st in paths)
    return f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="{w}dp" android:height="{h}dp" android:viewportWidth="{w}" android:viewportHeight="{h}">
{body}
</vector>
'''

def rr(x, y, w, h, r):
    return (f"M{x+r},{y} h{w-2*r} a{r},{r} 0 0 1 {r},{r} v{h-2*r} a{r},{r} 0 0 1 -{r},{r} "
            f"h-{w-2*r} a{r},{r} 0 0 1 -{r},-{r} v-{h-2*r} a{r},{r} 0 0 1 {r},-{r}z")

def P(d, c, a=1.0, st=None): return (d, c, a, st)

def car(body, roof, glass, x=12, w=40, top=10, h=108, r=11, hood=30, roof_len=34, stripe=None, rails=False, glow=None, van=False):
    cx = x + w / 2
    p = [P(rr(x - 3, top + 4, w + 6, h + 4, r + 3), "#000000", 0.35)]  # ombre portée
    if glow: p.append(P(rr(x - 4, top - 4, w + 8, h + 8, r + 4), glow, 0.55, 4))
    p.append(P(rr(x, top, w, h, r), body))
    # rétroviseurs
    my = top + hood + 4
    p += [P(f"M{x-5},{my} h6 v7 h-6z", body), P(f"M{x+w-1},{my} h6 v7 h-6z", body)]
    # phares et feux
    p += [P(f"M{x+4},{top+3} h9 v4 h-9z", "#FFF6C8"), P(f"M{x+w-13},{top+3} h9 v4 h-9z", "#FFF6C8"),
          P(f"M{x+4},{top+h-6} h10 v3 h-10z", "#FF3B3B"), P(f"M{x+w-14},{top+h-6} h10 v3 h-10z", "#FF3B3B")]
    # pare-brise
    ws = top + hood
    p.append(P(f"M{x+4},{ws+2} Q{cx},{ws-8} {x+w-4},{ws+2} L{x+w-7},{ws+16} Q{cx},{ws+11} {x+7},{ws+16}z", glass))
    # toit
    ry = ws + 17
    p.append(P(rr(x + 6, ry, w - 12, roof_len, 5), roof))
    if rails:
        p += [P(f"M{x+7},{ry+2} v{roof_len-4}", "#C9D3E6", 1, 1.6), P(f"M{x+w-7},{ry+2} v{roof_len-4}", "#C9D3E6", 1, 1.6)]
    # lunette arrière
    rw = ry + roof_len + 1
    if not van:
        p.append(P(f"M{x+7},{rw} Q{cx},{rw+4} {x+w-7},{rw} L{x+w-5},{rw+11} Q{cx},{rw+16} {x+5},{rw+11}z", glass))
    # vitres latérales
    p += [P(f"M{x+2.5},{ws+18} v{roof_len-2}", glass, 1, 2.2), P(f"M{x+w-2.5},{ws+18} v{roof_len-2}", glass, 1, 2.2)]
    if stripe:
        p += [P(f"M{cx-6},{top+1} h4 v{h-2} h-4z", stripe, 0.95), P(f"M{cx+2},{top+1} h4 v{h-2} h-4z", stripe, 0.95)]
    # reflet
    p.append(P(f"M{x+5},{top+8} Q{cx},{top+2} {x+w-5},{top+8}", "#FFFFFF", 0.35, 1.5))
    return vec(p)

icons = {
    "car_cyan_sedan": car("#1FB6FF", "#0F6FB8", "#0B1E3F"),
    "car_orange_sport": car("#FF8A1F", "#C25A00", "#14182B", x=14, w=36, hood=36, roof_len=28, r=13, stripe="#1B1B1B"),
    "car_white_suv": car("#EEF3FB", "#C8D2E4", "#1A2740", x=9, w=46, top=8, h=112, r=9, hood=26, roof_len=44, rails=True),
    "car_neon_ev": car("#0E1B3A", "#132A5C", "#22D3EE", glow="#22D3EE"),
    "car_dark_van": car("#3A4A6B", "#566A93", "#0B1630", x=10, w=44, top=6, h=116, r=8, hood=18, roof_len=72, van=True, rails=True),
    "car_red_coupe": car("#E11D48", "#9F1239", "#1A0F1A", x=13, w=38, hood=34, roof_len=30, r=12),
}
# Flèche de navigation (chevron lumineux)
icons["car_arrow"] = vec([
    P("M32,14 L54,104 L32,88 L10,104z", "#000000", 0.35),
    P("M32,8 L54,98 L32,82 L10,98z", "#22D3EE", 0.35, 6),
    P("M32,8 L54,98 L32,82 L10,98z", "#2E9BFF"),
    P("M32,8 L32,82 L10,98z", "#67E8F9"),
    P("M32,8 L54,98 L32,82 L10,98z", "#FFFFFF", 0.9, 2.5),
])
os.makedirs(OUT, exist_ok=True)
for k, v in icons.items():
    open(os.path.join(OUT, k + ".xml"), "w").write(v)
print("icônes :", ", ".join(icons))
