package nl.tidalorg.albums

import nl.tidalorg.albums.data.TagMatcher
import nl.tidalorg.albums.tidal.Album
import nl.tidalorg.albums.tidal.Tag
import nl.tidalorg.albums.tidal.TagTrackRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test fun playlistIdWordtBewaard() {
        val tags = TagMatcher.match(favorites, mapOf("#topper" to emptyList()), mapOf("#topper" to "uuid-1"))
        assertEquals("uuid-1", tags.single().playlistId)
    }

    @Test fun positiesVanAlbumInPlaylist() {
        val refs = listOf(
            TagTrackRef("17014210", "Hot Rats", "Frank Zappa"),
            TagTrackRef("", "", ""), // video of track zonder album
            TagTrackRef("177678261", "Zoot Allures", "Frank Zappa"), // andere versie van zoot
            TagTrackRef("454179629", "The Clearing", "Wolf Alice"),
        )
        assertEquals(listOf(0), TagMatcher.positionsOf(hotRats, favorites, refs))
        assertEquals(listOf(2), TagMatcher.positionsOf(zoot, favorites, refs))
        // Atmos-versie staat er op eigen ID; de stereoversie niet
        assertEquals(listOf(3), TagMatcher.positionsOf(clearingAtmos, favorites, refs))
        assertEquals(emptyList<Int>(), TagMatcher.positionsOf(clearing, favorites, refs))
    }

    @Test fun nieuweTagnaam() {
        val tags = listOf(Tag("Topper", emptySet()))
        assertEquals("ontdekken", TagMatcher.validateNewName("  #ontdekken ", tags).getOrThrow())
        assertTrue(TagMatcher.validateNewName("topper", tags).isFailure)
        assertTrue(TagMatcher.validateNewName(" # ", tags).isFailure)
    }

    @Test fun albumAanEnUitTag() {
        val tags = listOf(Tag("topper", setOf("1"), "u"), Tag("ander", setOf("1")))
        assertEquals(listOf(Tag("topper", setOf("1", "2"), "u"), Tag("ander", setOf("1"))), TagMatcher.withAlbum(tags, "topper", "2", true))
        assertEquals(listOf(Tag("topper", emptySet(), "u"), Tag("ander", setOf("1"))), TagMatcher.withAlbum(tags, "topper", "1", false))
    }

    @Test fun filterOpMeerdereTagsIsEn() {
        val tags = listOf(Tag("topper", setOf("16612665", "17014210")), Tag("ontdekken", setOf("17014210")))
        assertEquals(listOf(hotRats), TagMatcher.filter(favorites, tags, setOf("topper", "ontdekken")))
        assertEquals(listOf(zoot, hotRats), TagMatcher.filter(favorites, tags, setOf("topper")))
        assertEquals(favorites, TagMatcher.filter(favorites, tags, emptySet()))
        assertEquals(emptyList<Album>(), TagMatcher.filter(favorites, tags, setOf("bestaat-niet")))
    }
}
