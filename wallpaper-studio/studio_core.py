#!/usr/bin/env python3
"""
Shared utilities for DepthShift 4D Wallpaper Studio.

Handles:
  - FFmpeg binary discovery & H.264 1080x1920 60fps pipe encoding (< 8 MB)
  - Image loading, center-crop scaling, RGBA compositing, and camera shake
  - Procedural starter sample PNG generation for Anime Boom & JDM Car scripts
"""

from __future__ import annotations

import math
import os
import shutil
import subprocess
from pathlib import Path
from typing import Optional, Tuple

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

TARGET_W = 1080
TARGET_H = 1920
TARGET_FPS = 60
MAX_MP4_BYTES = int(7.8 * 1024 * 1024)  # Strict safety margin under 8 MB

STUDIO_DIR = Path(__file__).resolve().parent
SAMPLES_DIR = STUDIO_DIR / "samples"
OUTPUT_DIR = STUDIO_DIR / "output"


def find_ffmpeg() -> str:
    """Locate ffmpeg executable on PATH or standard Windows tool paths."""
    candidates = [
        shutil.which("ffmpeg"),
        r"C:\Users\pc\Tools\ffmpeg\bin\ffmpeg.exe",
        r"C:\ffmpeg\bin\ffmpeg.exe",
    ]
    for cand in candidates:
        if cand and Path(cand).is_file():
            return str(cand)
    raise FileNotFoundError(
        "ffmpeg not found. Install ffmpeg or add C:\\Users\\pc\\Tools\\ffmpeg\\bin to PATH."
    )


def find_ffprobe() -> str:
    """Locate ffprobe executable on PATH or next to ffmpeg."""
    candidates = [
        shutil.which("ffprobe"),
        r"C:\Users\pc\Tools\ffmpeg\bin\ffprobe.exe",
        r"C:\ffmpeg\bin\ffprobe.exe",
    ]
    for cand in candidates:
        if cand and Path(cand).is_file():
            return str(cand)
    raise FileNotFoundError("ffprobe not found.")


class VideoPipeWriter:
    """Streams RGB24 frames into ffmpeg to encode 1080x1920 60fps H.264 MP4 < 8 MB."""

    def __init__(
        self,
        out_path: Path,
        width: int = TARGET_W,
        height: int = TARGET_H,
        fps: int = TARGET_FPS,
        crf: int = 20,
    ) -> None:
        self.out_path = Path(out_path)
        self.out_path.parent.mkdir(parents=True, exist_ok=True)
        self.width = width
        self.height = height
        self.fps = fps
        self.crf = crf
        self.ffmpeg = find_ffmpeg()
        self._proc: Optional[subprocess.Popen] = None

    def __enter__(self) -> "VideoPipeWriter":
        cmd = [
            self.ffmpeg,
            "-y",
            "-loglevel",
            "error",
            "-f",
            "rawvideo",
            "-vcodec",
            "rawvideo",
            "-pix_fmt",
            "rgb24",
            "-s",
            f"{self.width}x{self.height}",
            "-r",
            str(self.fps),
            "-i",
            "-",
            "-an",
            "-c:v",
            "libx264",
            "-preset",
            "medium",
            "-crf",
            str(self.crf),
            "-maxrate",
            "11M",
            "-bufsize",
            "22M",
            "-pix_fmt",
            "yuv420p",
            "-movflags",
            "+faststart",
            str(self.out_path),
        ]
        self._proc = subprocess.Popen(cmd, stdin=subprocess.PIPE)
        return self

    def write_rgb(self, frame_rgb: np.ndarray) -> None:
        """Write one uint8 (H, W, 3) RGB frame."""
        if self._proc is None or self._proc.stdin is None:
            raise RuntimeError("VideoPipeWriter is not open.")
        if frame_rgb.shape != (self.height, self.width, 3):
            raise ValueError(f"Expected {(self.height, self.width, 3)}, got {frame_rgb.shape}")
        if frame_rgb.dtype != np.uint8:
            frame_rgb = np.clip(frame_rgb, 0, 255).astype(np.uint8)
        self._proc.stdin.write(np.ascontiguousarray(frame_rgb).tobytes())

    def __exit__(self, exc_type, exc_val, exc_tb) -> None:
        if self._proc is None:
            return
        if self._proc.stdin:
            self._proc.stdin.close()
        ret = self._proc.wait()
        if exc_type is None and ret != 0:
            raise RuntimeError(f"ffmpeg exited with code {ret} while writing {self.out_path}")
        if exc_type is None:
            self._enforce_max_size()

    def _enforce_max_size(self) -> None:
        """Re-encode at a slightly tighter bitrate only if output exceeds 7.8 MB."""
        if not self.out_path.exists():
            return
        size = self.out_path.stat().st_size
        if size <= MAX_MP4_BYTES:
            return
        tmp_path = self.out_path.with_suffix(".tmp.mp4")
        cmd = [
            self.ffmpeg,
            "-y",
            "-loglevel",
            "error",
            "-i",
            str(self.out_path),
            "-an",
            "-c:v",
            "libx264",
            "-preset",
            "medium",
            "-crf",
            "25",
            "-maxrate",
            "8500k",
            "-bufsize",
            "17000k",
            "-pix_fmt",
            "yuv420p",
            "-movflags",
            "+faststart",
            str(tmp_path),
        ]
        subprocess.run(cmd, check=True)
        tmp_path.replace(self.out_path)


