#!/usr/bin/env python3
"""
Spinning Wheel JDM / Cyberpunk Car 4D Generator (1080x1920, 60fps, H.264 < 8 MB).

Features:
  - Continuous 360-degree high-speed wheel rotation with rotational motion blur
  - Scrolling wet-street neon cyan/magenta reflections on pure dark asphalt
  - Subtle blue/gold exhaust flame pulse + high-RPM micro camera shake
  - Accepts any car body PNG + wheel PNG cutout via --car and --wheel
"""

from __future__ import annotations

import argparse
import math
from pathlib import Path
from typing import Tuple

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
    ensure_car_starter_assets,
    load_rgba_fit,
)


def make_motion_blurred_wheel(wheel_rgba: np.ndarray, sub_steps: int = 5, arc_deg: float = 18.0) -> np.ndarray:
    """Bake directional rotational blur into the wheel sprite so 60fps spin looks razor-smooth."""
    oh, ow = wheel_rgba.shape[:2]
    acc = np.zeros((oh, ow, 4), dtype=np.float32)
    for k in range(sub_steps):
        ang = -arc_deg * 0.5 + (k / max(1, sub_steps - 1)) * arc_deg
        mat = cv2.getRotationMatrix2D((ow * 0.5, oh * 0.5), ang, 1.0)
        rot = cv2.warpAffine(
            wheel_rgba,
            mat,
            (ow, oh),
            flags=cv2.INTER_LINEAR,
            borderMode=cv2.BORDER_CONSTANT,
            borderValue=(0, 0, 0, 0),
        )
        acc += rot.astype(np.float32)
    return np.clip(acc / float(sub_steps), 0, 255).astype(np.uint8)


def build_skyline_backdrop() -> np.ndarray:
    """Create dark cyberpunk city night backdrop with wet-road horizon at y=1180."""
    hh, hw = TARGET_H // 2, TARGET_W // 2
    yy, xx = np.mgrid[0:hh, 0:hw].astype(np.float32)
    bg = np.zeros((hh, hw, 3), dtype=np.float32)
    bg[:, :, 0] = 3.0
    bg[:, :, 1] = 4.0
    bg[:, :, 2] = 9.0

    # Neon horizon glow
    horizon_y = hh * 0.61
    band = np.exp(-(((yy - horizon_y) / 95.0) ** 2))
    bg[:, :, 0] += band * 55.0
    bg[:, :, 1] += band * 125.0
    bg[:, :, 2] += band * 195.0

    img_full = cv2.resize(np.clip(bg, 0, 255).astype(np.uint8), (TARGET_W, TARGET_H), interpolation=cv2.INTER_LINEAR)

    # Distant neon city towers above horizon
    rng = np.random.default_rng(7)
    for x in range(0, TARGET_W, 74):
        bh = int(rng.integers(140, 440))
        bw = int(rng.integers(46, 68))
        y0 = 1170 - bh
        cv2.rectangle(img_full, (x, y0), (x + bw, 1170), (10, 14, 24), -1)
        if x % 148 == 0:
            cv2.line(img_full, (x + 12, y0 + 20), (x + 12, 1150), (0, 210, 240), 2)
        else:
            cv2.line(img_full, (x + bw - 14, y0 + 35), (x + bw - 14, 1150), (220, 40, 130), 2)

    # Dark wet asphalt below y=1170
    cv2.rectangle(img_full, (0, 1170), (TARGET_W, TARGET_H), (4, 5, 9), -1)
    cv2.line(img_full, (0, 1170), (TARGET_W, 1170), (0, 229, 255), 3)
    return img_full


