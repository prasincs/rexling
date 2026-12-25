#!/usr/bin/env python3
"""Generate Rexling's template glyphs from a local macOS Rex app bundle."""
import argparse
import base64
import ctypes
import hashlib
import json
import re
import subprocess
import xml.etree.ElementTree as ET
from pathlib import Path

from build_program_vectors import ROOT, compile_icon, tag


def extract_svg(data, rendition, decode):
    record = re.search(rb" GVS.{12}" + re.escape(rendition.encode()) + rb"\x00", data, re.S)
    if not record:
        raise ValueError(f"Missing vector rendition: {rendition}")
    start = record.end()
    stream = re.search(rb"bvx[2n-]", data[start:start + 1024])
    if not stream:
        raise ValueError(f"Missing compressed stream: {rendition}")
    start += stream.start()
    compressed = data[start:start + 2**20]
    buffer = ctypes.create_string_buffer(2**20)
    size = decode(buffer, len(buffer), compressed, len(compressed), None, 0x801)
    raw = buffer.raw[:size]
    start = raw.index(b"<svg")
    end = raw.rindex(b"</svg>") + len(b"</svg>")
    return ET.fromstring(raw[start:end])


def compile_glyph(svg):
    x, y, width, height = map(float, svg.attrib["viewBox"].split())
    scale = 24 / max(width, height)
    return [
        {"op": "translate", "x": (24 - width * scale) / 2, "y": (24 - height * scale) / 2},
        {"op": "scale", "x": scale, "y": scale},
        {"op": "translate", "x": -x, "y": -y},
        *compile_icon(svg, tile_origin=False),
    ]


def write_cua(svg, output):
    # This rendition embeds a single raster. Preserve its placement, crop, and alpha.
    image, = (node for node in svg.iter() if tag(node) == "image")
    x, y, width, height = (float(image.attrib[k]) for k in ("x", "y", "width", "height"))
    vx, vy, vw, vh = map(float, svg.attrib["viewBox"].split())
    uri = image.attrib["{http://www.w3.org/1999/xlink}href"]
    assert uri.startswith("data:image/png;base64,")
    output.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run([
        "magick", "-size", f"{round(vw)}x{round(vh)}", "xc:none",
        "(", "png:-", "-resize", f"{round(width)}x{round(height)}", ")",
        "-gravity", "NorthWest", "-geometry", f"{round(x - vx):+d}{round(y - vy):+d}",
        "-compose", "Over", "-composite", "-gravity", "Center", "-background", "none",
        "-extent", f"{round(max(vw, vh))}x{round(max(vw, vh))}", "-resize", "96x96",
        "-channel", "RGB", "-evaluate", "set", "100%", "+channel", f"PNG32:{output}",
    ], input=base64.b64decode(uri.split(",", 1)[1]), check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--app", type=Path, default=Path("/Applications/Rex.app"))
    app = parser.parse_args().app / "Contents"
    catalog = app / "Resources/SuperBlockIcons_SuperBlockIcons.bundle/Contents/Resources/Assets.car"
    entries = json.loads(subprocess.check_output(["assetutil", "--info", catalog]))
    data = catalog.read_bytes()
    decode = ctypes.CDLL("/usr/lib/libcompression.dylib").compression_decode_buffer
    decode.argtypes = [ctypes.c_void_p, ctypes.c_size_t, ctypes.c_void_p, ctypes.c_size_t, ctypes.c_void_p, ctypes.c_int]
    decode.restype = ctypes.c_size_t
    prefix = "block-glyph-"
    icons = {}
    for entry in entries:
        name = entry.get("Name", "")
        if entry.get("AssetType") != "Vector" or not name.startswith(prefix):
            continue
        key = name.removeprefix(prefix).replace("-", "_")
        svg = extract_svg(data, entry["RenditionName"], decode)
        if key == "cua":
            write_cua(svg, ROOT / "app/src/main/res/drawable-nodpi/ic_program_cua.png")
        else:
            icons[key] = compile_glyph(svg)
    version = subprocess.check_output([
        "plutil", "-extract", "CFBundleShortVersionString", "raw", app / "Info.plist"
    ], text=True).strip()
    output = ROOT / "app/src/main/assets/program_glyphs.json"
    output.write_text(json.dumps({
        "source": f"Rex {version} SuperBlockIcons block-glyph assets",
        "catalogSha256": hashlib.sha256(data).hexdigest(),
        "icons": dict(sorted(icons.items())),
    }, separators=(",", ":")) + "\n")
    print(f"Compiled {len(icons)} monochrome vectors and the CUA raster glyph.")


if __name__ == "__main__":
    main()
