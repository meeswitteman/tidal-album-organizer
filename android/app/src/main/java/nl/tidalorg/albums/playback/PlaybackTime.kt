package nl.tidalorg.albums.playback

/** Afspeeltijden als "m:ss" of, vanaf een uur, "u:mm:ss". */
object PlaybackTime {
    fun format(ms: Long): String {
        val total = (ms.coerceAtLeast(0L) / 1000).toInt()
        val h = total / 3600
        val m = total % 3600 / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
}
