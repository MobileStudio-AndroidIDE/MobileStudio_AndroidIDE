package com.aide.mobilestudio

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Screen capture honouring Settings → Screen Recorder:
 *  - sr_format: PNG or JPEG
 *  - sr_quality: JPEG quality (High 95 / Medium 85 / Low 60)
 *  - sr_show_cursor: reserved — Android forbids pointer rendering in
 *    view-level capture, the flag is persisted for a future native capture.
 *
 * Saves to Pictures/MobileStudio and returns the file (or null on failure).
 */
object ScreenshotTools {

    fun capture(activity: Activity): File? {
        val view = activity.window.decorView
        if (view.width == 0 || view.height == 0) return null
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        view.draw(canvas)

        val format = EditorSettings.screenRecordFormat(activity).lowercase(Locale.US)
        val quality = when (EditorSettings.screenRecordQuality(activity).lowercase(Locale.US)) {
            "high" -> 95
            "low" -> 60
            else -> 85
        }
        val isPng = format != "jpg" && format != "jpeg"
        val fileName = "MobileStudio_" +
            SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) +
            (if (isPng) ".png" else ".jpg")
        val dir = File(
            activity.getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES)
                ?: activity.filesDir,
            "Screenshots",
        ).apply { mkdirs() }
        val out = File(dir, fileName)
        return try {
            out.outputStream().use { fos ->
                bitmap.compress(
                    if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG,
                    quality,
                    fos,
                )
            }
            bitmap.recycle()
            Toast.makeText(activity, "Screenshot saved: ${out.name}", Toast.LENGTH_SHORT).show()
            out
        } catch (e: Exception) {
            bitmap.recycle()
            Toast.makeText(activity, "Screenshot failed: ${e.message}", Toast.LENGTH_SHORT).show()
            null
        }
    }
}
