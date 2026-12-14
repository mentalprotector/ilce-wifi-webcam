"""Synthetic assay, not Sony image quality. Requires Pillow and command-line Inkscape."""
from pathlib import Path
from PIL import Image, ImageFilter
import argparse
import io
import itertools
import json
import statistics
import subprocess
import sys
import tempfile
root = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(root / "profiler"))
from optics import chart_values


def target():
    html = (root / "profiler/target.html").read_text()
    with tempfile.TemporaryDirectory() as tmp:
        svg = Path(tmp) / "chart.svg"
        svg.write_text('<svg xmlns="http://www.w3.org/2000/svg" ' +
                       html.split("<svg ")[1].split("</svg>")[0] + "</svg>")
        png = svg.with_suffix(".png")
        subprocess.run(["inkscape", str(svg), "--export-type=png",
                        "--export-filename=" + str(png), "--export-width=1400"],
                       check=True, capture_output=True)
        return Image.open(png).convert("L")


def experiment():
    chart = target()
    total = valid = 0
    errors, widths = [], {}
    for distortion, fraction, blur, quality, offset in itertools.product(
            (1, 8/9, 1.125), (.4, .5, .58, .65, .72, .8), (.45, 1.0, 1.8),
            (40, 80), ((0, 0), (12, -9), (-14, 17))):
        height = round(768 * fraction / .8)
        resized = chart.resize((round(height * distortion), height), Image.Resampling.LANCZOS)
        im = Image.new("L", (1024, 768), 255)
        im.paste(resized, ((1024-resized.width)//2+offset[0], (768-resized.height)//2+offset[1]))
        buf = io.BytesIO()
        im.filter(ImageFilter.GaussianBlur(blur)).save(buf, "JPEG", quality=quality)
        result = chart_values(Image.open(io.BytesIO(buf.getvalue())))
        total += 1
        if result:
            valid += 1
            errors.append(abs(result["square_width_over_height"] - distortion))
            widths.setdefault(blur, []).append(result["edge_10_to_90_pixels"])
    medians = [statistics.median(widths[k]) for k in sorted(widths)]
    result = {"synthetic": True, "cases": total, "detected": valid,
              "max_abs_aspect_error": round(max(errors), 5),
              "median_abs_aspect_error": round(statistics.median(errors), 5),
              "blur_radius_px": sorted(widths), "median_10_to_90_width_px": [round(x, 3) for x in medians]}
    print(json.dumps(result, indent=2))
    assert valid >= total * .95 and max(errors) < .02
    assert medians[0] < medians[1] < medians[2]
    assert chart_values(Image.new("L", (1024, 768), 32)) is None


if __name__ == "__main__":
    experiment()
