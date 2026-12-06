package nl.tidalorg.albums

import nl.tidalorg.albums.data.AlbumSearch
import nl.tidalorg.albums.data.ArtistIndex
import nl.tidalorg.albums.tidal.Album
import org.junit.Assert.assertEquals
import org.junit.Test

class AlbumSearchTest {
    private val albums = listOf(
        Album("1", "Zoot Allures", "Frank Zappa"),
        Album("2", "The Clearing", "Wolf Alice"),
        Album("3", "Homogenic", "Björk"),
        Album("4", "Apostrophe (')", "Frank Zappa"),
        Album("5", "Frank", "Amy Winehouse"),
    )

    private fun titles(q: String) = AlbumSearch.byTitle(albums, q).map { it.id }
    private fun artists(q: String) = AlbumSearch.byArtist(ArtistIndex.group(albums), q).map { it.name }

    @Test fun legeZoekvraagGeeftAlles() = assertEquals(listOf("1", "2", "3", "4", "5"), titles("  "))
    @Test fun albumsAlleenOpTitel() = assertEquals(listOf("5"), titles("frank"))
    @Test fun titelHoofdlettersEnWoorden() = assertEquals(listOf("1"), titles("ALLURES zoot"))
    @Test fun artiestenAlleenOpNaam() = assertEquals(listOf("Frank Zappa"), artists("frank"))
    @Test fun artiestNietOpAlbumtitel() = assertEquals(emptyList<String>(), artists("clearing"))
    @Test fun negeertAccenten() = assertEquals(listOf("Björk"), artists("bjork"))
}
