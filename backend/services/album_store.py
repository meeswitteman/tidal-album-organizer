from datetime import datetime
from typing import Callable, Iterable, Optional

from sqlalchemy import func
from sqlalchemy.orm import Session

from ..models import Album

# Tidal heeft vaak meerdere album-ID's voor hetzelfde album (heruitgaven,
# regio's, stereo vs. Dolby Atmos). Een extra ID van een versie die al in de
# bibliotheek staat is geen nieuwe import en erft daarom de eerste
# importdatum. Stereo en Atmos gelden als aparte versies met elk een eigen
# importdatum.


def version_kind(audio_modes: Optional[Iterable[str]]) -> Optional[str]:
    """'atmos', 'stereo', of None als de audiomodus (nog) onbekend is."""
    if not audio_modes:
        return None
    return "atmos" if "DOLBY_ATMOS" in audio_modes else "stereo"


def _version_key(artist: Optional[str], title: Optional[str], audio_modes) -> Optional[tuple]:
    kind = version_kind(audio_modes)
    if kind is None or not title:
        return None
    return ((artist or "").lower(), title.lower(), kind)


def _first_added_at(db: Session, artist: Optional[str], title: Optional[str], audio_modes) -> Optional[datetime]:
    """Vroegste importdatum van een bestaand album van dezelfde versie."""
    key = _version_key(artist, title, audio_modes)
    if key is None:
        return None
    candidates = (
        db.query(Album.added_at, Album.audio_modes)
        .filter(
            func.lower(func.coalesce(Album.artist, "")) == key[0],
            func.lower(Album.title) == key[1],
            Album.added_at.isnot(None),
        )
        .all()
    )
    dates = [added for added, modes in candidates if version_kind(modes) == key[2]]
    return min(dates) if dates else None


def new_album(db: Session, data: dict, synced_at: Optional[datetime] = None) -> Album:
    """Maak een Album uit een TidalService._album_to_dict-resultaat en voeg het toe."""
    album = Album(
        id=data["id"],
        title=data["title"],
        artist=data["artist"],
        artist_id=data.get("artist_id"),
        year=data["year"],
        cover_url=data["cover_url"],
        num_tracks=data["num_tracks"],
        duration=data["duration"],
        tidal_url=data["tidal_url"],
        audio_modes=data.get("audio_modes"),
        synced_at=synced_at,
        added_at=_first_added_at(db, data["artist"], data["title"], data.get("audio_modes"))
        or datetime.utcnow(),
    )
    db.add(album)
    return album


def normalize_duplicate_added_at(db: Session) -> int:
    """Geef alle albums van dezelfde versie (artiest + titel + stereo/Atmos) de
    vroegste importdatum. Albums met onbekende audiomodus blijven ongemoeid.

    Idempotent. Geeft het aantal aangepaste albums terug.
    """
    rows = db.query(Album.id, Album.artist, Album.title, Album.audio_modes, Album.added_at).all()
    earliest: dict = {}
    for _id, artist, title, modes, added_at in rows:
        key = _version_key(artist, title, modes)
        if key is None or added_at is None:
            continue
        if key not in earliest or added_at < earliest[key]:
            earliest[key] = added_at

    changed = 0
    for _id, artist, title, modes, added_at in rows:
        key = _version_key(artist, title, modes)
        first = earliest.get(key) if key else None
        if first is not None and added_at is not None and added_at > first:
            db.query(Album).filter(Album.id == _id).update({Album.added_at: first})
            changed += 1
    if changed:
        db.commit()
    return changed


def backfill_audio_modes(db: Session, fetch_modes: Callable[[str], Optional[list]]) -> int:
    """Vul ontbrekende audio_modes aan (o.a. albums uit oudere playlist-imports).

    `fetch_modes(album_id)` levert de audiomodi van Tidal, of [] als het album
    daar niet meer bestaat; [] wordt opgeslagen zodat het album niet bij elke
    start opnieuw wordt opgevraagd. Bij andere fouten (netwerk, Tidal-storing)
    blijft het album leeg en wordt het bij een volgende start opnieuw
    geprobeerd. Geeft het aantal aangevulde albums terug.
    """
    ids = [a.id for a in db.query(Album.id).filter(Album.audio_modes.is_(None)).all()]
    filled = 0
    for album_id in ids:
        try:
            modes = fetch_modes(album_id) or []
        except Exception:
            continue
        db.query(Album).filter(Album.id == album_id).update(
            {Album.audio_modes: modes}, synchronize_session=False
        )
        db.commit()
        if modes:
            filled += 1
    return filled
