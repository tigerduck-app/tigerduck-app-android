#!/usr/bin/env python3
"""Builds the launcher icons the iPhone app ships as one finished picture each (tigerduck-app#1383).

The iPhone app draws them from its Icon Composer documents: a flat one is the picture in
swift/AppIcons/Flat.xcassets, and the few in glass are rendered here with Icon Composer's ictool
(Xcode 26 or later). Each becomes an adaptive icon with

- the picture as its background, on the 72 dp a launcher's mask shows, its edge colors carried out
  to the whole 108 dp layer, and nothing in front of it;
- the monochrome layer for themed icons, which the launcher tints: what stands out in the picture.

One WebP each, at the largest density, which the others scale down: 65 icons at five densities would
add megabytes. The icons built from layers are build_launcher_icons.py's.

It writes the picture icons' mipmaps, and with --code prints their AppIcon entries and manifest
aliases, for a new icon to be pasted from.

    python3 tools/app-icons/build_picture_icons.py <tigerduck-app>/swift/AppIcons [--previews FILE] [--code]

Needs Pillow and NumPy. Run it after the iPhone app's icons change, and commit what it writes.
"""

from __future__ import annotations

import argparse
import io
import re
import subprocess
import tempfile
from pathlib import Path

import numpy as np
from build_launcher_icons import CANVAS_PT, LAYER, RES, carried_out, image, masked, premultiply, themed
from PIL import Image

# In the order Settings offers them, as the iPhone's AppIcon.
ICONS = """
TigerDuckFlat TigerDuckNight TigerDuckMint TigerDuckSakura WhiteTiger Cow Panda Shark Astronaut
PenguinEmperor PenguinRockhopper PenguinBlue PenguinGentoo PenguinScarf PenguinPink PenguinWhite
SkyTone SkyMono SkySnow SkyPatch SkyScarf SkyPeek SkySnowday
CrayonDuck Pencil Watercolor WatercolorDuck BallPen Chalk Ink Knit StainedGlass Mosaic LowPoly Clay
Linocut Blueprint Neon Pixel Handheld Blocky
SolidFaceYellow SolidFaceBlack SolidFaceBlue SolidFaceWhite SolidFaceRed SolidFaceGreen
SideBlack SideOrange SideGreen
GeoBauhaus GeoPeek GeoEgg GeoPaw GeoFoot GeoTiles GeoSquare
LetterTD LetterTiger LetterLower LetterCrayon LetterWatercolor
GlassPaw GlassFace GlassNight
""".split()
SIZE = 432  # 108 dp at xxxhdpi
# How an icon is themed where its lightness does not tell ([monochrome]): by its white art, over a
# gradient with no one color to stand out from, or by what differs from its color, lighter or darker.
THEMED_BY = {"LetterLower": "white", "GlassPaw": "white", "GlassFace": "white", "SkyPeek": "contrast"}
# How much larger a glass icon is drawn, so its bright rim falls outside the mask.
GLASS_SCALE = 1.06

ADAPTIVE = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@mipmap/ic_launcher_{key}_background" />
    <foreground android:drawable="@android:color/transparent" />
    <monochrome android:drawable="@mipmap/ic_launcher_{key}_monochrome" />
