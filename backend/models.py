from sqlalchemy import Column, String, Integer, Text, DateTime, ForeignKey, Table, UniqueConstraint, JSON
from sqlalchemy.orm import relationship
from datetime import datetime
from .database import Base

album_tags = Table(
    "album_tags",
    Base.metadata,
    Column("album_id", String, ForeignKey("albums.id")),
    Column("tag_id", Integer, ForeignKey("tags.id")),
)


class Album(Base):
    __tablename__ = "albums"

    id = Column(String, primary_key=True)
    title = Column(String, nullable=False)
    artist = Column(String)
    year = Column(Integer)
    cover_url = Column(String)
    num_tracks = Column(Integer)
    duration = Column(Integer)
    tidal_url = Column(String)
    artist_id = Column(String, nullable=True)
    genres = Column(JSON, nullable=True)
    audio_modes = Column(JSON, nullable=True)
    mbid = Column(String, nullable=True)
    artist_mbid = Column(String, nullable=True)
    review_links = Column(JSON, nullable=True)
    notes = Column(Text, default="")
    added_at = Column(DateTime, default=datetime.utcnow)
    synced_at = Column(DateTime)

    tags = relationship("Tag", secondary=album_tags, back_populates="albums")


class Tag(Base):
    __tablename__ = "tags"

    id = Column(Integer, primary_key=True, autoincrement=True)
    name = Column(String, nullable=False, unique=True)
    color = Column(String, default="#6ee7b7")
    # Tidal-playlist "#<naam>" in map "Album-tags" (zie services/tag_playlist_sync.py)
    tidal_playlist_id = Column(String, nullable=True)
    # Stand na de laatste geslaagde sync: {album_id: album-ID van de track in de playlist}.
    # Basis voor de driewegsamenvoeging met wijzigingen uit de Android-app; None = nooit gesynct.
    synced_album_ids = Column(JSON, nullable=True)

    albums = relationship("Album", secondary=album_tags, back_populates="tags")


class PendingPlaylistDeletion(Base):
    """Playlist van een in de desktop-app verwijderde tag die nog uit Tidal moet.
    Zonder deze lijst zou de sync een niet-verwijderde playlist weer als nieuwe tag importeren."""
    __tablename__ = "pending_playlist_deletions"

    playlist_id = Column(String, primary_key=True)


class ProgArchivesArtist(Base):
    __tablename__ = "progarchives_artists"

    id = Column(Integer, primary_key=True)  # Prog Archives artist ID
    name = Column(String, nullable=False, index=True)
    name_lower = Column(String, nullable=False, index=True)  # voor case-insensitive lookup
    style = Column(String, nullable=True)
    country = Column(String, nullable=True)


class Playlist(Base):
    __tablename__ = "playlists"

    id = Column(String, primary_key=True)
    name = Column(String, nullable=False)
    description = Column(Text, default="")
    track_count = Column(Integer, default=0)
    created_at = Column(DateTime, default=datetime.utcnow)
    tidal_url = Column(String)


class AlbumList(Base):
    __tablename__ = "album_lists"

    id = Column(Integer, primary_key=True, autoincrement=True)
    name = Column(String, nullable=False)
    description = Column(Text, default="")
    created_at = Column(DateTime, default=datetime.utcnow)

    items = relationship(
        "AlbumListItem",
        back_populates="album_list",
        order_by="AlbumListItem.position",
        cascade="all, delete-orphan",
    )


class AlbumListItem(Base):
    __tablename__ = "album_list_items"
    __table_args__ = (UniqueConstraint("album_list_id", "album_id"),)

    id = Column(Integer, primary_key=True, autoincrement=True)
    album_list_id = Column(Integer, ForeignKey("album_lists.id", ondelete="CASCADE"), nullable=False)
    album_id = Column(String, ForeignKey("albums.id", ondelete="CASCADE"), nullable=False)
    position = Column(Integer, default=0)
    added_at = Column(DateTime, default=datetime.utcnow)

    album_list = relationship("AlbumList", back_populates="items")
    album = relationship("Album")
