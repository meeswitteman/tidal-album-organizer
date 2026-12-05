import time
import requests
import tidalapi
from tidalapi.exceptions import ObjectNotFound
from pathlib import Path
from typing import Optional, List, Callable
from ..data_dir import get_data_dir

SESSION_FILE = get_data_dir() / "tidal_session.json"

_login_future = None


def _fetch_page_with_retry(fetch: Callable, offset: int, attempts: int = 4):
    """Fetch a single paginated page, retrying transient Tidal errors.

    De favorieten-lijst kan duizenden items bevatten, wat tientallen
    opeenvolgende API-requests betekent. Tidal geeft regelmatig een
    incidentele 500 terug; zonder retry zou één mislukte pagina de hele
    import laten falen. Bij blijvende fouten wordt de exception alsnog
    doorgegeven aan de aanroeper.
    """
    last_exc = None
    for attempt in range(attempts):
        try:
            return fetch(offset)
        except Exception as e:
            last_exc = e
            time.sleep(0.5 * (attempt + 1))
    raise last_exc


class TidalService:
    def __init__(self):
        self.session = tidalapi.Session()
        self._try_load_session()

    def _try_load_session(self):
        if SESSION_FILE.exists():
            try:
                self.session.login_session_file(SESSION_FILE)
            except Exception:
                pass

    def is_logged_in(self) -> bool:
        try:
            return self.session.check_login()
        except Exception:
            return False

    def get_username(self) -> Optional[str]:
        if not self.is_logged_in():
            return None
        try:
            u = self.session.user
            return getattr(u, "username", None) or getattr(u, "first_name", None)
        except Exception:
            return None

    def start_login(self) -> dict:
        global _login_future
        login, future = self.session.login_oauth()
        _login_future = future
        uri = login.verification_uri_complete
        verification_url = uri if uri.startswith("http") else f"https://{uri}"
        return {
            "verification_url": verification_url,
            "user_code": login.user_code,
        }

    def poll_login(self) -> bool:
        global _login_future
        if _login_future is None:
            return False
        if _login_future.done():
            if self.is_logged_in():
                try:
                    self.session.save_session_to_file(SESSION_FILE)
                except Exception:
                    pass
                return True
        return False

    def get_favorite_albums(self) -> List[dict]:
        result = []
        offset = 0
        page_size = 50
        while True:
            page = _fetch_page_with_retry(
                lambda o: self.session.user.favorites.albums(limit=page_size, offset=o),
                offset,
            )
            result.extend(page)
            if len(page) < page_size:
                break
            offset += page_size
        return [self._album_to_dict(a) for a in result]

    def _refresh_and_save(self) -> bool:
        """Vernieuw het access token met het refresh token en bewaar de sessie.

        tidalapi ververst zelf alleen als Tidal precies "The token has expired."
        teruggeeft; andere 401-varianten (o.a. op stream-endpoints) komen dan
        ongefilterd door. Bovendien schrijft tidalapi een ververst token niet
        terug naar het sessiebestand.
        """
        refresh_token = getattr(self.session, "refresh_token", None)
        if not refresh_token:
            return False
        try:
            if not self.session.token_refresh(refresh_token):
                return False
        except Exception:
            return False
        try:
            self.session.save_session_to_file(SESSION_FILE)
        except Exception:
            pass
        return True

    def _resolve_stream_url(self, track_id: int) -> str:
        track = self.session.track(track_id)
        # playbackinfopostpaywall is de opvolger van het verouderde
        # urlpostpaywall-endpoint (track.get_url()).
        stream = track.get_stream()
        if stream.is_bts:
            manifest = stream.get_stream_manifest()
            if manifest.urls and not manifest.is_encrypted:
                return manifest.urls[0]
        # MPD/versleutelde streams zijn niet direct afspeelbaar in <audio>;
        # val terug op het oude endpoint.
        return track.get_url()

    def get_track_stream_url(self, track_id: str) -> str:
        try:
            return self._resolve_stream_url(int(track_id))
        except requests.HTTPError as e:
            status = e.response.status_code if e.response is not None else None
            if status != 401 or not self._refresh_and_save():
                raise
        return self._resolve_stream_url(int(track_id))

    def get_album_audio_modes(self, album_id: str) -> list:
        """Audiomodi van een album; [] als het album niet (meer) bestaat."""
        try:
            album = self.session.album(int(album_id))
        except ObjectNotFound:
            return []
        return list(getattr(album, "audio_modes", None) or [])

    def find_available_version(
        self, artist: Optional[str], title: Optional[str], num_tracks: Optional[int] = None
    ) -> Optional[dict]:
        """Zoek een beschikbare Tidal-versie met exact dezelfde artiest + titel.

        Tidal haalt albums soms weg en brengt ze onder een nieuw ID opnieuw uit
        (bv. de Frank Zappa-catalogus); favorieten blijven dan naar het oude,
        onbeschikbare ID wijzen. Bij meerdere kandidaten wint de versie met
        hetzelfde aantal tracks.
        """
        if not artist or not title:
            return None
        norm = lambda s: " ".join((s or "").lower().split())
        res = self.session.search(f"{artist} {title}", models=[tidalapi.album.Album], limit=20)
        matches = [
            a for a in res.get("albums", [])
            if norm(a.name) == norm(title) and a.artist and norm(a.artist.name) == norm(artist)
        ]
        if not matches:
            return None
        matches.sort(key=lambda a: 0 if num_tracks and a.num_tracks == num_tracks else 1)
        return self._album_to_dict(matches[0])

    def get_album_tracks_with_fallback(
        self, album_id: str, artist: Optional[str], title: Optional[str], num_tracks: Optional[int] = None
    ) -> tuple[List[dict], Optional[dict]]:
        """Tracks van een album; is het album niet meer beschikbaar, dan die van
        de beschikbare versie. Geeft (tracks, vervangend album of None) terug;
        ([], None) als er geen beschikbare versie is."""
        try:
            return self.get_album_tracks(album_id), None
        except ObjectNotFound:
            pass
        alt = self.find_available_version(artist, title, num_tracks)
        if not alt:
            return [], None
        return self.get_album_tracks(alt["id"]), alt

    def get_album_tracks(self, album_id: str) -> List[dict]:
        album = self.session.album(int(album_id))
        tracks = album.tracks()
        return [
            {
                "id": str(t.id),
                "title": t.name,
                "duration": t.duration,
                "track_num": t.track_num,
                "artist": t.artist.name if hasattr(t, "artist") and t.artist else None,
            }
            for t in tracks
        ]

    def create_playlist(self, name: str, description: str = "") -> dict:
        playlist = self.session.user.create_playlist(name, description)
        return {
            "id": str(playlist.id),
            "name": playlist.name,
            "tidal_url": f"https://tidal.com/browse/playlist/{playlist.id}",
        }

    def add_tracks_to_playlist(self, playlist_id: str, track_ids: List[int]):
        playlist = self.session.playlist(playlist_id)
        playlist.add(track_ids)

    def get_all_albums_from_playlists(self) -> List[dict]:
        """Collect unique albums from all user playlists."""
        seen: set[str] = set()
        result: List[dict] = []
        playlists = self.session.user.playlists()
        for pl in playlists:
            try:
                album_ids = self.get_album_ids_from_playlist(str(pl.id))
                for album_id in album_ids:
                    if album_id in seen:
                        continue
                    seen.add(album_id)
                    try:
                        album = self.session.album(int(album_id))
                        result.append(self._album_to_dict(album))
                    except Exception:
                        continue
            except Exception:
                continue
        return result

    def find_playlist_by_name(self, name: str) -> Optional[dict]:
        for p in self.session.user.playlists():
            if p.name.lower() == name.lower():
                return {"id": str(p.id), "name": p.name}
        return None

    def get_album_ids_from_playlist(self, playlist_id: str) -> List[str]:
        playlist = self.session.playlist(playlist_id)
        seen: set[str] = set()
        result: List[str] = []
        offset = 0
        page_size = 50
        while True:
            tracks = _fetch_page_with_retry(
                lambda o: playlist.tracks(limit=page_size, offset=o),
                offset,
            )
            for t in tracks:
                album_id = str(t.album.id)
                if album_id not in seen:
                    seen.add(album_id)
                    result.append(album_id)
            if len(tracks) < page_size:
                break
            offset += page_size
        return result

    def get_user_playlists(self) -> List[dict]:
        playlists = self.session.user.playlists()
        return [
            {
                "id": str(p.id),
                "name": p.name,
                "description": getattr(p, "description", "") or "",
                "num_tracks": getattr(p, "num_tracks", 0) or 0,
            }
            for p in playlists
        ]

    def _album_to_dict(self, album) -> dict:
        try:
            cover_url = album.image(640)
        except Exception:
            cover_url = None
        return {
            "id": str(album.id),
            "title": album.name,
            "artist": album.artist.name if album.artist else None,
            "artist_id": str(album.artist.id) if album.artist else None,
            "year": getattr(album, "year", None),
            "cover_url": cover_url,
            "num_tracks": getattr(album, "num_tracks", None),
            "duration": getattr(album, "duration", None),
            "tidal_url": f"https://tidal.com/browse/album/{album.id}",
            "audio_modes": getattr(album, "audio_modes", None) or None,
        }


tidal_service = TidalService()
