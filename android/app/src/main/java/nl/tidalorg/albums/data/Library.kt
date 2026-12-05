package nl.tidalorg.albums.data

import android.content.Context
import java.io.File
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
                val playlists = client.tagPlaylists().mapValues { (_, uuid) -> client.playlistTrackRefs(uuid) }
                val snap = LibrarySnapshot(albums, TagMatcher.match(albums, playlists), System.currentTimeMillis())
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

    /** Tracks van een album (met terugval op beschikbare versie), in het geheugen gecachet. */
    suspend fun tracks(albumId: String): List<Track> {
        trackCache[albumId]?.let { return it }
        val album = album(albumId) ?: Album(albumId, "", "")
        val tracks = client.albumTracksWithFallback(album)
        if (tracks.isNotEmpty()) trackCache[albumId] = tracks
        return tracks
    }
}
