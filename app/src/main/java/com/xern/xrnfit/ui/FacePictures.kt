package com.xern.xrnfit.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.xern.xrnfit.watch.FacePreview
import java.io.File

/**
 * The pictures of the watch's faces, one PNG a face id in the app's own files. The watch sends
 * none: a face xrnfit puts on the watch keeps the picture its file carries ([FacePreview]), and
 * any other (the watch's built-in faces) gets one from a file of the same face or from a photo of
 * the watch showing it, framed by the owner ([PhotoFrameSheet]).
 */
class FacePictures(private val context: Context) {
    private val dir = File(context.filesDir, "faces")

    private fun file(id: String): File? = id.takeIf { ID.matches(it) }?.let { File(dir, "$it.png") }

    fun save(id: String, p: FacePreview.Picture): Boolean {
        val f = file(id) ?: return false
        return write(f, Bitmap.createBitmap(p.argb, p.width, p.height, Bitmap.Config.ARGB_8888))
    }

    /** A photo, turned as it was taken and no bigger than [PHOTO_MOST] a side, for [Framing]; null when it can't be read. */
    fun photo(uri: Uri): Bitmap? = runCatching {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > PHOTO_MOST) d.setTargetSize(info.size.width * PHOTO_MOST / longest, info.size.height * PHOTO_MOST / longest)
        }
    }.getOrNull()

    /** The part [crop] of [photo], framed by the owner, as the face's picture at the screen's size. */
    internal fun saveFramed(id: String, photo: Bitmap, crop: Crop): Boolean {
        val f = file(id) ?: return false
        val part = runCatching { Bitmap.createBitmap(photo, crop.left, crop.top, crop.width, crop.height) }.getOrNull() ?: return false
        return write(f, Bitmap.createScaledBitmap(part, SCREEN_W, SCREEN_H, true))
    }

    fun load(ids: Collection<String>): Map<String, ImageBitmap> = ids.mapNotNull { id ->
        file(id)?.takeIf { it.exists() }?.let { f -> BitmapFactory.decodeFile(f.path)?.let { id to it.asImageBitmap() } }
    }.toMap()

    fun delete(id: String) {
        file(id)?.delete()
    }

    private fun write(f: File, bmp: Bitmap): Boolean = runCatching {
        dir.mkdirs()
        val part = File(dir, "${f.name}.part")
        part.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        part.renameTo(f)
    }.getOrDefault(false)

    private companion object {
        val ID = Regex("^\\d{1,20}$")
        const val SCREEN_W = 320
        const val SCREEN_H = 385
        const val PHOTO_MOST = 3000
    }
}
