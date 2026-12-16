package nl.tidalorg.albums.data

import nl.tidalorg.albums.tidal.Album

/**
 * Filter op jaar van uitgave (van–tot, beide inclusief). Albums zonder jaartal vallen
 * buiten elk filter; zonder filter (null) blijft alles staan.
 */
object YearFilter {
    /** Vroegste en laatste jaar in de lijst, of null als geen enkel album een jaartal heeft. */
    fun bounds(albums: List<Album>): IntRange? {
        val years = albums.mapNotNull { it.year }
        return if (years.isEmpty()) null else years.min()..years.max()
    }

    fun filter(albums: List<Album>, range: IntRange?): List<Album> =
        if (range == null) albums else albums.filter { it.year != null && it.year in range }

    /** "1975" voor één jaar, anders "1970–1979". */
    fun label(range: IntRange): String =
        if (range.first == range.last) "${range.first}" else "${range.first}–${range.last}"
}
