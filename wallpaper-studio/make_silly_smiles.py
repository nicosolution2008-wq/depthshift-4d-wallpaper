#!/usr/bin/env python3
"""
Silly Smiles AMOLED Neon Loop Generator (1080x1920, 60fps, H.264 < 8 MB).

Features:
  - Pure #000000 AMOLED black background for zero OLED power waste
  - Glowing neon purple & toxic green mischievous eyes + wide stitched grin
  - Smooth natural blinking + mischievous eye pupil darting
  - Sudden explosive zoom pulse every 4 seconds (seamless 4.0s loop)
"""

from __future__ import annotations

import argparse
import math
from pathlib import Path

import cv2
import numpy as np

from studio_core import (
    OUTPUT_DIR,
    TARGET_FPS,
    TARGET_H,
    TARGET_W,
    VideoPipeWriter,
    apply_camera_transform,
)


def compute_blink_openness(phase_norm: float) -> float:
    """Smooth double-blink envelope inside a 0..1 normalized 4s loop."""
    blink1 = math.exp(-(((phase_norm - 0.36) / 0.032) ** 2))
    blink2 = math.exp(-(((phase_norm - 0.45) / 0.026) ** 2)) * 0.85
    return max(0.06, 1.0 - max(blink1, blink2))


def compute_zoom_pulse(phase_norm: float) -> float:
    """Sudden snap-zoom pulse once every 4.0s loop (peaks around 1.24x then settles to 1.0x)."""
    # Peak right at phase_norm = 0.08 so every 4s cycle feels snappy and seamless at boundary
    pulse = math.exp(-(((phase_norm - 0.08) / 0.055) ** 2))
    return 1.0 + 0.24 * pulse


