package com.example.emptykeyboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Log
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import kotlin.math.abs
import kotlin.math.max

/**
 * Рамка превью обоев.
 *
 * Перехватывает касание, когда палец (или мышь) пошёл в сторону: с
 * этого момента рамка сама ведёт картинку, и она перестаёт двигаться
 * вместе с нажатием.
 */
internal class WallpaperPreviewFrame @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    /** Сдвиг картинки в пикселях экрана. */
    var onDrag: ((Float, Float) -> Unit)? = null

    /** Щипок двумя пальцами: во сколько раз приблизить картинку. */
    var onZoom: ((Float) -> Unit)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    private var scaling = false

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val factor = detector.scaleFactor
                if (factor.isFinite() && factor > 0f) onZoom?.invoke(factor)
                return true
            }
        }
    )

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.rawX
                lastY = event.rawY
                dragging = false
                scaling = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Второй палец: это уже масштаб, а не перетаскивание.
                dragging = false
                scaling = true
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (scaling) return true
                val moved = abs(event.rawX - lastX) > touchSlop ||
                    abs(event.rawY - lastY) > touchSlop
                if (!dragging && moved) {
                    dragging = true
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.rawX
                lastY = event.rawY
                dragging = true
                scaling = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (scaling || event.pointerCount > 1) {
                    scaling = true
                    return true
                }
                val dx = event.rawX - lastX
                val dy = event.rawY - lastY
                lastX = event.rawX
                lastY = event.rawY
                if (dragging) onDrag?.invoke(dx, dy)
            }
            MotionEvent.ACTION_UP -> {
                dragging = false
                scaling = false
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                scaling = false
            }
        }
        return true
    }

    /** Нажатие рамки ничего не делает: она только двигает картинку. */
    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

/**
 * Вкладка «Обои» внутри MainActivity.
 *
 * Экран умеет три вещи: взять картинку из галереи, настроить её и показать
 * живое превью клавиатуры с этими обоями. Сами обои хранит [WallpaperStore],
 * картинки лежат в приватной папке приложения, сеть здесь не нужна.
 */
