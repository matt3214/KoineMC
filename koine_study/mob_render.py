"""Small 3D renders of mobs from their skins, for the picture cards.

Minecraft's entity models live in Java code, not in the jar, so the few we
draw are written out here as boxes in Minecraft model space: texture offset,
box corner and size, pivot and x rotation, exactly as the game defines them
(y points down, a mob faces -z). Each box face is cut from the skin with the
game's own UV layout, posed, viewed from the front-left and above, and
drawn back to front.
"""
import io
import math

# (u, v, x, y, z, w, h, d, pivot (px, py, pz), x rotation, grow)
PI2 = math.pi / 2


def _quad(texoffs, origin, size, pivot=(0, 0, 0), xrot=0.0, grow=0.0, layer=0,
          parent=None):
    """One box. parent=(pivot, xrot) poses it inside a parent part."""
    return dict(uv=texoffs, origin=origin, size=size, pivot=pivot, xrot=xrot,
                grow=grow, layer=layer, parent=parent)


def _legs(uv, size, ys, xs, zs, origin=(-2, 0, -2), layer=0, grow=0.0):
    return [_quad(uv, origin, size, (x, ys, z), 0, grow, layer) for x in xs for z in zs]


MODELS = {
    "pig": [
        _quad((0, 0), (-4, -4, -8), (8, 8, 8), (0, 12, -6)),
        _quad((16, 16), (-2, 0, -9), (4, 3, 1), (0, 12, -6)),
        _quad((28, 8), (-5, -10, -7), (10, 16, 8), (0, 11, 2), PI2),
        *_legs((0, 16), (4, 6, 4), 18, (-3, 3), (7, -5)),
    ],
    "cow": [
        _quad((0, 0), (-4, -4, -6), (8, 8, 6), (0, 4, -8)),
        _quad((22, 0), (-5, -5, -4), (1, 3, 1), (0, 4, -8)),
        _quad((22, 0), (4, -5, -4), (1, 3, 1), (0, 4, -8)),
        _quad((18, 4), (-6, -10, -7), (12, 18, 10), (0, 5, 2), PI2),
        *_legs((0, 16), (4, 12, 4), 12, (-4, 4), (7, -6)),
    ],
    "sheep": [
        _quad((0, 0), (-3, -4, -6), (6, 6, 8), (0, 6, -8)),
        _quad((28, 8), (-4, -10, -7), (8, 16, 6), (0, 5, 2), PI2),
        *_legs((0, 16), (4, 12, 4), 12, (-3, 3), (7, -5)),
        # wool coat, drawn from the second texture
        _quad((0, 0), (-3, -4, -4), (6, 6, 6), (0, 6, -8), 0, 0.6, 1),
        _quad((28, 8), (-4, -10, -7), (8, 16, 6), (0, 5, 2), PI2, 1.75, 1),
        *_legs((0, 16), (4, 6, 4), 12, (-3, 3), (7, -5), layer=1, grow=0.5),
    ],
    "chicken": [
        _quad((0, 0), (-2, -6, -2), (4, 6, 3), (0, 15, -4)),
        _quad((14, 0), (-2, -4, -4), (4, 2, 2), (0, 15, -4)),
        _quad((14, 4), (-1, -2, -3), (2, 2, 2), (0, 15, -4)),
        _quad((0, 9), (-3, -4, -3), (6, 8, 6), (0, 16, 0), PI2),
        _quad((26, 0), (-1, 0, -3), (3, 5, 3), (-2, 19, 1)),
        _quad((26, 0), (-1, 0, -3), (3, 5, 3), (1, 19, 1)),
        _quad((24, 13), (0, 0, -3), (1, 4, 6), (-4, 13, 0)),
        _quad((24, 13), (-1, 0, -3), (1, 4, 6), (4, 13, 0)),
    ],
    "wolf": [
        _quad((0, 0), (-2, -3, -2), (6, 6, 4), (-1, 13.5, -7)),
        _quad((16, 14), (-2, -5, 0), (2, 2, 1), (-1, 13.5, -7)),
        _quad((16, 14), (2, -5, 0), (2, 2, 1), (-1, 13.5, -7)),
        _quad((0, 10), (-0.5, -0.001, -5), (3, 3, 4), (-1, 13.5, -7)),
        _quad((18, 14), (-3, -2, -3), (6, 9, 6), (0, 14, 2), PI2),
        _quad((21, 0), (-3, -3, -3), (8, 6, 7), (-1, 14, -3), PI2),
        *_legs((0, 18), (2, 8, 2), 16, (-2.5, 0.5), (7, -4), origin=(0, 0, -1)),
        _quad((9, 18), (0, 0, -1), (2, 8, 2), (-1, 12, 8), math.pi / 5),
    ],
}

