#!/usr/bin/env python3
"""
AMOLED Liquid Smoke & Cosmic Eclipse 4D Generator (1080x1920, 60fps, H.264 < 8 MB).

Features:
  - 100% procedural (no input images needed) on pure #000000 AMOLED black
  - Flowing neon cyan/violet/gold liquid smoke swirls (rendered at 360x640 for fast laptop speed)
  - Glowing cosmic eclipse core with true 3D front/back ring occlusion & bloom
  - Smooth 3D zoom breathing and multi-layer orbital particle drift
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


def render_abstract_4d(out_path: Path, duration_sec: float = 4.0) -> None:
    # 360x640 smooth procedural smoke grid -> >2x faster on laptop integrated graphics
    sh, sw = 640, 360
    yy, xx = np.mgrid[0:sh, 0:sw].astype(np.float32)
    cx, cy = sw * 0.5, sh * 0.46
    nx = (xx - cx) / (sw * 0.5)
    ny = (yy - cy) / (sw * 0.5)
    r = np.hypot(nx, ny)
    ang = np.arctan2(ny, nx)

    eclipse_mask = np.clip((r - 0.34) / 0.04, 0.0, 1.0)
    corona_base = np.exp(-(((r - 0.37) / 0.085) ** 2))
    outer_halo = np.exp(-(((r - 0.52) / 0.38) ** 2))
    smoke_env = np.exp(-((r / 1.15) ** 2)) * eclipse_mask

    rng = np.random.default_rng(108)
    num_particles = 56
    p_r = rng.uniform(205.0, 560.0, num_particles)
    p_ang0 = rng.uniform(0.0, math.tau, num_particles)
    p_dir = rng.choice([-1.0, 1.0], num_particles)
    p_size = rng.uniform(2.0, 5.5, num_particles)
    p_cyan = rng.random(num_particles) > 0.35

    total_frames = int(round(duration_sec * TARGET_FPS))
    cx_full, cy_full = int(TARGET_W * 0.5), int(TARGET_H * 0.46)

    with VideoPipeWriter(out_path, TARGET_W, TARGET_H, TARGET_FPS, crf=20) as writer:
        for frame_idx in range(total_frames):
            t = frame_idx / float(TARGET_FPS)
            phase = (t / duration_sec) * math.tau

            # Domain-warped procedural liquid smoke field (strictly periodic in phase)
            warp1 = np.sin(nx * 3.1 + math.cos(phase) * 0.9 + ny * 1.8) + np.cos(ny * 2.7 - math.sin(phase) * 0.9)
            warp2 = np.sin(r * 5.2 - phase + warp1 * 1.4 + np.sin(ang * 3.0 + phase) * 0.6)
            smoke_cyan = np.clip(0.5 + 0.5 * warp2, 0.0, 1.0) ** 2.2
            smoke_violet = np.clip(0.5 + 0.5 * np.cos(r * 4.4 + phase + warp1 * 1.2 - ang * 2.0), 0.0, 1.0) ** 2.4
            flare = 0.72 + 0.28 * np.sin(ang * 4.0 + phase)

            c_weight = smoke_cyan * smoke_env * 0.74 + corona_base * flare * 0.96
            v_weight = smoke_violet * smoke_env * 0.68 + outer_halo * 0.30
            g_weight = corona_base * (0.45 + 0.55 * np.clip(np.cos(ang * 2.0 - phase), 0.0, 1.0))

            smoke_rgb = np.zeros((sh, sw, 3), dtype=np.float32)
            smoke_rgb[:, :, 0] = v_weight * 195.0 + g_weight * 235.0
            smoke_rgb[:, :, 1] = c_weight * 225.0 + g_weight * 175.0 + v_weight * 40.0
            smoke_rgb[:, :, 2] = c_weight * 255.0 + v_weight * 245.0 + g_weight * 60.0
            smoke_rgb *= eclipse_mask[:, :, None]

            frame = cv2.resize(
                np.clip(smoke_rgb, 0.0, 255.0).astype(np.uint8),
                (TARGET_W, TARGET_H),
                interpolation=cv2.INTER_CUBIC,
            )

            # 3D Cosmic Eclipse Rings: draw BACK half (180..360 deg) behind the black sphere
            ring1_angle = 20.0 + 6.0 * math.sin(phase)
            ring2_angle = -24.0 - 6.0 * math.cos(phase)

            ring_back = np.zeros((TARGET_H // 2, TARGET_W // 2, 3), dtype=np.uint8)
            cv2.ellipse(ring_back, (cx_full // 2, cy_full // 2), (165, 52), ring1_angle, 180, 360, (0, 229, 255), 3, lineType=cv2.LINE_AA)
            cv2.ellipse(ring_back, (cx_full // 2, cy_full // 2), (205, 64), ring2_angle, 180, 360, (212, 175, 55), 2, lineType=cv2.LINE_AA)
            ring_back_glow = cv2.GaussianBlur(ring_back, (0, 0), sigmaX=6, sigmaY=6)
            ring_back_full = cv2.resize(
                np.clip(ring_back.astype(np.uint16) + ring_back_glow.astype(np.uint16), 0, 255).astype(np.uint8),
                (TARGET_W, TARGET_H),
                interpolation=cv2.INTER_LINEAR,
            )
            frame = np.clip(frame.astype(np.uint16) + ring_back_full.astype(np.uint16), 0, 255).astype(np.uint8)

            # Eclipse pure #000000 moon sphere + razor-sharp luminous corona edge
            cv2.circle(frame, (cx_full, cy_full), 178, (0, 0, 0), -1, lineType=cv2.LINE_AA)
            cv2.circle(frame, (cx_full, cy_full), 182, (0, 235, 255), 3, lineType=cv2.LINE_AA)

            # 3D Cosmic Eclipse Rings: draw FRONT half (0..180 deg) in front of the black sphere
            ring_front = np.zeros((TARGET_H // 2, TARGET_W // 2, 3), dtype=np.uint8)
            cv2.ellipse(ring_front, (cx_full // 2, cy_full // 2), (165, 52), ring1_angle, 0, 180, (0, 238, 255), 3, lineType=cv2.LINE_AA)
            cv2.ellipse(ring_front, (cx_full // 2, cy_full // 2), (205, 64), ring2_angle, 0, 180, (235, 195, 80), 2, lineType=cv2.LINE_AA)
            ring_front_glow = cv2.GaussianBlur(ring_front, (0, 0), sigmaX=5, sigmaY=5)
            ring_front_full = cv2.resize(
                np.clip(ring_front.astype(np.uint16) + ring_front_glow.astype(np.uint16), 0, 255).astype(np.uint8),
                (TARGET_W, TARGET_H),
                interpolation=cv2.INTER_LINEAR,
            )
            frame = np.clip(frame.astype(np.uint16) + ring_front_full.astype(np.uint16), 0, 255).astype(np.uint8)

            # Drifting orbital particles
            for idx in range(num_particles):
                ang_p = p_ang0[idx] + p_dir[idx] * phase
                rad_p = p_r[idx] * (1.0 + 0.06 * math.sin(phase + idx))
                px = int(cx_full + math.cos(ang_p) * rad_p)
                py = int(cy_full + math.sin(ang_p) * rad_p * 1.18)
                if 0 <= px < TARGET_W and 0 <= py < TARGET_H:
                    col = (0, 235, 255) if p_cyan[idx] else (225, 185, 70)
                    cv2.circle(frame, (px, py), max(2, int(p_size[idx])), col, -1, lineType=cv2.LINE_AA)

            zoom = 1.03 + 0.03 * math.sin(phase)
            frame = apply_camera_transform(frame, 0.0, 0.0, zoom=zoom)
            writer.write_rgb(frame)


def main() -> None:
    parser = argparse.ArgumentParser(description="Generate AMOLED Liquid Smoke & Cosmic Eclipse MP4.")
    parser.add_argument(
        "--out",
        type=Path,
        default=OUTPUT_DIR / "abstract_cosmic_eclipse_4d.mp4",
        help="Output MP4 path",
    )
    parser.add_argument("--duration", type=float, default=4.0, help="Loop duration in seconds (default 4.0)")
    args = parser.parse_args()

    render_abstract_4d(args.out, args.duration)
    size_mb = args.out.stat().st_size / (1024.0 * 1024.0)
    print(f"[Abstract 4D] Saved {args.out} ({size_mb:.2f} MB)")


if __name__ == "__main__":
    main()