class WallpapersTab(
    private val activity: AppCompatActivity,
    private val root: View,
    private val onPickImage: () -> Unit,
    private val onGenerate: () -> Unit
) {

    companion object {
        /** Задержка подготовки картинки при правке ползунка, мс. */
        private const val PREPARE_DELAY_MS = 150L
    }

    /** Настройки обоев, которые сейчас правятся. */
    private var working: WallpaperSettings? = null

    /** Готовая картинка: с уже сделанными затемнением и размытием. */
    private var imageBitmap: Bitmap? = null

    /** Картинка, которая сейчас нарисована в рамке превью. */
    private var shownBitmap: Bitmap? = null

    /** Средний цвет картинки: им подкрашивается текст на прозрачных клавишах. */
    private var behindColor: Int? = null

    /** Превью клавиатуры: перекрашивается на лету. */
    private var keyboardPreview: KeyboardPreview? = null

    /** Тема, под которую собрано превью: сменилась — превью собирается заново. */
    private var previewThemeId: String? = null

    /** Обновляем ползунки: правки не должны запускать друг друга. */
    private var updating = false

    /** Идёт загрузка картинки из галереи. */
    private var loading = false

    /** Отложенная подготовка картинки: пока палец двигается, ждать не нужно. */
    private val handler = Handler(Looper.getMainLooper())
    private var pendingPrepare: Runnable? = null

    private lateinit var previewFrame: WallpaperPreviewFrame
    private lateinit var previewImage: ImageView
    private lateinit var previewKeys: LinearLayout
    private lateinit var pickButton: Button
    private lateinit var generateButton: Button
    private lateinit var themeButton: Button
    private lateinit var clearButton: Button
    private lateinit var scaleSeek: SeekBar
    private lateinit var scaleValue: TextView
    private lateinit var dimSeek: SeekBar
    private lateinit var dimValue: TextView
    private lateinit var blurSeek: SeekBar
    private lateinit var blurValue: TextView
    private lateinit var keysSeek: SeekBar
    private lateinit var keysValue: TextView
    private lateinit var ownList: LinearLayout
    private lateinit var hint: TextView

    fun attach() {
        previewFrame = root.findViewById(R.id.wallpapers_preview_frame)
        previewImage = root.findViewById(R.id.wallpapers_preview_image)
        previewKeys = root.findViewById(R.id.wallpapers_preview_keys)
        pickButton = root.findViewById(R.id.wallpapers_pick)
        generateButton = root.findViewById(R.id.wallpapers_generate)
        themeButton = root.findViewById(R.id.wallpapers_theme)
        clearButton = root.findViewById(R.id.wallpapers_clear)
        scaleSeek = root.findViewById(R.id.wallpapers_scale_seek)
        scaleValue = root.findViewById(R.id.wallpapers_scale_value)
        dimSeek = root.findViewById(R.id.wallpapers_dim_seek)
        dimValue = root.findViewById(R.id.wallpapers_dim_value)
        blurSeek = root.findViewById(R.id.wallpapers_blur_seek)
        blurValue = root.findViewById(R.id.wallpapers_blur_value)
        keysSeek = root.findViewById(R.id.wallpapers_keys_seek)
        keysValue = root.findViewById(R.id.wallpapers_keys_value)
        ownList = root.findViewById(R.id.wallpapers_own_list)
        hint = root.findViewById(R.id.wallpapers_hint)

        working = WallpaperStore.current(activity)

        wireButtons()
        wireSliders()
        wireDrag()

        // Картинка встаёт на место, когда рамка уже измерена.
        previewImage.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateImageMatrix()
        }

        prepareImage()
        refreshAll()
    }

    /**
     * Картинка выбрана в галерее.
     *
     * Копия уменьшается и кладётся в приватную папку, после чего обои
     * сразу становятся выбранными.
     */
    fun onImagePicked(uri: Uri) {
        importPicked(uri)
    }

    /**
     * Копия выбранной картинки кладётся в приватную папку, и обои сразу
     * становятся выбранными.
     */
    private fun importPicked(uri: Uri) {
        if (loading) return
        if (!WallpaperStore.canAdd(activity)) {
            Toast.makeText(
                activity,
                "Больше ${WallpaperLimits.MAX_WALLPAPERS} обоев добавить нельзя",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        loading = true
        pickButton.isEnabled = false
        pickButton.text = "Загрузка…"
        val id = "wp_${System.currentTimeMillis()}"
        WallpaperLoader.importFromGallery(
            context = activity,
            uri = uri,
            id = id,
            onSuccess = { _ ->
                loading = false
                pickButton.isEnabled = true
                pickButton.text = "Выбрать из галереи"
                val settings = WallpaperSettings(id = id, name = WallpaperStore.nextName(activity))
                if (!WallpaperStore.save(activity, settings)) {
                    Toast.makeText(
                        activity,
                        "Не удалось сохранить обои",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    WallpaperStore.select(activity, id)
                    working = settings
                    prepareImage()
                    refreshAll()
                    // После выбора из галереи сразу показываем область превью,
                    // где картинку можно подвигать/увеличить.
                    root.findViewById<android.widget.ScrollView>(R.id.wallpapers_scroll)
                        ?.smoothScrollTo(0, 0)
                    Toast.makeText(
                        activity,
                        "Обои добавлены. Настройте положение/масштаб в превью",
                        Toast.LENGTH_LONG
                    ).show()
                }
            },
            onError = {
                loading = false
                pickButton.isEnabled = true
                pickButton.text = "Выбрать из галереи"
                Toast.makeText(
                    activity,
                    "Не удалось прочитать картинку",
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
    }

    // ---------- Кнопки ----------

    private fun wireButtons() {
        pickButton.setOnClickListener { onPickImage() }
        generateButton.setOnClickListener { onGenerate() }
        themeButton.setOnClickListener { applyWallpaperTheme() }
        clearButton.setOnClickListener {
            WallpaperStore.clear(activity)
            working = null
            imageBitmap = null
            behindColor = null
            refreshAll()
            Toast.makeText(activity, "Обои убраны", Toast.LENGTH_SHORT).show()
        }
    }

    private fun wireSliders() {
        scaleSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || updating) return
                val settings = working ?: return
                working = settings.copy(scale = progress / 100f)
                saveWorking()
                updateSliderLabels()
                refreshPreview()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        dimSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || updating) return
                val settings = working ?: return
                working = settings.copy(dim = progress / 100f)
                saveWorking()
                updateSliderLabels()
                prepareImage(PREPARE_DELAY_MS)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        blurSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || updating) return
                val settings = working ?: return
                working = settings.copy(blur = progress / 100f)
                saveWorking()
                updateSliderLabels()
                prepareImage(PREPARE_DELAY_MS)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        keysSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || updating) return
                val settings = working ?: return
                working = settings.copy(keyTransparency = progress)
                saveWorking()
                updateSliderLabels()
                refreshPreview()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
    }

    /**
     * Картинку можно перетащить: так обои сдвигаются по клавиатуре.
     */
    private fun wireDrag() {
        previewFrame.onDrag = { dx, dy ->
            val settings = working
            if (settings != null) {
                val width = previewFrame.width.toFloat().coerceAtLeast(1f)
                val height = previewFrame.height.toFloat().coerceAtLeast(1f)
                working = settings.copy(
                    offsetX = (settings.safeOffsetX() + dx / width).coerceIn(-1f, 1f),
                    offsetY = (settings.safeOffsetY() + dy / height).coerceIn(-1f, 1f)
                )
                saveWorking()
                updateImageMatrix()
            }
        }
        previewFrame.onZoom = { factor ->
            val settings = working
            if (settings != null) {
                working = settings.copy(
                    scale = (settings.safeScale() * factor).coerceIn(
                        WallpaperLimits.MIN_SCALE,
                        WallpaperLimits.MAX_SCALE
                    )
                )
                saveWorking()
                updateImageMatrix()
                refreshSliders()
            }
        }
    }

    // ---------- Тема под цвет обоев ----------

    /**
     * Тема по цветам картинки.
     *
     * Палитра собирается из самой картинки, а цвета клавиш и текста
     * считаются так, чтобы текст читался на своём фоне.
     */
    private fun applyWallpaperTheme() {
        val settings = working
        if (settings == null) {
            Toast.makeText(activity, "Сначала выберите обои", Toast.LENGTH_SHORT).show()
            return
        }
        themeButton.isEnabled = false
        WallpaperLoader.buildThemeAsync(
            activity,
            settings.id,
            ThemeStore.current(activity)
        ) { theme ->
            themeButton.isEnabled = true
            if (theme == null) {
                Toast.makeText(activity, "Не удалось собрать палитру", Toast.LENGTH_SHORT).show()
                return@buildThemeAsync
            }
            val stored = ThemeStore.saveUserTheme(activity, theme)
            refreshPreview()
            Toast.makeText(activity, "Тема: ${stored.name}", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- Картинка ----------

    /**
     * Готовит картинку для превью.
     *
     * Затемнение и размытие делаются в фоне: картинка тяжёлая, и ждать
     * её на главном потоке нельзя. При правке ползунка preparation
     * откладывается: пока палец двигается, готовить картинку рано.
     */
    private fun prepareImage(delayMs: Long = 0L) {
        pendingPrepare?.let { handler.removeCallbacks(it) }
        val settings = working
        if (settings == null) {
            imageBitmap = null
            behindColor = null
            refreshPreview()
            return
        }
        val task = Runnable {
            WallpaperLoader.prepareAsync(activity, settings) { bitmap ->
                if (working?.id != settings.id) return@prepareAsync
                imageBitmap = bitmap
                behindColor = bitmap?.let { WallpaperCache.averageColor(it) }
                refreshPreview()
            }
        }
        pendingPrepare = task
        handler.postDelayed(task, delayMs)
    }

    /**
     * Показывает картинку в рамке превью.
     *
     * Масштаб и смещения двигают картинку внутри рамки: так же, как она
     * ляжет на клавиатуру.
     */
    private fun updateImageMatrix() {
        val bitmap = imageBitmap
        val settings = working
        if (bitmap == null || settings == null) {
            if (shownBitmap != null) {
                previewImage.setImageDrawable(null)
                shownBitmap = null
            }
            return
        }
        val width = previewImage.width
        val height = previewImage.height
        if (width <= 0 || height <= 0) return
        val factor = max(
            width.toFloat() / bitmap.width.toFloat(),
            height.toFloat() / bitmap.height.toFloat()
        ) * settings.safeScale()
        val centerX = bitmap.width / 2f + settings.safeOffsetX() * bitmap.width
        val centerY = bitmap.height / 2f + settings.safeOffsetY() * bitmap.height
        val matrix = Matrix()
        matrix.setScale(factor, factor)
        matrix.preTranslate(
            width / 2f - factor * centerX,
            height / 2f - factor * centerY
        )
        if (shownBitmap !== bitmap) {
            previewImage.setImageBitmap(bitmap)
            shownBitmap = bitmap
        }
        previewImage.imageMatrix = matrix
    }

    // ---------- Список обоев ----------

    /** Список своих обоев: по строке на обои, с миниатюрой и удалением. */
    private fun buildOwnList() {
        ownList.removeAllViews()
        val items = WallpaperStore.list(activity)
        if (items.isEmpty()) {
            ownList.addView(TextView(activity).apply {
                text = "Обои пока нет. Нажмите «Выбрать из галереи»."
                textSize = 14f
                setTextColor(appColor(R.color.app_text_secondary))
                setPadding(dp(4), dp(6), dp(4), dp(6))
            })
            return
        }
        val activeId = WallpaperStore.current(activity)?.id
        for (settings in items) {
            ownList.addView(createWallpaperRow(settings, settings.id == activeId))
        }
    }

    private fun createWallpaperRow(settings: WallpaperSettings, selected: Boolean): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = rounded(R.color.app_card, dp(14).toFloat()).apply {
                if (selected) setStroke(dp(2), appColor(R.color.app_accent))
            }
            setPadding(dp(8), dp(8), dp(4), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { selectWallpaper(settings) }
        }

        val thumb = ImageView(activity).apply {
            background = rounded(R.color.app_tile, dp(10).toFloat())
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = settings.name
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(52)).apply { marginEnd = dp(12) }
        }
        WallpaperLoader.thumbnailAsync(activity, settings.id) { bitmap ->
            if (bitmap != null) thumb.setImageBitmap(bitmap)
        }

        val name = TextView(activity).apply {
            text = settings.name
            textSize = 16f
            setTextColor(appColor(R.color.app_text_primary))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        }

        val delete = Button(activity).apply {
            text = "✕"
            isAllCaps = false
            textSize = 16f
            setTextColor(appColor(R.color.app_danger_text))
            minWidth = 0
            minHeight = 0
            background = null
            backgroundTintList = null
            setPadding(dp(12), dp(8), dp(12), dp(8))
            contentDescription = "Удалить обои ${settings.name}"
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            setOnClickListener { confirmDelete(settings) }
        }

        row.addView(thumb)
        row.addView(name)
        row.addView(delete)
        return row
    }

    private fun selectWallpaper(settings: WallpaperSettings) {
        WallpaperStore.select(activity, settings.id)
        working = settings
        prepareImage()
        refreshAll()
        // Даём сразу перейти к редактору положения/масштаба.
        root.findViewById<android.widget.ScrollView>(R.id.wallpapers_scroll)
            ?.smoothScrollTo(0, 0)
    }

    private fun confirmDelete(settings: WallpaperSettings) {
        val dialog = AlertDialog.Builder(activity, R.style.Theme_EmptyKeyboard_Dialog)
            .setTitle("Удалить обои?")
            .setMessage("«${settings.name}» будут удалены безвозвратно.")
            .setPositiveButton("Удалить") { _, _ ->
                val removed = WallpaperStore.delete(activity, settings.id)
                WallpaperCache.clear()
                if (removed && working?.id == settings.id) {
                    working = null
                    imageBitmap = null
                    behindColor = null
                }
                refreshAll()
                Toast.makeText(
                    activity,
                    if (removed) "Удалено" else "Не удалось удалить",
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton("Отмена", null)
            .show()
        dialog.window?.setBackgroundDrawable(rounded(R.color.app_card, dp(28).toFloat()))
    }

    // ---------- Обновление ----------

    /**
     * Перечитывает выбранные обои: экран генерации мог сохранить новые
     * обои и собрать тему, пока этот экран был в фоне.
     */
    fun refresh() {
        working = WallpaperStore.current(activity)
        imageBitmap = null
        behindColor = null
        previewThemeId = null
        prepareImage()
        refreshAll()
    }

    private fun refreshAll() {
        refreshSliders()
        refreshPreview()
        refreshButtons()
        buildOwnList()
    }

    private fun refreshSliders() {
        updating = true
        val settings = working
        scaleSeek.isEnabled = settings != null
        dimSeek.isEnabled = settings != null
        blurSeek.isEnabled = settings != null
        keysSeek.isEnabled = settings != null
        scaleSeek.progress = ((settings?.safeScale() ?: 1f) * 100).toInt().coerceIn(100, 300)
        dimSeek.progress = ((settings?.safeDim() ?: 0f) * 100).toInt().coerceIn(0, 90)
        blurSeek.progress = ((settings?.safeBlur() ?: 0f) * 100).toInt().coerceIn(0, 100)
        keysSeek.progress = settings?.safeKeyTransparency() ?: 0
        updateSliderLabels()
        updating = false
    }

    /** Значения ползунков: показываются сразу, пока палец тянет ползунок. */
    private fun updateSliderLabels() {
        scaleValue.text = "${scaleSeek.progress}%"
        dimValue.text = "${dimSeek.progress}%"
        blurValue.text = "${blurSeek.progress}%"
        keysValue.text = "${keysSeek.progress}%"
    }

    /**
     * Живое превью: клавиатура с текущей темой и обоями.
     *
     * Превью пересобирается только при смене темы: при правке ползунков
     * меняются цвета уже готовых клавиш.
     */
    private fun refreshPreview() {
        val theme = ThemeStore.current(activity)
        val settings = working
        val background = if (settings != null) {
            ColorDrawable(Color.TRANSPARENT)
        } else {
            null
        }
        val opacity = 100 - (settings?.safeKeyTransparency() ?: 0)
        val behind = behindColor
        val preview = keyboardPreview ?: KeyboardPreview(activity).also { keyboardPreview = it }
        if (previewThemeId != theme.id) {
            preview.render(previewKeys, theme, background, opacity, behind)
            previewThemeId = theme.id
        } else {
            preview.applyBackground(previewKeys, theme, background)
            preview.applyKeyAlpha(theme, opacity, behind)
        }
        updateImageMatrix()
        hint.text = if (settings != null) {
            "Картинку можно перетащить, а щипком — приблизить или отдалить"
        } else {
            "Обои не выбраны: фон клавиатуры — цвет темы"
        }
    }

    private fun refreshButtons() {
        val hasWallpaper = working != null
        themeButton.isEnabled = hasWallpaper
        themeButton.alpha = if (hasWallpaper) 1f else 0.45f
        clearButton.isEnabled = hasWallpaper
        clearButton.alpha = if (hasWallpaper) 1f else 0.45f
    }

    /** Сохраняет настройки обоев: они сразу видны и в приложении, и на клавиатуре. */
    private fun saveWorking() {
        val settings = working ?: return
        if (!WallpaperStore.save(activity, settings)) {
            Log.e("WALLPAPER", "cannot save settings of ${settings.id}")
        }
    }

    // ---------- Помощники ----------

    private fun appColor(colorRes: Int): Int = ContextCompat.getColor(activity, colorRes)

    private fun rounded(colorRes: Int, radius: Float) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(appColor(colorRes))
        cornerRadius = radius
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            activity.resources.displayMetrics
        ).toInt()
}
