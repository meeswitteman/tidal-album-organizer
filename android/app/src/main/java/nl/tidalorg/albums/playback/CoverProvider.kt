package nl.tidalorg.albums.playback

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException
import nl.tidalorg.albums.tidal.TidalClient
import nl.tidalorg.albums.tidal.TidalImages
import okhttp3.Request

/**
 * Levert album-covers als content://-URI. Android Auto laadt geen https-artwork,
 * alleen content:// en android.resource://. Covers worden gedownload en gecachet.
 */
class CoverProvider : ContentProvider() {
    companion object {
        private val COVER_ID = Regex("^[0-9a-fA-F-]{8,64}$")
        fun uri(context: Context, cover: String?): Uri? =
            cover?.takeIf { COVER_ID.matches(it) }?.let { Uri.parse("content://${context.packageName}.covers/$it") }
    }

    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val ctx = context ?: throw FileNotFoundException()
        val cover = uri.lastPathSegment?.takeIf { COVER_ID.matches(it) } ?: throw FileNotFoundException(uri.toString())
        val dir = File(ctx.cacheDir, "covers").apply { mkdirs() }
        val file = File(dir, "$cover.jpg")
        if (!file.exists()) {
            val url = TidalImages.coverUrl(cover, 320) ?: throw FileNotFoundException()
            try {
                TidalClient.get(ctx).http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (!resp.isSuccessful) throw FileNotFoundException("HTTP ${resp.code}")
                    val tmp = File(dir, "$cover.tmp")
                    tmp.outputStream().use { out -> resp.body!!.byteStream().copyTo(out) }
                    tmp.renameTo(file)
                }
            } catch (e: FileNotFoundException) {
                throw e
            } catch (e: Exception) {
                throw FileNotFoundException(e.message)
            }
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "image/jpeg"
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
