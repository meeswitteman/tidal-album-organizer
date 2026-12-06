package nl.tidalorg.albums.playback

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.future
import nl.tidalorg.albums.MainActivity
import nl.tidalorg.albums.data.AlbumSearch
import nl.tidalorg.albums.data.ArtistIndex
import nl.tidalorg.albums.data.Library
import nl.tidalorg.albums.data.TagMatcher
import nl.tidalorg.albums.playback.MediaIds.Parsed

/**
 * Speelt albums af (telefoon, vergrendelscherm, Android Auto).
 * Een album of track kiezen zet altijd het hele album in de wachtrij, zodat
 * vorige/volgende binnen het album werkt.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var library: Library

    override fun onCreate() {
        super.onCreate()
        library = Library.get(this)
        // Ook als Android Auto de service start (zonder de app te openen): lijst bijwerken
        library.refreshInBackground()

        // tidal://track/<id> pas vlak voor het laden omzetten naar een (kortlevende) stream-URL
        val dataSourceFactory = ResolvingDataSource.Factory(DefaultDataSource.Factory(this)) { spec ->
            if (spec.uri.scheme == "tidal") {
                val trackId = spec.uri.lastPathSegment ?: throw IllegalArgumentException(spec.uri.toString())
                spec.withUri(Uri.parse(library.client.streamUrlBlocking(trackId)))
            } else spec
        }
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaLibrarySession.Builder(this, player, Callback())
            .setSessionActivity(openApp)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        scope.cancel()
        super.onDestroy()
    }

    private inner class Callback : MediaLibrarySession.Callback {
        private val ctx get() = this@PlaybackService

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(
                LibraryResult.ofItem(
                    MediaItemFactory.root(),
                    LibraryParams.Builder()
                        .setExtras(Bundle().apply { putBoolean(MediaItemFactory.SEARCH_SUPPORTED, true) })
                        .build(),
                )
            )

        /** Zoeken in Android Auto: artiesten op naam en albums op titel, elk onder een eigen kopje. */
        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> {
            session.notifySearchResultChanged(browser, query, searchResults(query).size, params)
            return Futures.immediateFuture(LibraryResult.ofVoid())
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val results = searchResults(query)
            val from = (page * pageSize).coerceAtMost(results.size)
            val to = (from + pageSize).coerceAtMost(results.size)
            return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(results.subList(from, to)), params))
        }

        private fun searchResults(query: String): List<MediaItem> {
            if (query.isBlank()) return emptyList()
            val albums = library.snapshot.value.albums
            val artists = AlbumSearch.byArtist(ArtistIndex.group(albums), query)
                .map { MediaItemFactory.artist(ctx, it.name, it.albums, group = "Artiesten") }
            val titles = AlbumSearch.byTitle(albums, query)
                .map { MediaItemFactory.album(ctx, it, group = "Albums") }
            return artists + titles
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val children = children(parentId) ?: return@future LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
            val from = (page * pageSize).coerceAtMost(children.size)
            val to = (from + pageSize).coerceAtMost(children.size)
            LibraryResult.ofItemList(ImmutableList.copyOf(children.subList(from, to)), params)
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = scope.future {
            val item = when (val p = MediaIds.parse(mediaId)) {
                is Parsed.AlbumId -> library.album(p.albumId)?.let { MediaItemFactory.album(ctx, it) }
                is Parsed.TrackId -> albumQueue(p.albumId).firstOrNull { it.mediaId == mediaId }
                Parsed.Root -> MediaItemFactory.root()
                is Parsed.TagId -> children(MediaIds.TAGS)?.firstOrNull { it.mediaId == mediaId }
                is Parsed.ArtistId -> {
                    val albums = ArtistIndex.albumsOf(library.snapshot.value.albums, p.name)
                    if (albums.isEmpty()) null else MediaItemFactory.artist(ctx, p.name, albums)
                }
                else -> children(MediaIds.ROOT)?.firstOrNull { it.mediaId == mediaId }
            }
            item?.let { LibraryResult.ofItem(it, null) } ?: LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
        }

        /** Album of track kiezen = hele album in de wachtrij, startend bij die track. */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val single = mediaItems.singleOrNull()?.let { MediaIds.parse(it.mediaId) }
            when (single) {
                is Parsed.AlbumId -> MediaSession.MediaItemsWithStartPosition(albumQueue(single.albumId), 0, 0)
                is Parsed.TrackId -> {
                    val queue = albumQueue(single.albumId)
                    val index = queue.indexOfFirst { it.mediaId == mediaItems[0].mediaId }.coerceAtLeast(0)
                    MediaSession.MediaItemsWithStartPosition(queue, index, startPositionMs.coerceAtLeast(0))
                }
                else -> MediaSession.MediaItemsWithStartPosition(resolve(mediaItems), startIndex, startPositionMs)
            }
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = scope.future { resolve(mediaItems).toMutableList() }

        private suspend fun resolve(items: List<MediaItem>): List<MediaItem> = items.flatMap { item ->
            when (val p = MediaIds.parse(item.mediaId)) {
                is Parsed.AlbumId -> albumQueue(p.albumId)
                is Parsed.TrackId -> listOfNotNull(albumQueue(p.albumId).firstOrNull { it.mediaId == item.mediaId })
                else -> emptyList()
            }
        }

        private suspend fun albumQueue(albumId: String): List<MediaItem> {
            val album = library.album(albumId)
            val tracks = runCatching { library.tracks(albumId) }.getOrElse { emptyList() }
            return tracks.map { MediaItemFactory.track(ctx, albumId, it, album) }
        }

        private suspend fun children(parentId: String): List<MediaItem>? {
            val snap = library.snapshot.value
            return when (val p = MediaIds.parse(parentId)) {
                Parsed.Root -> listOf(
                    MediaItemFactory.favorites(snap.albums.size),
                    MediaItemFactory.artists(ArtistIndex.group(snap.albums).size),
                    MediaItemFactory.tags(snap.tags.size),
                )
                Parsed.Favorites -> snap.albums.map { MediaItemFactory.album(ctx, it) }
                Parsed.Artists -> ArtistIndex.group(snap.albums).map { MediaItemFactory.artist(ctx, it.name, it.albums) }
                is Parsed.ArtistId -> ArtistIndex.albumsOf(snap.albums, p.name).map { MediaItemFactory.album(ctx, it) }
                Parsed.Tags -> snap.tags.map { tag -> MediaItemFactory.tag(tag, snap.albums.count { it.id in tag.albumIds }) }
                is Parsed.TagId -> TagMatcher.filter(snap.albums, snap.tags, setOf(p.name)).map { MediaItemFactory.album(ctx, it) }
                is Parsed.AlbumId -> albumQueue(p.albumId)
                else -> null
            }
        }
    }
}