def load_center_crop_rgb(path: Path, width: int = TARGET_W, height: int = TARGET_H) -> np.ndarray:
    """Load an image and center-crop/resize to exact (height, width, 3) uint8 RGB."""
    with Image.open(path) as img:
        img = img.convert("RGB")
        src_w, src_h = img.size
        target_ratio = width / height
        src_ratio = src_w / src_h
        if src_ratio > target_ratio:
            new_w = int(round(src_h * target_ratio))
            left = (src_w - new_w) // 2
            img = img.crop((left, 0, left + new_w, src_h))
        elif src_ratio < target_ratio:
            new_h = int(round(src_w / target_ratio))
            top = (src_h - new_h) // 2
            img = img.crop((0, top, src_w, top + new_h))
        img = img.resize((width, height), Image.Resampling.LANCZOS)
        return np.array(img, dtype=np.uint8)


def load_rgba_fit(path: Path, max_w: int, max_h: int) -> np.ndarray:
    """Load an RGBA image/sticker and scale proportionally to fit inside (max_w, max_h)."""
    with Image.open(path) as img:
        img = img.convert("RGBA")
        src_w, src_h = img.size
        scale = min(max_w / src_w, max_h / src_h)
        new_w = max(1, int(round(src_w * scale)))
        new_h = max(1, int(round(src_h * scale)))
        img = img.resize((new_w, new_h), Image.Resampling.LANCZOS)
        return np.array(img, dtype=np.uint8)


def composite_rgba_onto_rgb(
    canvas_rgb: np.ndarray,
    overlay_rgba: np.ndarray,
    center_x: float,
    center_y: float,
    scale: float = 1.0,
    angle_deg: float = 0.0,
    opacity: float = 1.0,
    additive: bool = False,
) -> np.ndarray:
    """Composite an RGBA sprite onto a (H, W, 3) uint8 canvas with transform and clipping."""
    if opacity <= 0.001 or scale <= 0.01:
        return canvas_rgb

    ch, cw = canvas_rgb.shape[:2]
    oh, ow = overlay_rgba.shape[:2]

    if abs(angle_deg) > 0.05 or abs(scale - 1.0) > 0.002:
        mat = cv2.getRotationMatrix2D((ow * 0.5, oh * 0.5), angle_deg, scale)
        cos_a = abs(mat[0, 0])
        sin_a = abs(mat[0, 1])
        new_w = max(1, int(math.ceil(oh * sin_a + ow * cos_a)))
        new_h = max(1, int(math.ceil(oh * cos_a + ow * sin_a)))
        mat[0, 2] += (new_w * 0.5) - (ow * 0.5)
        mat[1, 2] += (new_h * 0.5) - (oh * 0.5)
        sprite = cv2.warpAffine(
            overlay_rgba,
            mat,
            (new_w, new_h),
            flags=cv2.INTER_LINEAR,
            borderMode=cv2.BORDER_CONSTANT,
            borderValue=(0, 0, 0, 0),
        )
    else:
        sprite = overlay_rgba

    sh, sw = sprite.shape[:2]
    x0 = int(round(center_x - sw * 0.5))
    y0 = int(round(center_y - sh * 0.5))
    x1 = x0 + sw
    y1 = y0 + sh

    cx0 = max(0, x0)
    cy0 = max(0, y0)
    cx1 = min(cw, x1)
    cy1 = min(ch, y1)
    if cx0 >= cx1 or cy0 >= cy1:
        return canvas_rgb

    sx0 = cx0 - x0
    sy0 = cy0 - y0
    sx1 = sx0 + (cx1 - cx0)
    sy1 = sy0 + (cy1 - cy0)

    patch = sprite[sy0:sy1, sx0:sx1]
    alpha = (patch[:, :, 3:4].astype(np.float32) / 255.0) * float(np.clip(opacity, 0.0, 1.0))
    fg_rgb = patch[:, :, :3].astype(np.float32)
    dst = canvas_rgb[cy0:cy1, cx0:cx1].astype(np.float32)

    if additive:
        blended = np.clip(dst + fg_rgb * alpha, 0.0, 255.0)
    else:
        blended = fg_rgb * alpha + dst * (1.0 - alpha)

    out = canvas_rgb
    out[cy0:cy1, cx0:cx1] = blended.astype(np.uint8)
    return out


