import sys
import threading
import time
from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
from fastapi.staticfiles import StaticFiles
from pathlib import Path
from sqlalchemy import text, inspect as sa_inspect
from .database import engine, SessionLocal
from .models import Base
from .services.album_store import normalize_duplicate_added_at, backfill_audio_modes
from .services.tidal_service import tidal_service
from .services.tag_playlist_sync import reconcile_all as reconcile_all_tags
from .routers import auth, albums, tags, playlists, albumlists, tidal, progarchives

Base.metadata.create_all(bind=engine)

# Migration: progarchives_artists tabel aanmaken als die nog niet bestaat
with engine.connect() as _conn:
    _tables = sa_inspect(engine).get_table_names()
    if "progarchives_artists" not in _tables:
        _conn.execute(text("""
            CREATE TABLE progarchives_artists (
                id INTEGER PRIMARY KEY,
                name TEXT NOT NULL,
                name_lower TEXT NOT NULL,
                style TEXT,
                country TEXT
            )
        """))
        _conn.execute(text("CREATE INDEX ix_progarchives_artists_name_lower ON progarchives_artists (name_lower)"))
        _conn.commit()

# Migration: add genres column if missing
with engine.connect() as _conn:
    _cols = [c["name"] for c in sa_inspect(engine).get_columns("albums")]
    if "genres" not in _cols:
        _conn.execute(text("ALTER TABLE albums ADD COLUMN genres JSON"))
        _conn.commit()
    if "audio_modes" not in _cols:
        _conn.execute(text("ALTER TABLE albums ADD COLUMN audio_modes JSON"))
        _conn.commit()
    if "mbid" not in _cols:
        _conn.execute(text("ALTER TABLE albums ADD COLUMN mbid TEXT"))
        _conn.commit()
    if "review_links" not in _cols:
        _conn.execute(text("ALTER TABLE albums ADD COLUMN review_links JSON"))
        _conn.commit()
    if "artist_id" not in _cols:
        _conn.execute(text("ALTER TABLE albums ADD COLUMN artist_id TEXT"))
        _conn.commit()
    if "artist_mbid" not in _cols:
        _conn.execute(text("ALTER TABLE albums ADD COLUMN artist_mbid TEXT"))
        _conn.commit()
    _tag_cols = [c["name"] for c in sa_inspect(engine).get_columns("tags")]
    if "tidal_playlist_id" not in _tag_cols:
        _conn.execute(text("ALTER TABLE tags ADD COLUMN tidal_playlist_id TEXT"))
        _conn.commit()
    if "synced_album_ids" not in _tag_cols:
        _conn.execute(text("ALTER TABLE tags ADD COLUMN synced_album_ids JSON"))
        _conn.commit()

# Data-correctie: extra Tidal-edities van dezelfde versie (stereo/Atmos)
# erven de eerste importdatum
with SessionLocal() as _db:
    normalize_duplicate_added_at(_db)


def _startup_tidal_jobs():
    """Achtergrondtaken bij opstarten die Tidal nodig hebben, na elkaar:
    1. ontbrekende audio_modes ophalen (een request per album) en daarna de
       importdatums opnieuw corrigeren;
    2. tags als Tidal-playlists synchroniseren (voor de Android-app)."""
    if not tidal_service.is_logged_in():
        return
    try:
        with SessionLocal() as db:
            if backfill_audio_modes(db, tidal_service.get_album_audio_modes):
                normalize_duplicate_added_at(db)
    except Exception as e:
        print(f"audio_modes-backfill mislukt: {e}")
    reconcile_all_tags()


# Tags die in de Android-app zijn gewijzigd binnenhalen terwijl de desktop-app draait
TAG_SYNC_INTERVAL = 120


def _tidal_jobs():
    _startup_tidal_jobs()
    while True:
        time.sleep(TAG_SYNC_INTERVAL)
        if tidal_service.is_logged_in():
            reconcile_all_tags()


threading.Thread(target=_tidal_jobs, daemon=True).start()

app = FastAPI(title="Tidal Organizer", version="0.1.0")

app.add_middleware(
    CORSMiddleware,
    allow_origins=["http://localhost:5173", "http://localhost:8000"],
    allow_methods=["*"],
    allow_headers=["*"],
)

app.include_router(auth.router, prefix="/api")
app.include_router(albums.router, prefix="/api")
app.include_router(tags.router, prefix="/api")
app.include_router(playlists.router, prefix="/api")
app.include_router(albumlists.router, prefix="/api")
app.include_router(tidal.router, prefix="/api")
app.include_router(progarchives.router, prefix="/api")

# Serve built React app — works both in dev and as frozen exe
if getattr(sys, "frozen", False):
    frontend_dist = Path(sys._MEIPASS) / "frontend_dist"  # type: ignore[attr-defined]
else:
    frontend_dist = Path(__file__).parent.parent / "frontend" / "dist"

if frontend_dist.exists():
    app.mount("/", StaticFiles(directory=str(frontend_dist), html=True), name="static")
