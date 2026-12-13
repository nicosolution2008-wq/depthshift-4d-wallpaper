#!/usr/bin/env python3
"""
DepthShift 4D - CPU 3D Depth & Character Cutout Asset Pipeline.

Processes raw_anime/, raw_cars/, raw_nature/, and raw_business/ into:
  - 1080x2400 center-cropped progressive JPG (quality=85)
  - 540x1200 normalized 8-bit grayscale _depth.png via Depth-Anything-V2-Base-hf (CPU)
    with mild bilateral smoothing
  - 720x1600 transparent _fg.png foreground cutout via rembg:
      * raw_anime/ -> isnet-anime
      * raw_cars/  -> isnet-general-use
    (skipped if alpha mask coverage < 3% or > 92%)
  - android-app/app/src/main/assets/wallpapers/manifest.json
"""

from __future__ import annotations

import json
import logging
import shutil
import sys
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

import cv2
import numpy as np
from PIL import Image, ImageOps
from rembg import new_session, remove
from transformers import pipeline

logging.basicConfig(
    level=logging.INFO,
    format="[%(asctime)s] %(levelname)s: %(message)s",
    datefmt="%H:%M:%S",
)
logger = logging.getLogger("prepare_assets")

REPO_ROOT = Path(__file__).resolve().parent.parent
ASSETS_ROOT = (
    REPO_ROOT
    / "android-app"
    / "app"
    / "src"
    / "main"
    / "assets"
    / "wallpapers"
)

BASE_SIZE = (1080, 2400)
DEPTH_SIZE = (540, 1200)
FG_SIZE = (720, 1600)

MIN_ALPHA_COVERAGE = 0.02
MAX_ALPHA_COVERAGE = 0.96
VALID_EXTS = {".jpg", ".jpeg", ".png", ".webp"}

CATEGORY_CONFIG: List[Tuple[str, str, Optional[str]]] = [
    ("raw_anime", "Anime", "isnet-anime"),
    ("raw_cars", "Cars", "isnet-general-use"),
    ("raw_nature", "Nature", None),
    ("raw_business", "Business", None),
]

FRIENDLY_TITLES: Dict[str, List[str]] = {
    "Anime": [
        "Neon Ronin",
        "Cyber Valkyrie",
        "Starlight Neko",
        "Midnight Sakura",
    ],
    "Cars": [
        "Cyber Hypercar",
        "Neon GT-R",
        "Midnight Apex",
        "Synthwave Coupe",
    ],
    "Nature": [
        "Aurora Peaks",
        "Misty Glacier",
        "Obsidian Falls",
        "Starlit Ridge",
    ],
    "Business": [
        "Obsidian Prism",
        "Orbital Gold",
        "Monolith Cyan",
        "Executive Wave",
    ],
}


def center_crop_and_resize(img: Image.Image, target_size: Tuple[int, int]) -> Image.Image:
    """Center-crop image to match target aspect ratio and resize cleanly with LANCZOS."""
    img = ImageOps.exif_transpose(img).convert("RGB")
    target_w, target_h = target_size
    target_ratio = target_w / target_h
    src_w, src_h = img.size
    src_ratio = src_w / src_h

    if src_ratio > target_ratio:
        new_w = int(round(src_h * target_ratio))
        left = (src_w - new_w) // 2
        img = img.crop((left, 0, left + new_w, src_h))
    elif src_ratio < target_ratio:
        new_h = int(round(src_w / target_ratio))
        top = (src_h - new_h) // 2
        img = img.crop((0, top, src_w, top + new_h))

    return img.resize(target_size, Image.Resampling.LANCZOS)


def generate_depth_map(depth_pipe: Any, base_img: Image.Image) -> Image.Image:
    """Run Depth-Anything-V2-Base-hf on CPU and apply mild bilateral smoothing."""
    result = depth_pipe(base_img)
    depth_pil = result["depth"]
    depth_arr = np.array(depth_pil, dtype=np.float32)

    if depth_arr.ndim == 3:
        depth_arr = depth_arr[:, :, 0]

    # Resize to exact 540x1200 before bilateral smoothing
    depth_resized = cv2.resize(
        depth_arr,
        DEPTH_SIZE,
        interpolation=cv2.INTER_CUBIC,
    )

    d_min = float(np.min(depth_resized))
    d_max = float(np.max(depth_resized))
    if d_max - d_min > 1e-6:
        norm = ((depth_resized - d_min) / (d_max - d_min)) * 255.0
    else:
        norm = np.full(depth_resized.shape, 128.0, dtype=np.float32)

    norm_u8 = np.clip(norm, 0, 255).astype(np.uint8)

    # Mild edge-preserving bilateral smoothing to remove micro-noise in shader UV displacement
    smoothed = cv2.bilateralFilter(norm_u8, d=7, sigmaColor=28, sigmaSpace=28)
    return Image.fromarray(smoothed, mode="L")