NECK = (0, 4, -12)
NECK_ROT = math.radians(30)
EQUINE = [
    _quad((0, 32), (-5, -8, -17), (10, 10, 22), (0, 11, 5)),
    _quad((0, 35), (-2, -11, -3), (4, 12, 7), NECK, NECK_ROT),
    _quad((0, 13), (-3, -11, -2), (6, 5, 7), NECK, NECK_ROT),
    _quad((0, 25), (-2, -11, -7), (4, 5, 5), NECK, NECK_ROT),
    _quad((56, 36), (-1, -11, 5.01), (2, 16, 2), NECK, NECK_ROT),
    _quad((42, 36), (-1.5, 0, 0), (3, 14, 4), (0, 6, 7), NECK_ROT),
    _quad((48, 21), (-3, -1.01, -1), (4, 11, 4), (4, 14, 7)),
    _quad((48, 21), (-1, -1.01, -1), (4, 11, 4), (-4, 14, 7)),
    _quad((48, 21), (-3, -1.01, -1), (4, 11, 4), (4, 14, -10)),
    _quad((48, 21), (-1, -1.01, -1), (4, 11, 4), (-4, 14, -10)),
]
MODELS["horse"] = EQUINE + [
    _quad((19, 16), (0.55, -13, 4), (2, 3, 1), NECK, NECK_ROT),
    _quad((19, 16), (-2.55, -13, 4), (2, 3, 1), NECK, NECK_ROT),
]
MODELS["donkey"] = EQUINE + [
    _quad((0, 12), (0.25, -17, 4), (2, 7, 1), NECK, NECK_ROT),
    _quad((0, 12), (-2.25, -17, 4), (2, 7, 1), NECK, NECK_ROT),
]
MODELS["fox"] = [
    _quad((1, 5), (-3, -2, -5), (8, 6, 6), (-1, 16.5, -3)),
    _quad((8, 1), (-3, -4, -4), (2, 2, 1), (-1, 16.5, -3)),
    _quad((15, 1), (3, -4, -4), (2, 2, 1), (-1, 16.5, -3)),
    _quad((6, 18), (-1, 2.01, -8), (4, 2, 3), (-1, 16.5, -3)),
    _quad((24, 15), (-3, 3.999, -3.5), (6, 11, 6), (0, 16, -6), PI2),
    _quad((13, 24), (2, 0.5, -1), (2, 6, 2), (-5, 17.5, 7)),
    _quad((4, 24), (2, 0.5, -1), (2, 6, 2), (-1, 17.5, 7)),
    _quad((13, 24), (2, 0.5, -1), (2, 6, 2), (-5, 17.5, 0)),
    _quad((4, 24), (2, 0.5, -1), (2, 6, 2), (-1, 17.5, 0)),
    _quad((30, 0), (2, 0, -1), (4, 9, 5), (-4, 15, -1), -0.0524,
          parent=((0, 16, -6), PI2)),
]

def _humanoid(arm, leg, arm_rot=0.0):
    aw, lw = arm, leg
    return [
        _quad((0, 0), (-4, -8, -4), (8, 8, 8)),
        _quad((16, 16), (-4, 0, -2), (8, 12, 4)),
        _quad((40, 16), (-aw + 1, -2, -aw / 2), (aw, 12, aw), (-5, 2, 0), arm_rot),
        _quad((40, 16), (-1, -2, -aw / 2), (aw, 12, aw), (5, 2, 0), arm_rot),
        _quad((0, 16), (-lw / 2, 0, -lw / 2), (lw, 12, lw), (-1.9, 12, 0)),
        _quad((0, 16), (-lw / 2, 0, -lw / 2), (lw, 12, lw), (1.9, 12, 0)),
    ]


MODELS["zombie"] = _humanoid(4, 4, -PI2)    # arms held out in front
MODELS["skeleton"] = _humanoid(2, 2)

YAW = math.radians(35)     # turn the mob so its face and left side show
PITCH = math.radians(28)   # look down on it


def _faces(box, tw, th):
    """The six faces of a box as (3D corners, uv corners), Minecraft's UV layout."""
    u, v = box["uv"]
    x0, y0, z0 = box["origin"]
    w, h, d = box["size"]
    g = box["grow"]
    x1, y1, z1 = x0 + w + g, y0 + h + g, z0 + d + g
    x0, y0, z0 = x0 - g, y0 - g, z0 - g
    V = [(x0, y0, z0), (x1, y0, z0), (x1, y1, z0), (x0, y1, z0),
         (x0, y0, z1), (x1, y0, z1), (x1, y1, z1), (x0, y1, z1)]
    f, gg, hh, i = u, u + d, u + d + w, u + d + w + w
    j, k = u + d + w + d, u + d + w + d + w
    l, m, n = v, v + d, v + d + h
    polys = [([5, 4, 0, 1], (gg, l, hh, m)),   # top (y0 is up in model space)
             ([2, 3, 7, 6], (hh, m, i, l)),    # bottom
             ([0, 4, 7, 3], (f, m, gg, n)),    # -x side
             ([1, 0, 3, 2], (gg, m, hh, n)),   # front (-z)
             ([5, 1, 2, 6], (hh, m, j, n)),    # +x side
             ([4, 5, 6, 7], (j, m, k, n))]     # back
    out = []
    for idx, (u1, v1, u2, v2) in polys:
        uvs = [(u2, v1), (u1, v1), (u1, v2), (u2, v2)]
        out.append(([V[q] for q in idx], uvs))
    return out


