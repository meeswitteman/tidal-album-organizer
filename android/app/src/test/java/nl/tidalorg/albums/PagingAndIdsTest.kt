package nl.tidalorg.albums

import java.io.IOException
import kotlinx.coroutines.test.runTest
import nl.tidalorg.albums.playback.MediaIds
import nl.tidalorg.albums.tidal.AuthException
import nl.tidalorg.albums.tidal.NotFoundException
import nl.tidalorg.albums.tidal.Paging
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PagingAndIdsTest {
    private val noDelay: suspend (Int) -> Unit = {}

    @Test fun haaltPaginasTotKortePagina() = runTest {
        val offsets = mutableListOf<Int>()
        val all = Paging.fetchAll(pageSize = 3, delayMs = noDelay) { offset ->
            offsets += offset
            (offset until minOf(offset + 3, 7)).toList()
        }
        assertEquals((0 until 7).toList(), all)
        assertEquals(listOf(0, 3, 6), offsets)
    }

    @Test fun volPaginaGevolgdDoorLegePagina() = runTest {
        val all = Paging.fetchAll(pageSize = 2, delayMs = noDelay) { offset -> if (offset < 4) listOf(offset, offset + 1) else emptyList() }
        assertEquals(listOf(0, 1, 2, 3), all)
    }

    @Test fun probeertTijdelijkeFoutOpnieuw() = runTest {
        var calls = 0
        val all = Paging.fetchAll(pageSize = 10, delayMs = noDelay) {
            calls++
            if (calls < 3) throw IOException("HTTP 500") else listOf(1, 2)
        }
        assertEquals(listOf(1, 2), all)
        assertEquals(3, calls)
    }

    @Test fun geeftOpNaVierPogingen() {
        var calls = 0
        assertThrows(IOException::class.java) {
            kotlinx.coroutines.runBlocking {
                Paging.fetchAll<Int>(pageSize = 10, delayMs = noDelay) { calls++; throw IOException("HTTP 500") }
            }
        }
        assertEquals(4, calls)
    }

    @Test fun loginEn404NietOpnieuwProberen() {
        for (e in listOf(AuthException("x"), NotFoundException("y"))) {
            var calls = 0
            assertThrows(e.javaClass) {
                kotlinx.coroutines.runBlocking { Paging.fetchAll<Int>(10, delayMs = noDelay) { calls++; throw e } }
            }
            assertEquals(1, calls)
        }
    }

    @Test fun mediaIdsHeenEnTerug() {
        assertEquals(MediaIds.Parsed.TrackId("16612665", "177678262"), MediaIds.parse(MediaIds.track("16612665", "177678262")))
        assertEquals(MediaIds.Parsed.AlbumId("42"), MediaIds.parse(MediaIds.album("42")))
        assertEquals(MediaIds.Parsed.TagId("topper"), MediaIds.parse(MediaIds.tag("topper")))
        assertEquals(MediaIds.Parsed.Favorites, MediaIds.parse(MediaIds.FAVORITES))
        assertEquals(MediaIds.Parsed.Artists, MediaIds.parse(MediaIds.ARTISTS))
        assertEquals(MediaIds.Parsed.Tags, MediaIds.parse(MediaIds.TAGS))
        assertEquals(MediaIds.Parsed.ArtistId("AC/DC"), MediaIds.parse(MediaIds.artist("AC/DC")))
        assertEquals(MediaIds.Parsed.TagId("d&b"), MediaIds.parse(MediaIds.tag("d&b")))
        assertEquals(MediaIds.Parsed.Root, MediaIds.parse(MediaIds.ROOT))
        assertEquals(null, MediaIds.parse("onzin"))
    }
}
