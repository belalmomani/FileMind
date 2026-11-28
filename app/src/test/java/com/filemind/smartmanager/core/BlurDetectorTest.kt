package com.filemind.smartmanager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BlurDetectorTest {
    private val w = 40; private val h = 40
    @Test fun flatImageIsBlurry() {
        val v = BlurDetector.laplacianVariance(IntArray(w * h) { 120 }, w, h)
        assertEquals(0.0, v, 1e-9); assertTrue(v < BlurDetector.BLURRY_BELOW)
    }
    @Test fun smoothGradientIsBlurry() {
        val v = BlurDetector.laplacianVariance(IntArray(w * h) { (it % w) * 6 }, w, h)
        assertTrue(v < BlurDetector.BLURRY_BELOW)
    }
    @Test fun sharpCheckerboardIsSharp() {
        val v = BlurDetector.laplacianVariance(IntArray(w * h) { if (((it % w) + (it / w)) % 2 == 0) 0 else 255 }, w, h)
        assertTrue(v > 1000 * BlurDetector.BLURRY_BELOW)
    }
    @Test fun grayAndTinyInputs() {
        assertEquals(255, BlurDetector.gray(0xFFFFFFFF.toInt())); assertEquals(0, BlurDetector.gray(0xFF000000.toInt()))
        assertEquals(Double.MAX_VALUE, BlurDetector.laplacianVariance(IntArray(4), 2, 2), 0.0)
    }
}
