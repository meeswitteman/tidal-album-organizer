package nl.tidalorg.albums.tidal

import kotlinx.serialization.Serializable

@Serializable
data class Album(
    val id: String,
    val title: String,
    val artist: String,
    val cover: String? = null,
    val numTracks: Int = 0,
    val year: Int? = null,
    /** Moment van favoriet maken (ISO-8601), voor sortering "recent eerst". */
    val addedAt: String? = null,
)

@Serializable
data class Track(
    val id: String,
    val title: String,
    val trackNumber: Int,
    val volumeNumber: Int = 1,
    val duration: Int,
    val artist: String,
    val albumId: String,
    val albumTitle: String = "",
    val albumCover: String? = null,
)

/**
 * Een tag: playlist "#naam" in map "Album-tags", gedeeld met de desktop-app.
 * [playlistId] is de UUID van die playlist (null in caches van vóór het bewerken van tags).
 */
@Serializable
data class Tag(val name: String, val albumIds: Set<String>, val playlistId: String? = null)

/** Track uit een tag-playlist: genoeg om hem aan een favoriet album te koppelen. */
data class TagTrackRef(val albumId: String, val albumTitle: String, val artist: String)

data class DeviceLogin(
    val deviceCode: String,
    val userCode: String,
    val verificationUrl: String,
    val expiresInSec: Int,
    val intervalSec: Int,
)

object TidalImages {
    /** Tidal-cover-UUID ("64cc0d87-c314-...") naar afbeeldings-URL. */
    fun coverUrl(cover: String?, size: Int = 640): String? =
        cover?.takeIf { it.isNotBlank() }?.let {
            "https://resources.tidal.com/images/${it.replace('-', '/')}/${size}x$size.jpg"
        }
}
