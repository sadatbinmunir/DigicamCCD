package com.silverccd.camera.data.storage

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.silverccd.camera.domain.model.CameraModelSpec
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ExifMetadataInput(
    val model: CameraModelSpec,
    val focalLength35mm: Float,
    val iso: Int,
    val exposureNs: Long,
    val width: Int,
    val height: Int,
    val timestampMs: Long
)

class MediaStoreExporter(private val context: Context) {

    private val prefs = context.getSharedPreferences("silverccd_dcf", Context.MODE_PRIVATE)
    private val exifDateFmt = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)

    @Synchronized
    fun nextImageDisplayName(suffix: String = ""): String {
        val next = (prefs.getInt("img_counter", 0) + 1).coerceAtLeast(1)
        prefs.edit().putInt("img_counter", next).apply()
        return "DSC0%04d%s.JPG".format(next, suffix)
    }

    @Synchronized
    fun nextVideoDisplayName(): String {
        val next = (prefs.getInt("vid_counter", 0) + 1).coerceAtLeast(1)
        prefs.edit().putInt("vid_counter", next).apply()
        return "MAH0%04d.MP4".format(next)
    }

    fun saveJpegToGallery(
        bitmap: Bitmap,
        displayName: String,
        exifInput: ExifMetadataInput?
    ): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/CyberShot")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore insert failed for $displayName")

        val tempFile = File(context.cacheDir, "tmp_$displayName")
        try {
            tempFile.outputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }
            if (exifInput != null) {
                applySonyExif(tempFile, exifInput)
            }
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(tempFile).use { input ->
                    input.copyTo(out)
                }
            } ?: error("Unable to open MediaStore output stream")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
        } finally {
            tempFile.delete()
        }
        return uri
    }

    fun saveGifToGallery(gifBytes: ByteArray, displayName: String): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/gif")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/CyberShot")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore GIF insert failed for $displayName")
        resolver.openOutputStream(uri)?.use { out ->
            out.write(gifBytes)
        } ?: error("Unable to open GIF output stream")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        return uri
    }

    fun saveVideoToGallery(videoFile: File, displayName: String): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/CyberShot")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore video insert failed")
        resolver.openOutputStream(uri)?.use { out ->
            FileInputStream(videoFile).use { input -> input.copyTo(out) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        return uri
    }

    private fun applySonyExif(file: File, meta: ExifMetadataInput) {
        val exif = ExifInterface(file.absolutePath)
        exif.setAttribute(ExifInterface.TAG_MAKE, "SONY")
        exif.setAttribute(ExifInterface.TAG_MODEL, meta.model.modelTag)
        exif.setAttribute(ExifInterface.TAG_SOFTWARE, "SilverCCD BIONZ v1.0")
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
        exif.setAttribute(ExifInterface.TAG_IMAGE_WIDTH, meta.width.toString())
        exif.setAttribute(ExifInterface.TAG_IMAGE_LENGTH, meta.height.toString())

        val focal35 = meta.focalLength35mm.toInt().coerceIn(24, 400)
        val realFocalNumerator = (focal35 * 45 / 25).coerceAtLeast(45) // ~4.5mm-45mm CCD lens
        exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, "$realFocalNumerator/10")
        exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, focal35.toString())
        exif.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, meta.iso.toString())

        val expSec = (meta.exposureNs / 1_000_000_000.0).coerceIn(0.00025, 2.0)
        exif.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, expSec.toString())
        val fNum = if (focal35 <= 35) "2.6" else if (focal35 <= 75) "3.5" else "5.9"
        exif.setAttribute(ExifInterface.TAG_F_NUMBER, fNum)

        val dateStr = exifDateFmt.format(Date(meta.timestampMs))
        exif.setAttribute(ExifInterface.TAG_DATETIME, dateStr)
        exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, dateStr)
        exif.saveAttributes()
    }
}
