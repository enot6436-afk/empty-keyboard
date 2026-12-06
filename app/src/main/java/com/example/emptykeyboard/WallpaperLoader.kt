package com.example.emptykeyboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Загрузка обоев из галереи и кэш картинок.
 *
 * Картинка из галереи копируется в приватную папку приложения и сразу
 * уменьшается: в приложении и в клавиатуре она показывается в размере
 * клавиатуры, поэтому хранить полный снимок незачем.
 *
 * Уменьшение сделано через `inSampleSize`: декодирование большой фотографии
 * целиком быстро съедает память, а половина картинки всё равно не видна.
 *
 * Декодирование идёт в фоне, картинки кладутся в кэш: готовая картинка
 * с уже сделанными затемнением и размытием переиспользуется, пока она
 * не изменилась.
 */
internal object WallpaperLoader {

    /**
     * Сторона картинки, которая хранится на диске, px.
     *
     * Этого хватает для любой клавиатуры телефона с запасом, а места
     * картинка занимает в разы меньше оригинала.
     */
    private const val TARGET_SIZE = 1280

    /** Качество сохранённой копии. */
    private const val IMAGE_QUALITY = 88

    /** Сторона миниатюры в списке обоев, px. */
    private const val THUMBNAIL_SIZE = 160

    /** Поток, в котором идёт декодирование. */
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "wallpaper-loader").apply { isDaemon = true }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Копирует картинку из галереи в приватную папку.
     *
     * Копия уменьшается до размера клавиатуры, сохраняется рядом с
     * настройками обоев и читается потом уже из приватной папки — ни
     * приложение, ни клавиатура в галерею больше не ходят.
     *
     * Результат приходит на главный поток: [onSuccess] получает готовый
     * файл, [onError] — если картинку прочитать не удалось.
     */
    fun importFromGallery(
        context: Context,
        uri: Uri,
        id: String,
        onSuccess: (File) -> Unit,
        onError: () -> Unit = {}
    ) {
        worker.execute {
            val file = try {
                importInto(context, uri, id)
            } catch (t: Throwable) {
                Diag.e("WALLPAPER", "import failed", t)
                null
            }
            mainHandler.post {
                if (file != null) onSuccess(file) else onError()
            }
        }
    }

    /**
     * Читает картинку из файла в фоне.
     *
     * Нужна там, где картинка готовится заранее: в клавиатуре и в
     * превью приложения.
     */
    fun prepareAsync(
        context: Context,
        settings: WallpaperSettings,
        onReady: (Bitmap?) -> Unit
    ) {
        worker.execute {
            val bitmap = WallpaperCache.prepared(context, settings)
            mainHandler.post { onReady(bitmap) }
        }
    }

    /**
     * Сохраняет уже готовую картинку (например, сгенерированный фон)
     * в приватную папку обоев. Сгенерированные фоны хранятся в PNG без
     * потерь: узор жмётся хорошо и остаётся ровным. Вызывается с
     * фонового потока.
     */
    fun saveGeneratedImage(context: Context, id: String, bitmap: Bitmap): Boolean = try {
        val file = WallpaperStore.newGeneratedImageFile(context, id)
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        Diag.d("WALLPAPER", "saved generated wallpaper", "file" to file.name, "bytes" to file.length())
        true
    } catch (t: Throwable) {
        Diag.e("WALLPAPER", "cannot save generated wallpaper", t, "wallpaper" to id)
        false
    }

    /**
     * Сохраняет картинку в webp.
     *
     * WebP жмёт фотографии лучше jpeg при том же качестве, а картинка обоев
     * лежит на диске телефона: места она занимает меньше. С API 30 формат
     * называется WEBP_LOSSY, до него — WEBP.
     */
    private fun compress(bitmap: Bitmap, out: OutputStream): Boolean {
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
        return bitmap.compress(format, IMAGE_QUALITY, out)
    }

    /** Уменьшенная копия картинки для списка обоев. */
    fun thumbnailAsync(
        context: Context,
        id: String,
        onReady: (Bitmap?) -> Unit
    ) {
        worker.execute {
            val bitmap = WallpaperCache.thumbnail(context, id, THUMBNAIL_SIZE)
            mainHandler.post { onReady(bitmap) }
        }
    }

    /**
     * Тема по цветам картинки обоев.
     *
     * Палитра собирается в фоне: она считается по всем пикселям и на
     * главном потоке ждать её нельзя.
     */
    fun buildThemeAsync(
        context: Context,
        id: String,
        base: KeyboardTheme,
        onReady: (KeyboardTheme?) -> Unit
    ) {
        worker.execute {
            val theme = try {
                val source = WallpaperCache.source(context, id)
                if (source == null) null else WallpaperTheme.build(source, base, id)
            } catch (t: Throwable) {
                Diag.e("WALLPAPER", "theme build failed", t)
                null
            }
            mainHandler.post { onReady(theme) }
        }
    }

    // ---------- Копирование ----------

    /**
     * Копия картинки в приватную папку.
     *
     * Сначала читаются только размеры (`inJustDecodeBounds`), по ним
     * считается `inSampleSize`, и уже потом картинка декодируется.
     */
    private fun importInto(context: Context, uri: Uri, id: String): File {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = openStream(context, uri)
            ?: throw IllegalStateException("Не удалось открыть картинку $uri")
        boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IllegalStateException("Картинка не читается")
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = wallpaperSampleSize(bounds.outWidth, bounds.outHeight, TARGET_SIZE)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decodeStream = openStream(context, uri)
            ?: throw IllegalStateException("Картинка не декодировалась")
        val decoded = decodeStream.use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IllegalStateException("Картинка не декодировалась")

        val dir = File(context.filesDir, "wallpapers")
        if (!dir.exists()) dir.mkdirs()
        val file = WallpaperStore.newImageFile(context, id)
        FileOutputStream(file).use { out ->
            compress(decoded, out)
        }
        decoded.recycle()
        Diag.d("WALLPAPER", "imported wallpaper", "file" to file.name, "bytes" to file.length())
        return file
    }

    /**
     * Поток из выбранной картинки.
     *
     * Выборщик фотографий отдаёт картинку по ссылке, доступ к которой
     * даётся только этому приложению. Разрешение может дойти чуть позже
     * результата, поэтому попытка повторяется: картинка не должна
     * теряться из-за одной неудачи.
     */
    private fun openStream(context: Context, uri: Uri): InputStream? {
        var lastError: Throwable? = null
        for (attempt in 0 until 3) {
            if (attempt > 0) {
                try {
                    Thread.sleep(150L * attempt)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            try {
                val stream = context.contentResolver.openInputStream(uri)
                if (stream != null) return stream
            } catch (t: Throwable) {
                lastError = t
            }
        }
        if (lastError != null) {
            Diag.e("WALLPAPER", "cannot open", lastError, "uri_len" to uri.toString().length)
        } else {
            Diag.e("WALLPAPER", "cannot open", "uri_len" to uri.toString().length)
        }
        return null
    }
}

/**
 * Кэш картинок обоев.
 *
 * В кэше лежат готовые картинки: размытие и затемнение уже сделаны, а
 * копия под размер клавиатуры собирается из них. Пока картинка и её
 * настройки не менялись, декодирование не повторяется.
 */
internal object WallpaperCache {

    /** Сколько готовых картинок держим в памяти. */
    private const val CACHE_SIZE = 2

    /** Сколько исходных картинок держим в памяти. */
    private const val SOURCE_CACHE_SIZE = 1

    /** Сколько миниатюр держим в памяти. */
    private const val THUMBNAIL_CACHE_SIZE = 12

    /** Сколько копий под размер клавиатуры держим в памяти. */
    private const val CROP_CACHE_SIZE = 2

    /** Сторона картинки, которая читается с диска, px. */
    private const val TARGET_SIZE = 1280

    private val preparedCache = LruCache<String, Bitmap>(CACHE_SIZE)
    private val sourceCache = LruCache<String, Bitmap>(SOURCE_CACHE_SIZE)
    private val thumbnailCache = LruCache<String, Bitmap>(THUMBNAIL_CACHE_SIZE)
    private val cropCache = LruCache<String, Bitmap>(CROP_CACHE_SIZE)

    /**
     * Картинка обоев без затемнения и размытия.
     *
     * Из неё строится палитра темы: затемнённая картинка дала бы только
     * тёмные цвета, а тема должна быть под цвет самой фотографии.
     */
    fun source(context: Context, id: String): Bitmap? {
        val file = WallpaperStore.imageFile(context, id)
        if (!file.isFile) return null
        val key = "${id}:${file.lastModified()}:${file.length()}"
        sourceCache.get(key)?.let { return it }
        val bounds = readBounds(file) ?: return null
        val sample = wallpaperSampleSize(bounds.first, bounds.second, TARGET_SIZE)
        val decoded = decode(file, sample) ?: return null
        sourceCache.put(key, decoded)
        return decoded
    }

    /**
     * Копия картинки под размер клавиатуры.
     *
     * Масштаб и смещения двигают центр кропа: картинка остаётся обрезанной
     * по центру, но может быть увеличена или сдвинута.
     */
    fun cropped(
        source: Bitmap,
        settings: WallpaperSettings,
        width: Int,
        height: Int
    ): Bitmap {
        val key = "${System.identityHashCode(source)}:${settings.safeScale()}:" +
            "${settings.safeOffsetX()}:${settings.safeOffsetY()}:${width}x$height"
        cropCache.get(key)?.let { return it }
        val out = crop(
            source,
            width,
            height,
            settings.safeScale(),
            settings.safeOffsetX(),
            settings.safeOffsetY()
        )
        cropCache.put(key, out)
        return out
    }

    /**
     * Картинка обоев с уже сделанными затемнением и размытием.
     *
     * Затемнение и размытие применяются один раз, до кэша: дальше готовая
     * картинка просто показывается. Сама фотография при этом не
     * декодируется заново — берётся уже готовая копия из кэша.
     */
    fun prepared(context: Context, settings: WallpaperSettings): Bitmap? {
        val source = source(context, settings.id) ?: return null
        val dim = settings.safeDim()
        val blur = settings.safeBlur()
        val key = "${settings.id}:$dim:$blur"
        preparedCache.get(key)?.let { return it }
        val prepared = prepare(source, dim, blur)
        preparedCache.put(key, prepared)
        return prepared
    }

    /** Миниатюра обоев для списка. */
    fun thumbnail(context: Context, id: String, size: Int): Bitmap? {
        val file = WallpaperStore.imageFile(context, id)
        if (!file.isFile) return null
        val key = "$id:${file.lastModified()}:$size"
        thumbnailCache.get(key)?.let { return it }
        val bounds = readBounds(file) ?: return null
        val sample = wallpaperSampleSize(bounds.first, bounds.second, size)
        val bitmap = decode(file, sample) ?: return null
        thumbnailCache.put(key, bitmap)
        return bitmap
    }

    /** Забыть все картинки: нужно после удаления обоев. */
    fun clear() {
        preparedCache.evictAll()
        sourceCache.evictAll()
        thumbnailCache.evictAll()
        cropCache.evictAll()
    }

    /**
     * Копия картинки под размер клавиатуры.
     *
     * Масштаб и смещения двигают центр кропа: картинка остаётся обрезанной
     * по центру, но может быть увеличена или сдвинута.
     */
    fun crop(
        source: Bitmap,
        width: Int,
        height: Int,
        scale: Float,
        offsetX: Float,
        offsetY: Float
    ): Bitmap {
        if (width <= 0 || height <= 0) return source
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val factor = max(
            width.toFloat() / source.width.toFloat(),
            height.toFloat() / source.height.toFloat()
        ) * scale.coerceAtLeast(0.1f)
        val srcWidth = width / factor
        val srcHeight = height / factor
        val centerX = source.width / 2f + offsetX.coerceIn(-1f, 1f) * source.width
        val centerY = source.height / 2f + offsetY.coerceIn(-1f, 1f) * source.height
        val left = (centerX - srcWidth / 2f).coerceIn(0f, max(0f, source.width - srcWidth))
        val top = (centerY - srcHeight / 2f).coerceIn(0f, max(0f, source.height - srcHeight))
        val src = Rect(
            left.roundToInt(),
            top.roundToInt(),
            (left + srcWidth).roundToInt(),
            (top + srcHeight).roundToInt()
        )
        val dst = RectF(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawBitmap(source, src, dst, paint)
        return out
    }

    /**
     * Средний цвет картинки: им подкрашивается текст на прозрачных клавишах.
     */
    fun averageColor(bitmap: Bitmap): Int {
        val step = max(1, max(bitmap.width, bitmap.height) / 32)
        var red = 0L
        var green = 0L
        var blue = 0L
        var count = 0L
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                red += (pixel shr 16) and 0xFF
                green += (pixel shr 8) and 0xFF
                blue += pixel and 0xFF
                count++
                x += step
            }
            y += step
        }
        if (count == 0L) return 0
        return Color.rgb(
            (red / count).toInt(),
            (green / count).toInt(),
            (blue / count).toInt()
        )
    }

    // ---------- Декодирование ----------

    /** Размеры картинки в файле: читаются без декодирования. */
    private fun readBounds(file: File): Pair<Int, Int>? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        return try {
            BitmapFactory.decodeFile(file.absolutePath, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) {
                null
            } else {
                options.outWidth to options.outHeight
            }
        } catch (t: Throwable) {
            Diag.e("WALLPAPER", "cannot read bounds", t, "file" to file.name)
            null
        }
    }

    /** Картинка из файла с уменьшением. */
    private fun decode(file: File, sample: Int): Bitmap? = try {
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeFile(file.absolutePath, options)
    } catch (t: Throwable) {
        Diag.e("WALLPAPER", "cannot decode", t, "file" to file.name)
        null
    }

    /**
     * Затемнение и размытие — делаются один раз, до кэша.
     *
     * Исходная картинка не портится: она лежит в кэше и может понадобиться
     * снова, когда настройки поменяются.
     */
    private fun prepare(bitmap: Bitmap, dim: Float, blur: Float): Bitmap {
        var result = bitmap
        if (blur > 0f) result = blurBitmap(result, blur)
        if (dim > 0f) result = dimBitmap(result, dim)
        return result
    }

    /** Мягкое размытие: уменьшение и обратное увеличение с фильтрацией. */
    private fun blurBitmap(bitmap: Bitmap, amount: Float): Bitmap {
        val factor = 1f + amount * 12f
        val width = max(1, (bitmap.width / factor).roundToInt())
        val height = max(1, (bitmap.height / factor).roundToInt())
        val small = Bitmap.createScaledBitmap(bitmap, width, height, true)
        val out = Bitmap.createScaledBitmap(small, bitmap.width, bitmap.height, true)
        if (small !== bitmap && small !== out) small.recycle()
        return out
    }

    /** Затемнение: чёрная полупрозрачная заливка поверх картинки. */
    private fun dimBitmap(bitmap: Bitmap, amount: Float): Bitmap {
        val out = try {
            bitmap.copy(Bitmap.Config.ARGB_8888, true)
        } catch (t: Throwable) {
            null
        } ?: return bitmap
        val canvas = Canvas(out)
        val paint = Paint().apply {
            color = Color.BLACK
            alpha = (amount * 255f).roundToInt().coerceIn(0, 255)
        }
        canvas.drawRect(0f, 0f, out.width.toFloat(), out.height.toFloat(), paint)
        return out
    }
}
