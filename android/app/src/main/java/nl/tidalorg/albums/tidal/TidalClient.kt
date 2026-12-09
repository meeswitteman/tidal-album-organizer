package nl.tidalorg.albums.tidal

import android.content.Context
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonObject
import nl.tidalorg.albums.BuildConfig
import nl.tidalorg.albums.tidal.Parsing.int
import nl.tidalorg.albums.tidal.Parsing.str
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Minimale Tidal-client, zelfde aanpak als tidalapi in de desktop-app:
 * OAuth device-login, Bearer-token met automatische refresh, v1/v2-endpoints.
 */
class TidalClient private constructor(context: Context) {
    companion object {
        private const val AUTH = "https://auth.tidal.com/v1/oauth2/"
        private const val V1 = "https://api.tidal.com/v1/"
        private const val V2 = "https://api.tidal.com/v2/"
        private const val CLIENT_VERSION = "2025.7.16"
        const val TAG_FOLDER = "Album-tags"
        // Zelfde tekst als de desktop-app (services/tag_playlist_sync.py)
        private const val TAG_PLAYLIST_DESCRIPTION =
            "Beheerd door TidalOrganizer: één track per album met deze tag. Niet handmatig wijzigen."
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 12; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/91.0.4472.114 Safari/537.36"

        @Volatile private var instance: TidalClient? = null
        fun get(context: Context): TidalClient =
            instance ?: synchronized(this) { instance ?: TidalClient(context.applicationContext).also { instance = it } }
    }

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val prefs = context.getSharedPreferences("tidal_auth", Context.MODE_PRIVATE)
    private val refreshLock = Any()

    val isLoggedIn: Boolean get() = prefs.getString("refresh_token", null) != null
    private val userId: String get() = prefs.getString("user_id", "") ?: ""
    private val countryCode: String get() = prefs.getString("country_code", "NL") ?: "NL"

    fun logout() = prefs.edit().clear().apply()

    // ---------- Inloggen (device-flow) ----------

    suspend fun startDeviceLogin(): DeviceLogin = io {
        val body = FormBody.Builder()
            .add("client_id", BuildConfig.TIDAL_CLIENT_ID)
            .add("scope", "r_usr w_usr w_sub")
            .build()
        val o = Parsing.json.parseToJsonElement(post(AUTH + "device_authorization", body)).jsonObject
        val uri = o.str("verificationUriComplete") ?: o.str("verificationUri") ?: "link.tidal.com"
        DeviceLogin(
            deviceCode = o.str("deviceCode")!!,
            userCode = o.str("userCode")!!,
            verificationUrl = if (uri.startsWith("http")) uri else "https://$uri",
            expiresInSec = o.int("expiresIn") ?: 300,
            intervalSec = o.int("interval") ?: 2,
        )
    }

    /** Wacht tot de gebruiker de koppelcode bevestigt; true bij succes, false bij verlopen. */
    suspend fun awaitDeviceLogin(login: DeviceLogin): Boolean {
        val deadline = System.currentTimeMillis() + login.expiresInSec * 1000L
        while (System.currentTimeMillis() < deadline) {
            delay(login.intervalSec * 1000L)
            val ok = io {
                val body = FormBody.Builder()
                    .add("client_id", BuildConfig.TIDAL_CLIENT_ID)
                    .add("client_secret", BuildConfig.TIDAL_CLIENT_SECRET)
                    .add("device_code", login.deviceCode)
                    .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                    .add("scope", "r_usr w_usr w_sub")
                    .build()
                http.newCall(Request.Builder().url(AUTH + "token").post(body).build()).execute().use { resp ->
                    val text = resp.body?.string() ?: ""
                    if (!resp.isSuccessful) {
                        val err = runCatching { Parsing.json.parseToJsonElement(text).jsonObject.str("error") }.getOrNull()
                        if (err == "expired_token") throw IOException("Koppelcode verlopen")
                        return@io false
                    }
                    storeTokens(text)
                    true
                }
            }
            if (ok) {
                loadSessionInfo()
                return true
            }
        }
        return false
    }

    private fun storeTokens(tokenJson: String) {
        val o = Parsing.json.parseToJsonElement(tokenJson).jsonObject
        prefs.edit()
            .putString("access_token", o.str("access_token"))
            .apply { o.str("refresh_token")?.let { putString("refresh_token", it) } }
            .apply()
    }

    private suspend fun loadSessionInfo() {
        val o = Parsing.json.parseToJsonElement(get(V1 + "sessions", withCountry = false)).jsonObject
        prefs.edit()
            .putString("user_id", o.str("userId"))
            .putString("country_code", o.str("countryCode") ?: "NL")
            .apply()
    }

