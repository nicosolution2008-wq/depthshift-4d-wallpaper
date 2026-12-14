import json
import time
import uuid
from pathlib import Path
from typing import Optional

from fastapi import FastAPI, File, Form, HTTPException, UploadFile
from fastapi.staticfiles import StaticFiles

DATA_DIR = Path(__file__).resolve().parent / "data"
MEDIA_DIR = DATA_DIR / "media"
AVATARS_DIR = DATA_DIR / "avatars"
DB_FILE = DATA_DIR / "wallpapers.json"

DATA_DIR.mkdir(parents=True, exist_ok=True)
MEDIA_DIR.mkdir(parents=True, exist_ok=True)
AVATARS_DIR.mkdir(parents=True, exist_ok=True)

app = FastAPI(title="DepthShift 4D Community Wallpaper Server")
app.mount("/media", StaticFiles(directory=str(MEDIA_DIR)), name="media")
app.mount("/avatars", StaticFiles(directory=str(AVATARS_DIR)), name="avatars")


def load_db() -> list:
    if not DB_FILE.exists():
        return []
    try:
        return json.loads(DB_FILE.read_text(encoding="utf-8")).get("wallpapers", [])
    except Exception:
        return []


def save_db(items: list) -> None:
    DB_FILE.write_text(json.dumps({"version": 1, "wallpapers": items}, indent=2), encoding="utf-8")


@app.get("/health")
def health():
    return {"status": "ok", "count": len(load_db())}


@app.get("/wallpapers")
def list_wallpapers():
    return {"version": 1, "wallpapers": load_db()}


@app.post("/account/login")
def account_login(
    name: str = Form(...),
    gender: str = Form(...),
    dob: str = Form(...),
):
    key = f"{name.strip().lower()}|{gender.strip().lower()}|{dob.strip()}"
    items = load_db()
    user_uploads = [
        w for w in items
        if w.get("uploaderName", "").strip().lower() == name.strip().lower()
        and w.get("uploaderGender", "").strip().lower() == gender.strip().lower()
    ]
    return {"ok": True, "accountKey": key, "restoredCount": len(user_uploads), "uploads": user_uploads}


@app.post("/upload")
async def upload_wallpaper(
    title: str = Form(...),
    category: str = Form("Custom"),
    type: str = Form("video"),
    uploaderName: str = Form("Creator"),
    uploaderGender: str = Form("Other"),
    file: UploadFile = File(...),
    avatar: Optional[UploadFile] = File(None),
):
    raw = await file.read()
    if len(raw) == 0 or len(raw) > 50 * 1024 * 1024:
        raise HTTPException(status_code=400, detail="File must be between 1 byte and 50 MB")

    item_id = f"{int(time.time())}_{uuid.uuid4().hex[:8]}"
    is_video = type.lower() == "video"
    ext = "mp4" if is_video else "jpg"
    media_name = f"{item_id}.{ext}"
    (MEDIA_DIR / media_name).write_bytes(raw)

    avatar_url = ""
    if avatar is not None:
        avatar_bytes = await avatar.read()
        if 100 < len(avatar_bytes) <= 5 * 1024 * 1024:
            av_name = f"{item_id}_avatar.jpg"
            (AVATARS_DIR / av_name).write_bytes(avatar_bytes)
            avatar_url = f"/avatars/{av_name}"

    entry = {
        "id": item_id,
        "title": title[:48],
        "category": category,
        "type": "video" if is_video else "image",
        "videoUrl": f"/media/{media_name}",
        "thumbnailUrl": "" if is_video else f"/media/{media_name}",
        "uploaderName": uploaderName[:32],
        "uploaderGender": uploaderGender[:16],
        "uploaderAvatarUrl": avatar_url,
    }

    items = load_db()
    items.insert(0, entry)
    save_db(items)
    return {"ok": True, "wallpaper": entry}
