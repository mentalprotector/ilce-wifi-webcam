#!/usr/bin/env python3
"""Illustrative JPEG budget trade-offs, deterministic synthetic scenes. Not a Sony encoder.
Requires NumPy and Pillow. No image output or personal data.
"""
import io
import json
import math
from pathlib import Path
import sys
import numpy as np
from PIL import Image, ImageFilter

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "profiler"))
from wire import jpeg_header


def fixtures():
    h, w = 768, 1024
    y, x = np.indices((h, w), dtype=float)
    rng = np.random.default_rng(20261214)
    base = 125 + 26 * np.sin(y/36) + 32 * np.cos(x/103+y/54) + 15 * np.cos(y/137)
    rgb = np.stack((base + 28 * np.sin(x / 88), base - 18 * np.sin(y/60),
                    base + 26 * np.cos(x/18 + y/72)), axis=2)
    # Tilted boundaries and independent spatial frequencies for texture stress.
    mark = (x > 145+y*.15) & (x < 350+y*.15) & (y > 95) & (y < 680)
    rgb[mark] *= .32
    waves = np.where(x > 510, 22 * np.sin(.00091*x*x + .45*y) + 12*np.cos(x/4-y/5), 0)
    rgb += waves[...,None]
    shades = np.clip(rgb,0,255).astype("uint8")
    clean = Image.fromarray(shades).filter(ImageFilter.GaussianBlur(.8))
    ref = np.asarray(clean,dtype=float)
    return {
        "clean_texture": (clean, ref),
        "noise_sigma_8": (Image.fromarray(np.clip(ref + rng.normal(0,8,ref.shape),0,255).astype("uint8")), ref),
        "noise_sigma_18": (Image.fromarray(np.clip(ref + rng.normal(0,18,ref.shape),0,255).astype("uint8")), ref),
    }


def psnr(a,b):
    noise = np.mean((a-b)**2)
    return round(10*math.log10(255**2/noise),3)


def experiment():
    report={"description":"Synthetic encoder controls only, not hardware results.", "scenes":{}}
    for name,(input_image, clean_ref) in fixtures().items():
        source=np.asarray(input_image,dtype=float)
        results={}
        # Enumerate; don't assume that optimized JPEG size is monotonic.
        for quality in range(1,97):
            buffer=io.BytesIO()
            input_image.save(buffer,format="JPEG",quality=quality,subsampling=2,optimize=False)
            dat=buffer.getvalue()
            for cap in (40,44,48,52,56,64):
                if len(dat)<=cap*1024:
                    results[cap]=(quality,dat)
        records=[]
        for cap,(q,data) in sorted(results.items()):
            shape,table,sampling=jpeg_header(data)
            assert shape==(1024,768) and table
            decoded=np.asarray(Image.open(io.BytesIO(data)),dtype=float)
            records.append({
              "budget_kib":cap, "actual_jpeg_bytes":len(data), "pillow_quality":q,
              "first_component_dqt_mean":round(table,3),
              "psnr_vs_input_db":psnr(source,decoded), "psnr_vs_clean_pattern_db":psnr(clean_ref,decoded),
              "payload_mbps_if_20fps":round(len(data)*8*20/1e6,3)
            })
        report["scenes"][name]=records
    return report


if __name__=="__main__":
    print(json.dumps(experiment(),indent=2))
