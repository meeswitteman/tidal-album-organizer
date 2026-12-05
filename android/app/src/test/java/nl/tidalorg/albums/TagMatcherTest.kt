package nl.tidalorg.albums

import nl.tidalorg.albums.data.TagMatcher
import nl.tidalorg.albums.tidal.Album
import nl.tidalorg.albums.tidal.Tag
import nl.tidalorg.albums.tidal.TagTrackRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TagMatcherTest {
    private val zoot = Album("16612665", "Zoot Allures", "Frank Zappa")
    private val clearing = Album("452964378", "The Clearing", "Wolf Alice")
    private val clearingAtmos = Album("454179629", "The Clearing", "Wolf Alice")
    private val hotRats = Album("17014210", "Hot Rats", "Frank Zappa")
    private val favorites = listOf(zoot, clearing, clearingAtmos, hotRats)

    @Test fun koppeltOpAlbumId() {
        val tags = TagMatcher.match(favorites, mapOf("#topper" to listOf(TagTrackRef("17014210", "Hot Rats", "Frank Zappa"))))
        assertEquals(listOf(Tag("topper", setOf("17014210"))), tags)
    }

    @Test fun onbeschikbaarAlbumViaArtiestEnTitel() {
        // Playlist bevat een track van de nieuwe versie (177678261); favoriet is het oude ID
        val tags = TagMatcher.match(favorites, mapOf("#topper" to listOf(TagTrackRef("177678261", "ZOOT  allures", "frank zappa"))))
        assertEquals(setOf("16612665"), tags.single().albumIds)
    }

    @Test fun exactIdGaatVoorTitelmatch() {
        // Atmos-versie getagd: alleen die, niet ook de stereoversie met dezelfde titel
        val tags = TagMatcher.match(favorites, mapOf("#atmos" to listOf(TagTrackRef("454179629", "The Clearing", "Wolf Alice"))))
        assertEquals(setOf("454179629"), tags.single().albumIds)
    }

    @Test fun playlistsZonderHekjeWordenGenegeerd() {
        val tags = TagMatcher.match(favorites, mapOf("Mijn playlist" to emptyList(), "#ontdekken" to emptyList()))
        assertEquals(listOf("ontdekken"), tags.map { it.name })
        assertNull(TagMatcher.tagName("#"))
    }

    @Test fun filterOpMeerdereTagsIsEn() {
        val tags = listOf(Tag("topper", setOf("16612665", "17014210")), Tag("ontdekken", setOf("17014210")))
        assertEquals(listOf(hotRats), TagMatcher.filter(favorites, tags, setOf("topper", "ontdekken")))
        assertEquals(listOf(zoot, hotRats), TagMatcher.filter(favorites, tags, setOf("topper")))
        assertEquals(favorites, TagMatcher.filter(favorites, tags, emptySet()))
        assertEquals(emptyList<Album>(), TagMatcher.filter(favorites, tags, setOf("bestaat-niet")))
    }
}
