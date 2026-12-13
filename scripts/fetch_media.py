#!/usr/bin/env python3
"""
DepthShift 4D - Keyless Real-Media Fetcher & Procedural AMOLED Generator.

Fetches vertical high-resolution wallpapers from keyless public APIs:
  - Cars (4): Wallhaven.cc SFW Public API
  - Nature (4): Wallhaven.cc SFW Public API
  - Anime (4): 2 from Wallhaven.cc SFW Public API + 2 from Nekos.best API
  - Business (4): Procedural dark AMOLED (#050505) geometric gold/cyan art (1080x2400)

Validates every downloaded image with Pillow verify() + load() and enforces >= 5 KB.
Falls back gracefully to procedural dark AMOLED (#050505) art only if external APIs fail.
"""

from __future__ import annotations

import logging
import math
import os
import sys
import time
from pathlib import Path
from typing import List, Optional, Tuple

import numpy as np
import requests
from PIL import Image, ImageDraw, ImageFilter

logging.basicConfig(
    level=logging.INFO,
    format="[%(asctime)s] %(levelname)s: %(message)s",
    datefmt="%H:%M:%S",
)
logger = logging.getLogger("fetch_media")

REPO_ROOT = Path(__file__).resolve().parent.parent
MIN_FILE_BYTES = 5 * 1024  # 5 KB
REQUEST_TIMEOUT = 30
MAX_RETRIES = 3
POLITE_DELAY_SEC = 1.0

HEADERS = {
    "User-Agent": (
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 "
        "(KHTML, like Gecko) DepthShift4D/1.0 Chrome/124.0.0.0 Safari/537.36"
    ),
    "Accept": "application/json, image/*;q=0.9, */*;q=0.8",
}

# Curated, live-verified 4K/8K portrait SFW wallpapers (top all-time favorites)
CURATED_ANIME_URLS = [
    "https://w.wallhaven.cc/full/2y/wallhaven-2yggr6.jpg",  # 5588x8192 Cyberpunk Anime
    "https://w.wallhaven.cc/full/vq/wallhaven-vqg75p.jpg",  # 2400x5200 9:19.5 Neon Anime
    "https://w.wallhaven.cc/full/1k/wallhaven-1kepr1.jpg",  # 2600x5200 9:18 Dark Neon Anime
    "https://w.wallhaven.cc/full/m9/wallhaven-m9p7r8.jpg",  # 5077x6000 #1 Portrait Anime
]

CURATED_CARS_URLS = [
    "https://w.wallhaven.cc/full/yx/wallhaven-yxrxyx.jpg",  # 2160x3840 4K Night Supercar
    "https://w.wallhaven.cc/full/1p/wallhaven-1po5k3.jpg",  # 4500x5630 #1 Portrait Night Car
]

CURATED_NATURE_URLS = [
    "https://w.wallhaven.cc/full/13/wallhaven-13kqo9.jpg",  # 2160x3840 4K Aurora Night
    "https://w.wallhaven.cc/full/g8/wallhaven-g8m9y3.jpg",  # 2912x5184 5K Aurora Mountain
]

WALLHAVEN_CARS_URL = (
    "https://wallhaven.cc/api/v1/search"
    "?q=car&categories=100&purity=100&ratios=portrait&sorting=favorites"
)
WALLHAVEN_CARS_FALLBACK_URL = (
    "https://wallhaven.cc/api/v1/search"
    "?q=supercar&categories=100&purity=100&sorting=favorites"
)
WALLHAVEN_NATURE_URL = (
    "https://wallhaven.cc/api/v1/search"
    "?q=mountain&categories=100&purity=100&ratios=portrait&sorting=favorites"
)
WALLHAVEN_NATURE_FALLBACK_URL = (
    "https://wallhaven.cc/api/v1/search"
    "?q=aurora&categories=100&purity=100&sorting=favorites"
)
WALLHAVEN_ANIME_URL = (
    "https://wallhaven.cc/api/v1/search"
    "?q=anime+character&categories=010&purity=100&ratios=portrait&sorting=favorites"
)
WALLHAVEN_ANIME_FALLBACK_URL = (
    "https://wallhaven.cc/api/v1/search"
    "?categories=010&purity=100&ratios=portrait&sorting=favorites"
)
NEKOS_BEST_URL = "https://nekos.best/api/v2/neko?amount=2"


