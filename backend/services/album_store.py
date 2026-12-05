from datetime import datetime
from typing import Optional

from sqlalchemy import func
from sqlalchemy.orm import Session

from ..models import Album


def _first_added_at(db: Session, artist: Optional[str], title: Optional[str]) -> Optional[datetime]:
    """Vroegste importdatum van een album met dezelfde artiest + titel.

    Tidal heeft vaak meerdere album-ID's voor hetzelfde album (stereo/Atmos,
    heruitgaven, regio's). Een nieuw ID voor een album dat al in de
    bibliotheek staat is geen nieuwe import en moet dus niet bovenaan
    'Importdatum' verschijnen.
    """
    if not title:
        return None
    return (
        db.query(func.min(Album.added_at))
        .filter(
            func.lower(func.coalesce(Album.artist, "")) == (artist or "").lower(),
            func.lower(Album.title) == title.lower(),
        )
        .scalar()
    )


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
        added_at=_first_added_at(db, data["artist"], data["title"]) or datetime.utcnow(),
    )
    db.add(album)
    return album


def normalize_duplicate_added_at(db: Session) -> int:
    """Geef alle edities van hetzelfde album (artiest + titel) de vroegste importdatum.

    Idempotent; herstelt albums die vóór deze correctie als 'nieuw' zijn
    geïmporteerd. Geeft het aantal aangepaste albums terug.
    """
    rows = db.query(Album.id, Album.artist, Album.title, Album.added_at).all()
    earliest: dict = {}
    for _id, artist, title, added_at in rows:
        if added_at is None:
            continue
        key = ((artist or "").lower(), (title or "").lower())
        if key not in earliest or added_at < earliest[key]:
            earliest[key] = added_at

    changed = 0
    for _id, artist, title, added_at in rows:
        first = earliest.get(((artist or "").lower(), (title or "").lower()))
        if first is not None and added_at is not None and added_at > first:
            db.query(Album).filter(Album.id == _id).update({Album.added_at: first})
            changed += 1
    if changed:
        db.commit()
    return changed
