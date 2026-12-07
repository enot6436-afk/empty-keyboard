package com.example.emptykeyboard.privacy

import com.example.emptykeyboard.SourceScan
import com.example.emptykeyboard.clearScreenshotShareCache
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BK-14.5: временная копия скриншота в cacheDir не создаётся в парольном
 * поле и не переживает выключение функции или уничтожение сервиса.
 */
class ScreenshotCachePrivacyBk145Test {

    @Test
    fun sensitiveFieldDoesNotPrepareShareCache() {
        val gate = SourceScan.functionBody("RecentScreenshot.kt", "shareCacheAllowed")
            ?: error("нет shareCacheAllowed")
        assertTrue(
            "гейт должен учитывать чувствительное поле",
            gate.contains("service.isSensitiveInput()")
        )
        assertTrue(
            "гейт должен учитывать уничтожение сервиса",
            gate.contains("service.destroyed")
        )

        val watcher = SourceScan.functionBody("RecentScreenshot.kt", "onMediaChanged")
            ?: error("нет onMediaChanged")
        val gateAt = watcher.indexOf("shareCacheAllowed()")
        val prepareAt = watcher.indexOf("prepareShareUri(")
        assertTrue("onMediaChanged должен спрашивать гейт", gateAt >= 0)
        assertTrue(
            "onMediaChanged должен проверять гейт до подготовки кэша",
            prepareAt > gateAt
        )

        val prepare = SourceScan.functionBody("RecentScreenshot.kt", "prepareShareUri")
            ?: error("нет prepareShareUri")
        assertTrue(
            "prepareShareUri должен сам проверять гейт",
            prepare.contains("shareCacheAllowed()")
        )
    }

    @Test
    fun shareCacheIsClearedWhenFeatureTurnsOff() {
        val update = SourceScan.functionBody("RecentScreenshot.kt", "updateObservation")
            ?: error("нет updateObservation")
        val disabledAt = update.indexOf("!shouldObserve")
        val clearAt = update.indexOf("clearShareCache()")
        assertTrue(
            "updateObservation должен чистить кэш при выключении функции",
            clearAt >= 0
        )
        assertTrue(
            "очистка должна быть в ветке !shouldObserve",
            disabledAt >= 0 && clearAt > disabledAt
        )
    }

    @Test
    fun releaseClearsShareCacheAndOnlyOwnDirIsDeleted() {
        val release = SourceScan.functionBody("RecentScreenshot.kt", "release")
            ?: error("нет release")
        assertTrue(
            "release должен чистить кэш при уничтожении сервиса",
            release.contains("clearShareCache()")
        )

        val helper = SourceScan.functionBody("RecentScreenshot.kt", "clearScreenshotShareCache")
            ?: error("нет clearScreenshotShareCache")
        assertTrue(
            "удаляется только подкаталог screenshot_share",
            helper.contains("SHARE_CACHE_DIR") || helper.contains("\"screenshot_share\"")
        )
        assertTrue("каталог удаляется рекурсивно", helper.contains("deleteRecursively()"))
        assertFalse(
            "нельзя удалять весь cacheDir",
            helper.contains("cacheDir.deleteRecursively")
        )
    }

    @Test
    fun cleanupDeletesOnlyScreenshotShareDir() {
        val cacheDir = Files.createTempDirectory("bk145-cache").toFile()
        try {
            val shareDir = File(cacheDir, "screenshot_share").apply { mkdirs() }
            File(shareDir, "shot_1.png").writeBytes(byteArrayOf(1, 2, 3))
            File(shareDir, "nested").mkdirs()
            File(shareDir, "nested/shot_2.png").writeText("copy")
            val foreign = File(cacheDir, "keep.txt").apply { writeText("keep") }

            clearScreenshotShareCache(cacheDir)

            assertFalse("подкаталог скриншотов должен исчезнуть", shareDir.exists())
            assertTrue("чужой файл в cacheDir должен остаться", foreign.exists())
            assertEquals("keep", foreign.readText())
        } finally {
            cacheDir.deleteRecursively()
        }
    }
}
