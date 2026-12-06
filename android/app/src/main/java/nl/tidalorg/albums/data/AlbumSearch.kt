package nl.tidalorg.albums.data

import java.text.Normalizer
import java.util.Locale
import nl.tidalorg.albums.tidal.Album

/**
 * Zoeken in de albumweergave op titel, in de artiestenweergave op artiestnaam (telefoon
 * én Android Auto). Elk woord van de zoekvraag moet in de tekst voorkomen; hoofdletters en
 * accenten tellen niet mee ("bjork" vindt Björk, "zoot all" vindt Zoot Allures).
 */
object AlbumSearch {
    private val marks = Regex("\\p{Mn}+")
    private val spaces = Regex("\\s+")

    fun fold(s: String): String =
        marks.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase(Locale.ROOT)

    private fun words(query: String) = fold(query).split(spaces).filter { it.isNotEmpty() }

    fun matches(text: String, query: String): Boolean {
        val folded = fold(text)
        return words(query).all { it in folded }
    }

    fun byTitle(albums: List<Album>, query: String): List<Album> =
        if (query.isBlank()) albums else albums.filter { matches(it.title, query) }

    fun byArtist(artists: List<ArtistIndex.Artist>, query: String): List<ArtistIndex.Artist> =
        if (query.isBlank()) artists else artists.filter { matches(it.name, query) }
}