def render_car_4d(
    car_path: Path,
    wheel_path: Path,
    out_path: Path,
    duration_sec: float = 4.0,
    wheel_rel_positions: Tuple[Tuple[float, float], Tuple[float, float]] = ((0.240, 0.690), (0.710, 0.690)),
) -> None:
    backdrop = build_skyline_backdrop()
    car_rgba = load_rgba_fit(car_path, max_w=960, max_h=540)
    wheel_raw = load_rgba_fit(wheel_path, max_w=166, max_h=166)
    wheel_blurred = make_motion_blurred_wheel(wheel_raw, sub_steps=6, arc_deg=22.0)

    car_h, car_w = car_rgba.shape[:2]
    car_cx = TARGET_W * 0.5
    car_cy = 1045.0

    # Wheel centers derived cleanly relative to car bounding box
    rear_wx = car_cx - car_w * 0.5 + car_w * wheel_rel_positions[0][0]
    rear_wy = car_cy - car_h * 0.5 + car_h * wheel_rel_positions[0][1]
    front_wx = car_cx - car_w * 0.5 + car_w * wheel_rel_positions[1][0]
    front_wy = car_cy - car_h * 0.5 + car_h * wheel_rel_positions[1][1]

    total_frames = int(round(duration_sec * TARGET_FPS))

    # Precompute scrolling wet-asphalt reflection streaks
    rng = np.random.default_rng(19)
    num_streaks = 28
    streak_y = rng.integers(1200, TARGET_H - 30, num_streaks)
    streak_x0 = rng.uniform(0, TARGET_W, num_streaks)
    streak_len = rng.integers(90, 280, num_streaks)
    streak_speed = rng.integers(2, 5, num_streaks)  # integer multiples for seamless loop
    streak_cyan = rng.random(num_streaks) > 0.42

    with VideoPipeWriter(out_path, TARGET_W, TARGET_H, TARGET_FPS, crf=20) as writer:
        for frame_idx in range(total_frames):
            t = frame_idx / float(TARGET_FPS)
            phase = (t / duration_sec) * math.tau

            frame = backdrop.copy()
            glow_half = np.zeros((TARGET_H // 2, TARGET_W // 2, 3), dtype=np.uint8)

            # 1. Wet-street neon reflections + speed streaks (soft blurred glow + crisp highlight)
            for idx in range(num_streaks):
                sx = int((streak_x0[idx] - (t / duration_sec) * streak_speed[idx] * TARGET_W) % (TARGET_W + 300)) - 150
                sy = int(streak_y[idx])
                col = (0, 210, 255) if streak_cyan[idx] else (245, 45, 150)
                cv2.line(
                    glow_half,
                    (sx // 2, sy // 2),
                    ((sx + int(streak_len[idx])) // 2, sy // 2),
                    col,
                    3,
                    lineType=cv2.LINE_AA,
                )

            # 2. Soft neon underglow + wet asphalt mirror reflection
            underglow_y = int(car_cy + car_h * 0.34)
            cv2.ellipse(
                glow_half,
                (int(car_cx) // 2, underglow_y // 2),
                (190, 18),
                0,
                0,
                360,
                (0, 185, 230),
                -1,
                lineType=cv2.LINE_AA,
            )
            cv2.ellipse(
                glow_half,
                (int(car_cx) // 2, (underglow_y + 72) // 2),
                (160, 26),
                0,
                0,
                360,
                (140, 35, 120),
                -1,
                lineType=cv2.LINE_AA,
            )

            # 3. Suspension micro-bounce + attached exhaust flame glow
            bounce_y = math.sin(phase * 6.0) * 3.5 + math.sin(phase * 14.0) * 1.5
            ex_x = int(car_cx - car_w * 0.435)
            ex_y = int(car_cy + car_h * 0.175 + bounce_y)
            flame_pulse = 0.5 + 0.5 * math.sin(phase * 12.0)
            flame_len = int(64 + 78 * (flame_pulse ** 2))
            flame_col = (255, 130, 30) if flame_pulse > 0.72 else (0, 215, 255)
            flame_pts_half = np.array(
                [
                    [ex_x // 2, (ex_y - 10) // 2],
                    [(ex_x - flame_len) // 2, ex_y // 2],
                    [ex_x // 2, (ex_y + 10) // 2],
                ],
                dtype=np.int32,
            )
            cv2.fillPoly(glow_half, [flame_pts_half], flame_col, lineType=cv2.LINE_AA)

            glow_blurred = cv2.GaussianBlur(glow_half, (0, 0), sigmaX=12, sigmaY=12)
            glow_full = cv2.resize(glow_blurred, (TARGET_W, TARGET_H), interpolation=cv2.INTER_LINEAR)
            frame = np.clip(frame.astype(np.uint16) + glow_full.astype(np.uint16), 0, 255).astype(np.uint8)

            # Sharp inner exhaust core attached directly to exhaust tip
            core_len = int(flame_len * 0.65)
            core_pts = np.array(
                [
                    [ex_x, ex_y - 6],
                    [ex_x - core_len, ex_y],
                    [ex_x, ex_y + 6],
                ],
                dtype=np.int32,
            )
            cv2.fillPoly(frame, [core_pts], (255, 250, 235), lineType=cv2.LINE_AA)

            # 4. Composite JDM/Cyberpunk car body
            frame = composite_rgba_onto_rgb(
                frame,
                car_rgba,
                center_x=car_cx,
                center_y=car_cy + bounce_y,
                scale=1.0,
                angle_deg=0.0,
                opacity=1.0,
            )

            # 5. Continuous 360-degree high-speed spinning wheels (integer rotations per loop)
            wheel_angle = -(t / duration_sec) * 360.0 * 10.0  # 10 full revolutions per 4s loop
            frame = composite_rgba_onto_rgb(
                frame,
                wheel_blurred,
                center_x=rear_wx,
                center_y=rear_wy + bounce_y,
                scale=1.0,
                angle_deg=wheel_angle,
                opacity=1.0,
            )
            frame = composite_rgba_onto_rgb(
                frame,
                wheel_blurred,
                center_x=front_wx,
                center_y=front_wy + bounce_y,
                scale=1.0,
                angle_deg=wheel_angle,
                opacity=1.0,
            )

            # 6. Subtle high-RPM camera shake
            shake_x = math.sin(phase * 16.0) * 3.0
            shake_y = math.cos(phase * 22.0) * 2.5
            frame = apply_camera_transform(frame, shake_x, shake_y, zoom=1.02)

            writer.write_rgb(frame)


def main() -> None:
    default_car, default_wheel = ensure_car_starter_assets()
    parser = argparse.ArgumentParser(description="Generate Spinning Wheel 4D Car live wallpaper MP4.")
    parser.add_argument("--car", type=Path, default=default_car, help="Car body PNG/image path")
    parser.add_argument("--wheel", type=Path, default=default_wheel, help="Wheel PNG cutout path")
    parser.add_argument(
        "--out",
        type=Path,
        default=OUTPUT_DIR / "car_spinning_4d.mp4",
        help="Output MP4 path",
    )
    parser.add_argument("--duration", type=float, default=4.0, help="Loop duration in seconds (default 4.0)")
    args = parser.parse_args()

    render_car_4d(args.car, args.wheel, args.out, args.duration)
    size_mb = args.out.stat().st_size / (1024.0 * 1024.0)
    print(f"[Car 4D] Saved {args.out} ({size_mb:.2f} MB)")


if __name__ == "__main__":
    main()
