package com.example.emptykeyboard

import android.Manifest
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Size
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.inputmethod.EditorInfoCompat
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/** Подкаталог кэша для временных копий снимка, отдаваемых на вставку. */
private const val SHARE_CACHE_DIR = "screenshot_share"

/**
 * Свежие скриншоты: наблюдение за галереей и миниатюра последнего снимка.
 *
 * ContentObserver следит за `MediaStore.Images.Media.EXTERNAL_CONTENT_URI`;
 * как только в галерее появляется запись-скриншот (путь содержит
 * «Screenshots»/«Screenshot» или имя файла начинается с «Screenshot») не
 * старше часа, в фоне загружается мелкая миниатюра. Она живёт только
 * в памяти: скриншоты не копируются в хранилище клавиатуры и не отправляются
 * в сеть.
 *
 * Функция целиком зависит от разрешения на чтение галереи (его запрашивает
 * MainActivity) и от переключателя «Показывать свежие скриншоты», который
 * по умолчанию включён.
 */
internal class RecentScreenshots(private val service: EmptyKeyboardService) {

    /** Свежий скриншот: uri в галерее, момент создания, миниатюра и URI для вставки. */
    internal class Shot(
        val uri: Uri,
        val capturedAt: Long,
        val thumbnail: Bitmap?,
        val shareUri: Uri?
    )

    /** Запись из галереи, ещё без миниатюры. */
    private class Record(val uri: Uri, val capturedAt: Long)

    companion object {
        /** Нижняя граница времени показа капсулы, секунды. */
        const val CAPSULE_MIN_SECONDS = 15

        /** Верхняя граница времени показа капсулы, секунды. */
        const val CAPSULE_MAX_SECONDS = 300

        /** Время показа капсулы по умолчанию, секунды. */
        const val CAPSULE_DEFAULT_SECONDS = 60

        /** Возраст записи в галерее, который ещё считается свежим. */
        private const val MAX_RECORD_AGE_MS = 60 * 60 * 1000L

        /** Сколько самых свежих записей галереи просматриваем в поисках скриншота. */
        private const val MAX_RECORDS_SCAN = 20

        /** Пауза между ручными проверками галереи, миллисекунды. */
        private const val MANUAL_CHECK_THROTTLE_MS = 1_500L

        /** Сторона миниатюры в пикселях: 36dp с запасом на плотность экрана. */
        private const val THUMBNAIL_PX = 96

        private const val TAG = "SHOT"

        /** Момент последнего чтения временной копии принимающим приложением. */
        @Volatile
        private var shareReadAt = 0L

        /** Приложение открыло файл вставки: значит, `commitContent` дошёл. */
        internal fun markShareRead() {
            shareReadAt = SystemClock.elapsedRealtime()
        }

        /** Читало ли приложение файл после отметки [mark]. */
        internal fun wasShareReadSince(mark: Long): Boolean = shareReadAt > mark
    }

    /** Есть ли разрешение на чтение галереи: без него функция выключена. */
    internal fun hasPermission(): Boolean = hasMediaReadPermission(service)

    private val mainHandler = Handler(Looper.getMainLooper())

