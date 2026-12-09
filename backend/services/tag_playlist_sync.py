"""Tags tweerichtings synchroniseren met Tidal-playlists (gedeeld met de Android-app).

Contract:
- Tidal-playlistmap "Album-tags" bevat per tag een playlist "#<tagnaam>".
- Zo'n playlist bevat van elk album met die tag één representatieve track (track 1).
  Lezers koppelen track -> album via het album-ID van de track. Is een album niet meer
  beschikbaar op Tidal, dan staat er een track van de beschikbare versie (zelfde artiest +
  titel) in; lezers vallen daarom terug op artiest + titel.
- Zowel de desktop-app als de Android-app schrijven in deze playlists: tracks toevoegen of
  verwijderen, playlists aanmaken en (lege) playlists verwijderen.

Samenvoegen (driewegs): per tag bewaart de database de stand van de laatste sync
(Tag.synced_album_ids). Ten opzichte daarvan telt elke wijziging van een van beide kanten:
  - album stond er bij de laatste sync: blijft alleen als het in de database én in de
    playlist nog staat (verwijderd aan één kant = verwijderd);
  - album stond er niet: komt erbij als de database of de playlist het heeft.
Daarna worden database en playlist allebei op het resultaat gezet.

Fouten worden gelogd en breken de tag-actie in de app nooit af.
"""
import threading
import traceback
from typing import Dict, Iterable, List, Optional, Set, Tuple

from tidalapi.exceptions import ObjectNotFound

from ..database import SessionLocal
from ..models import Album, PendingPlaylistDeletion, Tag
from .tidal_service import tidal_service

FOLDER_NAME = "Album-tags"
PLAYLIST_PREFIX = "#"
PLAYLIST_DESCRIPTION = (
    "Beheerd door TidalOrganizer: één track per album met deze tag. Niet handmatig wijzigen."
)
PAGE = 100

# Tag-acties komen snel achter elkaar binnen (meerdere klikken) en er loopt een periodieke
# sync; voorkom dat twee synchronisaties tegelijk dezelfde playlist bewerken.
_lock = threading.Lock()

# (album-ID van de track, artiest, albumtitel); None voor een track zonder album
PlaylistEntry = Optional[Tuple[str, str, str]]


def _log(msg: str):
    print(f"[tag-sync] {msg}", flush=True)


def playlist_name(tag_name: str) -> str:
    return f"{PLAYLIST_PREFIX}{tag_name}"


def _norm(s: Optional[str]) -> str:
    return " ".join((s or "").lower().split())


def album_key(artist: Optional[str], title: Optional[str]) -> Tuple[str, str]:
    return _norm(artist), _norm(title)


# ---------- Pure samenvoeglogica (zonder Tidal te testen) ----------

class AlbumIndex:
    """Koppelt een playlist-track aan albums in de database: op ID, anders op artiest + titel."""

    def __init__(self, albums: Iterable[Tuple[str, Optional[str], Optional[str]]]):
        self.ids: Set[str] = set()
        self.by_key: Dict[Tuple[str, str], List[str]] = {}
        for album_id, artist, title in albums:
            self.ids.add(album_id)
            self.by_key.setdefault(album_key(artist, title), []).append(album_id)

    def map(self, entry: PlaylistEntry) -> List[str]:
        if entry is None:
            return []
        track_album_id, artist, title = entry
        if track_album_id in self.ids:
            return [track_album_id]
        return list(self.by_key.get(album_key(artist, title), []))


def merge(
    db_ids: Set[str],
    baseline: Optional[Dict[str, str]],
    entries: List[PlaylistEntry],
    index: AlbumIndex,
) -> Tuple[Set[str], Dict[str, str]]:
    """Gewenste albumset na samenvoegen, plus nieuw in de playlist gevonden albums
    (album_id -> album-ID van hun track). Zonder basis (nooit gesynct) wint de database."""
    if baseline is None:
        return set(db_ids), {}
    present = {e[0] for e in entries if e}
    known_reps = set(baseline.values())
    in_playlist = {a for a, rep in baseline.items() if rep in present}
    found: Dict[str, str] = {}
    for e in entries:
        if not e or e[0] in known_reps:
            continue
        for a in index.map(e):
            found.setdefault(a, e[0])
    in_playlist |= set(found)
    result = {a for a in db_ids | in_playlist if a not in baseline or (a in db_ids and a in in_playlist)}
    return result, found


