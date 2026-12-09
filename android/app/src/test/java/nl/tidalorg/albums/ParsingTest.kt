package nl.tidalorg.albums

import java.util.Base64
import nl.tidalorg.albums.tidal.Parsing
import nl.tidalorg.albums.tidal.TidalImages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ParsingTest {
    private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray())

    @Test fun btsManifestGeeftDirecteUrl() {
        val manifest = """{"mimeType":"audio/mp4","codecs":"mp4a.40.2","encryptionType":"NONE","urls":["https://audio.example/x.mp4?token=1"]}"""
        val body = """{"trackId":1,"manifestMimeType":"application/vnd.tidal.bts","manifest":"${b64(manifest)}"}"""
        assertEquals("https://audio.example/x.mp4?token=1", Parsing.streamUrl(body))
    }

    @Test fun mpdManifestWordtGeweigerd() {
        val body = """{"manifestMimeType":"application/dash+xml","manifest":"${b64("<MPD/>")}"}"""
        assertThrows(IllegalArgumentException::class.java) { Parsing.streamUrl(body) }
    }

    @Test fun versleuteldeStreamWordtGeweigerd() {
        val manifest = """{"encryptionType":"OLD_AES","urls":["https://x"]}"""
        val body = """{"manifestMimeType":"application/vnd.tidal.bts","manifest":"${b64(manifest)}"}"""
        assertThrows(IllegalArgumentException::class.java) { Parsing.streamUrl(body) }
    }

    @Test fun favorietenPagina() {
        val body = """{"limit":2,"offset":0,"totalNumberOfItems":4135,"items":[
            {"created":"2026-12-05T11:14:18.547+0000","item":{"id":228999248,"title":"Empire Central",
             "numberOfTracks":16,"releaseDate":"2022-09-30","cover":"64cc0d87-c314-459d-aae3-11e6ffa0ac1a",
             "artist":{"id":1,"name":"Snarky Puppy"},"artists":[{"id":1,"name":"Snarky Puppy"}]}}]}"""
        val a = Parsing.favoriteAlbumsPage(body).single()
        assertEquals("228999248", a.id)
        assertEquals("Snarky Puppy", a.artist)
        assertEquals(16, a.numTracks)
        assertEquals(2022, a.year)
        assertEquals("2026-12-05T11:14:18.547+0000", a.addedAt)
    }

    @Test fun zoekresultaatZonderArtistVeldGebruiktArtists() {
        val body = """{"albums":{"items":[{"id":177678261,"title":"Zoot Allures","numberOfTracks":9,
            "artists":[{"id":2,"name":"Frank Zappa"}]}]}}"""
        val a = Parsing.searchAlbums(body).single()
        assertEquals("Frank Zappa", a.artist)
        assertEquals("177678261", a.id)
    }

    @Test fun playlistItemsNaarAlbumReferenties() {
        val body = """{"items":[{"item":{"id":184835929,"title":"Uniform","trackNumber":1,
            "artist":{"name":"Yuka & Chronoship"},"album":{"id":210902963,"title":"Ship","cover":"abc"}},"type":"track"}]}"""
        val ref = Parsing.playlistTrackRefsPage(body).single()
        assertEquals("210902963", ref.albumId)
        assertEquals("Ship", ref.albumTitle)
        assertEquals("Yuka & Chronoship", ref.artist)
    }

    @Test fun playlistItemZonderAlbumHoudtZijnPositie() {
        val body = """{"items":[{"item":{"id":1,"title":"Clip"},"type":"video"},
            {"item":{"id":2,"artist":{"name":"Yes"},"album":{"id":77,"title":"Fragile"}},"type":"track"}]}"""
        val refs = Parsing.playlistTrackRefsPage(body)
        assertEquals(listOf("", "77"), refs.map { it.albumId })
    }

    @Test fun uuidVanAangemaaktePlaylist() {
        assertEquals("abc-123", Parsing.createdPlaylistUuid("""{"trn":"trn:playlist:abc-123","data":{"uuid":"abc-123","title":"#x"}}"""))
        assertEquals("def", Parsing.createdPlaylistUuid("""{"uuid":"def"}"""))
    }

    @Test fun mapItemsLeverenNaamEnId() {
        val body = """{"items":[
            {"name":"Album-tags","data":{"id":"82d766f6","itemType":"FOLDER"}},
            {"name":"#topper","data":{"uuid":"b1a70e5c","title":"#topper"}}]}"""
        assertEquals(listOf("Album-tags" to "82d766f6", "#topper" to "b1a70e5c"), Parsing.folderEntries(body))
    }

    @Test fun albumTracks() {
        val body = """{"items":[{"id":177678262,"title":"Wind Up Workin' In A Gas Station","duration":149,
            "trackNumber":1,"volumeNumber":1,"artist":{"name":"Frank Zappa"},"album":{"id":177678261,"title":"Zoot Allures"}}]}"""
        val t = Parsing.albumTracksPage(body).single()
        assertEquals("177678262", t.id)
        assertEquals(149, t.duration)
        assertEquals("177678261", t.albumId)
    }

    @Test fun coverUrl() {
        assertEquals(
            "https://resources.tidal.com/images/64cc0d87/c314/459d/aae3/11e6ffa0ac1a/640x640.jpg",
            TidalImages.coverUrl("64cc0d87-c314-459d-aae3-11e6ffa0ac1a"),
        )
        assertNull(TidalImages.coverUrl(null))
    }

    @Test fun normaliseren() {
        assertEquals("the clearing", Parsing.normalize("  The   CLEARING "))
    }
}
