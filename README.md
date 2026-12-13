# DepthShift 4D

A 100% offline Android 3D/4D Parallax & Character Live Wallpaper app built with Kotlin and OpenGL ES 2.0, paired with a keyless GitHub Actions AI asset pipeline.

## Features
- **3D / 4D Depth Parallax:** Real-time OpenGL ES 2.0 depth-map UV displacement driven by `SensorManager` (`TYPE_ROTATION_VECTOR`) with low-pass smoothing, plus an independent higher-speed 4D foreground cutout layer.
- **Unlock Entrance Animation:** Every unlock (`Intent.ACTION_USER_PRESENT`) triggers a 600ms cubic ease-out slide-in, zoom-in, and fade-in animation for the foreground character or car.
- **Auto-Switch on Unlock:** Automatically advances to the next enabled wallpaper on every unlock without repeating back-to-back when multiple wallpapers are enabled.
- **Full User Control:** Material 3 dark-mode (`#050505`) settings UI with category switches (`Anime`, `Cars`, `Nature`, `Business`, `Custom`), a 2-column thumbnail grid with per-wallpaper checkboxes, gallery photo/MP4 video import (`OpenMultipleDocuments`), and an instant "Test Next Wallpaper" button.
- **100% Offline & Private:** Zero `INTERNET` permission, zero analytics, zero ads, and near-zero idle battery drain (sensors, video, and GL thread pause immediately when hidden).

## Repository Layout
- `scripts/fetch_media.py` — Keyless media fetcher (Wallhaven.cc SFW API, Nekos.best) + procedural AMOLED Business art generator.
- `scripts/prepare_assets.py` — CPU-only Depth Anything V2 depth-map generator + `rembg` (`isnet-anime` / `isnet-general-use`) foreground cutout extractor.
- `android-app/` — Offline Kotlin Android project (`com.depthshift.wallpaper`, `compileSdk = 34`, `minSdk = 26`).
- `.github/workflows/build-release.yml` — Automated cloud build that fetches media, runs AI depth/cutout processing, compiles the debug APK, uploads the artifact, and publishes the `v1.0-latest` GitHub Release.

## Cloud Build (GitHub Actions)
Push this repository to GitHub on the `main` branch (or trigger **Build and Release DepthShift 4D** manually via **Actions -> Run workflow**). The workflow will:
1. Cache HuggingFace and U2Net model weights.
2. Fetch and process all wallpapers into `android-app/app/src/main/assets/wallpapers/`.
3. Build `app-debug.apk` and publish it to the `v1.0-latest` GitHub Release and workflow artifacts.
