package com.filemind.smartmanager.data

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.filemind.smartmanager.core.BlurDetector

object PhotoQuality {
    /** Sharpness score of one image (decoded at ~512 px, so it is cheap), or null if it cannot be decoded. */
    fun blurScore(cr: ContentResolver, uri: Uri): Double? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null else {
            var sample = 1
            while (bounds.outWidth / sample > 512 && bounds.outHeight / sample > 512) sample *= 2
            val o = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.RGB_565 }
            val bmp = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            if (bmp == null) null else {
                val w = bmp.width; val h = bmp.height
                val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h); bmp.recycle()
                BlurDetector.laplacianVariance(IntArray(px.size) { BlurDetector.gray(px[it]) }, w, h)
            }
        }
    } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }
}
