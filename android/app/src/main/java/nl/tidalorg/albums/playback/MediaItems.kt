package nl.tidalorg.albums.playback

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import nl.tidalorg.albums.tidal.Album
import nl.tidalorg.albums.tidal.Tag
import nl.tidalorg.albums.tidal.Track

/**
 * Media-ID's, gedeeld door de telefoon-UI en Android Auto:
 *   root, fav, artists, artist/<naam>, tags, tag/<naam>, album/<albumId>, track/<albumId>/<trackId>
 * Root-tabbladen in Android Auto (max. 4): Favorieten, Artiesten, Tags.
 * Bij track-ID's is albumId het album uit de bibliotheek (niet per se het album van de
 * track zelf, zie terugval op beschikbare versie).
 */
object MediaIds {
    const val ROOT = "root"
    const val FAVORITES = "fav"
    const val ARTISTS = "artists"
    const val TAGS = "tags"
    fun artist(name: String) = "artist/$name"
    fun tag(name: String) = "tag/$name"
    fun album(id: String) = "album/$id"
    fun track(albumId: String, trackId: String) = "track/$albumId/$trackId"

    sealed interface Parsed {
        data object Root : Parsed
        data object Favorites : Parsed
        data object Artists : Parsed
        data object Tags : Parsed
        data class ArtistId(val name: String) : Parsed
        data class TagId(val name: String) : Parsed
        data class AlbumId(val albumId: String) : Parsed
        data class TrackId(val albumId: String, val trackId: String) : Parsed
    }

    fun parse(id: String): Parsed? {
        val parts = id.split('/', limit = 3)
        return when (parts[0]) {
            ROOT -> Parsed.Root
            FAVORITES -> Parsed.Favorites
            ARTISTS -> if (parts.size == 1) Parsed.Artists else null
            TAGS -> if (parts.size == 1) Parsed.Tags else null
            "artist" -> parts.getOrNull(1)?.let { Parsed.ArtistId(id.removePrefix("artist/")) }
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
    private const val GROUP_TITLE_HINT = "android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT"
    /** Root-extra: Android Auto toont dan de zoekknop. */
    const val SEARCH_SUPPORTED = "android.media.browse.SEARCH_SUPPORTED"
    private const val STYLE_LIST = 1
    private const val STYLE_GRID = 2

    fun trackUri(trackId: String): Uri = Uri.parse("tidal://track/$trackId")

    fun root(): MediaItem = folder(MediaIds.ROOT, "Tidal-albums", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)

    fun favorites(count: Int): MediaItem =
        folder(MediaIds.FAVORITES, "Favorieten", MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS, "$count albums", childrenGrid = true)

    fun artists(count: Int): MediaItem =
        folder(MediaIds.ARTISTS, "Artiesten", MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS, "$count artiesten")

    fun tags(count: Int): MediaItem =
        folder(MediaIds.TAGS, "Tags", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, "$count tags")

    /** [group]: kopje waaronder het item in zoekresultaten van Android Auto staat. */
    fun artist(context: Context, name: String, albums: List<Album>, group: String? = null): MediaItem =
        folder(
            MediaIds.artist(name), name, MediaMetadata.MEDIA_TYPE_ARTIST,
            if (albums.size == 1) "1 album" else "${albums.size} albums", childrenGrid = true,
            artwork = albums.firstNotNullOfOrNull { it.cover }?.let { CoverProvider.uri(context, it) },
            group = group,
        )

    fun tag(tag: Tag, count: Int): MediaItem =
        folder(MediaIds.tag(tag.name), "#${tag.name}", MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS, "$count albums", childrenGrid = true)

    private fun folder(
        id: String, title: String, type: Int, subtitle: String? = null,
        childrenGrid: Boolean = false, artwork: Uri? = null, group: String? = null,
    ): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setArtworkUri(artwork)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(type)
                    .setExtras(Bundle().apply {
                        putInt(BROWSABLE_HINT, if (childrenGrid) STYLE_GRID else STYLE_LIST)
                        group?.let { putString(GROUP_TITLE_HINT, it) }
                        putInt(PLAYABLE_HINT, STYLE_LIST)
                    })
                    .build()
            ).build()

    fun album(context: Context, album: Album, group: String? = null): MediaItem =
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
                    .setExtras(Bundle().apply {
                        putInt(PLAYABLE_HINT, STYLE_LIST)
                        group?.let { putString(GROUP_TITLE_HINT, it) }
                    })
                    .build()
            ).build()

    /** Met duur, zodat Android Auto en de minispeler de lengte al tonen voordat de stream geladen is. */
    @OptIn(UnstableApi::class)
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
                    .apply { if (track.duration > 0) setDurationMs(track.duration * 1000L) }
                    .setArtworkUri(CoverProvider.uri(context, album?.cover ?: track.albumCover))
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .build()
            ).build()
}
