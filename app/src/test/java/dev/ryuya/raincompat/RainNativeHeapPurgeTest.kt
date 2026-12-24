package dev.ryuya.raincompat

import dev.ryuya.raincompat.payload.RainNativeHeapPurge
import dev.ryuya.raincompat.payload.RainNativeHeapPurge.ApkCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RainNativeHeapPurgeTest {
    private val visiblePath = "/data/app/visible/base.apk"
    private val bundledPath = "/data/app/bundled/base.apk"

    @Test
    fun prefersVisiblePackageWhenBothFilesExist() {
        val files = setOf(visiblePath, bundledPath)
        assertEquals(
            ApkCandidate(visiblePath, fromVisiblePackage = true),
            RainNativeHeapPurge.selectApkCandidate(visiblePath, bundledPath, files::contains),
        )
    }

    @Test
    fun usesVisiblePackageAfterBundledApkWasRemoved() {
        assertEquals(
            ApkCandidate(visiblePath, fromVisiblePackage = true),
            RainNativeHeapPurge.selectApkCandidate(visiblePath, bundledPath) { it == visiblePath },
        )
    }

    @Test
    fun fallsBackToBundledApkWhenVisiblePathIsMissingOrRemoved() {
        for (path in listOf(null, "", visiblePath)) {
            assertEquals(
                ApkCandidate(bundledPath, fromVisiblePackage = false),
                RainNativeHeapPurge.selectApkCandidate(path, bundledPath) { it == bundledPath },
            )
        }
    }

    @Test
    fun returnsNullWhenNeitherApkIsAvailable() {
        assertNull(RainNativeHeapPurge.selectApkCandidate(visiblePath, bundledPath) { false })
        assertNull(RainNativeHeapPurge.selectApkCandidate(null, null) { true })
        assertNull(RainNativeHeapPurge.selectApkCandidate("", "") { true })
    }
}
