package com.filemind.smartmanager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenPolicyVideoTest {
    @Test fun videoNames() {
        assertTrue(OpenPolicy.isVideoName("clip.MP4")); assertTrue(OpenPolicy.isVideoName("a.mkv"))
        assertFalse(OpenPolicy.isVideoName("a.jpg")); assertFalse(OpenPolicy.isVideoName("noext"))
    }
    @Test fun internalModeOpensVideoInsideTheApp() {
        assertEquals(OpenAction.INTERNAL, OpenPolicy.decide(OpenMode.INTERNAL, isImage = false, isVideo = true))
        assertEquals(OpenAction.DEFAULT, OpenPolicy.decide(OpenMode.INTERNAL, isImage = false, isVideo = false))
        assertEquals(OpenAction.INTERNAL, OpenPolicy.decide(OpenMode.INTERNAL, true))
    }
}
