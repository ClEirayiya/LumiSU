package me.weishu.claudsu.ui.util

import org.junit.Assert.*
import org.junit.Test

class SusfsSupportedKmisOutputTest {
    @Test fun failureIsUnknownNotEmptySupport() {
        assertNull(parseSusfsSupportedKmis(1, "android15-6.6"))
        assertNull(parseSusfsSupportedKmis(0, "unexpected diagnostics"))
    }
    @Test fun emptySuccessAndSortedAssetsRemainDistinct() {
        assertEquals(emptyList<String>(), parseSusfsSupportedKmis(0, ""))
        assertEquals(listOf("android14-6.1", "android15-6.6"), parseSusfsSupportedKmis(0, "android15-6.6\nandroid14-6.1\nandroid15-6.6\n"))
    }
}
