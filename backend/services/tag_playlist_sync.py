"""Tags publiceren als Tidal-playlists, zodat andere apps (de Android-app) ze kunnen lezen.

Contract:
- Tidal-playlistmap "Album-tags" bevat per tag een playlist "#<tagnaam>".
- Zo'n playlist bevat van elk album met die tag één representatieve track (track 1).
  Lezers koppelen track -> album via het album-ID van de track. Is een album niet meer
  beschikbaar op Tidal, dan staat er een track van de beschikbare versie (zelfde artiest +
  titel) in; lezers vallen daarom terug op artiest + titel.

Alles is idempotent: reconcile_tag brengt een playlist in lijn met de database.
Fouten worden gelogd en breken de tag-actie in de app nooit af.
"""
import threading
import traceback
from typing import Dict, List, Optional

from tidalapi.exceptions import ObjectNotFound

from ..database import SessionLocal
from ..models import Album, Tag
from .tidal_service import tidal_service

FOLDER_NAME = "Album-tags"
PLAYLIST_PREFIX = "#"
PLAYLIST_DESCRIPTION = (
    "Beheerd door TidalOrganizer: één track per album met deze tag. Niet handmatig wijzigen."
)
PAGE = 100

# Tag-acties komen snel achter elkaar binnen (meerdere klikken); voorkom dat twee
# synchronisaties tegelijk dezelfde playlist bewerken.
_lock = threading.Lock()


def _log(msg: str):
    print(f"[tag-sync] {msg}", flush=True)


def playlist_name(tag_name: str) -> str:
    return f"{PLAYLIST_PREFIX}{tag_name}"


def _session():
    return tidal_service.session


def _get_folder(create: bool = True):
    user = _session().user
    offset = 0
    while True:
        folders = user.favorites.playlist_folders(limit=50, offset=offset)
        for f in folders:
            if f.name == FOLDER_NAME:
                return f
        if len(folders) < 50:
            break
        offset += 50
    return user.create_folder(FOLDER_NAME) if create else None


def _folder_playlists(folder) -> list:
    result, offset = [], 0
    while True:
        page = folder.items(offset=offset, limit=50)
        result.extend(page)
        if len(page) < 50:
            return result
        offset += 50


def _get_or_create_playlist(tag: Tag, folder):
    session = _session()
    wanted = playlist_name(tag.name)
    playlist = None
    if tag.tidal_playlist_id:
        try:
            playlist = session.playlist(tag.tidal_playlist_id)
        except ObjectNotFound:
            playlist = None
    if playlist is None:
        # Database kwijt of oude koppeling: zoek op naam in de map
        playlist = next((p for p in _folder_playlists(folder) if p.name == wanted), None)
    if playlist is None:
        playlist = session.user.create_playlist(wanted, PLAYLIST_DESCRIPTION, parent_id=folder.id)
        try:
            playlist.set_playlist_private()
        except Exception:
            pass
        _log(f"playlist aangemaakt: {wanted}")
    elif playlist.name != wanted:
        playlist.edit(title=wanted, description=PLAYLIST_DESCRIPTION)
        _log(f"playlist hernoemd naar {wanted}")
    return playlist


def _playlist_tracks(playlist) -> list:
    result, offset = [], 0
    while True:
        page = playlist.tracks(limit=PAGE, offset=offset)
        result.extend(page)
        if len(page) < PAGE:
            return result
        offset += PAGE


def _representative_track(album: Album) -> Optional[tuple]:
    """(track_id, album_id van die track) of None."""
    tracks, alt = tidal_service.get_album_tracks_with_fallback(
        album.id, album.artist, album.title, album.num_tracks
    )
    if not tracks:
        return None
    first = next((t for t in tracks if t.get("track_num") == 1), tracks[0])
    return int(first["id"]), (alt["id"] if alt else album.id)


