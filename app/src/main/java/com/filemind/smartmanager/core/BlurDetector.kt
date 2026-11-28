package com.filemind.smartmanager.core

/** Classic sharpness test: variance of the Laplacian of the grayscale image. Few sharp edges (blur, black frames, thumb over the lens) = low value. */
object BlurDetector {
    /** Tuned for images downscaled to ~512 px. A hint only: dark or very simple photos can score low, so the user always reviews before deleting. */
    const val BLURRY_BELOW = 60.0

    fun gray(argb: Int): Int {
        val r = (argb shr 16) and 0xFF; val g = (argb shr 8) and 0xFF; val b = argb and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }

    fun laplacianVariance(gray: IntArray, w: Int, h: Int): Double {
        if (w < 3 || h < 3 || gray.size < w * h) return Double.MAX_VALUE
        var sum = 0.0; var sumSq = 0.0; var n = 0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val l = (gray[i - 1] + gray[i + 1] + gray[i - w] + gray[i + w] - 4 * gray[i]).toDouble()
            sum += l; sumSq += l * l; n++
        }
        val mean = sum / n
        return sumSq / n - mean * mean
    }
}