</adaptive-icon>
"""

ALIAS = """        <activity-alias
            android:name="org.ntust.app.tigerduck.icon.{name}"
            android:enabled="false"
            android:exported="true"
            android:icon="@mipmap/ic_launcher_{key}"
            android:roundIcon="@mipmap/ic_launcher_{key}"
            android:targetActivity="org.ntust.app.tigerduck.MainActivityHost">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity-alias>"""


def key(name: str) -> str:
    return re.sub(r"(?<=[a-z])(?=[A-Z])", "_", name).lower()


def ictool() -> str:
    developer = subprocess.run(["xcode-select", "-p"], capture_output=True, text=True, check=True).stdout.strip()
    return str(Path(developer).parent / "Applications/Icon Composer.app/Contents/Executables/ictool")


def glass(document: Path) -> Image.Image:
    """The document as the iPhone shows it, cut inside its rounded edge."""
    with tempfile.TemporaryDirectory() as folder:
        out = Path(folder) / "icon.png"
        size = ["--platform", "iOS", "--width", str(CANVAS_PT), "--height", str(CANVAS_PT), "--scale", "1"]
        subprocess.run(
            [ictool(), str(document), "--export-image", "--output-file", str(out), "--rendition", "Default", *size],
            check=True,
            stdout=subprocess.DEVNULL,
        )
        drawn = Image.open(out).convert("RGBA")
    side = round(CANVAS_PT * GLASS_SCALE)
    cut = (side - CANVAS_PT) // 2
    return drawn.resize((side, side), Image.LANCZOS).crop((cut, cut, cut + CANVAS_PT, cut + CANVAS_PT))


def picture(name: str, icons: Path) -> np.ndarray:
    flat = icons / "Flat.xcassets" / f"{name}.appiconset" / f"{name}.png"
    drawn = Image.open(flat).convert("RGBA") if flat.exists() else glass(icons / f"{name}.icon")
    art = premultiply(np.asarray(drawn).astype(np.float64) / 255)
    if not flat.exists():
        art = carried_out(art)  # the glass icon's rounded corners
    margin = (LAYER - CANVAS_PT) // 2
    return np.pad(art, ((margin, margin), (margin, margin), (0, 0)), mode="edge")


def dominant(art: np.ndarray) -> np.ndarray:
    """The color most of the icon has, which its features stand out from."""
    margin = (LAYER - CANVAS_PT) // 2
    colors = art[margin:-margin:4, margin:-margin:4, :3].reshape(-1, 3)
    bins = np.round(colors * 12).astype(int)
    found, which, counts = np.unique(bins, axis=0, return_inverse=True, return_counts=True)
    return colors[which.ravel() == counts.argmax()].mean(axis=0)


def monochrome(art: np.ndarray, by: str | None) -> np.ndarray:
    """What stands out from the icon's own color, the strongest of it opaque; on a light icon only
    what is darker, as the iPhone's tinted icon shows it."""
    weights = np.array([0.2126, 0.7152, 0.0722])
    base = dominant(art)
    light, luminance = base @ weights, art[..., :3] @ weights
    if by == "white":
        ink = np.clip((art[..., 2] - 0.62) / 0.2, 0, 1)
    elif light > 0.72 and by != "contrast":
        ink = np.clip((light - 0.08 - luminance) / max(light - 0.2, 0.1), 0, 1)
    else:
        ink = np.clip(np.linalg.norm(art[..., :3] - base, axis=-1) - 0.12, 0, 1)
    strongest = np.percentile(ink[ink > 0.05], 90) if (ink > 0.05).any() else 1
    out = np.zeros_like(art)
    out[..., 3] = np.clip(ink / strongest, 0, 1)
    return out


def write_webp(result: Image.Image, path: Path) -> None:
    """Whichever is smaller: exact, which flat art packs well, or lossy at a quality no eye tells."""
    path.parent.mkdir(parents=True, exist_ok=True)
    packed = []
    for options in ({"lossless": True}, {"quality": 90}):
        out = io.BytesIO()
        result.save(out, "WEBP", method=6, **options)
        packed.append(out.getvalue())
    path.write_bytes(min(packed, key=len))


def sheet(tiles: list[Image.Image], columns: int) -> Image.Image:
    side = tiles[0].width + 16
    out = Image.new("RGBA", (columns * side, -(-len(tiles) // columns) * side), (0x80, 0x80, 0x80, 255))
    for i, tile in enumerate(tiles):
        out.alpha_composite(tile, (i % columns * side + 8, i // columns * side + 8))
    return out


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("icons", type=Path, help="the iPhone app's swift/AppIcons folder")
    parser.add_argument("--previews", type=Path, help="also write a sheet of every icon, plain and themed, here")
    parser.add_argument("--only", nargs="*", default=ICONS, help="these icons alone, by name")
    parser.add_argument("--code", action="store_true", help="print the AppIcon entries and the manifest's aliases")
    args = parser.parse_args()
    tiles = []
    for name in args.only:
        art = picture(name, args.icons)
        mono = monochrome(art, THEMED_BY.get(name))
        write_webp(image(art, SIZE).convert("RGB"), RES / "mipmap-xxxhdpi" / f"ic_launcher_{key(name)}_background.webp")
        write_webp(image(mono, SIZE), RES / "mipmap-xxxhdpi" / f"ic_launcher_{key(name)}_monochrome.webp")
        (RES / "mipmap-anydpi-v26" / f"ic_launcher_{key(name)}.xml").write_text(ADAPTIVE.format(key=key(name)), encoding="utf-8")
        tiles += [masked(art, "circle", 96), themed(mono, (0xD8, 0xE2, 0xFF), (0x00, 0x2F, 0x6C), 96)]
    if args.previews:
        sheet(tiles, 14).convert("RGB").save(args.previews)
    if args.code:
        for name in args.only:
            constant = key(name).upper()
            print(f'    {constant}("{name}", R.string.app_icon_name_{key(name)}, R.mipmap.ic_launcher_{key(name)}),')
        for name in args.only:
            print(ALIAS.format(name=name, key=key(name)))


if __name__ == "__main__":
    main()
