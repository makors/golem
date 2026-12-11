# Draws the agent skins: blocky 64x64 pixel art scaled up 8x, with each agent's real logo (logos/*.svg)
# on the chest and back at full resolution. The mod draws skins of any size (UVs are proportional).
# Run: uv run --with pillow server/skins/make_skins.py   (needs ImageMagick for the SVGs)
import subprocess, tempfile
from pathlib import Path
from PIL import Image

OUT = Path(__file__).parent

# Rectangles of each face of each part in the 64x64 layout: (x, y, w, h)
HEAD = dict(top=(8, 0, 8, 8), bottom=(16, 0, 8, 8), right=(0, 8, 8, 8), front=(8, 8, 8, 8), left=(16, 8, 8, 8), back=(24, 8, 8, 8))
HAT = {k: (x + 32, y, w, h) for k, (x, y, w, h) in HEAD.items()}
BODY = dict(top=(20, 16, 8, 4), bottom=(28, 16, 8, 4), right=(16, 20, 4, 12), front=(20, 20, 8, 12), left=(28, 20, 4, 12), back=(32, 20, 8, 12))
RARM = dict(top=(44, 16, 4, 4), bottom=(48, 16, 4, 4), right=(40, 20, 4, 12), front=(44, 20, 4, 12), left=(48, 20, 4, 12), back=(52, 20, 4, 12))
LARM = dict(top=(36, 48, 4, 4), bottom=(40, 48, 4, 4), right=(32, 52, 4, 12), front=(36, 52, 4, 12), left=(40, 52, 4, 12), back=(44, 52, 4, 12))
RLEG = dict(top=(4, 16, 4, 4), bottom=(8, 16, 4, 4), right=(0, 20, 4, 12), front=(4, 20, 4, 12), left=(8, 20, 4, 12), back=(12, 20, 4, 12))
LLEG = dict(top=(20, 48, 4, 4), bottom=(24, 48, 4, 4), right=(16, 52, 4, 12), front=(20, 52, 4, 12), left=(24, 52, 4, 12), back=(28, 52, 4, 12))


def hexc(s):
    s = s.lstrip('#')
    return tuple(int(s[i:i + 2], 16) for i in (0, 2, 4)) + (255,)


class Skin:
    def __init__(self):
        self.im = Image.new('RGBA', (64, 64), (0, 0, 0, 0))

    def fill(self, part, color, faces=None, rows=None):
        """Fill faces of a part; rows=(from, to) limits to rows of the side faces (from the top)."""
        for k, (x, y, w, h) in part.items():
            if faces and k not in faces:
                continue
            r0, r1 = (0, h) if rows is None or k in ('top', 'bottom') else rows
            if rows is not None and k == 'top' and rows[0] > 0: continue
            if rows is not None and k == 'bottom' and rows[1] < h: continue
            for yy in range(y + r0, y + min(r1, h)):
                for xx in range(x, x + w):
                    self.im.putpixel((xx, yy), hexc(color))

    def px(self, part, face, pattern, colors, ox=0, oy=0):
        """Draw a text pattern onto a face; each char maps to a color, '.' is skipped."""
        x, y, _, _ = part[face]
        for j, line in enumerate(pattern.strip('\n').split('\n')):
            for i, ch in enumerate(line):
                if ch != '.':
                    self.im.putpixel((x + ox + i, y + oy + j), hexc(colors[ch]))


def person(s, skin, hair, top, sleeve, pants, shoes, eyes='3a2a1e'):
    for p in (HEAD,):
        s.fill(p, skin)
    s.fill(HEAD, hair, faces=('top', 'back'))
    s.fill(HEAD, hair, faces=('right', 'left', 'front'), rows=(0, 2))
    s.px(HEAD, 'right', 'hhhhh\nhhhh\nhhh', {'h': hair}, 3, 2)
    s.px(HEAD, 'left', 'hhhhh\n.hhhh\n..hhh', {'h': hair}, 0, 2)
    s.px(HEAD, 'front', 'h......h', {'h': hair}, 0, 2)
    s.px(HEAD, 'front', '.we..ew.\n........\n...mm...', {'w': 'ffffff', 'e': eyes, 'm': 'a0645a'}, 0, 4)
    s.fill(BODY, top)
    for arm in (RARM, LARM):
        s.fill(arm, sleeve, rows=(0, 9))
        s.fill(arm, skin, rows=(9, 12))
    for leg in (RLEG, LLEG):
        s.fill(leg, pants, rows=(0, 10))
        s.fill(leg, shoes, rows=(10, 12))



S = 8  # 64x64 layout -> 512x512


