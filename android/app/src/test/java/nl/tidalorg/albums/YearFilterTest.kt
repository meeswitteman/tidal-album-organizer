package nl.tidalorg.albums

import nl.tidalorg.albums.data.YearFilter
import nl.tidalorg.albums.tidal.Album
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YearFilterTest {
    private val albums = listOf(
        Album("1", "Zoot Allures", "Frank Zappa", year = 1976),
        Album("2", "The Clearing", "Wolf Alice", year = 2025),
        Album("3", "Homogenic", "Björk", year = 1997),
        Album("4", "Zonder jaar", "Onbekend"),
        Album("5", "Apostrophe (')", "Frank Zappa", year = 1974),
    )

    private fun ids(range: IntRange?) = YearFilter.filter(albums, range).map { it.id }

    @Test fun zonderFilterAlles() = assertEquals(listOf("1", "2", "3", "4", "5"), ids(null))
    @Test fun grenzenTellenMee() = assertEquals(listOf("1", "5"), ids(1974..1976))
    @Test fun eenJaar() = assertEquals(listOf("3"), ids(1997..1997))
    @Test fun zonderJaartalValtErbuiten() = assertEquals(listOf("1", "2", "3", "5"), ids(1900..2100))
    @Test fun bereik() = assertEquals(1974..2025, YearFilter.bounds(albums))
    @Test fun geenBereikZonderJaartallen() = assertNull(YearFilter.bounds(listOf(Album("4", "x", "y"))))
    @Test fun labels() {
        assertEquals("1975", YearFilter.label(1975..1975))
        assertEquals("1970–1979", YearFilter.label(1970..1979))
    }
}
