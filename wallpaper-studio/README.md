# DepthShift 4D — Local Wallpaper Studio

Lightweight local Python + FFmpeg generator for **1080x1920 (9:16), 60fps, H.264 MP4 (< 8 MB)** live wallpapers optimized for laptops with integrated graphics.

## Quick Start (Uses Existing `rea-video-venv` or System Python)

Generate all 4 starter MP4 samples into `wallpaper-studio/output/`:

```powershell
$PY = "C:\Users\pc\Tools\rea-video-venv\Scripts\python.exe"
& $PY wallpaper-studio/make_anime_boom.py
& $PY wallpaper-studio/make_car_4d.py
& $PY wallpaper-studio/make_silly_smiles.py
& $PY wallpaper-studio/make_abstract_4d.py
```

*(If running in another Python environment, install dependencies first with `pip install -r wallpaper-studio/requirements.txt`.)*

## Using Your Own Downloaded Images & Stickers

1. **Anime Boom (`make_anime_boom.py`):**
   ```powershell
   & $PY wallpaper-studio/make_anime_boom.py --bg my_bg.jpg --fg my_character.png --fx my_lightning.png --out wallpaper-studio/output/my_anime_boom.mp4
   ```
2. **Spinning Wheel Car (`make_car_4d.py`):**
   ```powershell
   & $PY wallpaper-studio/make_car_4d.py --car my_jdm_car.png --wheel my_wheel_cutout.png --out wallpaper-studio/output/my_jdm_4d.mp4
   ```
3. **Silly Smiles AMOLED (`make_silly_smiles.py`):**
   ```powershell
   & $PY wallpaper-studio/make_silly_smiles.py --out wallpaper-studio/output/my_smiles.mp4
   ```
4. **Liquid Smoke & Cosmic Eclipse (`make_abstract_4d.py`):**
   ```powershell
   & $PY wallpaper-studio/make_abstract_4d.py --out wallpaper-studio/output/my_eclipse.mp4
   ```

## Adding Generated MP4s to the Android App

Copy any `.mp4` from `wallpaper-studio/output/` into:
`android-app/app/src/main/assets/wallpapers/samples/`

And add an entry inside `android-app/app/src/main/assets/wallpapers.json` (using `"category": "Anime Boom"`, `"3D Cars"`, `"Silly Smiles"`, or `"4D Parallax"`).