def covered_reps(
    result: Set[str], baseline: Optional[Dict[str, str]], entries: List[PlaylistEntry], found: Dict[str, str]
) -> Dict[str, str]:
    """Albums uit het resultaat die al een track in de playlist hebben (album_id -> album-ID van de track)."""
    present = {e[0] for e in entries if e}
    covered: Dict[str, str] = {}
    for a in result:
        if baseline and baseline.get(a) in present:
            covered[a] = baseline[a]
        elif a in present:
            covered[a] = a
        elif a in found:
            covered[a] = found[a]
    return covered


def stale_indices(
    entries: List[PlaylistEntry], keep_reps: Set[str], baseline: Optional[Dict[str, str]], index: AlbumIndex
) -> List[int]:
    """Posities van tracks die weg moeten. Tracks van albums die (nog) niet in de database staan
    (bv. een nieuwe favoriet die in de Android-app is getagd) blijven staan."""
    known_reps = set((baseline or {}).values())
    stale = []
    for i, e in enumerate(entries):
        if e is None:
            stale.append(i)
        elif e[0] not in keep_reps and (e[0] in known_reps or index.map(e)):
            stale.append(i)
    return stale


def deleted_remotely(tag_db_ids: Set[str], baseline: Optional[Dict[str, str]]) -> bool:
    """Playlist is weg in Tidal: tag ook hier verwijderen, tenzij de tag sinds de laatste
    sync in de desktop-app is gewijzigd (dan wint die en komt de playlist terug)."""
    return baseline is not None and tag_db_ids == set(baseline)


# ---------- Tidal ----------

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


def _create_playlist(name: str, folder):
    playlist = _session().user.create_playlist(name, PLAYLIST_DESCRIPTION, parent_id=folder.id)
    try:
        playlist.set_playlist_private()
    except Exception:
        pass
    _log(f"playlist aangemaakt: {name}")
    return playlist


def _find_playlist(tag: Tag, folder, folder_playlists: Optional[list]):
    """(playlist of None, gevonden via het opgeslagen ID)."""
    if tag.tidal_playlist_id:
        try:
            return _session().playlist(tag.tidal_playlist_id), True
        except ObjectNotFound:
            pass
    # Nog niet gekoppeld, of database kwijt: zoek op naam in de map
    wanted = playlist_name(tag.name)
    playlists = folder_playlists if folder_playlists is not None else _folder_playlists(folder)
    return next((p for p in playlists if p.name == wanted), None), False


def _playlist_tracks(playlist) -> list:
    result, offset = [], 0
    while True:
        page = playlist.tracks(limit=PAGE, offset=offset)
        result.extend(page)
        if len(page) < PAGE:
            return result
        offset += PAGE


def _entries(tracks) -> List[PlaylistEntry]:
    result: List[PlaylistEntry] = []
    for t in tracks:
        album = getattr(t, "album", None)
        if not album or not album.id:
            result.append(None)
            continue
        artist = getattr(getattr(t, "artist", None), "name", None) or ""
        result.append((str(album.id), artist, album.name or ""))
    return result


def _representative_track(album: Album) -> Optional[tuple]:
    """(track_id, album_id van die track) of None."""
    tracks, alt = tidal_service.get_album_tracks_with_fallback(
        album.id, album.artist, album.title, album.num_tracks
    )
    if not tracks:
        return None
    first = next((t for t in tracks if t.get("track_num") == 1), tracks[0])
    return int(first["id"]), (alt["id"] if alt else album.id)