def _rot_move(p, pivot, a):
    x, y, z = p
    y, z = y * math.cos(a) - z * math.sin(a), y * math.sin(a) + z * math.cos(a)
    px, py, pz = pivot
    return x + px, y + py, z + pz


def _pose(p, box):
    p = _rot_move(p, box["pivot"], box["xrot"])
    if box["parent"]:
        p = _rot_move(p, *box["parent"])
    return p


def _view(p):
    x, y, z = p
    x, y = -x, -y  # model space -> world (y up); the game mirrors x the same way
    # yaw about y, then pitch about x; the camera looks along +z
    x, z = x * math.cos(YAW) + z * math.sin(YAW), -x * math.sin(YAW) + z * math.cos(YAW)
    y, z = y * math.cos(PITCH) + z * math.sin(PITCH), -y * math.sin(PITCH) + z * math.cos(PITCH)
    return x, y, z


def render_mob(name, skins, size=160):
    """PNG bytes of a 3D mob. skins: list of raw PNG bytes (base, then layers)."""
    from PIL import Image, ImageDraw

    textures = [Image.open(io.BytesIO(s)).convert("RGBA") for s in skins]
    faces = []
    for box in MODELS[name]:
        if box["layer"] >= len(textures):
            continue
        tex = textures[box["layer"]]
        for corners, uvs in _faces(box, *tex.size):
            pts = [_view(_pose(c, box)) for c in corners]
            # no back-face culling: like the game, see-through texels show the
            # far side of a box (chicken legs are drawn on their back faces)
            depth = sum(p[2] for p in pts) / 4
            faces.append((depth, box["layer"], pts, uvs, tex))
    if not faces:
        raise ValueError(f"nothing to draw for {name}")
    xs = [p[0] for f in faces for p in f[2]]
    ys = [p[1] for f in faces for p in f[2]]
    big = size * 4
    span = max(max(xs) - min(xs), max(ys) - min(ys))
    scale = big * 0.9 / span
    ox = big / 2 - scale * (max(xs) + min(xs)) / 2
    oy = big / 2 + scale * (max(ys) + min(ys)) / 2
    canvas = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    # far faces first; a coat layer goes over the body at the same depth
    for depth, layer, pts, uvs, tex in sorted(faces, key=lambda f: (-f[0], f[1])):
        scr = [(ox + scale * p[0], oy - scale * p[1]) for p in pts]
        (u0, v0), (u1, v1), (u2, v2) = uvs[:3]
        (X0, Y0), (X1, Y1), (X2, Y2) = scr[:3]
        # affine screen -> texture through three corner pairs
        det = (X1 - X0) * (Y2 - Y0) - (X2 - X0) * (Y1 - Y0)
        if abs(det) < 1e-6:
            continue
        def solve(t0, t1, t2):
            a = ((t1 - t0) * (Y2 - Y0) - (t2 - t0) * (Y1 - Y0)) / det
            b = ((t2 - t0) * (X1 - X0) - (t1 - t0) * (X2 - X0)) / det
            return a, b, t0 - a * X0 - b * Y0
        coeffs = (*solve(u0, u1, u2), *solve(v0, v1, v2))
        layer_img = tex.transform(canvas.size, Image.AFFINE, coeffs, Image.NEAREST,
                                  fillcolor=(0, 0, 0, 0))
        mask = Image.new("L", canvas.size, 0)
        ImageDraw.Draw(mask).polygon(scr, fill=255)
        alpha = Image.composite(layer_img, Image.new("RGBA", canvas.size, (0, 0, 0, 0)), mask)
        canvas.alpha_composite(alpha)
    img = canvas.resize((size, size), Image.LANCZOS)
    out = io.BytesIO()
    img.save(out, format="PNG")
    return out.getvalue()


# Skin files for each model, newest name first; extra layers follow with "+".
SKINS = {
    "pig": ["entity/pig/temperate_pig", "entity/pig/pig"],
    "cow": ["entity/cow/temperate_cow", "entity/cow/cow"],
    "sheep": ["entity/sheep/sheep+entity/sheep/sheep_wool",
              "entity/sheep/sheep+entity/sheep/sheep_fur"],
    "chicken": ["entity/chicken/temperate_chicken", "entity/chicken"],
    "wolf": ["entity/wolf/wolf"],
    "horse": ["entity/horse/horse_chestnut"],
    "donkey": ["entity/horse/donkey"],
    "fox": ["entity/fox/fox"],
    "zombie": ["entity/zombie/zombie"],
    "skeleton": ["entity/skeleton/skeleton"],
}


def model_for(candidates):
    """Which 3D model (if any) a word's texture candidates point at."""
    paths = [c.partition("@")[0] for c in candidates]
    for path in paths:  # exact names first: entity/horse/donkey is a donkey
        for name, options in SKINS.items():
            if path in (f"item/{name}_spawn_egg", f"entity/{name}",
                        *(o.split("+")[0] for o in options)):
                return name
    for path in paths:
        for name in SKINS:
            if path.startswith(f"entity/{name}/"):
                return name
    return None
