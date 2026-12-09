package nl.tidalorg.albums.tidal

import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Omzetten van Tidal-JSON naar modellen. Puur, zodat het zonder Android te testen is. */
object Parsing {
    val json = Json { ignoreUnknownKeys = true }

    fun JsonElement?.obj(): JsonObject? = this as? JsonObject
    fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    fun JsonObject.arr(key: String): JsonArray = (this[key] as? JsonArray) ?: JsonArray(emptyList())

    /** "artist" ontbreekt in zoekresultaten; dan de eerste uit "artists". */
    private fun artistName(o: JsonObject): String =
        o["artist"].obj()?.str("name")
            ?: o.arr("artists").firstOrNull().obj()?.str("name")
            ?: ""

    fun album(o: JsonObject, addedAt: String? = null): Album = Album(
        id = o.str("id") ?: error("album zonder id"),
        title = o.str("title") ?: "",
        artist = artistName(o),
        cover = o.str("cover"),
        numTracks = o.int("numberOfTracks") ?: 0,
        year = o.str("releaseDate")?.take(4)?.toIntOrNull(),
        addedAt = addedAt,
    )

    fun track(o: JsonObject): Track {
        val album = o["album"].obj()
        return Track(
            id = o.str("id") ?: error("track zonder id"),
            title = o.str("title") ?: "",
            trackNumber = o.int("trackNumber") ?: 0,
            volumeNumber = o.int("volumeNumber") ?: 1,
            duration = o.int("duration") ?: 0,
            artist = artistName(o),
            albumId = album?.str("id") ?: "",
            albumTitle = album?.str("title") ?: "",
            albumCover = album?.str("cover"),
        )
    }

    /** Pagina van /users/{id}/favorites/albums: items[] = { created, item: album }. */
    fun favoriteAlbumsPage(body: String): List<Album> =
        json.parseToJsonElement(body).jsonObject.arr("items").mapNotNull { el ->
            val wrapper = el.obj() ?: return@mapNotNull null
            wrapper["item"].obj()?.let { album(it, wrapper.str("created")) }
        }

    /** /albums/{id}/tracks: items[] = track. */
    fun albumTracksPage(body: String): List<Track> =
        json.parseToJsonElement(body).jsonObject.arr("items").mapNotNull { it.obj()?.let(::track) }

    /**
     * /playlists/{uuid}/items: items[] = { item: track, type }. Eén ref per item, zodat de
     * lijstpositie gelijk is aan de positie in de playlist (nodig om te verwijderen); een item
     * zonder album (bv. een video) krijgt een lege ref.
     */
    fun playlistTrackRefsPage(body: String): List<TagTrackRef> =
        json.parseToJsonElement(body).jsonObject.arr("items").map { el ->
            val item = el.obj()?.get("item").obj()
            val album = item?.get("album").obj()
            TagTrackRef(
                albumId = album?.str("id") ?: "",
                albumTitle = album?.str("title") ?: "",
                artist = item?.let(::artistName) ?: "",
            )
        }

    /** v2 my-collection/playlists/folders: items[] = { name, data: { id | uuid } }. */
    fun folderEntries(body: String): List<Pair<String, String>> =
        json.parseToJsonElement(body).jsonObject.arr("items").mapNotNull { el ->
            val o = el.obj() ?: return@mapNotNull null
            val data = o["data"].obj() ?: return@mapNotNull null
            val id = data.str("uuid") ?: data.str("id") ?: return@mapNotNull null
            (o.str("name") ?: data.str("title") ?: data.str("name") ?: return@mapNotNull null) to id
        }

    /** Antwoord van v2 create-playlist: { data: { uuid } } (soms zonder "data"-omhulsel). */
    fun createdPlaylistUuid(body: String): String? {
        val o = json.parseToJsonElement(body).jsonObject
        return o["data"].obj()?.str("uuid") ?: o.str("uuid")
    }

    /** /search?types=ALBUMS: albums.items[] = album. */
    fun searchAlbums(body: String): List<Album> =
        json.parseToJsonElement(body).jsonObject["albums"].obj()?.arr("items")
            ?.mapNotNull { it.obj()?.let { o -> album(o) } } ?: emptyList()

    /**
     * playbackinfopostpaywall: alleen BTS-manifests (base64-JSON met directe URL) zijn
     * rechtstreeks afspeelbaar; bij kwaliteit HIGH levert Tidal die.
     */
    fun streamUrl(playbackInfoBody: String): String {
        val info = json.parseToJsonElement(playbackInfoBody).jsonObject
        val mime = info.str("manifestMimeType") ?: ""
        require(mime == "application/vnd.tidal.bts") { "Niet-ondersteund streamformaat: $mime" }
        val manifest = String(Base64.getDecoder().decode(info.str("manifest") ?: ""))
        val m = json.parseToJsonElement(manifest).jsonObject
        require((m.str("encryptionType") ?: "NONE") == "NONE") { "Versleutelde stream" }
        return m.arr("urls").firstOrNull()?.let { (it as JsonPrimitive).content }
            ?: error("Geen stream-URL in manifest")
    }

    fun normalize(s: String): String = s.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
}

/** Gepagineerd ophalen met retry per pagina, zoals _fetch_page_with_retry in de desktop-app. */
object Paging {
    suspend fun <T> fetchAll(
        pageSize: Int,
        attempts: Int = 4,
        delayMs: suspend (attempt: Int) -> Unit = { kotlinx.coroutines.delay(500L * (it + 1)) },
        fetch: suspend (offset: Int) -> List<T>,
    ): List<T> {
        val result = mutableListOf<T>()
        var offset = 0
        while (true) {
            var page: List<T>? = null
            var last: Exception? = null
            for (attempt in 0 until attempts) {
                try {
                    page = fetch(offset); break
                } catch (e: Exception) {
                    if (e is AuthException || e is NotFoundException) throw e
                    last = e
                    delayMs(attempt)
                }
            }
            val p = page ?: throw last!!
            result += p
            if (p.size < pageSize) return result
            offset += pageSize
        }
    }
}

/** Niet (meer) ingelogd: opnieuw koppelen nodig. Wordt niet opnieuw geprobeerd. */
class AuthException(msg: String) : Exception(msg)

/** HTTP 404 (bv. album niet meer beschikbaar). Wordt niet opnieuw geprobeerd. */
class NotFoundException(msg: String) : java.io.IOException(msg)

/** HTTP 412: de playlist is gewijzigd sinds de ETag werd opgehaald. */
class ConflictException(msg: String) : java.io.IOException(msg)
