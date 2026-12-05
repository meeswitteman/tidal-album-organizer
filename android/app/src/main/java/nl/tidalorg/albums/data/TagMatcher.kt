package nl.tidalorg.albums.data

import nl.tidalorg.albums.tidal.Album
import nl.tidalorg.albums.tidal.Parsing
import nl.tidalorg.albums.tidal.Tag
import nl.tidalorg.albums.tidal.TagTrackRef

/**
 * Koppelt tag-playlists aan favoriete albums.
 *
 * De desktop-app zet per getagd album één track in playlist "#tag". Meestal hoort die
 * track bij exact het favoriete album-ID. Is het favoriete album niet meer beschikbaar
 * op Tidal, dan staat er een track van een andere versie in: koppel dan op artiest + titel.
 */
object TagMatcher {
    const val PREFIX = "#"

    fun tagName(playlistName: String): String? =
        playlistName.takeIf { it.startsWith(PREFIX) && it.length > PREFIX.length }?.removePrefix(PREFIX)

    fun match(favorites: List<Album>, playlists: Map<String, List<TagTrackRef>>): List<Tag> {
        val ids = favorites.mapTo(HashSet()) { it.id }
        val byKey = favorites.groupBy { key(it.artist, it.title) }
        return playlists.mapNotNull { (playlistName, refs) ->
            val name = tagName(playlistName) ?: return@mapNotNull null
            val albumIds = refs.flatMapTo(LinkedHashSet()) { ref ->
                if (ref.albumId in ids) listOf(ref.albumId)
                else byKey[key(ref.artist, ref.albumTitle)].orEmpty().map { it.id }
            }
            Tag(name, albumIds)
        }.sortedBy { it.name.lowercase() }
    }

    private fun key(artist: String, title: String) = Parsing.normalize(artist) + "\u0000" + Parsing.normalize(title)

    /** Albums die alle gekozen tags hebben; geen keuze = alles. */
    fun filter(albums: List<Album>, tags: List<Tag>, selected: Set<String>): List<Album> {
        if (selected.isEmpty()) return albums
        val sets = tags.filter { it.name in selected }.map { it.albumIds }
        if (sets.size < selected.size) return emptyList()
        return albums.filter { a -> sets.all { a.id in it } }
    }
}
