package nl.tidalorg.albums.ui

import android.content.ComponentName
import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import nl.tidalorg.albums.playback.MediaIds
import nl.tidalorg.albums.playback.PlaybackService

/** Verbindt de UI met PlaybackService en houdt de afspeelstatus bij als Compose-state. */
class PlayerConnection(private val context: Context) {
    private var controller: MediaController? = null

    var isPlaying by mutableStateOf(false); private set
    var isBuffering by mutableStateOf(false); private set
    var currentMediaId by mutableStateOf<String?>(null); private set
    var title by mutableStateOf(""); private set
    var artist by mutableStateOf(""); private set
    var hasPrevious by mutableStateOf(false); private set
    var hasNext by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null)

    /** Afspeelpositie en duur van de huidige track (ms); de positie wordt bijgewerkt via [updatePosition]. */
    var positionMs by mutableLongStateOf(0L); private set
    var durationMs by mutableLongStateOf(0L); private set
    var canSeek by mutableStateOf(false); private set

    /** Album uit de bibliotheek dat nu speelt (uit het media-ID). */
    val currentAlbumId: String?
        get() = (currentMediaId?.let(MediaIds::parse) as? MediaIds.Parsed.TrackId)?.albumId

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = sync()
        override fun onPlayerError(e: androidx.media3.common.PlaybackException) {
            error = "Afspelen mislukt: ${e.cause?.message ?: e.errorCodeName}"
        }
    }

    fun connect() {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            controller = runCatching { future.get() }.getOrNull()?.also {
                it.addListener(listener)
                sync()
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun release() {
        controller?.removeListener(listener)
        controller?.release()
        controller = null
    }

    private fun sync() {
        val c = controller ?: return
        isPlaying = c.isPlaying
        isBuffering = c.playbackState == Player.STATE_BUFFERING
        currentMediaId = c.currentMediaItem?.mediaId
        title = c.mediaMetadata.title?.toString() ?: ""
        artist = c.mediaMetadata.artist?.toString() ?: ""
        hasPrevious = c.hasPreviousMediaItem()
        hasNext = c.hasNextMediaItem()
        updatePosition()
    }

    /** Positie en duur opnieuw uitlezen (de UI roept dit periodiek aan tijdens het afspelen). */
    @OptIn(UnstableApi::class)
    fun updatePosition() {
        val c = controller ?: return
        // Duur uit de stream; tot die geladen is die uit de trackgegevens van Tidal
        durationMs = c.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: c.mediaMetadata.durationMs ?: 0L
        positionMs = c.currentPosition.coerceIn(0L, durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE)
        canSeek = durationMs > 0 && c.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
    }

    fun seekTo(ms: Long) {
        val c = controller ?: return
        c.seekTo(ms)
        positionMs = ms
    }

    /** Hele album in de wachtrij, startend bij deze track (de service vult het album aan). */
    fun playTrack(albumId: String, trackId: String) = play(MediaIds.track(albumId, trackId))

    fun playAlbum(albumId: String) = play(MediaIds.album(albumId))

    private fun play(mediaId: String) {
        val c = controller ?: return
        error = null
        c.setMediaItem(MediaItem.Builder().setMediaId(mediaId).build())
        c.prepare()
        c.play()
    }

    fun togglePlay() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else c.play()
    }

    fun next() { controller?.seekToNextMediaItem() }

    /** Na 3 s in een track: terug naar begin; anders vorige track (standaard Media3-gedrag). */
    fun previous() { controller?.seekToPrevious() }
}