    /** Nieuw access-token met het refresh-token; false als opnieuw inloggen nodig is. */
    private fun refresh(failedToken: String?): Boolean = synchronized(refreshLock) {
        // Een andere thread heeft intussen al ververst
        if (prefs.getString("access_token", null) != failedToken) return true
        val refreshToken = prefs.getString("refresh_token", null) ?: return false
        val body = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .add("client_id", BuildConfig.TIDAL_CLIENT_ID)
            .add("client_secret", BuildConfig.TIDAL_CLIENT_SECRET)
            .build()
        http.newCall(Request.Builder().url(AUTH + "token").post(body).build()).execute().use { resp ->
            if (resp.code in 400..499) {
                logout()
                return false
            }
            if (!resp.isSuccessful) throw IOException("Token verversen mislukt: HTTP ${resp.code}")
            storeTokens(resp.body!!.string())
            return true
        }
    }

    // ---------- HTTP ----------

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    private fun post(url: String, body: FormBody): String =
        http.newCall(Request.Builder().url(url).post(body).build()).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}: $text")
            text
        }

    /** Geauthenticeerde GET; ververst het token eenmalig bij 401. Blokkerend (aanroepen op IO). */
    fun getBlocking(url: HttpUrl, withCountry: Boolean = true): String = sendBlocking("GET", url, withCountry = withCountry).first

    /**
     * Geauthenticeerde aanroep; geeft body en ETag-header terug. Ververst het token eenmalig
     * bij 401. Blokkerend (aanroepen op IO).
     */
    private fun sendBlocking(
        method: String,
        url: HttpUrl,
        body: RequestBody? = null,
        headers: Map<String, String> = emptyMap(),
        withCountry: Boolean = true,
    ): Pair<String, String?> {
        val full = if (withCountry) url.newBuilder().setQueryParameter("countryCode", countryCode).build() else url
        repeat(2) { attempt ->
            val token = prefs.getString("access_token", null) ?: throw AuthException("Niet ingelogd")
            val req = Request.Builder().url(full)
                .method(method, body)
                .header("Authorization", "Bearer $token")
                .header("x-tidal-client-version", CLIENT_VERSION)
                .header("User-Agent", USER_AGENT)
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .build()
            http.newCall(req).execute().use { resp ->
                when {
                    resp.isSuccessful -> return (resp.body?.string() ?: "") to resp.header("ETag")
                    resp.code == 401 && attempt == 0 -> if (!refresh(token)) throw AuthException("Opnieuw inloggen nodig")
                    resp.code == 404 -> throw NotFoundException("Niet gevonden: ${full.encodedPath}")
                    resp.code == 412 -> throw ConflictException("Playlist is intussen gewijzigd")
                    else -> throw IOException("HTTP ${resp.code} voor $method ${full.encodedPath}")
                }
            }
        }
        throw AuthException("Opnieuw inloggen nodig")
    }

    private suspend fun send(
        method: String,
        url: String,
        params: Map<String, Any> = emptyMap(),
        body: RequestBody? = null,
        headers: Map<String, String> = emptyMap(),
    ): Pair<String, String?> = io {
        val b = url.toHttpUrl().newBuilder()
        params.forEach { (k, v) -> b.setQueryParameter(k, v.toString()) }
        sendBlocking(method, b.build(), body, headers)
    }

    private suspend fun get(url: String, withCountry: Boolean = true, params: Map<String, Any> = emptyMap()): String = io {
        val b = url.toHttpUrl().newBuilder()
        params.forEach { (k, v) -> b.setQueryParameter(k, v.toString()) }
        getBlocking(b.build(), withCountry)
    }

    // ---------- API ----------

    suspend fun favoriteAlbums(): List<Album> = Paging.fetchAll(100) { offset ->
        Parsing.favoriteAlbumsPage(
            get(V1 + "users/$userId/favorites/albums",
                params = mapOf("limit" to 100, "offset" to offset, "order" to "DATE", "orderDirection" to "DESC"))
        )
    }

    private suspend fun folderEntries(folderId: String, includeOnly: String) = Paging.fetchAll(50) { offset ->
        Parsing.folderEntries(
            get(V2 + "my-collection/playlists/folders",
                params = mapOf("folderId" to folderId, "includeOnly" to includeOnly, "limit" to 50, "offset" to offset, "order" to "NAME"))
        )
    }

    private suspend fun tagFolderId(): String? =
        folderEntries("root", "FOLDER").firstOrNull { it.first == TAG_FOLDER }?.second

    /** Playlists (naam → uuid) in de map "Album-tags"; leeg als die map niet bestaat. */
    suspend fun tagPlaylists(): Map<String, String> {
        val folderId = tagFolderId() ?: return emptyMap()
        return folderEntries(folderId, "PLAYLIST").toMap()
    }

    // ---------- Tag-playlists bewerken (zelfde endpoints als tidalapi in de desktop-app) ----------

    private val emptyBody get() = ByteArray(0).toRequestBody(null)

    /** Nieuwe privé-playlist in de map "Album-tags" (map wordt zo nodig aangemaakt); geeft de UUID. */
    suspend fun createTagPlaylist(name: String): String {
        val folderId = tagFolderId() ?: run {
            send("PUT", V2 + "my-collection/playlists/folders/create-folder",
                params = mapOf("name" to TAG_FOLDER, "folderId" to "root"), body = emptyBody)
            tagFolderId() ?: throw IOException("Map $TAG_FOLDER aanmaken mislukt")
        }
        val (text, _) = send("PUT", V2 + "my-collection/playlists/folders/create-playlist",
            params = mapOf("name" to name, "description" to TAG_PLAYLIST_DESCRIPTION, "folderId" to folderId), body = emptyBody)
        val uuid = Parsing.createdPlaylistUuid(text) ?: throw IOException("Playlist aanmaken mislukt")
        runCatching { send("PUT", V2 + "playlists/$uuid/set-private", body = emptyBody) }
        return uuid
    }

    /** ETag en aantal tracks; Tidal weigert wijzigingen zonder actuele ETag. */
    private suspend fun playlistState(uuid: String): Pair<String?, Int> {
        val (text, etag) = send("GET", V1 + "playlists/$uuid")
        return etag to (Parsing.json.parseToJsonElement(text).jsonObject.int("numberOfTracks") ?: 0)
    }

    /** Track achteraan toevoegen (dubbele worden overgeslagen). Eén keer opnieuw bij een gelijktijdige wijziging. */
    suspend fun addToPlaylist(uuid: String, trackId: String) = retryOnConflict {
        val (etag, count) = playlistState(uuid)
        val body = FormBody.Builder()
            .add("onArtifactNotFound", "SKIP")
            .add("trackIds", trackId)
            .add("toIndex", count.toString())
            .add("onDupes", "SKIP")
            .build()
        send("POST", V1 + "playlists/$uuid/items", body = body, headers = etagHeader(etag))
    }

    /** Tracks op deze posities verwijderen (max. 50 tegelijk, zoals tidalapi). */
    suspend fun removeFromPlaylist(uuid: String, positions: List<Int>) {
        if (positions.isEmpty()) return
        positions.sortedDescending().chunked(50).forEach { chunk ->
            retryOnConflict {
                val (etag, _) = playlistState(uuid)
                send("DELETE", V1 + "playlists/$uuid/items/${chunk.joinToString(",")}", headers = etagHeader(etag))
            }
        }
    }

    suspend fun deletePlaylist(uuid: String) {
        send("DELETE", V1 + "playlists/$uuid")
    }

    private fun etagHeader(etag: String?) = if (etag != null) mapOf("If-None-Match" to etag) else emptyMap()

    private suspend fun <T> retryOnConflict(block: suspend () -> T): T = try {
        block()
    } catch (e: ConflictException) {
        block()
    }

    suspend fun playlistTrackRefs(uuid: String): List<TagTrackRef> = Paging.fetchAll(100) { offset ->
        Parsing.playlistTrackRefsPage(get(V1 + "playlists/$uuid/items", params = mapOf("limit" to 100, "offset" to offset)))
    }

    suspend fun albumTracks(albumId: String): List<Track> = Paging.fetchAll(100) { offset ->
        try {
            Parsing.albumTracksPage(get(V1 + "albums/$albumId/tracks", params = mapOf("limit" to 100, "offset" to offset)))
        } catch (e: NotFoundException) {
            if (offset == 0) throw e else emptyList()
        }
    }.sortedWith(compareBy({ it.volumeNumber }, { it.trackNumber }))

    /**
     * Tracks van een album; is het album niet meer beschikbaar, dan die van de beschikbare
     * versie met dezelfde artiest + titel (zoals find_available_version in de desktop-app).
     */
    suspend fun albumTracksWithFallback(album: Album): List<Track> = try {
        albumTracks(album.id)
    } catch (e: NotFoundException) {
        val candidates = Parsing.searchAlbums(
            get(V1 + "search", params = mapOf("query" to "${album.artist} ${album.title}", "types" to "ALBUMS", "limit" to 20))
        ).filter {
            Parsing.normalize(it.title) == Parsing.normalize(album.title) &&
                Parsing.normalize(it.artist) == Parsing.normalize(album.artist)
        }.sortedBy { if (it.numTracks == album.numTracks) 0 else 1 }
        candidates.firstOrNull()?.let { albumTracks(it.id) } ?: emptyList()
    }

    /** Directe stream-URL (blokkerend; wordt vlak voor het afspelen aangeroepen). */
    fun streamUrlBlocking(trackId: String): String {
        val url = (V1 + "tracks/$trackId/playbackinfopostpaywall").toHttpUrl().newBuilder()
            .setQueryParameter("playbackmode", "STREAM")
            .setQueryParameter("audioquality", "HIGH")
            .setQueryParameter("assetpresentation", "FULL")
            .build()
        return Parsing.streamUrl(getBlocking(url))
    }
}
