package com.example.emptykeyboard

import android.Manifest
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * BK-14.5: свежий скриншот в обычном поле даёт временную копию в
 * cacheDir/screenshot_share, а в парольном поле копия не появляется.
 *
 * Проверяет реальный путь RecentScreenshots: MediaStore -> onMediaChanged() ->
 * prepareShareUri(). Production-код не меняется.
 */
@RunWith(AndroidJUnit4::class)
class ScreenshotCacheRuntimeTest : ImeTestBase() {

    private val insertedUris = mutableListOf<Uri>()

    @Before
    fun setUpScreenshotCache() {
        super.baseSetUp()
        grantMediaReadPermission()
        setBoolPref(PREF_RECENT_SCREENSHOTS, true)
        deleteScreenshotShareCache()
    }

    @After
    fun tearDownScreenshotCache() {
        val resolver = targetContext.contentResolver
        for (uri in insertedUris) {
            try {
                resolver.delete(uri, null, null)
            } catch (_: Throwable) {
                // Чистим всё, что смогли: упавший delete не должен скрыть причину падения теста.
            }
        }
        insertedUris.clear()
        deleteScreenshotShareCache()
    }

    @Test
    fun screenshotCacheCreatedInPlainFieldButNotInPasswordField() {
        launchTestFields()

        // Фаза 1: обычное поле — копия свежего скриншота должна появиться.
        openField(TestFieldActivity.FIELD_PLAIN)
        SystemClock.sleep(1500)
        insertScreenshot("plain1")
        val plainCache = waitForShareCacheFile(timeoutMs = 8000)
        assertTrue(
            "В обычном поле временная копия должна появиться: ${describeCacheDir()}",
            plainCache != null
        )

        // Фаза 2: парольное поле — после новой вставки кэш должен остаться пустым.
        deleteScreenshotShareCache()
        openField(TestFieldActivity.FIELD_PASSWORD)
        SystemClock.sleep(1500)
        insertScreenshot("password")
        SystemClock.sleep(5000)
        val passwordCache = listShareCacheFiles()
        assertTrue(
            "В парольном поле кэш должен остаться пустым: ${describeCacheDir()}",
            passwordCache.isEmpty()
        )

        // Фаза 3: возврат в обычное поле — копия снова должна появляться.
        openField(TestFieldActivity.FIELD_PLAIN)
        SystemClock.sleep(1500)
        insertScreenshot("plain2")
        val afterReturn = waitForShareCacheFile(timeoutMs = 8000)
        assertTrue(
            "После возврата в обычное поле копия должна снова появляться: ${describeCacheDir()}",
            afterReturn != null
        )
    }

    private fun grantMediaReadPermission() {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .grantRuntimePermission(pkg, permission)
    }

    private fun insertScreenshot(tag: String): Uri {
        val resolver = targetContext.contentResolver
        val name = "Screenshot_bk145_${tag}_${SystemClock.uptimeMillis()}.png"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Screenshots")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw AssertionError("MediaStore.insert вернул null для $name")
        insertedUris.add(uri)
        try {
            resolver.openOutputStream(uri).use { out ->
                if (out == null) throw AssertionError("openOutputStream вернул null для $uri")
                val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.MAGENTA)
                val compressed = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                bitmap.recycle()
                if (!compressed) throw AssertionError("Bitmap.compress вернул false для $uri")
            }
            val done = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            val updated = resolver.update(uri, done, null, null)
            if (updated <= 0) {
                throw AssertionError("Не удалось снять IS_PENDING для $uri, updated=$updated")
            }
        } catch (t: Throwable) {
            // Не оставляем битую запись в галерее, если запись файла не удалась.
            try {
                resolver.delete(uri, null, null)
            } catch (_: Throwable) {
            }
            insertedUris.remove(uri)
            throw t
        }
        return uri
    }

    private fun waitForShareCacheFile(timeoutMs: Long): File? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            listShareCacheFiles()
                .firstOrNull { it.isFile && it.length() > 0L }
                ?.let { return it }
            SystemClock.sleep(250)
        }
        return null
    }

    private fun listShareCacheFiles(): List<File> {
        val dir = shareCacheDir()
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles()?.sortedBy { it.name }?.toList() ?: emptyList()
    }

    private fun shareCacheDir(): File = File(targetContext.cacheDir, "screenshot_share")

    private fun deleteScreenshotShareCache() {
        val dir = shareCacheDir()
        if (dir.exists()) {
            dir.deleteRecursively()
        }
    }

    private fun describeCacheDir(): String {
        val dir = shareCacheDir()
        if (!dir.exists()) return "каталог отсутствует (${dir.absolutePath})"
        val files = dir.listFiles()?.toList() ?: emptyList()
        if (files.isEmpty()) return "каталог пуст (${dir.absolutePath})"
        return "каталог ${dir.absolutePath}, файлы=" +
            files.joinToString(prefix = "[", postfix = "]") { "${it.name}:${it.length()}B" }
    }
}
