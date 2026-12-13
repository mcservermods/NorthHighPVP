#!/usr/bin/env python3
"""Generates the PvpKits resource pack (textures + models) and zips it.
Needs Pillow:  pip install pillow
Run from the resourcepack/ folder:  python3 build_pack.py
"""
import json, math, random, zipfile, hashlib, os
from PIL import Image

PACK = "pack"
TEX = f"{PACK}/assets/pvpkits/textures/block"
MODELS = f"{PACK}/assets/pvpkits/models/block"
ITEMS = f"{PACK}/assets/minecraft/items"
os.makedirs(TEX, exist_ok=True); os.makedirs(MODELS, exist_ok=True); os.makedirs(ITEMS, exist_ok=True)

rng = random.Random(1234)
S = 16

def clamp(v): return max(0, min(255, int(v)))

# ---------------------------------------------------------------- textures
def tex_base():
    im = Image.new("RGBA", (S, S))
    px = im.load()
    for y in range(S):
        for x in range(S):
            n = rng.randint(-7, 7)
            px[x, y] = (clamp(22 + n), clamp(12 + n), clamp(40 + n * 1.5), 255)
    # glowing purple cracks (random walks)
    for _ in range(3):
        x, y = rng.randint(0, S - 1), rng.randint(0, S - 1)
        for _ in range(rng.randint(6, 12)):
            px[x % S, y % S] = (150, 60, 235, 255)
            for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                nx, ny = (x + dx) % S, (y + dy) % S
                r, g, b, a = px[nx, ny]
                px[nx, ny] = (clamp(r + 18), clamp(g + 4), clamp(b + 40), 255)
            x += rng.choice((-1, 0, 1)); y += rng.choice((-1, 0, 1))
    return im

def tex_frame():
    im = Image.new("RGBA", (S, S))
    px = im.load()
    for y in range(S):
        for x in range(S):
            n = rng.randint(-4, 4)
            c = (44 + n, 38 + n, 64 + n)
            edge = min(x, y, S - 1 - x, S - 1 - y)
            if edge == 0: c = (20, 16, 32)
            elif edge == 1: c = (78 + n, 62 + n, 112 + n)
            px[x, y] = (*[clamp(v) for v in c], 255)
    # plus-shaped glowing trim through the middle (works for bars in any direction)
    for i in range(S):
        for k in (7, 8):
            for (x, y) in ((i, k), (k, i)):
                edge = min(x, y, S - 1 - x, S - 1 - y)
                if edge >= 1:
                    px[x, y] = (170, 90, 255, 255) if k == 7 else (120, 55, 210, 255)
    return im

def tex_portal():
    im = Image.new("RGBA", (S, S))
    px = im.load()
    c = (S - 1) / 2
    for y in range(S):
        for x in range(S):
            dx, dy = x - c, y - c
            r = math.hypot(dx, dy) / (c * 1.2)
            a = math.atan2(dy, dx)
            swirl = 0.5 + 0.5 * math.sin(a * 3 + r * 7)
            t = max(0.0, 1.0 - r)
            glow = t ** 1.5
            col = (
                40 + 150 * swirl * t + 90 * glow,
                10 + 60 * swirl * t + 200 * glow,
                90 + 150 * swirl + 60 * glow,
            )
            px[x, y] = (clamp(col[0]), clamp(col[1]), clamp(col[2]), 255)
    for _ in range(7):  # tiny stars
        x, y = rng.randint(0, S - 1), rng.randint(0, S - 1)
        px[x, y] = (230, 220, 255, 255)
    # border so the panel reads as inset
    for i in range(S):
        for (x, y) in ((i, 0), (i, S - 1), (0, i), (S - 1, i)):
            px[x, y] = (24, 14, 50, 255)
    return im

def tex_crystal():
    im = Image.new("RGBA", (S, S))
    px = im.load()
    for y in range(S):
        for x in range(S):
            t = (x + y) / (2 * (S - 1))
            n = rng.randint(-6, 6)
            col = (255 * (1 - t) + 110 * t + n, 110 * (1 - t) + 235 * t + n, 255 + n * 0.3)
            px[x, y] = (clamp(col[0]), clamp(col[1]), clamp(col[2]), 255)
    for i in range(3, 12):                      # diagonal highlight streak
        px[i, 15 - i] = (255, 255, 255, 255)
        if i + 1 < S: px[i + 1, 15 - i] = (235, 245, 255, 255)
    for i in range(S):                          # darker rim
        for (x, y) in ((i, 0), (i, S - 1), (0, i), (S - 1, i)):
            r, g, b, a = px[x, y]
            px[x, y] = (clamp(r * 0.7), clamp(g * 0.7), clamp(b * 0.85), 255)
    return im

images = {"tp_base": tex_base(), "tp_frame": tex_frame(), "tp_portal": tex_portal(), "tp_crystal": tex_crystal()}
for name, im in images.items():
    im.save(f"{TEX}/{name}.png")
icon = images["tp_portal"].resize((64, 64), Image.NEAREST)
icon.save(f"{PACK}/pack.png")

# ---------------------------------------------------------------- models
def face(tex, uv, emit=False):
    d = {"uv": uv, "texture": "#" + tex}
    if emit: d["light_emission"] = 15
    return d

def box(frm, to, faces, rotation=None):
    e = {"from": frm, "to": to, "faces": faces}
    if rotation: e["rotation"] = rotation
    return e

