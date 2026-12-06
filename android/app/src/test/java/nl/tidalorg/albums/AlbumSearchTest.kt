package nl.tidalorg.albums

import nl.tidalorg.albums.data.AlbumSearch
import nl.tidalorg.albums.tidal.Album
import org.junit.Assert.assertEquals
import org.junit.Test

class AlbumSearchTest {
    private val albums = listOf(
        Album("1", "Zoot Allures", "Frank Zappa"),
        Album("2", "The Clearing", "Wolf Alice"),
        Album("3", "Homogenic", "Björk"),
        Album("4", "Apostrophe (')", "Frank Zappa"),
    )

    private fun ids(q: String) = AlbumSearch.filter(albums, q).map { it.id }

    @Test fun legeZoekvraagGeeftAlles() = assertEquals(listOf("1", "2", "3", "4"), ids("  "))
    @Test fun zoektOpArtiest() = assertEquals(listOf("1", "4"), ids("zappa"))
    @Test fun zoektOpTitel() = assertEquals(listOf("2"), ids("CLEARING"))
    @Test fun negeertAccenten() = assertEquals(listOf("3"), ids("bjork"))
    @Test fun alleWoordenMoetenVoorkomen() = assertEquals(listOf("1"), ids("zappa zoot"))
    @Test fun geenTreffer() = assertEquals(emptyList<String>(), ids("metallica"))
}
