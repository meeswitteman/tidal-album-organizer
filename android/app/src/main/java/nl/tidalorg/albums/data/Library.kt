package nl.tidalorg.albums.data

import android.content.Context
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import nl.tidalorg.albums.tidal.Album
import nl.tidalorg.albums.tidal.AuthException
import nl.tidalorg.albums.tidal.Parsing
import nl.tidalorg.albums.tidal.Tag
import nl.tidalorg.albums.tidal.TidalClient
import nl.tidalorg.albums.tidal.Track

@Serializable
data class LibrarySnapshot(
    val albums: List<Album> = emptyList(),
    val tags: List<Tag> = emptyList(),
    val updatedAt: Long = 0,
)

sealed interface RefreshState {
    data object Idle : RefreshState
    data object Running : RefreshState
    data class Failed(val message: String) : RefreshState
    data object LoggedOut : RefreshState
}

/**
 * Favorieten + tags, lokaal bewaard als JSON zodat de app direct een lijst toont
 * (ook zonder netwerk, bv. in de auto) en op de achtergrond bijwerkt.
 */
class Library private constructor(context: Context) {
    companion object {
        @Volatile private var instance: Library? = null
        fun get(context: Context): Library =
            instance ?: synchronized(this) { instance ?: Library(context.applicationContext).also { instance = it } }
    }

    val client = TidalClient.get(context)
    private val file = File(context.filesDir, "library.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshMutex = Mutex()
    private val trackCache = ConcurrentHashMap<String, List<Track>>()

    private val _snapshot = MutableStateFlow(load())
    val snapshot: StateFlow<LibrarySnapshot> = _snapshot.asStateFlow()

    private val _refresh = MutableStateFlow<RefreshState>(if (client.isLoggedIn) RefreshState.Idle else RefreshState.LoggedOut)
    val refreshState: StateFlow<RefreshState> = _refresh.asStateFlow()

    private fun load(): LibrarySnapshot = try {
        if (file.exists()) Parsing.json.decodeFromString(LibrarySnapshot.serializer(), file.readText()) else LibrarySnapshot()
    } catch (e: Exception) {
        LibrarySnapshot()
    }

    private fun save(s: LibrarySnapshot) {
        val tmp = File(file.parentFile, "library.json.tmp")
        tmp.writeText(Parsing.json.encodeToString(LibrarySnapshot.serializer(), s))
        tmp.renameTo(file)
    }

    fun album(id: String): Album? = _snapshot.value.albums.firstOrNull { it.id == id }

    fun refreshInBackground() {
        scope.launch { refresh() }
    }

    /** Favorieten en tag-playlists ophalen en de cache vervangen. */
    suspend fun refresh() {
        if (!client.isLoggedIn) {
            _refresh.value = RefreshState.LoggedOut
            return
        }
        if (refreshMutex.isLocked) return
        refreshMutex.withLock {
            _refresh.value = RefreshState.Running
            try {
                val albums = client.favoriteAlbums()
                val playlistIds = client.tagPlaylists()
                val playlists = playlistIds.mapValues { (_, uuid) -> client.playlistTrackRefs(uuid) }
                val snap = LibrarySnapshot(albums, TagMatcher.match(albums, playlists, playlistIds), System.currentTimeMillis())
                withContext(Dispatchers.IO) { save(snap) }
                _snapshot.value = snap
                _refresh.value = RefreshState.Idle
            } catch (e: AuthException) {
                _refresh.value = RefreshState.LoggedOut
            } catch (e: Exception) {
                _refresh.value = RefreshState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun onLoggedIn() {
        _refresh.value = RefreshState.Idle
        refreshInBackground()
    }

    fun logout() {
        client.logout()
        _refresh.value = RefreshState.LoggedOut
    }

    // ---------- Tags bewerken ----------
    // Schrijft rechtstreeks in de tag-playlists in Tidal; de desktop-app neemt de wijzigingen
    // bij zijn volgende sync over (zie backend/services/tag_playlist_sync.py).

    /** Album aan een tag toevoegen of eruit halen. */
    suspend fun setAlbumTag(album: Album, tagName: String, on: Boolean) = edit {
        applyAlbumTag(album, tagName, on)
    }

    private suspend fun applyAlbumTag(album: Album, tagName: String, on: Boolean) {
        val uuid = playlistIdOf(tagName)
        val refs = client.playlistTrackRefs(uuid)
        val positions = TagMatcher.positionsOf(album, _snapshot.value.albums, refs)
        if (on) {
            if (positions.isEmpty()) {
                // Eén representatieve track per album, zoals de desktop-app: track 1
                val tracks = tracks(album.id)
                val track = tracks.firstOrNull { it.volumeNumber == 1 && it.trackNumber == 1 } ?: tracks.firstOrNull()
                    ?: throw IOException("Dit album is niet beschikbaar op Tidal")
                client.addToPlaylist(uuid, track.id)
            }
        } else {
            client.removeFromPlaylist(uuid, positions)
        }
        update { it.copy(tags = TagMatcher.withAlbum(it.tags, tagName, album.id, on)) }
    }

    /** Nieuwe tag aanmaken, en zo nodig meteen aan [album] toevoegen. Geeft de naam terug. */
    suspend fun createTag(rawName: String, album: Album? = null): String = edit {
        val name = TagMatcher.validateNewName(rawName, _snapshot.value.tags).getOrThrow()
        val playlist = TagMatcher.PREFIX + name
        // Intussen op een ander apparaat aangemaakt? Dan die playlist gebruiken.
        val uuid = client.tagPlaylists()[playlist] ?: client.createTagPlaylist(playlist)
        update { s -> s.copy(tags = (s.tags + Tag(name, emptySet(), uuid)).sortedBy { it.name.lowercase() }) }
        if (album != null) applyAlbumTag(album, name, true)
        name
    }

    /** Lege tag verwijderen; weigert als de playlist nog albums bevat (ook niet-favorieten). */
    suspend fun deleteTag(tagName: String) = edit {
        val uuid = playlistIdOf(tagName)
        val count = client.playlistTrackRefs(uuid).size
        if (count > 0) throw IllegalStateException("#$tagName bevat nog ${if (count == 1) "1 album" else "$count albums"}")
        client.deletePlaylist(uuid)
        update { s -> s.copy(tags = s.tags.filterNot { it.name == tagName }) }
    }

    private suspend fun playlistIdOf(tagName: String): String =
        _snapshot.value.tags.firstOrNull { it.name == tagName }?.playlistId
            ?: client.tagPlaylists()[TagMatcher.PREFIX + tagName]
            ?: throw IOException("Tag #$tagName bestaat niet (meer) in Tidal")

    /** Wijziging na een bijwerkronde (niet tegelijk), met nette afhandeling van uitloggen. */
    private suspend fun <T> edit(block: suspend () -> T): T = refreshMutex.withLock {
        try {
            block()
        } catch (e: AuthException) {
            _refresh.value = RefreshState.LoggedOut
            throw e
        }
    }

    private suspend fun update(change: (LibrarySnapshot) -> LibrarySnapshot) {
        val snap = change(_snapshot.value)
        _snapshot.value = snap
        withContext(Dispatchers.IO) { save(snap) }
    }

    /** Tracks van een album (met terugval op beschikbare versie), in het geheugen gecachet. */
    suspend fun tracks(albumId: String): List<Track> {
        trackCache[albumId]?.let { return it }
        val album = album(albumId) ?: Album(albumId, "", "")
        val tracks = client.albumTracksWithFallback(album)
        if (tracks.isNotEmpty()) trackCache[albumId] = tracks
        return tracks
    }
}