def _reconcile(db, tag: Tag, folder) -> Dict[str, int]:
    playlist = _get_or_create_playlist(tag, folder)
    if tag.tidal_playlist_id != playlist.id:
        tag.tidal_playlist_id = playlist.id
        db.commit()

    current = _playlist_tracks(playlist)
    present_album_ids = {str(t.album.id) for t in current if t.album}
    desired = {a.id: a for a in tag.albums}

    keep_album_ids = set(present_album_ids & desired.keys())
    to_add: List[int] = []
    for album_id, album in desired.items():
        if album_id in present_album_ids:
            continue
        try:
            rep = _representative_track(album)
        except Exception as e:
            _log(f"geen track voor {album.artist} - {album.title}: {e}")
            continue
        if rep is None:
            continue
        track_id, track_album_id = rep
        keep_album_ids.add(str(track_album_id))
        if str(track_album_id) not in present_album_ids:
            to_add.append(track_id)

    def stale_indices(tracks) -> List[int]:
        return [i for i, t in enumerate(tracks) if not t.album or str(t.album.id) not in keep_album_ids]

    # Verwijderen in rondes van max. 50 indices; na elke ronde schuiven de
    # posities op, dus steeds opnieuw de actuele inhoud ophalen.
    removed = 0
    stale = stale_indices(current)
    while stale:
        playlist.remove_by_indices(stale[:50])
        removed += len(stale[:50])
        stale = stale_indices(_playlist_tracks(playlist)) if len(stale) > 50 else []

    for start in range(0, len(to_add), 100):
        playlist.add([str(t) for t in to_add[start:start + 100]], limit=100)

    return {"added": len(to_add), "removed": removed}


def reconcile_tag(tag_id: int) -> Optional[Dict[str, int]]:
    """Breng de playlist van één tag in lijn met de database."""
    if not tidal_service.is_logged_in():
        return None
    with _lock, SessionLocal() as db:
        try:
            tag = db.query(Tag).filter(Tag.id == tag_id).first()
            if not tag:
                return None
            result = _reconcile(db, tag, _get_folder())
            if result["added"] or result["removed"]:
                _log(f"{playlist_name(tag.name)}: +{result['added']} -{result['removed']}")
            return result
        except Exception:
            _log(f"reconcile tag {tag_id} mislukt:\n{traceback.format_exc()}")
            return None


def delete_tag_playlist(playlist_id: Optional[str]):
    """Verwijder de playlist van een verwijderde tag."""
    if not playlist_id or not tidal_service.is_logged_in():
        return
    with _lock:
        try:
            _session().playlist(playlist_id).delete()
            _log(f"playlist {playlist_id} verwijderd")
        except ObjectNotFound:
            pass
        except Exception:
            _log(f"verwijderen playlist {playlist_id} mislukt:\n{traceback.format_exc()}")


def reconcile_all() -> Dict[str, Dict[str, int]]:
    """Alle tags synchroniseren en playlists van niet-bestaande tags opruimen."""
    if not tidal_service.is_logged_in():
        return {}
    summary: Dict[str, Dict[str, int]] = {}
    with _lock, SessionLocal() as db:
        try:
            folder = _get_folder()
            tags = db.query(Tag).order_by(Tag.name).all()
            for tag in tags:
                try:
                    summary[tag.name] = _reconcile(db, tag, folder)
                except Exception:
                    _log(f"reconcile {tag.name} mislukt:\n{traceback.format_exc()}")
            wanted_ids = {t.tidal_playlist_id for t in tags if t.tidal_playlist_id}
            for p in _folder_playlists(folder):
                if p.name and p.name.startswith(PLAYLIST_PREFIX) and p.id not in wanted_ids:
                    p.delete()
                    _log(f"verweesde playlist {p.name} verwijderd")
        except Exception:
            _log(f"volledige sync mislukt:\n{traceback.format_exc()}")
    changed = {k: v for k, v in summary.items() if v["added"] or v["removed"]}
    if changed:
        _log(f"sync klaar: {changed}")
    return summary