def _album_index(db) -> Tuple[Dict[str, Album], AlbumIndex]:
    albums = db.query(Album).all()
    return {a.id: a for a in albums}, AlbumIndex((a.id, a.artist, a.title) for a in albums)


def _reconcile(db, tag: Tag, folder, albums: Dict[str, Album], index: AlbumIndex,
               folder_playlists: Optional[list] = None) -> Optional[Dict[str, int]]:
    """Eén tag samenvoegen; None als de tag is verwijderd omdat zijn playlist weg is."""
    baseline: Optional[Dict[str, str]] = tag.synced_album_ids
    db_ids = {a.id for a in tag.albums}
    wanted = playlist_name(tag.name)

    playlist, linked = _find_playlist(tag, folder, folder_playlists)
    if playlist is None:
        if tag.tidal_playlist_id and deleted_remotely(db_ids, baseline):
            _log(f"{wanted} is in Tidal verwijderd: tag verwijderd")
            db.delete(tag)
            db.commit()
            return None
        playlist = _create_playlist(wanted, folder)
        baseline = None  # nieuwe, lege playlist: de database bepaalt de inhoud
    elif not linked:
        # Bestaande playlist met dezelfde naam (bv. tegelijk in de Android-app aangemaakt):
        # samenvoegen in plaats van de inhoud te overschrijven
        baseline = baseline or {}
    elif playlist.name != wanted:
        playlist.edit(title=wanted, description=PLAYLIST_DESCRIPTION)
        _log(f"playlist hernoemd naar {wanted}")
    if tag.tidal_playlist_id != playlist.id:
        tag.tidal_playlist_id = playlist.id
        db.commit()

    entries = _entries(_playlist_tracks(playlist))
    result, found = merge(db_ids, baseline, entries, index)
    result = {a for a in result if a in albums}

    pulled_add, pulled_remove = result - db_ids, db_ids - result
    if pulled_add or pulled_remove:
        tag.albums = [albums[a] for a in sorted(result)]
        db.commit()
        _log(f"{wanted} uit Tidal: +{len(pulled_add)} -{len(pulled_remove)}")

    covered = covered_reps(result, baseline, entries, found)
    present = {e[0] for e in entries if e}
    to_add: List[int] = []
    for album_id in sorted(result - covered.keys()):
        album = albums[album_id]
        try:
            rep = _representative_track(album)
        except Exception as e:
            _log(f"geen track voor {album.artist} - {album.title}: {e}")
            continue
        if rep is None:
            continue
        track_id, track_album_id = rep
        covered[album_id] = str(track_album_id)
        if str(track_album_id) not in present:
            present.add(str(track_album_id))
            to_add.append(track_id)

    # Verwijderen in rondes van max. 50 indices; na elke ronde schuiven de
    # posities op, dus steeds opnieuw de actuele inhoud ophalen.
    keep = set(covered.values())
    removed = 0
    stale = stale_indices(entries, keep, baseline, index)
    while stale:
        playlist.remove_by_indices(stale[:50])
        removed += len(stale[:50])
        if len(stale) <= 50:
            break
        stale = stale_indices(_entries(_playlist_tracks(playlist)), keep, baseline, index)

    for start in range(0, len(to_add), 100):
        playlist.add([str(t) for t in to_add[start:start + 100]], limit=100)

    tag.synced_album_ids = {a: covered[a] for a in sorted(covered)}
    db.commit()
    return {"added": len(to_add), "removed": removed, "pulled_added": len(pulled_add),
            "pulled_removed": len(pulled_remove)}


def _changed(result: Optional[Dict[str, int]]) -> bool:
    return result is None or any(result.values())


