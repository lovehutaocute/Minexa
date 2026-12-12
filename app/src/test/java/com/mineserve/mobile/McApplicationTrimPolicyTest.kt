package com.mineserve.mobile

import android.content.ComponentCallbacks2
import org.junit.Assert.assertEquals
import org.junit.Test

class McApplicationTrimPolicyTest {

    @Suppress("DEPRECATION")
    @Test
    fun trimMemoryMapsLevelsToDelayedVsImmediateRelease() {
        assertEquals(60_000L, McApplication.UI_HIDDEN_TRIM_DELAY_MS)

        assertEquals(
            McApplication.Companion.ImageTrimAction.NONE,
            McApplication.decideImageCacheTrim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE)
        )
        assertEquals(
            McApplication.Companion.ImageTrimAction.NONE,
            McApplication.decideImageCacheTrim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        )
        assertEquals(
            McApplication.Companion.ImageTrimAction.DELAYED,
            McApplication.decideImageCacheTrim(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        )
        assertEquals(
            McApplication.Companion.ImageTrimAction.DELAYED,
            McApplication.decideImageCacheTrim(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        )
        assertEquals(
            McApplication.Companion.ImageTrimAction.DELAYED,
            McApplication.decideImageCacheTrim(ComponentCallbacks2.TRIM_MEMORY_MODERATE)
        )
        assertEquals(
            McApplication.Companion.ImageTrimAction.IMMEDIATE,
            McApplication.decideImageCacheTrim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        )
        assertEquals(
            McApplication.Companion.ImageTrimAction.IMMEDIATE,
            McApplication.decideImageCacheTrim(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        )
    }
}