def draw_silly_smile_frame(t: float, duration_sec: float) -> np.ndarray:
    phase_norm = (t % duration_sec) / duration_sec
    phase = phase_norm * math.tau

    # Pure #000000 AMOLED canvas
    frame = np.zeros((TARGET_H, TARGET_W, 3), dtype=np.uint8)
    glow_layer = np.zeros((TARGET_H, TARGET_W, 3), dtype=np.uint8)

    blink = compute_blink_openness(phase_norm)
    look_x = math.sin(phase * 2.0) * 28.0 + math.sin(phase * 3.0) * 10.0
    look_y = math.cos(phase * 1.0) * 14.0

    # Colors in RGB
    neon_purple = (195, 55, 255)
    toxic_green = (55, 255, 115)
    bright_white = (245, 255, 248)

    # 1. Mischievous glowing neon purple/green eyes
    eye_y = 710
    left_eye_cx, right_eye_cx = 355, 725
    eye_rx = 112
    eye_ry = max(8, int(round(135 * blink)))

    for idx, ecx in enumerate((left_eye_cx, right_eye_cx)):
        tilt = -14 if idx == 0 else 14
        # Outer purple neon eye socket
        cv2.ellipse(glow_layer, (ecx, eye_y), (eye_rx + 18, eye_ry + 18), tilt, 0, 360, neon_purple, 14, lineType=cv2.LINE_AA)
        cv2.ellipse(frame, (ecx, eye_y), (eye_rx, eye_ry), tilt, 0, 360, (8, 2, 14), -1, lineType=cv2.LINE_AA)
        cv2.ellipse(frame, (ecx, eye_y), (eye_rx, eye_ry), tilt, 0, 360, neon_purple, 7, lineType=cv2.LINE_AA)

        # Wicked green iris + slit pupil moving side-to-side
        if blink > 0.22:
            px = int(ecx + look_x)
            py = int(eye_y + look_y * blink)
            iris_r = max(6, int(48 * min(1.0, blink * 1.25)))
            cv2.circle(glow_layer, (px, py), iris_r + 12, toxic_green, -1, lineType=cv2.LINE_AA)
            cv2.circle(frame, (px, py), iris_r, toxic_green, -1, lineType=cv2.LINE_AA)
            # Mischievous vertical cat-slit pupil
            slit_h = max(4, int(iris_r * 0.85))
            cv2.ellipse(frame, (px, py), (11, slit_h), 0, 0, 360, (5, 5, 5), -1, lineType=cv2.LINE_AA)
            cv2.circle(frame, (px - 12, py - int(slit_h * 0.4)), 7, bright_white, -1, lineType=cv2.LINE_AA)

    # 2. Wide stitched neon smile grin
    grin_pts = []
    stitch_xs = []
    mouth_w = 345
    cx = TARGET_W // 2
    base_mouth_y = 1040
    grin_open = 1.0 + 0.14 * math.sin(phase * 2.0)

    for i in range(41):
        u = -1.0 + (i / 40.0) * 2.0
        gx = int(cx + u * mouth_w)
        # Wide mischievous upward curve at corners
        gy = int(base_mouth_y + (1.0 - u * u) * 145.0 * grin_open - (abs(u) ** 3) * 45.0)
        grin_pts.append((gx, gy))
        if i % 4 == 2:
            stitch_xs.append((gx, gy, u))

    pts_arr = np.array(grin_pts, dtype=np.int32).reshape((-1, 1, 2))
    cv2.polylines(glow_layer, [pts_arr], False, toxic_green, 28, lineType=cv2.LINE_AA)
    cv2.polylines(frame, [pts_arr], False, toxic_green, 12, lineType=cv2.LINE_AA)
    cv2.polylines(frame, [pts_arr], False, bright_white, 4, lineType=cv2.LINE_AA)

    # Neon purple vertical stitches along the grin
    for gx, gy, u in stitch_xs:
        angle = u * 0.35
        dx = int(math.sin(angle) * 34)
        dy = int(math.cos(angle) * 34)
        cv2.line(glow_layer, (gx - dx, gy - dy), (gx + dx, gy + dy), neon_purple, 14, lineType=cv2.LINE_AA)
        cv2.line(frame, (gx - dx, gy - dy), (gx + dx, gy + dy), neon_purple, 7, lineType=cv2.LINE_AA)
        cv2.line(frame, (gx - dx, gy - dy), (gx + dx, gy + dy), bright_white, 2, lineType=cv2.LINE_AA)

    # Soft AMOLED neon bloom
    glow_blur = cv2.GaussianBlur(glow_layer, (0, 0), sigmaX=24, sigmaY=24)
    composed = np.clip(frame.astype(np.float32) + glow_blur.astype(np.float32) * 0.72, 0.0, 255.0).astype(np.uint8)

    # 3. Sudden zoom pulse every 4 seconds + playful micro-tilt wobble
    zoom = compute_zoom_pulse(phase_norm)
    wobble_x = math.sin(phase) * 8.0
    wobble_y = math.cos(phase * 2.0) * 6.0
    return apply_camera_transform(composed, wobble_x, wobble_y, zoom=zoom)


def render_silly_smiles(out_path: Path, duration_sec: float = 4.0) -> None:
    total_frames = int(round(duration_sec * TARGET_FPS))
    with VideoPipeWriter(out_path, TARGET_W, TARGET_H, TARGET_FPS, crf=19) as writer:
        for frame_idx in range(total_frames):
            t = frame_idx / float(TARGET_FPS)
            writer.write_rgb(draw_silly_smile_frame(t, duration_sec))


def main() -> None:
    parser = argparse.ArgumentParser(description="Generate AMOLED Silly Smiles neon loop MP4.")
    parser.add_argument(
        "--out",
        type=Path,
        default=OUTPUT_DIR / "silly_smiles_amoled.mp4",
        help="Output MP4 path",
    )
    parser.add_argument("--duration", type=float, default=4.0, help="Loop duration in seconds (default 4.0)")
    args = parser.parse_args()

    render_silly_smiles(args.out, args.duration)
    size_mb = args.out.stat().st_size / (1024.0 * 1024.0)
    print(f"[Silly Smiles] Saved {args.out} ({size_mb:.2f} MB)")


if __name__ == "__main__":
    main()