GRID = {'claude': 16, 'codex': 16, 'opencode': 10, 'devin': 12}
PALETTE = {'opencode': ['ffffff', '5a5858', '131010']}


def logo(name, size, color=None):
    """The agent's SVG logo pixelated to a grid x grid block pattern, shown at size x size."""
    with tempfile.NamedTemporaryFile(suffix='.png') as f:
        subprocess.run(['magick', '-background', 'none', '-density', '1200', str(OUT / 'logos' / f'{name}.svg'),
                        '-trim', '-resize', '512x512', '-gravity', 'center', '-extent', '512x512', f.name],
                       check=True, capture_output=True)
        im = Image.open(f.name).convert('RGBA')
    grid = GRID[name]
    small = im.resize((grid, grid), Image.BOX)
    px = small.load()
    for y in range(grid):
        for x in range(grid):
            r, g, b, a = px[x, y]
            if a < 90:
                px[x, y] = (0, 0, 0, 0)
            else:  # undo the premultiplied fade at the edges, keep the logo's own colors
                k = 255 / a if a else 1
                px[x, y] = hexc(color) if color else (min(255, int(r * k)) if a < 255 else r, min(255, int(g * k)) if a < 255 else g, min(255, int(b * k)) if a < 255 else b, 255)
            if name in PALETTE and px[x, y][3]:  # snap to the logo's own flat colors
                px[x, y] = min((hexc(c) for c in PALETTE[name]), key=lambda c: sum((c[i] - px[x, y][i]) ** 2 for i in range(3)))
    return small.resize((size, size), Image.NEAREST)


def chest(big, part, face, im, dy=0):
    """Center a logo on a face of the scaled skin."""
    x, y, w, h = part[face]
    cx, cy = (x * S + w * S // 2), (y * S + h * S // 2) + dy
    big.alpha_composite(im, (cx - im.width // 2, cy - im.height // 2))


AGENTS = {
    #           skin      hair      top       sleeve    pants     shoes     cuff      logo color
    'claude':   ('e8b894', '5a3a26', 'f5f0e6', 'f5f0e6', '3d3d3a', '6b4a33', 'd97757', 'd97757'),
    'codex':    ('c99a78', '1e1e1e', '141414', '141414', '4a4a4a', 'f2f2f2', None, 'f2f2f2'),
    'opencode': ('f0c8a0', '2b2b2b', '131010', '262a31', '262a31', '0f1115', None, None),
    'devin':    ('d6a884', 'b5793e', '1b2a4a', '1b2a4a', '2e3440', 'f4f7fb', '3fc1c9', 'f4f7fb'),
}


def make(name):
    skin, hair, top, sleeve, pants, shoes, cuff, color = AGENTS[name]
    s = Skin()
    person(s, skin, hair, top, sleeve, pants, shoes)
    if cuff:
        for arm in (RARM, LARM):
            s.fill(arm, cuff, rows=(8, 9))
        s.fill(BODY, cuff, faces=('front', 'back', 'right', 'left'), rows=(11, 12))
    big = s.im.resize((64 * S, 64 * S), Image.NEAREST)
    mark = logo(name, 6 * S, color)
    chest(big, BODY, 'front', mark, dy=-S)
    chest(big, BODY, 'back', mark, dy=-S)
    return big


def preview(skins):
    """Front view of each skin side by side, for the README."""
    sc, gap = 2, 4 * S
    W, H = 16 * S, 32 * S
    sheet = Image.new('RGBA', (len(skins) * (W + gap) * sc // 1, (H + 2 * S) * sc), (0, 0, 0, 0))
    for n, im in enumerate(skins):
        ox = n * (W + gap) + gap // 2
        def put(rect, dx, dy):
            x, y, w, h = (v * S for v in rect)
            part = im.crop((x, y, x + w, y + h)).resize((w * sc, h * sc), Image.NEAREST)
            sheet.alpha_composite(part, ((ox + dx * S) * sc, (dy + 1) * S * sc))
        put(HEAD['front'], 4, 0); put(HAT['front'], 4, 0)
        put(BODY['front'], 4, 8); put(RARM['front'], 0, 8); put(LARM['front'], 12, 8)
        put(RLEG['front'], 4, 20); put(LLEG['front'], 8, 20)
    return sheet.resize((sheet.width // 2, sheet.height // 2), Image.LANCZOS)


if __name__ == '__main__':
    made = {name: make(name) for name in AGENTS}
    for name, im in made.items():
        im.save(OUT / f'{name}.png')
    preview(list(made.values())).save(OUT.parent.parent / 'docs' / 'skins.png')
    print('wrote', ', '.join(made))