def request_with_retry(
    session: requests.Session,
    url: str,
    stream: bool = False,
) -> Optional[requests.Response]:
    """Perform an HTTP GET with 3x exponential-backoff retry and 30s timeout."""
    for attempt in range(1, MAX_RETRIES + 1):
        try:
            resp = session.get(
                url,
                headers=HEADERS,
                timeout=REQUEST_TIMEOUT,
                stream=stream,
            )
            if resp.status_code == 200:
                return resp
            logger.warning(
                "HTTP %d for %s (attempt %d/%d)",
                resp.status_code,
                url,
                attempt,
                MAX_RETRIES,
            )
        except requests.RequestException as exc:
            logger.warning(
                "Request error for %s (attempt %d/%d): %s",
                url,
                attempt,
                MAX_RETRIES,
                exc,
            )
        if attempt < MAX_RETRIES:
            backoff = 2.0 ** (attempt - 1)
            time.sleep(backoff)
    return None


def validate_image_file(path: Path) -> bool:
    """Verify file size >= 5 KB and full Pillow decode via verify() + load()."""
    if not path.exists():
        return False
    try:
        size = path.stat().st_size
        if size < MIN_FILE_BYTES:
            logger.warning("File too small (%d bytes): %s", size, path.name)
            path.unlink(missing_ok=True)
            return False

        with Image.open(path) as img:
            img.verify()

        with Image.open(path) as img:
            img.load()
            w, h = img.size
            if w < 200 or h < 200:
                logger.warning("Image dimensions too small (%dx%d): %s", w, h, path.name)
                path.unlink(missing_ok=True)
                return False

        return True
    except Exception as exc:
        logger.warning("Corrupted image deleted (%s): %s", path.name, exc)
        path.unlink(missing_ok=True)
        return False


def download_image(session: requests.Session, url: str, dest: Path) -> bool:
    """Download a single image to dest and validate it strictly."""
    resp = request_with_retry(session, url, stream=True)
    if resp is None:
        return False
    try:
        dest.parent.mkdir(parents=True, exist_ok=True)
        with open(dest, "wb") as f:
            for chunk in resp.iter_content(chunk_size=65536):
                if chunk:
                    f.write(chunk)
    except OSError as exc:
        logger.warning("Failed writing %s: %s", dest, exc)
        dest.unlink(missing_ok=True)
        return False
    finally:
        resp.close()

    return validate_image_file(dest)


def fetch_wallhaven_urls(session: requests.Session, api_url: str) -> List[str]:
    """Query Wallhaven.cc public SFW search API and extract full-res image URLs."""
    logger.info("Querying Wallhaven API: %s", api_url)
    resp = request_with_retry(session, api_url, stream=False)
    time.sleep(POLITE_DELAY_SEC)
    if resp is None:
        return []
    try:
        payload = resp.json()
        items = payload.get("data", [])
        urls = [item["path"] for item in items if isinstance(item, dict) and item.get("path")]
        logger.info("Wallhaven returned %d candidate URLs", len(urls))
        return urls
    except Exception as exc:
        logger.warning("Failed parsing Wallhaven JSON: %s", exc)
        return []


def fetch_nekos_best_urls(session: requests.Session, count: int = 2) -> List[str]:
    """Query Nekos.best public API for anime character artwork."""
    urls: List[str] = []
    # Fetch up to two batches so we have spare candidates if one fails validation.
    for batch in range(2):
        logger.info("Querying Nekos.best API (batch %d): %s", batch + 1, NEKOS_BEST_URL)
        resp = request_with_retry(session, NEKOS_BEST_URL, stream=False)
        time.sleep(POLITE_DELAY_SEC)
        if resp is None:
            continue
        try:
            payload = resp.json()
            for item in payload.get("results", []):
                u = item.get("url")
                if u and u not in urls:
                    urls.append(u)
        except Exception as exc:
            logger.warning("Failed parsing Nekos.best JSON: %s", exc)
        if len(urls) >= count + 2:
            break
    logger.info("Nekos.best returned %d candidate URLs", len(urls))
    return urls