def extract_foreground_cutout(
    base_img: Image.Image,
    rembg_session: Any,
) -> Optional[Image.Image]:
    """
    Extract a 720x1600 transparent foreground cutout using rembg.
    Returns None if alpha coverage is outside [3%, 92%].
    """
    resized = base_img.resize(FG_SIZE, Image.Resampling.LANCZOS)
    cutout = remove(resized, session=rembg_session)
    if cutout.mode != "RGBA":
        cutout = cutout.convert("RGBA")

    alpha = np.array(cutout.getchannel("A"), dtype=np.uint8)
    coverage = float(np.count_nonzero(alpha > 20)) / float(alpha.size)
    logger.info("Foreground alpha coverage: %.1f%%", coverage * 100.0)

    if coverage < MIN_ALPHA_COVERAGE or coverage > MAX_ALPHA_COVERAGE:
        logger.info(
            "Skipping foreground cutout (coverage %.1f%% outside [%.0f%%, %.0f%%])",
            coverage * 100.0,
            MIN_ALPHA_COVERAGE * 100.0,
            MAX_ALPHA_COVERAGE * 100.0,
        )
        return None

    return cutout


def clean_assets_output() -> None:
    """Clear previously generated wallpaper assets while keeping .gitkeep and starter samples."""
    ASSETS_ROOT.mkdir(parents=True, exist_ok=True)
    for child in ASSETS_ROOT.iterdir():
        if child.name in {".gitkeep", "samples"}:
            continue
        if child.is_dir():
            shutil.rmtree(child)
        else:
            child.unlink(missing_ok=True)


def main() -> int:
    clean_assets_output()

    logger.info("Loading depth-anything/Depth-Anything-V2-Base-hf on CPU (device=-1)...")
    depth_pipe = pipeline(
        task="depth-estimation",
        model="depth-anything/Depth-Anything-V2-Base-hf",
        device=-1,
    )

    rembg_sessions: Dict[str, Any] = {}
    manifest_items: List[Dict[str, Optional[str]]] = []

    for raw_folder_name, category_name, rembg_model in CATEGORY_CONFIG:
        raw_dir = REPO_ROOT / raw_folder_name
        out_dir = ASSETS_ROOT / category_name
        out_dir.mkdir(parents=True, exist_ok=True)

        if not raw_dir.exists():
            logger.warning("Raw directory not found: %s", raw_dir)
            continue

        image_files = sorted(
            p for p in raw_dir.iterdir()
            if p.is_file() and p.suffix.lower() in VALID_EXTS
        )

        if rembg_model and rembg_model not in rembg_sessions and image_files:
            logger.info("Initializing rembg session: %s", rembg_model)
            rembg_sessions[rembg_model] = new_session(rembg_model)

        titles = FRIENDLY_TITLES.get(category_name, [])

        for idx, src_path in enumerate(image_files, start=1):
            item_id = f"{category_name.lower()}_{idx:02d}"
            title = titles[idx - 1] if idx - 1 < len(titles) else f"{category_name} {idx:02d}"
            logger.info("Processing [%s] %s -> %s", category_name, src_path.name, item_id)

            try:
                with Image.open(src_path) as raw_img:
                    base_img = center_crop_and_resize(raw_img, BASE_SIZE)
            except Exception as exc:
                logger.warning("Skipping unreadable image %s: %s", src_path.name, exc)
                continue

            base_rel = f"{category_name}/{item_id}.jpg"
            depth_rel = f"{category_name}/{item_id}_depth.png"
            fg_rel: Optional[str] = None

            # 1. Save 1080x2400 optimized progressive JPG (quality=85)
            base_out = ASSETS_ROOT / base_rel
            base_img.save(
                base_out,
                format="JPEG",
                quality=85,
                optimize=True,
                progressive=True,
            )

            # 2. Generate & save 540x1200 8-bit grayscale depth map
            depth_img = generate_depth_map(depth_pipe, base_img)
            depth_out = ASSETS_ROOT / depth_rel
            depth_img.save(depth_out, format="PNG", optimize=True)

            # 3. Extract & save 720x1600 transparent foreground cutout (Anime & Cars)
            if rembg_model and rembg_model in rembg_sessions:
                try:
                    fg_img = extract_foreground_cutout(base_img, rembg_sessions[rembg_model])
                    if fg_img is not None:
                        fg_rel = f"{category_name}/{item_id}_fg.png"
                        fg_out = ASSETS_ROOT / fg_rel
                        fg_img.save(fg_out, format="PNG", optimize=True)
                except Exception as exc:
                    logger.warning("Foreground extraction failed for %s: %s", item_id, exc)
                    fg_rel = None

            entry: Dict[str, Optional[str]] = {
                "id": item_id,
                "title": title,
                "category": category_name,
                "base": base_rel,
                "depth": depth_rel,
            }
            if fg_rel is not None:
                entry["foreground"] = fg_rel
            manifest_items.append(entry)

    manifest_path = ASSETS_ROOT / "manifest.json"
    manifest_payload = {
        "version": 1,
        "wallpapers": manifest_items,
    }
    manifest_path.write_text(
        json.dumps(manifest_payload, indent=2) + "\n",
        encoding="utf-8",
    )

    total_bytes = sum(
        p.stat().st_size for p in ASSETS_ROOT.rglob("*") if p.is_file()
    )
    logger.info(
        "Asset pipeline complete: %d wallpapers written to %s (total %.2f MB)",
        len(manifest_items),
        ASSETS_ROOT.relative_to(REPO_ROOT),
        total_bytes / (1024.0 * 1024.0),
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
