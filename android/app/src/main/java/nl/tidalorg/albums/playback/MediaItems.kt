package nl.tidalorg.albums.playback

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import nl.tidalorg.albums.tidal.Album
import nl.tidalorg.albums.tidal.Tag
import nl.tidalorg.albums.tidal.Track

/**
 * Media-ID's, gedeeld door de telefoon-UI en Android Auto:
 *   root, fav, tag/<naam>, album/<albumId>, track/<albumId>/<trackId>
 * Bij track-ID's is albumId het album uit de bibliotheek (niet per se het album van de
 * track zelf, zie terugval op beschikbare versie).
 */
object MediaIds {
    const val ROOT = "root"
    const val FAVORITES = "fav"
    fun tag(name: String) = "tag/$name"
    fun album(id: String) = "album/$id"
    fun track(albumId: String, trackId: String) = "track/$albumId/$trackId"

    sealed interface Parsed {
        data object Root : Parsed
        data object Favorites : Parsed
        data class TagId(val name: String) : Parsed
        data class AlbumId(val albumId: String) : Parsed
        data class TrackId(val albumId: String, val trackId: String) : Parsed
    }

    fun parse(id: String): Parsed? {
        val parts = id.split('/', limit = 3)
        return when (parts[0]) {
            ROOT -> Parsed.Root
            FAVORITES -> Parsed.Favorites
            "tag" -> parts.getOrNull(1)?.let { Parsed.TagId(id.removePrefix("tag/")) }
            "album" -> parts.getOrNull(1)?.let { Parsed.AlbumId(it) }
            "track" -> if (parts.size == 3) Parsed.TrackId(parts[1], parts[2]) else null
            else -> null
        }
    }
}

object MediaItemFactory {
    // Android Auto content-style hints
    private const val BROWSABLE_HINT = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
    private const val PLAYABLE_HINT = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
    private const val STYLE_LIST = 1
    private const val STYLE_GRID = 2

    fun trackUri(trackId: String): Uri = Uri.parse("tidal://track/$trackId")

    fun root(): MediaItem = folder(MediaIds.ROOT, "Tidal-albums", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)

    fun favorites(count: Int): MediaItem =
        folder(MediaIds.FAVORITES, "Favorieten", MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS, "$count albums", childrenGrid = true)

    fun tag(tag: Tag, count: Int): MediaItem =
        folder(MediaIds.tag(tag.name), "#${tag.name}", MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS, "$count albums", childrenGrid = true)

    private fun folder(id: String, title: String, type: Int, subtitle: String? = null, childrenGrid: Boolean = false): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(type)
                    .setExtras(Bundle().apply {
                        if (childrenGrid) putInt(BROWSABLE_HINT, STYLE_GRID)
                        putInt(PLAYABLE_HINT, STYLE_LIST)
                    })
                    .build()
            ).build()

    fun album(context: Context, album: Album): MediaItem =
        MediaItem.Builder()
            .setMediaId(MediaIds.album(album.id))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(album.title)
                    .setSubtitle(album.artist)
                    .setArtist(album.artist)
                    .setAlbumTitle(album.title)
                    .setArtworkUri(CoverProvider.uri(context, album.cover))
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_ALBUM)
                    .setExtras(Bundle().apply { putInt(PLAYABLE_HINT, STYLE_LIST) })
                    .build()
            ).build()

    fun track(context: Context, libraryAlbumId: String, track: Track, album: Album?): MediaItem =
        MediaItem.Builder()
            .setMediaId(MediaIds.track(libraryAlbumId, track.id))
            .setUri(trackUri(track.id))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                    .setAlbumTitle(album?.title ?: track.albumTitle)
                    .setAlbumArtist(album?.artist)
                    .setTrackNumber(track.trackNumber)
                    .setArtworkUri(CoverProvider.uri(context, album?.cover ?: track.albumCover))
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .build()
            ).build()
}
