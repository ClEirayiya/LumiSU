package me.weishu.claudsu.ui

import me.weishu.claudsu.ui.screen.module.ArtworkLimits
import me.weishu.claudsu.ui.screen.module.artworkKey
import org.junit.Assert.*
import org.junit.Test

class ModuleArtworkTest {
    @Test fun moduleIdNeverBecomesAPath() {
        val key = artworkKey("../../system/etc/selinux")
        assertEquals(64, key.length); assertTrue(key.all { it in '0'..'9' || it in 'a'..'f' })
    }
    @Test fun keysAreDeterministic() = assertEquals(artworkKey("example"), artworkKey("example"))
    @Test fun modulesHaveIndependentImages() = assertNotEquals(artworkKey("first"), artworkKey("second"))
    @Test fun smallImagesKeepNativeSize() = assertEquals(1, ArtworkLimits.sampleSize(640, 480))
    @Test fun largeImagesAreDownsampled() = assertEquals(4, ArtworkLimits.sampleSize(4000, 3000))
    @Test(expected = IllegalArgumentException::class) fun rejectInvalidImage() { ArtworkLimits.sampleSize(-1, -1) }
    @Test(expected = IllegalArgumentException::class) fun rejectOversizedImage() { ArtworkLimits.sampleSize(10000, 10000) }
    @Test fun pixelMultiplicationCannotOverflow() {
        assertTrue(runCatching { ArtworkLimits.sampleSize(Int.MAX_VALUE, Int.MAX_VALUE) }.isFailure)
    }
    @Test fun oddEdgesRemainBounded() = assertEquals(4, ArtworkLimits.sampleSize(2049, 1000))
    @Test fun unlimitedDescriptionNeverPassesZeroToText() {
        assertEquals(Int.MAX_VALUE, me.weishu.claudsu.ui.screen.module.descriptionLineLimit(0))
        assertEquals(4, me.weishu.claudsu.ui.screen.module.descriptionLineLimit(4))
    }
    @Test fun inputLimitIsBounded() = assertTrue(ArtworkLimits.INPUT_BYTES <= 12 * 1024 * 1024)
}