def apply_camera_transform(
    frame_rgb: np.ndarray,
    dx: float,
    dy: float,
    zoom: float = 1.0,
) -> np.ndarray:
    """Apply sub-pixel camera shake and zoom using mirror borders so edges never show black."""
    if abs(dx) < 0.05 and abs(dy) < 0.05 and abs(zoom - 1.0) < 0.0005:
        return frame_rgb
    h, w = frame_rgb.shape[:2]
    cx, cy = w * 0.5, h * 0.5
    mat = np.array(
        [
            [zoom, 0.0, cx * (1.0 - zoom) + dx],
            [0.0, zoom, cy * (1.0 - zoom) + dy],
        ],
        dtype=np.float32,
    )
    return cv2.warpAffine(
        frame_rgb,
        mat,
        (w, h),
        flags=cv2.INTER_LINEAR,
        borderMode=cv2.BORDER_REFLECT_101,
    )


def ensure_anime_starter_assets(samples_dir: Path = SAMPLES_DIR) -> Tuple[Path, Path, Path]:
    """Generate crisp starter anime BG, cyber-samurai FG PNG, and lightning/speedline FX PNG."""
    samples_dir.mkdir(parents=True, exist_ok=True)
    bg_path = samples_dir / "anime_bg.png"
    fg_path = samples_dir / "anime_fg.png"
    fx_path = samples_dir / "anime_fx.png"

    if not bg_path.exists():
        yy, xx = np.mgrid[0:TARGET_H, 0:TARGET_W].astype(np.float32)
        bg = np.zeros((TARGET_H, TARGET_W, 3), dtype=np.float32)
        bg[:, :, 0] = 4.0
        bg[:, :, 1] = 6.0
        bg[:, :, 2] = 14.0

        d_core = np.hypot((xx - 540.0) / 1.1, (yy - 820.0) / 1.4)
        glow_cyan = np.exp(-((d_core / 390.0) ** 2))
        glow_mag = np.exp(-((np.hypot(xx - 540.0, yy - 1150.0) / 520.0) ** 2))
        bg[:, :, 0] += glow_mag * 135.0 + glow_cyan * 20.0
        bg[:, :, 1] += glow_cyan * 155.0 + glow_mag * 25.0
        bg[:, :, 2] += glow_cyan * 210.0 + glow_mag * 190.0

        img = Image.fromarray(np.clip(bg, 0, 255).astype(np.uint8), mode="RGB")
        draw = ImageDraw.Draw(img)
        buildings = [
            (0, 1280, 150, 1920, (10, 14, 26)),
            (130, 1120, 290, 1920, (14, 18, 34)),
            (270, 1340, 440, 1920, (9, 12, 22)),
            (640, 1310, 820, 1920, (10, 14, 25)),
            (790, 1140, 960, 1920, (13, 17, 32)),
            (930, 1260, 1080, 1920, (9, 12, 24)),
        ]
        for x0, y0, x1, y1, col in buildings:
            draw.rectangle([x0, y0, x1, y1], fill=col)
            draw.line([(x0 + 18, y0 + 25), (x0 + 18, y1 - 80)], fill=(0, 229, 255), width=3)
            draw.line([(x1 - 22, y0 + 40), (x1 - 22, y1 - 120)], fill=(255, 45, 145), width=2)
        for i in range(-8, 9):
            draw.line([(540 + i * 28, 1460), (540 + i * 175, 1920)], fill=(0, 180, 220), width=2)
        for y in range(1490, 1920, 52):
            draw.line([(0, y), (1080, y)], fill=(120, 35, 155), width=2)
        img.save(bg_path, format="PNG")

    if not fg_path.exists():
        w, h = 900, 1400
        fg = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        d = ImageDraw.Draw(fg)
        cx = w // 2
        # Katana energy blade across back (behind body)
        d.line([(cx - 340, 790), (cx + 360, 220)], fill=(0, 240, 255, 255), width=16)
        d.line([(cx - 340, 790), (cx + 360, 220)], fill=(255, 255, 255, 255), width=5)
        # Dynamic jagged anime trench coat / cloak with layered lapels
        d.polygon(
            [
                (cx - 125, 435), (cx + 125, 435), (cx + 220, 650),
                (cx + 325, 1265), (cx + 155, 1180), (cx + 55, 1310),
                (cx - 60, 1205), (cx - 190, 1330), (cx - 315, 1200), (cx - 210, 650),
            ],
            fill=(14, 17, 28, 255),
            outline=(0, 229, 255, 245),
        )
        # High cyber collar & armored torso plates
        d.polygon(
            [(cx - 135, 430), (cx - 85, 360), (cx + 85, 360), (cx + 135, 430), (cx + 100, 620), (cx - 100, 620)],
            fill=(22, 26, 42, 255),
            outline=(255, 50, 150, 240),
        )
        d.polygon([(cx - 110, 635), (cx + 110, 635), (cx + 135, 960), (cx - 135, 960)], fill=(18, 22, 36, 255), outline=(0, 229, 255, 180))
        d.polygon([(cx, 485), (cx + 38, 550), (cx, 615), (cx - 38, 550)], fill=(0, 240, 255, 255))
        # Anime spiky hair + sharp jawline + glowing dual-tone eyes
        d.polygon(
            [
                (cx, 105), (cx + 52, 175), (cx + 128, 135), (cx + 112, 235),
                (cx + 185, 250), (cx + 125, 315), (cx + 150, 365), (cx + 78, 375),
                (cx, 415), (cx - 78, 375), (cx - 150, 365), (cx - 125, 315),
                (cx - 185, 250), (cx - 112, 235), (cx - 128, 135), (cx - 52, 175),
            ],
            fill=(16, 18, 30, 255),
            outline=(0, 229, 255, 245),
        )
        # Glowing anime eyes
        d.polygon([(cx - 66, 295), (cx - 15, 312), (cx - 26, 330), (cx - 64, 318)], fill=(0, 245, 255, 255))
        d.polygon([(cx + 66, 295), (cx + 15, 312), (cx + 26, 330), (cx + 64, 318)], fill=(255, 55, 165, 255))
        bloom = fg.filter(ImageFilter.GaussianBlur(radius=14))
        fg = Image.alpha_composite(bloom, fg)
        fg.save(fg_path, format="PNG")

    if not fx_path.exists():
        w, h = 1080, 1920
        fx = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        d = ImageDraw.Draw(fx)
        cx, cy = w // 2, h // 2
        for i in range(48):
            ang = (i / 48.0) * math.tau
            r0 = 260 + (i % 3) * 55
            r1 = 980
            x0, y0 = cx + math.cos(ang) * r0, cy + math.sin(ang) * r0
            x1, y1 = cx + math.cos(ang) * r1, cy + math.sin(ang) * r1
            col = (0, 235, 255, 205) if i % 2 == 0 else (255, 65, 175, 185)
            d.line([(x0, y0), (x1, y1)], fill=col, width=4 if i % 3 == 0 else 2)
        for bolt in range(6):
            ang = bolt * (math.tau / 6.0) + 0.3
            pts = []
            for step in range(5):
                rr = 220 + step * 115
                jitter = 0.12 if step % 2 == 0 else -0.12
                pts.append((cx + math.cos(ang + jitter) * rr, cy + math.sin(ang + jitter) * rr))
            d.line(pts, fill=(255, 255, 255, 235), width=4)
        fx = fx.filter(ImageFilter.GaussianBlur(radius=1.5))
        fx.save(fx_path, format="PNG")

    return bg_path, fg_path, fx_path