    private val executor =
        Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "recent-screenshot") }

    private val listeners = mutableListOf<() -> Unit>()

    /** Последний замеченный скриншот: uri, момент и миниатюра в памяти. */
    @Volatile
    private var current: Shot? = null

    /** Uri скриншота, который пользователь скрыл крестиком или уже вставил. */
    @Volatile
    private var dismissedUri: Uri? = null

    /** Uri скриншота, убранного кнопкой «Очистить всё» в панели буфера. */
    @Volatile
    private var clearedUri: Uri? = null

    /** Наблюдение сейчас включено. */
    @Volatile
    private var observing = false

    /** Момент последней ручной проверки галереи: смотрят не чаще раза в полторы секунды. */
    @Volatile
    private var lastManualCheckAt = 0L

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            onMediaChanged()
        }

        override fun onChange(selfChange: Boolean, uri: Uri?) {
            onMediaChanged()
        }
    }

    /**
     * Включает и выключает наблюдение по настройке и разрешению.
     *
     * Вызывается из сервиса при каждом показе клавиатуры и при старте.
     * Вслед за включением наблюдения галерея проверяется сама: скриншот мог
     * быть сделан, пока клавиатуры на экране не было, и наблюдатель его
     * не видел.
     */
    internal fun updateObservation(checkNow: Boolean = true) {
        val shouldObserve = service.recentScreenshotsEnabled && hasPermission()
        // Выключенная функция (или отозванное разрешение) не должна
        // оставлять на диске временные копии снимков: вставлять их больше
        // нельзя, а сам файл пережил бы перезапуск клавиатуры.
        if (!shouldObserve) clearShareCache()
        if (shouldObserve != observing) {
            observing = shouldObserve
            try {
                if (shouldObserve) {
                    service.contentResolver.registerContentObserver(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        true,
                        observer
                    )
                } else {
                    service.contentResolver.unregisterContentObserver(observer)
                    current = null
                    notifyListeners()
                }
            } catch (t: Throwable) {
                Diag.e(TAG, "observer registration failed", t)
            }
        }
        if (checkNow && shouldObserve) checkNow()
    }

    /**
     * Ручная проверка галереи: ищем свежий скриншот и показываем его, даже
     * если наблюдатель молчал. Не чаще раза в полторы секунды: показы
     * клавиатуры бывают частыми, а запрос по галерее стоит усилий.
     */
    internal fun checkNow() {
        if (!observing || service.destroyed) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastManualCheckAt < MANUAL_CHECK_THROTTLE_MS) return
        lastManualCheckAt = now
        onMediaChanged()
    }

    /** Подписка панели: капсула перерисовывается, когда скриншот сменился. */
    internal fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    /**
     * Свежий скриншот для капсулы или null: не истекло ли время показа,
     * не скрыл ли его пользователь, включена ли функция.
     */
    /**
     * Свежий скриншот для строки подсказок: не истекло ли время, не скрыл ли
     * его пользователь, включена ли функция. После вставки или печати чип
     * исчезает — этим отличается от [latestShot], который живёт в панели.
     */
    internal fun freshShot(): Shot? {
        val shot = latestShot() ?: return null
        if (dismissedUri == shot.uri) return null
        return shot
    }

    /**
     * Последний свежий скриншот для панели буфера: он остаётся в списке и
     * после вставки чипом, пока не появится новый снимок или пользователь
     * не очистит буфер.
     */
    internal fun latestShot(): Shot? {
        val shot = current ?: return null
        if (!service.recentScreenshotsEnabled) return null
        if (clearedUri == shot.uri) return null
        val elapsed = System.currentTimeMillis() - shot.capturedAt
        if (elapsed < 0 || elapsed >= MAX_RECORD_AGE_MS) return null
        return shot
    }

    /**
     * Гарантирует временную копию снимка для вставки. Если при первом
     * обнаружении копию создать не удалось (не было разрешения или сорвалось
     * чтение), она делается здесь ещё раз — иначе вставка уходила бы по
     * чужому `content://media/...`, который читает не каждое приложение.
     */
    internal fun ensureShareUri(shot: Shot): Shot {
        if (shot.shareUri != null) return shot
        val prepared = prepareShareUri(shot.uri, shot.capturedAt) ?: return shot
        val fixed = Shot(shot.uri, shot.capturedAt, shot.thumbnail, prepared)
        if (current?.uri == shot.uri) current = fixed
        return fixed
    }

    /** Скрыть чип до следующего скриншота; в панели снимок остаётся. */
    internal fun dismiss() {
        dismissedUri = current?.uri
        notifyListeners()
    }

    /** Убрать снимок и из панели: кнопка «Очистить всё». */
    internal fun clearLatest() {
        clearedUri = current?.uri
        notifyListeners()
    }

    /** Остановить наблюдение и забыть миниатюру: сервис уничтожается. */
    internal fun release() {
        try {
            if (observing) {
                service.contentResolver.unregisterContentObserver(observer)
                observing = false
            }
        } catch (_: Throwable) {
        }
        try {
            executor.shutdownNow()
        } catch (_: Throwable) {
        }
        clearShareCache()
        current = null
        listeners.clear()
    }

    /**
     * Галерея изменилась: ищем самую свежую запись и, если это скриншот
     * не старше часа, грузим миниатюру в фоне.
     */
    private fun onMediaChanged() {
        if (!observing || service.destroyed) return
        // В парольном/чувствительном поле временную копию не готовим: файл
        // снимка не должен появляться в кэше, пока пользователь вводит секрет.
        if (!shareCacheAllowed()) return
        try {
            executor.execute {
                if (!shareCacheAllowed()) return@execute
                val record = findLatestScreenshot() ?: return@execute
                // Тот же снимок, но временная копия для вставки уже готова:
                // делать нечего. Если копии нет (не хватило разрешения, сбой
                // чтения), пробуем подготовить её ещё раз.
                if (current?.uri == record.uri && current?.shareUri != null) return@execute
                // Поле могло стать чувствительным, пока шёл запрос к галерее.
                if (!shareCacheAllowed()) return@execute
                val thumbnail = loadThumbnail(record.uri)
                val shareUri = prepareShareUri(record.uri, record.capturedAt)
                mainHandler.post {
                    if (!shareCacheAllowed()) return@post
                    current = Shot(record.uri, record.capturedAt, thumbnail, shareUri)
                    notifyListeners()
                }
            }
        } catch (t: Throwable) {
            Diag.e(TAG, "screenshot watch failed", t)
        }
    }

    /**
     * Можно ли сейчас готовить временную копию снимка: сервис ещё жив, а
     * текущее поле не является паролем/чувствительным вводом.
     */
    private fun shareCacheAllowed(): Boolean {
        if (service.destroyed) return false
        if (service.isSensitiveInput()) return false
        return true
    }

    /** Удалить только свой подкаталог временных копий снимков. */
    private fun clearShareCache() {
        clearScreenshotShareCache(service.cacheDir)
    }

    /**
     * Свежий скриншот среди записей галереи. Ищем именно скриншоты по имени
     * файла и папке «Screenshots», а не просто самую свежую картинку: между
     * снимком и открытием клавиатуры в галерее могла появиться другая
     * картинка. Недописанные записи (IS_PENDING) пропускаются.
     */
    private fun findLatestScreenshot(): Record? {
        val resolver = service.contentResolver
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_ADDED
        )
        val name = MediaStore.Images.Media.DISPLAY_NAME
        // На Android 10+ папка «Screenshots» надёжнее старого пути DATA:
        // в новых версиях он может быть пустым.
        val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "${MediaStore.Images.Media.IS_PENDING}=0 AND (" +
                "LOWER($name) LIKE 'screenshot%' OR " +
                "LOWER(${MediaStore.Images.Media.RELATIVE_PATH}) LIKE '%screenshots%')"
        } else {
            "LOWER($name) LIKE 'screenshot%' OR " +
                "LOWER(${MediaStore.Images.Media.DATA}) LIKE '%screenshot%'"
        }
        return try {
            resolver.query(
                collection,
                projection,
                selection,
                null,
                "${MediaStore.Images.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                var scanned = 0
                while (cursor.moveToNext() && scanned < MAX_RECORDS_SCAN) {
                    scanned++
                    val id = cursor.getLong(0)
                    val addedAt = cursor.getLong(2) * 1000L
                    val age = System.currentTimeMillis() - addedAt
                    if (addedAt <= 0L || age < 0 || age > MAX_RECORD_AGE_MS) continue
                    return Record(ContentUris.withAppendedId(collection, id), addedAt)
                }
                null
            }
        } catch (t: Throwable) {
            Diag.e(TAG, "gallery query failed", t)
            null
        }
    }

    /**
     * Мелкая миниатюра в памяти: `loadThumbnail` на новых версиях,
     * декодирование с `inSampleSize` на старых. На диск ничего не пишется.
     */
    private fun loadThumbnail(uri: Uri): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                service.contentResolver.loadThumbnail(uri, Size(THUMBNAIL_PX, THUMBNAIL_PX), null)
            } else {
                decodeSampledThumbnail(uri)
            }
        } catch (t: Throwable) {
            Diag.e(TAG, "thumbnail load failed", t)
            null
        }
    }

    /**
     * Временная копия снимка в кэше приложения для вставки в другое
     * приложение. Свой FileProvider-URI читается принимающей стороной
     * надёжнее, чем `content://media/...`: доступ к чужому провайдеру через
     * `commitContent` и буфер обмена даёт не каждое приложение.
     *
     * Копия живёт только в кэше и удаляется сама: при следующем снимке
     * остаются два самых свежих файла. При выключении функции и уничтожении
     * сервиса каталог очищается целиком. На диск клавиатуры и в сеть ничего
     * не уходит.
     */
    private fun prepareShareUri(uri: Uri, capturedAt: Long): Uri? {
        if (!shareCacheAllowed()) return null
        return try {
            val dir = File(service.cacheDir, SHARE_CACHE_DIR).apply { mkdirs() }
            // Расширение берём из настоящего типа картинки: если снимок
            // сохранён как JPEG, файл с именем .png отдавал бы неверный mime,
            // и часть приложений отказывалась его читать.
            val extension = when (imageMime(uri)) {
                "image/jpeg", "image/jpg" -> "jpg"
                "image/webp" -> "webp"
                "image/heic", "image/heif" -> "heic"
                "image/gif" -> "gif"
                else -> "png"
            }
            val file = File(dir, "shot_$capturedAt.$extension")
            if (!file.exists() || file.length() == 0L) {
                service.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(file).use { output -> input.copyTo(output) }
                } ?: return null
            }
            try {
                dir.listFiles()
                    ?.sortedByDescending { it.lastModified() }
                    ?.drop(2)
                    ?.forEach { it.delete() }
            } catch (_: Throwable) {
            }
            if (!shareCacheAllowed()) {
                // Пока копировался файл, поле стало парольным или сервис
                // уничтожили: убираем копию, чтобы она не пережила контекст.
                file.delete()
                null
            } else {
                FileProvider.getUriForFile(service, "${service.packageName}.screenshots", file)
            }
        } catch (t: Throwable) {
            Diag.e(TAG, "share copy failed", t)
            null
        }
    }

    /** Запасной путь для версий до 10: декодирование с уменьшением. */
    private fun decodeSampledThumbnail(uri: Uri): Bitmap? {        val resolver = service.contentResolver
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            } ?: return null
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= THUMBNAIL_PX ||
                bounds.outHeight / (sample * 2) >= THUMBNAIL_PX
            ) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
            }
        } catch (t: Throwable) {
            Diag.e(TAG, "thumbnail decode failed", t)
            null
        }
    }

    private fun notifyListeners() {
        mainHandler.post {
            if (service.destroyed) return@post
            for (listener in listeners.toList()) {
                try {
                    listener()
                } catch (t: Throwable) {
                    Diag.e(TAG, "screenshot listener failed", t)
                }
            }
        }
    }

    /**
     * Принимает ли текущее поле картинки: у редактора должны быть
     * mime-типы с `image/`, и поле не должно быть паролем.
     */
    internal fun fieldAcceptsImages(): Boolean {
        if (service.isSensitiveInput()) return false
        val info = service.currentInputEditorInfo ?: return false
        return EditorInfoCompat.getContentMimeTypes(info).any { it.startsWith("image/") }
    }

    /**
     * Отправка скриншота в поле как картинки: `commitContent` с правом
     * чтения uri. Возвращает false, если поле картинки не принимает.
     */
    internal fun commitShot(shot: Shot): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        if (!fieldAcceptsImages()) return false
        val connection: InputConnection = service.currentInputConnection ?: return false
        val target = shot.shareUri ?: shot.uri
        val description = ClipDescription("screenshot", arrayOf(imageMime(target)))
        val content = InputContentInfo(target, description, null)
        return try {
            connection.commitContent(
                content,
                InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION,
                null
            )
        } catch (t: Throwable) {
            Diag.e(TAG, "commitContent failed", t)
            false
        }
    }

    /** Настоящий mime картинки из галереи; для скриншотов это обычно png. */
    private fun imageMime(uri: Uri): String = try {
        service.contentResolver.getType(uri)
            ?.takeIf { it.startsWith("image/") }
            ?: "image/png"
    } catch (_: Throwable) {
        "image/png"
    }

    /**
     * Кладёт скриншот в системный буфер обмена: клип-ссылка на запись
     * галереи с правом чтения для принимающего приложения. Из такого буфера
     * вставляет почти любое приложение — чат, почта, заметки.
     *
     * Скриншот не перекочёвывает в историю клавиатуры: клип не текстовый,
     * и слушатель истории его пропускает.
     */
    internal fun copyToClipboard(shot: Shot): Boolean {
        val manager = try {
            service.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        } catch (t: Throwable) {
            Diag.e(TAG, "clipboard service unavailable", t)
            null
        } ?: return false
        return try {
            val target = shot.shareUri ?: shot.uri
            manager.setPrimaryClip(
                ClipData.newUri(service.contentResolver, "screenshot", target)
            )
            true
        } catch (t: Throwable) {
            Diag.e(TAG, "screenshot copy to clipboard failed", t)
            false
        }
    }
}

/**
 * Удаляет только подкаталог временных копий снимков внутри [cacheDir].
 * Остальные файлы кэша приложения не трогаются.
 */
internal fun clearScreenshotShareCache(cacheDir: File) {
    try {
        val dir = File(cacheDir, SHARE_CACHE_DIR)
        if (dir.isDirectory) dir.deleteRecursively()
    } catch (t: Throwable) {
        Diag.e("SHOT", "share cache clear failed", t)
    }
}

/** Разрешение на чтение галереи: READ_MEDIA_IMAGES (13+) или хранилище ниже. */
internal fun hasMediaReadPermission(context: Context): Boolean {
    val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_IMAGES
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    return ContextCompat.checkSelfPermission(context, permission) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED
}
