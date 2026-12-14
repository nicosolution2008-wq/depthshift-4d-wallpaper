# DepthShift 4D Community Upload Server

Lightweight FastAPI server that receives validated wallpapers + creator Name, Gender, and Avatar from the DepthShift 4D Android app and serves them to all app users.

## Free Cloud Deploy (Render / Railway / VPS)
1. Push this repository to GitHub.
2. Create a new **Web Service** on [Render](https://render.com) or [Railway](https://railway.app) pointing to the `server/` directory.
3. Build command: `pip install -r requirements.txt`
4. Start command: `uvicorn app:app --host 0.0.0.0 --port $PORT`
5. Paste your live URL (e.g. `https://depthshift-server.onrender.com`) into **Settings -> Community Upload Server** inside the app (or into `COMMUNITY_SERVER_URL` in `android-app/local.properties`).
