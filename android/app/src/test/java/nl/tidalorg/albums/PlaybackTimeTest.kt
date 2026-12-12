package nl.tidalorg.albums

import nl.tidalorg.albums.playback.PlaybackTime
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackTimeTest {
    @Test fun minutenEnSeconden() {
        assertEquals("0:00", PlaybackTime.format(0))
        assertEquals("0:09", PlaybackTime.format(9_999))
        assertEquals("8:24", PlaybackTime.format(504_000))
    }

    @Test fun vanafEenUurMetUren() {
        assertEquals("1:02:03", PlaybackTime.format(3_723_000))
    }

    @Test fun negatiefWordtNul() {
        assertEquals("0:00", PlaybackTime.format(-500))
    }
}