elements = []
# main body
elements.append(box([0, 0, 0], [16, 16, 16],
                    {f: face("base", [0, 0, 16, 16]) for f in ("north", "south", "east", "west", "up", "down")}))

LO, HI = (-0.5, 2.0), (14.0, 16.5)
LONG_H, LONG_V, END = [0, 6.5, 16, 9.5], [6.5, 0, 9.5, 16], [6.5, 6.5, 9.5, 9.5]
for ya, yb in (LO, HI):                      # bars along X
    for za, zb in (LO, HI):
        elements.append(box([-0.5, ya, za], [16.5, yb, zb], {
            "north": face("frame", LONG_H), "south": face("frame", LONG_H),
            "up": face("frame", LONG_H), "down": face("frame", LONG_H),
            "east": face("frame", END), "west": face("frame", END)}))
for xa, xb in (LO, HI):                      # bars along Y
    for za, zb in (LO, HI):
        elements.append(box([xa, -0.5, za], [xb, 16.5, zb], {
            "north": face("frame", LONG_V), "south": face("frame", LONG_V),
            "east": face("frame", LONG_V), "west": face("frame", LONG_V),
            "up": face("frame", END), "down": face("frame", END)}))
for xa, xb in (LO, HI):                      # bars along Z
    for ya, yb in (LO, HI):
        elements.append(box([xa, ya, -0.5], [xb, yb, 16.5], {
            "east": face("frame", LONG_H), "west": face("frame", LONG_H),
            "up": face("frame", LONG_V), "down": face("frame", LONG_V),
            "north": face("frame", END), "south": face("frame", END)}))
# corner studs
SL, SH = (-0.9, 2.6), (13.4, 16.9)
for xa, xb in (SL, SH):
    for ya, yb in (SL, SH):
        for za, zb in (SL, SH):
            elements.append(box([xa, ya, za], [xb, yb, zb],
                                {f: face("frame", [4, 4, 12, 12]) for f in ("north", "south", "east", "west", "up", "down")}))
# glowing portal panel on every side
P = [("north", [4, 4, -0.3], [12, 12, 0]), ("south", [4, 4, 16], [12, 12, 16.3]),
     ("west", [-0.3, 4, 4], [0, 12, 12]), ("east", [16, 4, 4], [16.3, 12, 12]),
     ("down", [4, -0.3, 4], [12, 0, 12]), ("up", [4, 16, 4], [12, 16.3, 12])]
for side, frm, to in P:
    elements.append(box(frm, to, {side: face("portal", [0, 0, 16, 16], emit=True)}))

cube = {
    "parent": "minecraft:block/block",
    "ambientocclusion": False,
    "textures": {"base": "pvpkits:block/tp_base", "frame": "pvpkits:block/tp_frame",
                 "portal": "pvpkits:block/tp_portal", "particle": "pvpkits:block/tp_base"},
    "elements": elements,
}
json.dump(cube, open(f"{MODELS}/teleport_block.json", "w"), indent=2)

allf = lambda: {f: face("crystal", [0, 0, 16, 16], emit=True) for f in ("north", "south", "east", "west", "up", "down")}
crystal = {
    "parent": "minecraft:block/block",
    "ambientocclusion": False,
    "textures": {"crystal": "pvpkits:block/tp_crystal", "particle": "pvpkits:block/tp_crystal"},
    "elements": [
        box([6, 0.5, 6], [10, 15.5, 10], allf(), {"origin": [8, 8, 8], "axis": "y", "angle": 45}),
        box([6, 1.5, 6], [10, 14.5, 10], allf()),
        box([7, 15.5, 7], [9, 17.5, 9], allf(), {"origin": [8, 8, 8], "axis": "y", "angle": 45}),
        box([7, -1.5, 7], [9, 0.5, 9], allf(), {"origin": [8, 8, 8], "axis": "y", "angle": 45}),
    ],
}
json.dump(crystal, open(f"{MODELS}/teleport_crystal.json", "w"), indent=2)

def item_def(vanilla_model, custom):
    return {"model": {
        "type": "minecraft:range_dispatch", "property": "minecraft:custom_model_data", "index": 0,
        "entries": [{"threshold": 1, "model": {"type": "minecraft:model", "model": custom}}],
        "fallback": {"type": "minecraft:model", "model": vanilla_model}}}

json.dump(item_def("minecraft:block/crying_obsidian", "pvpkits:block/teleport_block"),
          open(f"{ITEMS}/crying_obsidian.json", "w"), indent=2)
json.dump(item_def("minecraft:item/amethyst_shard", "pvpkits:block/teleport_crystal"),
          open(f"{ITEMS}/amethyst_shard.json", "w"), indent=2)

json.dump({"pack": {"description": "PvpKits teleport block", "min_format": 69, "max_format": [97, 99]}},
          open(f"{PACK}/pack.mcmeta", "w"), indent=2)

# ---------------------------------------------------------------- zip (deterministic)
out = "PvpKitsPack.zip"
files = []
for root, _, names in os.walk(PACK):
    for n in names:
        full = os.path.join(root, n)
        files.append((os.path.relpath(full, PACK).replace(os.sep, "/"), full))
files.sort()
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
    for arc, full in files:
        info = zipfile.ZipInfo(arc, date_time=(2026, 1, 1, 0, 0, 0))
        info.compress_type = zipfile.ZIP_DEFLATED
        info.external_attr = 0o644 << 16
        z.writestr(info, open(full, "rb").read())
print(out, hashlib.sha1(open(out, "rb").read()).hexdigest())
