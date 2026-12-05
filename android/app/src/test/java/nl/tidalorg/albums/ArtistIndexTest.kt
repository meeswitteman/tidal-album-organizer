package nl.tidalorg.albums

import nl.tidalorg.albums.data.ArtistIndex
import nl.tidalorg.albums.tidal.Album
import org.junit.Assert.assertEquals
import org.junit.Test

class ArtistIndexTest {
    private val albums = listOf(
        Album("1", "Zoot Allures", "Frank Zappa", year = 1976),
        Album("2", "The Clearing", "Wolf Alice", year = 2025),
        Album("3", "Apostrophe (')", "frank zappa ", year = 1974),
        Album("4", "Heavy Sound", "Martyn"),
        Album("5", "Ébène", "Émile"),
        Album("6", "Zonder artiest", " "),
    )

    @Test fun groeptPerArtiestAZ() {
        val artists = ArtistIndex.group(albums)
        assertEquals(listOf("Émile", "Frank Zappa", "Martyn", "Wolf Alice"), artists.map { it.name })
        assertEquals(listOf("3", "1"), artists[1].albums.map { it.id })
    }

    @Test fun albumsVanArtiestOngeachtHoofdletters() {
        assertEquals(listOf("3", "1"), ArtistIndex.albumsOf(albums, "FRANK ZAPPA").map { it.id })
        assertEquals(emptyList<String>(), ArtistIndex.albumsOf(albums, "Onbekend").map { it.id })
    }
}