def reconcile_tag(tag_id: int) -> Optional[Dict[str, int]]:
    """Eén tag samenvoegen met zijn playlist."""
    if not tidal_service.is_logged_in():
        return None
    with _lock, SessionLocal() as db:
        try:
            tag = db.query(Tag).filter(Tag.id == tag_id).first()
            if not tag:
                return None
            albums, index = _album_index(db)
            name = playlist_name(tag.name)
            result = _reconcile(db, tag, _get_folder(), albums, index)
            if result and (result["added"] or result["removed"]):
                _log(f"{name}: +{result['added']} -{result['removed']}")
            return result
        except Exception:
            _log(f"reconcile tag {tag_id} mislukt:\n{traceback.format_exc()}")
            return None


def queue_playlist_deletion(db, playlist_id: Optional[str]):
    """Onthoud dat deze playlist weg moet (bij een verwijderde tag), vóór de commit van die tag."""
    if playlist_id and not db.get(PendingPlaylistDeletion, playlist_id):
        db.add(PendingPlaylistDeletion(playlist_id=playlist_id))


def _delete_playlist(db, playlist_id: str):
    try:
        _session().playlist(playlist_id).delete()
        _log(f"playlist {playlist_id} verwijderd")
    except ObjectNotFound:
        pass
    pending = db.get(PendingPlaylistDeletion, playlist_id)
    if pending:
        db.delete(pending)
        db.commit()


def delete_tag_playlist(playlist_id: Optional[str]):
    """Verwijder de playlist van een verwijderde tag (blijft in de wachtrij als dat mislukt)."""
    if not playlist_id or not tidal_service.is_logged_in():
        return
    with _lock, SessionLocal() as db:
        try:
            _delete_playlist(db, playlist_id)
        except Exception:
            _log(f"verwijderen playlist {playlist_id} mislukt:\n{traceback.format_exc()}")


def reconcile_all() -> Dict[str, Dict[str, int]]:
    """Alle tags samenvoegen, in Tidal aangemaakte tags importeren en playlists van
    in de desktop-app verwijderde tags opruimen."""
    if not tidal_service.is_logged_in():
        return {}
    summary: Dict[str, Dict[str, int]] = {}
    with _lock, SessionLocal() as db:
        try:
            for pending in db.query(PendingPlaylistDeletion).all():
                try:
                    _delete_playlist(db, pending.playlist_id)
                except Exception:
                    _log(f"verwijderen playlist {pending.playlist_id} mislukt:\n{traceback.format_exc()}")
            pending_ids = {p.playlist_id for p in db.query(PendingPlaylistDeletion).all()}

            folder = _get_folder()
            folder_playlists = _folder_playlists(folder)
            albums, index = _album_index(db)
            for tag in db.query(Tag).order_by(Tag.name).all():
                name = tag.name
                try:
                    result = _reconcile(db, tag, folder, albums, index, folder_playlists)
                    summary[name] = result if result is not None else {"deleted": 1}
                except Exception:
                    db.rollback()
                    _log(f"reconcile {name} mislukt:\n{traceback.format_exc()}")

            # Playlists in de map zonder tag: in de Android-app aangemaakt
            linked = {t.tidal_playlist_id for t in db.query(Tag).all() if t.tidal_playlist_id}
            names = {t.name for t in db.query(Tag).all()}
            for p in folder_playlists:
                tag_name = (p.name or "")[len(PLAYLIST_PREFIX):]
                if (not (p.name or "").startswith(PLAYLIST_PREFIX) or not tag_name
                        or p.id in linked or p.id in pending_ids or tag_name in names):
                    continue
                tag = Tag(name=tag_name, tidal_playlist_id=p.id, synced_album_ids={})
                db.add(tag)
                db.commit()
                names.add(tag_name)
                _log(f"tag {tag_name} uit Tidal geïmporteerd")
                try:
                    summary[tag_name] = _reconcile(db, tag, folder, albums, index, folder_playlists) or {}
                except Exception:
                    db.rollback()
                    _log(f"import {tag_name} mislukt:\n{traceback.format_exc()}")
        except Exception:
            _log(f"volledige sync mislukt:\n{traceback.format_exc()}")
    changed = {k: v for k, v in summary.items() if _changed(v)}
    if changed:
        _log(f"sync klaar: {changed}")
    return summary
