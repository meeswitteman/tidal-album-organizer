package nl.tidalorg.albums.data

import java.text.Collator
import java.util.Locale
import nl.tidalorg.albums.tidal.Album

/** Albums gegroepeerd per artiest, A–Z (voor de letterbalk in Android Auto). */
object ArtistIndex {
    data class Artist(val name: String, val albums: List<Album>)

    private val collator: Collator = Collator.getInstance(Locale.ROOT).apply { strength = Collator.PRIMARY }

    private fun key(name: String) = name.trim().lowercase(Locale.ROOT)

    fun group(albums: List<Album>): List<Artist> =
        albums.filter { it.artist.isNotBlank() }
            .groupBy { key(it.artist) }
            .values
            .map { list ->
                Artist(
                    name = list.first().artist.trim(),
                    albums = list.sortedWith(compareBy<Album> { it.year ?: Int.MAX_VALUE }.thenBy(collator) { it.title }),
                )
            }
            .sortedWith(compareBy(collator) { it.name })

    fun albumsOf(albums: List<Album>, artist: String): List<Album> =
        group(albums.filter { key(it.artist) == key(artist) }).firstOrNull()?.albums.orEmpty()
}