def ensure_car_starter_assets(samples_dir: Path = SAMPLES_DIR) -> Tuple[Path, Path]:
    """Generate crisp starter JDM/Cyberpunk car side-profile body PNG & multi-spoke wheel PNG."""
    samples_dir.mkdir(parents=True, exist_ok=True)
    car_path = samples_dir / "car_body.png"
    wheel_path = samples_dir / "car_wheel.png"

    if not car_path.exists():
        w, h = 960, 420
        car = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        d = ImageDraw.Draw(car)
        # Sleek aggressive supercar / JDM widebody side silhouette facing right
        body_pts = [
            (72, 286), (86, 212), (168, 186), (305, 170), (432, 102),
            (612, 104), (770, 172), (900, 208), (924, 260), (902, 298),
            (762, 302), (736, 224), (624, 224), (598, 302),
            (312, 302), (286, 224), (174, 224), (148, 302),
        ]
        d.polygon(body_pts, fill=(16, 21, 34, 255), outline=(0, 229, 255, 255))
        # Swan-neck rear GT wing
        d.polygon([(52, 134), (174, 146), (156, 166), (44, 154)], fill=(14, 18, 30, 255), outline=(255, 45, 145, 250))
        d.line([(114, 158), (126, 200)], fill=(0, 229, 255, 240), width=8)
        # Tinted coupe glasshouse
        d.polygon([(322, 170), (438, 114), (602, 114), (732, 170)], fill=(6, 10, 18, 250), outline=(0, 229, 255, 215))
        # Side intake & neon character line
        d.line([(165, 240), (885, 242)], fill=(0, 229, 255, 235), width=4)
        d.polygon([(836, 202), (906, 218), (898, 238), (836, 226)], fill=(0, 248, 255, 255))
        d.polygon([(78, 222), (138, 212), (132, 236), (76, 240)], fill=(255, 40, 115, 255))
        # Exhaust tip cleanly anchored at rear diffuser
        d.rectangle([58, 274, 84, 294], fill=(40, 48, 64, 255), outline=(0, 229, 255, 220), width=2)
        # Deep black wheel arches matching wheel_rel_positions ((230, 290), (680, 290))
        d.ellipse([146, 206, 314, 374], fill=(2, 3, 5, 255))
        d.ellipse([596, 206, 764, 374], fill=(2, 3, 5, 255))
        car = Image.alpha_composite(car.filter(ImageFilter.GaussianBlur(radius=4)), car)
        car.save(car_path, format="PNG")

    if not wheel_path.exists():
        s = 256
        whl = Image.new("RGBA", (s, s), (0, 0, 0, 0))
        d = ImageDraw.Draw(whl)
        c = s // 2
        d.ellipse([8, 8, s - 8, s - 8], fill=(16, 18, 24, 255), outline=(45, 52, 68, 255), width=6)
        d.ellipse([34, 34, s - 34, s - 34], fill=(10, 12, 18, 255), outline=(0, 229, 255, 255), width=6)
        d.ellipse([68, 68, s - 68, s - 68], fill=(32, 36, 46, 255), outline=(212, 175, 55, 230), width=4)
        for i in range(6):
            ang = i * (math.tau / 6.0)
            x1 = c + math.cos(ang) * 90
            y1 = c + math.sin(ang) * 90
            d.line([(c, c), (x1, y1)], fill=(225, 245, 255, 255), width=10)
            d.line([(c, c), (x1, y1)], fill=(0, 229, 255, 230), width=4)
        d.ellipse([c - 20, c - 20, c + 20, c + 20], fill=(212, 175, 55, 255), outline=(255, 255, 255, 255), width=3)
        whl.save(wheel_path, format="PNG")

    return car_path, wheel_path
