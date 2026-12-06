package nl.tidalorg.albums.data

import java.text.Normalizer
import java.util.Locale
import nl.tidalorg.albums.tidal.Album

/**
 * Zoeken op artiest en titel: elk woord van de zoekvraag moet ergens in
 * "artiest titel" voorkomen. Hoofdletters en accenten tellen niet mee
 * ("bjork" vindt Björk, "zappa zoot" vindt Zoot Allures van Frank Zappa).
 */
object AlbumSearch {
    private val marks = Regex("\\p{Mn}+")

    fun fold(s: String): String =
        marks.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase(Locale.ROOT)

    fun filter(albums: List<Album>, query: String): List<Album> {
        val words = fold(query).split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return albums
        return albums.filter { album ->
            val text = fold(album.artist + " " + album.title)
            words.all { it in text }
        }
    }
}
