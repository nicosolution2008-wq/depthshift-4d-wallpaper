#!/usr/bin/env python3
"""
Anime "Boom" Unlock Generator (1080x1920, 60fps, H.264 < 8 MB).

Timeline (default 4.5s = 270 frames):
  - 0.0s .. 0.5s (Boom Intro):
      * Foreground anime character slams in: scale 0.2x -> 1.15x -> 1.0x
      * Additive neon flash + expanding cyan/magenta shockwave ring
      * Speed-line / lightning sticker burst + decaying camera shake
  - 0.5s .. 4.5s (4.0s Seamless Floating Aura Loop):
      * Smooth sinusoidal vertical hover & subtle scale breath
      * Pulsing cyan/magenta aura halo behind character + rising energy sparks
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
    composite_rgba_onto_rgb,
    ensure_anime_starter_assets,
    load_center_crop_rgb,
    load_rgba_fit,
)


def compute_boom_scale(t: float, intro_sec: float = 0.5) -> float:
    """Scale curve: 0.2x -> 1.15x (at 0.26s) -> 1.0x (at 0.50s)."""
    if t >= intro_sec:
        return 1.0
    split = intro_sec * 0.52
    if t <= split:
        u = t / split
        eased = 1.0 - (1.0 - u) ** 3
        return 0.20 + (1.15 - 0.20) * eased
    u = (t - split) / (intro_sec - split)
    eased = u * u * (3.0 - 2.0 * u)
    return 1.15 + (1.00 - 1.15) * eased


def build_ring_lut() -> np.ndarray:
    """Precompute radial distance grid at half-res (540x960) for fast shockwave/aura effects."""
    hh, hw = TARGET_H // 2, TARGET_W // 2
    yy, xx = np.mgrid[0:hh, 0:hw].astype(np.float32)
    return np.hypot(xx - hw * 0.5, yy - hh * 0.48)


def render_anime_boom(
    bg_path: Path,
    fg_path: Path,
    fx_path: Path,
    out_path: Path,
    intro_sec: float = 0.5,
    loop_sec: float = 4.0,
) -> None:
    base_bg = load_center_crop_rgb(bg_path, TARGET_W, TARGET_H)
    fg_rgba = load_rgba_fit(fg_path, max_w=960, max_h=1520)
    fx_rgba = load_rgba_fit(fx_path, max_w=1080, max_h=1920)

    total_sec = intro_sec + loop_sec
    total_frames = int(round(total_sec * TARGET_FPS))
    dist_half = build_ring_lut()
    hh, hw = dist_half.shape

    # Precompute deterministic floating aura sparks (seamless periodic loop)
    rng = np.random.default_rng(42)
    num_sparks = 36
    spark_x = rng.uniform(0.08, 0.92, num_sparks) * TARGET_W
    spark_y0 = rng.uniform(0.0, 1.0, num_sparks) * TARGET_H
    spark_speed = rng.integers(1, 3, num_sparks)  # integer cycles per loop for seamless wrap
    spark_rad = rng.uniform(3.0, 8.5, num_sparks)
    spark_phase = rng.uniform(0.0, math.tau, num_sparks)
    spark_is_cyan = rng.random(num_sparks) > 0.4

    with VideoPipeWriter(out_path, TARGET_W, TARGET_H, TARGET_FPS, crf=20) as writer:
        for frame_idx in range(total_frames):
            t = frame_idx / float(TARGET_FPS)
            in_intro = t < intro_sec
            loop_phase = ((t - intro_sec) / loop_sec) * math.tau if not in_intro else 0.0

            # 1. Background subtle depth breathing
            bg_zoom = 1.03 + (0.04 * (1.0 - t / intro_sec) if in_intro else 0.015 * math.sin(loop_phase))
            frame = apply_camera_transform(base_bg, 0.0, 0.0, zoom=bg_zoom)

            # 2. Additive aura halo & Boom shockwave ring (computed at half-res, upscaled smoothly)
            glow_half = np.zeros((hh, hw, 3), dtype=np.float32)

            if in_intro:
                u = t / intro_sec
                ring_r = 45.0 + u * 640.0
                ring_band = np.exp(-(((dist_half - ring_r) / (18.0 + 20.0 * u)) ** 2))
                ring_fade = max(0.0, 1.0 - u) ** 0.7
                glow_half[:, :, 0] += ring_band * 255.0 * ring_fade
                glow_half[:, :, 1] += ring_band * 240.0 * ring_fade
                glow_half[:, :, 2] += ring_band * 255.0 * ring_fade

                # Central Boom core burst
                core = np.exp(-((dist_half / (160.0 + 180.0 * u)) ** 2)) * (1.0 - u)
                glow_half[:, :, 0] += core * 140.0
                glow_half[:, :, 1] += core * 220.0
                glow_half[:, :, 2] += core * 255.0
            else:
                # Smooth pulsing aura halo behind floating anime character
                pulse = 0.65 + 0.35 * math.sin(loop_phase)
                aura_r = 250.0 + 28.0 * math.sin(loop_phase)
                aura = np.exp(-((dist_half / aura_r) ** 2)) * 0.55 * pulse
                glow_half[:, :, 0] += aura * 165.0
                glow_half[:, :, 1] += aura * 205.0
                glow_half[:, :, 2] += aura * 255.0

            glow_full = cv2.resize(glow_half, (TARGET_W, TARGET_H), interpolation=cv2.INTER_LINEAR)
            frame = np.clip(frame.astype(np.float32) + glow_full, 0.0, 255.0).astype(np.uint8)

            # 3. Speed-line / lightning sticker overlay (strong burst in Boom intro, subtle pulse in loop)
            if in_intro:
                fx_opacity = 0.92 * (1.0 - (t / intro_sec) ** 1.6)
                fx_scale = 0.90 + 0.35 * (t / intro_sec)
                fx_rot = (t / intro_sec) * 8.0
            else:
                fx_opacity = 0.20 + 0.14 * math.sin(loop_phase * 2.0)
                fx_scale = 1.04 + 0.03 * math.sin(loop_phase)
                fx_rot = 0.0

            frame = composite_rgba_onto_rgb(
                frame,
                fx_rgba,
                center_x=TARGET_W * 0.5,
                center_y=TARGET_H * 0.5,
                scale=fx_scale,
                angle_deg=fx_rot,
                opacity=fx_opacity,
                additive=True,
            )

            # 4. Foreground anime character (0.2x -> 1.15x -> 1.0x Boom slam, then 4s hover loop)
            boom_scale = compute_boom_scale(t, intro_sec)
            if in_intro:
                hover_y = 0.0
                loop_scale = 1.0
                fg_alpha = min(1.0, t / 0.10)
            else:
                hover_y = math.sin(loop_phase) * 20.0
                loop_scale = 1.0 + 0.018 * math.sin(loop_phase)
                fg_alpha = 1.0

            frame = composite_rgba_onto_rgb(
                frame,
                fg_rgba,
                center_x=TARGET_W * 0.5,
                center_y=TARGET_H * 0.54 + hover_y,
                scale=boom_scale * loop_scale,
                angle_deg=0.0 if in_intro else 1.1 * math.sin(loop_phase),
                opacity=fg_alpha,
                additive=False,
            )

            # 5. Seamless rising energy sparks (drawn on additive glow layer so zero dark dots appear)
            spark_layer = np.zeros((TARGET_H, TARGET_W, 3), dtype=np.uint8)
            for s_idx in range(num_sparks):
                frac = ((t - intro_sec) / loop_sec) * spark_speed[s_idx] if not in_intro else (t / loop_sec)
                sy = (spark_y0[s_idx] - frac * TARGET_H) % TARGET_H
                sx = spark_x[s_idx] + math.sin(loop_phase + spark_phase[s_idx]) * 18.0
                alpha = 0.55 + 0.45 * math.sin(loop_phase * 2.0 + spark_phase[s_idx])
                col = (
                    int(45 * alpha),
                    int(235 * alpha),
                    int(255 * alpha),
                ) if spark_is_cyan[s_idx] else (
                    int(255 * alpha),
                    int(75 * alpha),
                    int(190 * alpha),
                )
                cv2.circle(
                    spark_layer,
                    (int(sx), int(sy)),
                    max(2, int(spark_rad[s_idx])),
                    col,
                    thickness=-1,
                    lineType=cv2.LINE_AA,
                )
            frame = np.clip(frame.astype(np.uint16) + spark_layer.astype(np.uint16), 0, 255).astype(np.uint8)

            # 6. Boom impact flash + decaying camera shake (0.0s .. 0.5s)
            if in_intro:
                flash = math.exp(-((t - 0.16) / 0.09) ** 2) * 0.42
                if flash > 0.01:
                    frame = np.clip(
                        frame.astype(np.float32) + flash * 255.0,
                        0.0,
                        255.0,
                    ).astype(np.uint8)
                decay = (1.0 - t / intro_sec) ** 1.4
                shake_x = math.sin(t * 95.0) * 26.0 * decay
                shake_y = math.cos(t * 115.0) * 22.0 * decay
                frame = apply_camera_transform(frame, shake_x, shake_y, zoom=1.02)

            writer.write_rgb(frame)


def main() -> None:
    default_bg, default_fg, default_fx = ensure_anime_starter_assets()
    parser = argparse.ArgumentParser(description="Generate Anime Boom 4D live wallpaper MP4.")
    parser.add_argument("--bg", type=Path, default=default_bg, help="Background image path")
    parser.add_argument("--fg", type=Path, default=default_fg, help="Foreground anime PNG cutout")
    parser.add_argument("--fx", type=Path, default=default_fx, help="Speed-line / lightning sticker PNG")
    parser.add_argument(
        "--out",
        type=Path,
        default=OUTPUT_DIR / "anime_boom_4d.mp4",
        help="Output MP4 path",
    )
    parser.add_argument("--intro", type=float, default=0.5, help="Boom intro seconds (default 0.5)")
    parser.add_argument("--loop", type=float, default=4.0, help="Aura loop seconds (default 4.0)")
    args = parser.parse_args()

    render_anime_boom(args.bg, args.fg, args.fx, args.out, args.intro, args.loop)
    size_mb = args.out.stat().st_size / (1024.0 * 1024.0)
    print(f"[Anime Boom] Saved {args.out} ({size_mb:.2f} MB)")


if __name__ == "__main__":
    main()
