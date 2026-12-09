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

    /** [playlistIds]: playlistnaam → UUID, voor het later bewerken van de tag. */
    fun match(
        favorites: List<Album>,
        playlists: Map<String, List<TagTrackRef>>,
        playlistIds: Map<String, String> = emptyMap(),
    ): List<Tag> {
        val ids = favorites.mapTo(HashSet()) { it.id }
        val byKey = favorites.groupBy { key(it.artist, it.title) }
        return playlists.mapNotNull { (playlistName, refs) ->
            val name = tagName(playlistName) ?: return@mapNotNull null
            val albumIds = refs.flatMapTo(LinkedHashSet()) { ref -> albumsOf(ref, ids, byKey) }
            Tag(name, albumIds, playlistIds[playlistName])
        }.sortedBy { it.name.lowercase() }
    }

    private fun albumsOf(ref: TagTrackRef, ids: Set<String>, byKey: Map<String, List<Album>>): List<String> =
        if (ref.albumId.isEmpty()) emptyList()
        else if (ref.albumId in ids) listOf(ref.albumId)
        else byKey[key(ref.artist, ref.albumTitle)].orEmpty().map { it.id }

    /** Posities in de playlist van de tracks die bij [album] horen (om het album uit de tag te halen). */
    fun positionsOf(album: Album, favorites: List<Album>, refs: List<TagTrackRef>): List<Int> {
        val ids = favorites.mapTo(HashSet()) { it.id }
        val byKey = favorites.groupBy { key(it.artist, it.title) }
        return refs.indices.filter { album.id in albumsOf(refs[it], ids, byKey) }
    }

    /** Geldige naam voor een nieuwe tag, of een foutmelding. */
    fun validateNewName(raw: String, existing: List<Tag>): Result<String> {
        val name = raw.trim().removePrefix(PREFIX).trim()
        return when {
            name.isEmpty() -> Result.failure(IllegalArgumentException("Geef de tag een naam"))
            existing.any { it.name.equals(name, ignoreCase = true) } ->
                Result.failure(IllegalArgumentException("Tag #$name bestaat al"))
            else -> Result.success(name)
        }
    }

    /** Tag met dit album erbij of eraf (lokaal bijwerken na een geslaagde wijziging in Tidal). */
    fun withAlbum(tags: List<Tag>, tagName: String, albumId: String, on: Boolean): List<Tag> =
        tags.map { if (it.name == tagName) it.copy(albumIds = if (on) it.albumIds + albumId else it.albumIds - albumId) else it }

    private fun key(artist: String, title: String) = Parsing.normalize(artist) + "\u0000" + Parsing.normalize(title)

    /** Albums die alle gekozen tags hebben; geen keuze = alles. */
    fun filter(albums: List<Album>, tags: List<Tag>, selected: Set<String>): List<Album> {
        if (selected.isEmpty()) return albums
        val sets = tags.filter { it.name in selected }.map { it.albumIds }
        if (sets.size < selected.size) return emptyList()
        return albums.filter { a -> sets.all { a.id in it } }
    }
}
