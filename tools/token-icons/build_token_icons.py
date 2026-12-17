#!/usr/bin/env python3
"""
Builds the token icons bundled with the wallet.

Sources (clone both next to each other and pass the paths):
  - https://github.com/nautls/nautilus-wallet   (src/mappers/assetIconMap.ts, public/icons/assets)
  - https://github.com/spectrum-finance/token-logos   (logos/ergo/<tokenId>.svg)

Every icon is rendered to a 96x96 PNG with a reduced palette, named <tokenId>.png, and written to
  android/src/main/assets/tokenicons/
  ios/resources/tokenicons/
Nautilus icons win when both sources have one for a token.

Needs rsvg-convert (librsvg) and Pillow.

  python3 tools/token-icons/build_token_icons.py /path/to/nautilus-wallet /path/to/token-logos
"""
import io
import os
import re
import shutil
import subprocess
import sys

from PIL import Image

SIZE = 96
COLORS = 64
REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT_DIRS = [
    os.path.join(REPO, "android", "src", "main", "assets", "tokenicons"),
    os.path.join(REPO, "ios", "resources", "tokenicons"),
]
TOKEN_ID = re.compile(r"^[0-9a-f]{64}$")


def collect(nautilus, spectrum):
    icons = {}
    spectrum_dir = os.path.join(spectrum, "logos", "ergo")
    for name in sorted(os.listdir(spectrum_dir)):
        token_id, ext = os.path.splitext(name)
        if TOKEN_ID.match(token_id) and ext.lower() in (".svg", ".png"):
            icons[token_id] = os.path.join(spectrum_dir, name)
    mapping = open(os.path.join(nautilus, "src", "mappers", "assetIconMap.ts")).read()
    assets = os.path.join(nautilus, "public", "icons", "assets")
    # the map does not always match the file names in case
    files = {name.lower(): name for name in os.listdir(assets)}
    for token_id, name in re.findall(r'\["([0-9a-f]{64})",\s*"([^"]+)"\]', mapping):
        if name.lower() in files:
            icons[token_id] = os.path.join(assets, files[name.lower()])
    return icons


def load(path):
    if path.lower().endswith(".svg"):
        png = subprocess.run(
            ["rsvg-convert", "-w", str(SIZE * 2), "-h", str(SIZE * 2), "--keep-aspect-ratio", path],
            check=True, capture_output=True,
        ).stdout
        return Image.open(io.BytesIO(png)).convert("RGBA")
    return Image.open(path).convert("RGBA")


def render(path):
    image = load(path)
    image.thumbnail((SIZE, SIZE), Image.LANCZOS)
    canvas = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    canvas.paste(image, ((SIZE - image.width) // 2, (SIZE - image.height) // 2), image)
    if canvas.getchannel("A").getextrema()[1] < 20:
        raise ValueError("renders empty")
    # reduced palette keeps the files at a few kB
    small = canvas.quantize(colors=COLORS, method=Image.Quantize.FASTOCTREE, dither=Image.Dither.NONE)
    out = io.BytesIO()
    small.save(out, format="PNG", optimize=True)
    return out.getvalue()


def main():
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    icons = collect(sys.argv[1], sys.argv[2])
    for out_dir in OUT_DIRS:
        shutil.rmtree(out_dir, ignore_errors=True)
        os.makedirs(out_dir)
    total = 0
    failed = []
    for token_id, path in sorted(icons.items()):
        try:
            data = render(path)
        except Exception as error:  # an icon that can't be read is left out
            failed.append((token_id, os.path.basename(path), str(error)[:80]))
            continue
        total += len(data)
        for out_dir in OUT_DIRS:
            with open(os.path.join(out_dir, token_id + ".png"), "wb") as file:
                file.write(data)
    written = len(icons) - len(failed)
    print(f"{written} icons, {total / 1024:.0f} kB in total, {total / max(written, 1) / 1024:.1f} kB on average")
    for entry in failed:
        print("skipped", *entry)


if __name__ == "__main__":
    main()