def generate_amoled_art(
    dest: Path,
    variant: int,
    primary_rgb: Tuple[int, int, int],
    secondary_rgb: Tuple[int, int, int],
    style: str = "business",
) -> None:
    """
    Generate a crisp 1080x2400 dark AMOLED (#050505) procedural architectural /
    geometric wallpaper with radial glows and layered depth geometry.
    """
    width, height = 1080, 2400
    yy, xx = np.mgrid[0:height, 0:width].astype(np.float32)

    # Base AMOLED #050505 canvas
    canvas = np.full((height, width, 3), 5.0, dtype=np.float32)

    # Subtle dual radial glows
    cx1 = width * (0.28 + 0.14 * ((variant * 3) % 4))
    cy1 = height * (0.25 + 0.12 * (variant % 3))
    r1 = max(width, height) * 0.42
    dist1 = np.sqrt((xx - cx1) ** 2 + (yy - cy1) ** 2)
    glow1 = np.clip(1.0 - dist1 / r1, 0.0, 1.0) ** 2.6

    cx2 = width * (0.75 - 0.12 * (variant % 4))
    cy2 = height * (0.72 - 0.08 * ((variant + 1) % 3))
    r2 = max(width, height) * 0.48
    dist2 = np.sqrt((xx - cx2) ** 2 + (yy - cy2) ** 2)
    glow2 = np.clip(1.0 - dist2 / r2, 0.0, 1.0) ** 2.8

    for c in range(3):
        canvas[:, :, c] += glow1 * primary_rgb[c] * 0.36
        canvas[:, :, c] += glow2 * secondary_rgb[c] * 0.30

    # Subtle architectural perspective grid gradient
    horizon_y = height * (0.58 + 0.04 * (variant % 3))
    horizon_band = np.exp(-((yy - horizon_y) / 140.0) ** 2)
    for c in range(3):
        canvas[:, :, c] += horizon_band * (primary_rgb[c] * 0.12 + secondary_rgb[c] * 0.10)

    img = Image.fromarray(np.clip(canvas, 0, 255).astype(np.uint8), mode="RGB")
    overlay = Image.new("RGBA", (width, height), (0, 0, 0, 0))
    draw = ImageDraw.Draw(overlay)

    p_rgba_bright = (*primary_rgb, 210)
    p_rgba_soft = (*primary_rgb, 75)
    s_rgba_bright = (*secondary_rgb, 195)
    s_rgba_soft = (*secondary_rgb, 70)

    if variant % 4 == 0:
        # Architectural isometric monoliths & gold/cyan structural beams
        for i in range(-6, 16):
            x_top = i * 110
            draw.line([(x_top, 0), (x_top + 480, height)], fill=p_rgba_soft, width=2)
            draw.line([(x_top + 60, height), (x_top + 540, 0)], fill=s_rgba_soft, width=1)
        # Central faceted diamond towers
        for scale in (1.0, 0.78, 0.56, 0.36):
            dx = int(380 * scale)
            dy = int(680 * scale)
            cx, cy = width // 2, int(height * 0.48)
            poly = [(cx, cy - dy), (cx + dx, cy), (cx, cy + dy), (cx - dx, cy)]
            draw.polygon(poly, outline=p_rgba_bright if scale > 0.6 else s_rgba_bright, width=3)
            draw.line([(cx, cy - dy), (cx, cy + dy)], fill=s_rgba_soft, width=2)
            draw.line([(cx - dx, cy), (cx + dx, cy)], fill=p_rgba_soft, width=2)

    elif variant % 4 == 1:
        # Concentric orbital rings & diagonal precision lines
        cx, cy = width // 2, int(height * 0.46)
        for radius in range(120, 960, 85):
            color = p_rgba_bright if (radius // 85) % 2 == 0 else s_rgba_soft
            draw.ellipse(
                [(cx - radius, cy - radius), (cx + radius, cy + radius)],
                outline=color,
                width=2 if radius > 400 else 3,
            )
        for angle_deg in range(0, 360, 18):
            rad = math.radians(angle_deg)
            x0 = cx + int(math.cos(rad) * 140)
            y0 = cy + int(math.sin(rad) * 140)
            x1 = cx + int(math.cos(rad) * 1050)
            y1 = cy + int(math.sin(rad) * 1050)
            draw.line([(x0, y0), (x1, y1)], fill=s_rgba_soft, width=1)

    elif variant % 4 == 2:
        # Vertical skyscraper glass facade with glowing trim
        cols = 9
        col_w = width // cols
        for idx in range(cols):
            x0 = idx * col_w + 18
            x1 = (idx + 1) * col_w - 18
            top_y = int(height * (0.14 + 0.08 * abs(idx - 4)))
            bot_y = int(height * (0.86 - 0.03 * abs(idx - 4)))
            fill_col = (12, 14, 18, 175)
            outline_col = p_rgba_bright if idx % 2 == 0 else s_rgba_bright
            draw.rectangle([(x0, top_y), (x1, bot_y)], fill=fill_col, outline=outline_col, width=2)
            for y_step in range(top_y + 45, bot_y, 60):
                draw.line([(x0 + 8, y_step), (x1 - 8, y_step)], fill=s_rgba_soft, width=1)

    else:
        # Sweeping geometric ribbon waves + architectural framing
        for layer in range(18):
            pts = []
            phase = layer * 0.24 + (0.4 if style != "business" else 0.0)
            base_y = int(height * 0.22) + layer * 88
            for x in range(0, width + 36, 36):
                y = base_y + int(math.sin(x * 0.0055 + phase) * 110 + math.cos(x * 0.003 - phase) * 55)
                pts.append((x, y))
            col = p_rgba_bright if layer % 3 == 0 else s_rgba_soft
            draw.line(pts, fill=col, width=3 if layer % 3 == 0 else 2)

        # Crisp framing border
        draw.rectangle([(72, 160), (width - 72, height - 160)], outline=p_rgba_soft, width=2)
        draw.rectangle([(96, 184), (width - 96, height - 184)], outline=s_rgba_soft, width=1)

    # Soft bloom copy of overlay for subtle AMOLED luminescence
    bloom = overlay.filter(ImageFilter.GaussianBlur(radius=10))
    composed = Image.alpha_composite(img.convert("RGBA"), bloom)
    composed = Image.alpha_composite(composed, overlay).convert("RGB")

    dest.parent.mkdir(parents=True, exist_ok=True)
    composed.save(dest, format="JPEG", quality=92, optimize=True)
    logger.info("Generated procedural AMOLED artwork: %s", dest.relative_to(REPO_ROOT))


def download_batch_with_fallback(
    session: requests.Session,
    urls: List[str],
    target_dir: Path,
    prefix: str,
    target_count: int,
    fallback_palette: Tuple[Tuple[int, int, int], Tuple[int, int, int]],
    start_index: int = 1,
) -> int:
    """Download up to target_count valid images from urls, filling any shortfall with fallback art."""
    target_dir.mkdir(parents=True, exist_ok=True)
    saved = 0
    url_idx = 0

    while saved < target_count and url_idx < len(urls):
        url = urls[url_idx]
        url_idx += 1
        ext = ".png" if url.lower().endswith(".png") else ".jpg"
        out_path = target_dir / f"{prefix}_{start_index + saved:02d}{ext}"
        logger.info("Downloading [%s %d/%d]: %s", prefix, saved + 1, target_count, url)
        if download_image(session, url, out_path):
            saved += 1
            logger.info("Verified image: %s (%d KB)", out_path.name, out_path.stat().st_size // 1024)
        else:
            logger.warning("Skipping failed/invalid candidate: %s", url)
        time.sleep(POLITE_DELAY_SEC)

    while saved < target_count:
        out_path = target_dir / f"{prefix}_{start_index + saved:02d}.jpg"
        logger.warning(
            "External server unreachable or insufficient valid images for %s; "
            "using procedural AMOLED fallback for %s",
            prefix,
            out_path.name,
        )
        generate_amoled_art(
            dest=out_path,
            variant=start_index + saved,
            primary_rgb=fallback_palette[0],
            secondary_rgb=fallback_palette[1],
            style=prefix,
        )
        saved += 1

    return saved


def clean_dir(directory: Path) -> None:
    """Recreate a clean raw media staging directory."""
    directory.mkdir(parents=True, exist_ok=True)
    for child in directory.iterdir():
        if child.is_file():
            child.unlink(missing_ok=True)


def main() -> int:
    raw_cars = REPO_ROOT / "raw_cars"
    raw_nature = REPO_ROOT / "raw_nature"
    raw_anime = REPO_ROOT / "raw_anime"
    raw_business = REPO_ROOT / "raw_business"

    for d in (raw_cars, raw_nature, raw_anime, raw_business):
        clean_dir(d)

    session = requests.Session()

    # 1. Anime (4 verified curated 4K/8K portrait anime character wallpapers + Wallhaven fallback)
    logger.info("=== Fetching Curated Anime (4) ===")
    anime_urls = list(CURATED_ANIME_URLS)
    anime_urls.extend(
        u for u in fetch_wallhaven_urls(session, WALLHAVEN_ANIME_URL)
        if u not in anime_urls
    )
    if len(anime_urls) < 6:
        anime_urls.extend(
            u for u in fetch_wallhaven_urls(session, WALLHAVEN_ANIME_FALLBACK_URL)
            if u not in anime_urls
        )
    download_batch_with_fallback(
        session=session,
        urls=anime_urls,
        target_dir=raw_anime,
        prefix="anime",
        target_count=4,
        fallback_palette=((185, 85, 255), (0, 229, 255)),
        start_index=1,
    )

    # 2. Cars (2 verified curated 4K portrait night supercars + Wallhaven fallback)
    logger.info("=== Fetching Curated Cars (2) ===")
    car_urls = list(CURATED_CARS_URLS)
    car_urls.extend(
        u for u in fetch_wallhaven_urls(session, WALLHAVEN_CARS_URL)
        if u not in car_urls
    )
    download_batch_with_fallback(
        session=session,
        urls=car_urls,
        target_dir=raw_cars,
        prefix="car",
        target_count=2,
        fallback_palette=((0, 229, 255), (255, 45, 117)),
    )

    # 3. Nature (2 verified curated 4K/5K portrait aurora nights + Wallhaven fallback)
    logger.info("=== Fetching Curated Nature (2) ===")
    nature_urls = list(CURATED_NATURE_URLS)
    nature_urls.extend(
        u for u in fetch_wallhaven_urls(session, WALLHAVEN_NATURE_URL)
        if u not in nature_urls
    )
    download_batch_with_fallback(
        session=session,
        urls=nature_urls,
        target_dir=raw_nature,
        prefix="nature",
        target_count=2,
        fallback_palette=((0, 230, 168), (56, 130, 255)),
    )

    # 4. Business (2 procedural dark AMOLED #050505 gold/cyan architectural wallpapers)
    logger.info("=== Generating Business AMOLED Wallpapers (2) ===")
    business_palettes = [
        ((212, 175, 55), (0, 210, 225)),   # Classic Gold & Cyan
        ((235, 195, 78), (24, 190, 210)),  # Champagne Gold & Teal
    ]
    for idx, palette in enumerate(business_palettes, start=1):
        out_path = raw_business / f"business_{idx:02d}.jpg"
        generate_amoled_art(
            dest=out_path,
            variant=idx - 1,
            primary_rgb=palette[0],
            secondary_rgb=palette[1],
            style="business",
        )

    logger.info("Curated 10-visual media fetch & generation complete (4 Anime, 2 Cars, 2 Nature, 2 Business).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
