package com.filemind.smartmanager

import com.filemind.smartmanager.core.Category
import com.filemind.smartmanager.core.FileFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenCodecTest {
    @Test fun simpleScreensRoundTrip() {
        for (s in listOf(Screen.Home, Screen.Browser, Screen.Explorer, Screen.WhatsApp, Screen.PhotoClean, Screen.Transfer, Screen.Duplicates))
            assertEquals(s, ScreenCodec.decode(ScreenCodec.encode(s)!!))
    }

    @Test fun categoryListRoundTripsIncludingArabicTitle() {
        val s = Screen.Files("CAT_${Category.LARGE.name}", "الملفات الكبيرة | 100MB", Category.LARGE, null, "Download/أفلام")
        assertEquals(s, ScreenCodec.decode(ScreenCodec.encode(s)!!))
    }

    @Test fun screensWithCodeOrFiltersAreNotRestored() {
        assertNull(ScreenCodec.encode(Screen.Files("k", "t", null, null, custom = { _, _ -> true })))
        assertNull(ScreenCodec.encode(Screen.Files("k", "t", null, FileFilter(folderContains = "x"))))
        assertNull(ScreenCodec.encode(Screen.Vault))   // the vault always starts locked and is never restored
    }

    @Test fun garbageIsIgnored() {
        assertNull(ScreenCodec.decode("nonsense")); assertNull(ScreenCodec.decode("files|a|b")); assertNull(ScreenCodec.decode("files|a|b|NO_SUCH|"))
    }
}
