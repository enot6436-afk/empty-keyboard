package com.example.emptykeyboard

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.gms.tasks.Task
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.snackbar.Snackbar
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Экран «Сгенерировать фон».
 *
 * Здесь единственное место в приложении, где есть сеть: описание уходит
 * в [ImageProvider], тот возвращает картинку. Клавиатура этот экран не
 * использует и сетевого кода не содержит.
 *
 * Если сеть недоступна или сервис ответил ошибкой, включается запасной
 * офлайн-генератор: он рисует фон на устройстве и ничего никуда не шлёт.
 */
class WallpaperGeneratorActivity : AppCompatActivity() {

    private companion object {
        const val VARIANTS_PER_BATCH = 4
        // Фон клавиатуры — вертикальный, как экран телефона. Раньше офлайн
        // рисовал 1280×720 и картинку обрезало по краям; теперь 9:16.
        const val OFFLINE_WIDTH = 720
        const val OFFLINE_HEIGHT = 1280
        const val OFFLINE_PREVIEW_WIDTH = 360
        const val OFFLINE_PREVIEW_HEIGHT = 640
        // Классический бесплатный API принимает максимум 768×768 по площади,
        // поэтому 720×1280 он отдаёт как 576×1024 — точное соотношение 9:16
        // без широкой обрезки на телефоне.
        const val NETWORK_WIDTH = 720
        const val NETWORK_HEIGHT = 1280

        /** Превью офлайн-фона обновляется не чаще, чем раз в это время. */
        const val PREVIEW_THROTTLE_MS = 100L

        /** Сколько ждать перевод описания, миллисекунды. */
        const val TRANSLATE_TIMEOUT_MS = 30_000L

        /** Сколько ждать докачку модели перевода, миллисекунды. */
        const val MODEL_DOWNLOAD_TIMEOUT_MS = 180_000L
    }

    private enum class Source { FREE, KEY, OFFLINE }

    private lateinit var root: View
    private lateinit var promptInput: EditText
    private lateinit var keyInput: EditText
    private lateinit var keyHint: TextView
    private lateinit var sourceGroup: RadioGroup
    private lateinit var warning: TextView
    private lateinit var styleGroup: ChipGroup
    private lateinit var patternGroup: ChipGroup
    private lateinit var offlinePanel: ViewGroup
    private lateinit var previewImage: ImageView
    private lateinit var colorsSeek: SeekBar
    private lateinit var angleSeek: SeekBar
    private lateinit var densitySeek: SeekBar
    private lateinit var grainSeek: SeekBar
    private lateinit var colorsValue: TextView
    private lateinit var angleValue: TextView
    private lateinit var densityValue: TextView
    private lateinit var grainValue: TextView
    private lateinit var randomButton: Button
    private lateinit var singleColorButton: Button
    private lateinit var generateButton: Button
    private lateinit var moreButton: Button
    private lateinit var saveButton: Button
    private lateinit var applyButton: Button
    private lateinit var progressRow: View
    private lateinit var progress: ProgressBar
    private lateinit var status: TextView
    private lateinit var message: TextView
    private lateinit var variantsBox: LinearLayout

    private var selectedStyleId = WallpaperStyles.all.first().id
    private var selectedPattern = OfflineWallpaperGenerator.Pattern.SCENE

    /** Текущая палитра офлайн-генератора: из стиля, «Случайно» или из одного цвета. */
    private var offlinePalette = OfflineWallpaperGenerator.paletteForStyle(selectedStyleId)
    private var offlineSeed = Random().nextLong()

    private val variants = ArrayList<Bitmap>()
    private val variantViews = ArrayList<ImageView>()
    private var selectedIndex = -1

    /** Превью текущих настроек офлайн-генератора. */
    private var previewBitmap: Bitmap? = null
    private var previewJob = 0
    private var previewRenderAt = 0L
    private var previewPending = false

    private var generating = false
    private var applying = false
    private var saving = false
    private var busy = false

    /** Номер текущего пакета: старые ответы после нового запуска не нужны. */
    private var batchId = 0

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "wallpaper-generator").apply { isDaemon = true }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false

        setContentView(R.layout.activity_wallpaper_generator)
        root = findViewById(R.id.generator_root)
        promptInput = findViewById(R.id.generator_prompt)
        keyInput = findViewById(R.id.generator_key)
        // Ключ не должен попадать в saved instance state: экран может быть
        // пересоздан, а ключ пользователя — нет.
        keyInput.setSaveEnabled(false)
        keyHint = findViewById(R.id.generator_key_hint)
        sourceGroup = findViewById(R.id.generator_source)
        warning = findViewById(R.id.generator_warning)
        styleGroup = findViewById(R.id.generator_styles)
        patternGroup = findViewById(R.id.generator_patterns)
        offlinePanel = findViewById(R.id.generator_offline_panel)
        previewImage = findViewById(R.id.generator_preview)
        colorsSeek = findViewById(R.id.generator_colors_seek)
        angleSeek = findViewById(R.id.generator_angle_seek)
        densitySeek = findViewById(R.id.generator_density_seek)
        grainSeek = findViewById(R.id.generator_grain_seek)
        colorsValue = findViewById(R.id.generator_colors_value)
        angleValue = findViewById(R.id.generator_angle_value)
        densityValue = findViewById(R.id.generator_density_value)
        grainValue = findViewById(R.id.generator_grain_value)
        randomButton = findViewById(R.id.generator_random)
        singleColorButton = findViewById(R.id.generator_single_color)
        generateButton = findViewById(R.id.generator_generate)
        moreButton = findViewById(R.id.generator_more)
        saveButton = findViewById(R.id.generator_save)
        applyButton = findViewById(R.id.generator_apply)
        progressRow = findViewById(R.id.generator_progress_row)
        progress = findViewById(R.id.generator_progress)
        status = findViewById(R.id.generator_status)
        message = findViewById(R.id.generator_message)
        variantsBox = findViewById(R.id.generator_variants)

        applyInsets()
        buildStyleChips()
        buildPatternChips()

        findViewById<ImageButton>(R.id.generator_back).setOnClickListener { finish() }
        sourceGroup.setOnCheckedChangeListener { _, _ -> updateSourceUi() }
        generateButton.setOnClickListener { startGeneration() }
        moreButton.setOnClickListener { startGeneration() }
        applyButton.setOnClickListener { saveCurrent(makeTheme = true) }
        saveButton.setOnClickListener { saveCurrent(makeTheme = false) }
        randomButton.setOnClickListener { startRandomOffline() }
        singleColorButton.setOnClickListener { showSingleColorSheet() }

        val offlineSliderListener = offlineSliderListener()
        colorsSeek.setOnSeekBarChangeListener(offlineSliderListener)
        angleSeek.setOnSeekBarChangeListener(offlineSliderListener)
        densitySeek.setOnSeekBarChangeListener(offlineSliderListener)
        grainSeek.setOnSeekBarChangeListener(offlineSliderListener)
        updateOfflineLabels()

        updateSourceUi()
        updateBusyUi()
    }

    override fun onDestroy() {
        batchId++
        previewJob++
        handler.removeCallbacksAndMessages(null)
        executor.shutdownNow()
        if (!applying) {
            clearVariants()
        }
        super.onDestroy()
    }

    private fun applyInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    // ---------- Стили и узоры ----------

    private fun buildStyleChips() {
        styleGroup.removeAllViews()
        styleGroup.isSingleSelection = true
        for (style in WallpaperStyles.all) {
            val chip = newChip(style.label, style.id, style.id == selectedStyleId)
            chip.setOnClickListener {
                selectedStyleId = style.id
                if (currentSource() == Source.OFFLINE) {
                    offlinePalette = OfflineWallpaperGenerator.paletteForStyle(style.id)
                    schedulePreview()
                }
                chip.isChecked = true
            }
            styleGroup.addView(chip)
        }
    }

    private fun buildPatternChips() {
        patternGroup.removeAllViews()
        patternGroup.isSingleSelection = true
        for (pattern in OfflineWallpaperGenerator.Pattern.values()) {
            val chip = newChip(pattern.label, pattern.name, pattern == selectedPattern)
            chip.setOnClickListener {
                selectedPattern = pattern
                if (currentSource() == Source.OFFLINE) {
                    schedulePreview()
                }
                chip.isChecked = true
            }
            patternGroup.addView(chip)
        }
    }

    private fun newChip(label: String, tag: String, checked: Boolean): Chip {
        val chip = layoutInflater.inflate(R.layout.item_generator_chip, styleGroup, false) as Chip
        chip.id = View.generateViewId()
        chip.text = label
        chip.tag = tag
        chip.isChecked = checked
        return chip
    }

    // ---------- Источник ----------

    private fun currentSource(): Source = when (sourceGroup.checkedRadioButtonId) {
        R.id.generator_source_key -> Source.KEY
        R.id.generator_source_offline -> Source.OFFLINE
        else -> Source.FREE
    }

    private fun updateSourceUi() {
        val source = currentSource()
        val online = source != Source.OFFLINE
        warning.visibility = if (online) View.VISIBLE else View.GONE
        keyInput.visibility = if (source == Source.KEY) View.VISIBLE else View.GONE
        keyHint.visibility = if (source == Source.KEY) View.VISIBLE else View.GONE
        offlinePanel.visibility = if (source == Source.OFFLINE) View.VISIBLE else View.GONE
        generateButton.text = if (source == Source.OFFLINE) {
            "Сгенерировать офлайн"
        } else {
            "Сгенерировать"
        }
        warning.text = when (source) {
            Source.FREE -> "Описание уходит на сторонний сервер Pollinations. " +
                "Бесплатная генерация идёт через Pollinations (модель FLUX, enhance). " +
                "При лимите/нагрузке сервис может отвечать дольше — приложение подождёт и повторит. " +
                "Для своего ключа можно использовать отдельный режим API-ключа. Не пишите личные данные."
            Source.KEY -> "Описание уходит на сторонний сервер Pollinations. " +
                "Запрос идёт с вашим API-ключом: качество и стабильность зависят от ключа/лимитов. " +
                "Ключ не сохраняется в приложении. Не пишите личные данные."
            Source.OFFLINE -> ""
        }
        if (source == Source.OFFLINE) {
            schedulePreview()
        }
    }

    // ---------- Генерация ----------

    /** «Случайно»: новый seed, гармоничная палитра и случайный узор. */
    private fun startRandomOffline() {
        if (busy) return
        val random = Random()
        sourceGroup.check(R.id.generator_source_offline)
        selectPattern(OfflineWallpaperGenerator.randomPattern(random))
        offlineSeed = random.nextLong()
        offlinePalette = OfflineWallpaperGenerator.randomHarmonicPalette(random)
        colorsSeek.progress = 0
        updateOfflineLabels()
        schedulePreview()
    }

    private fun selectPattern(pattern: OfflineWallpaperGenerator.Pattern) {
        selectedPattern = pattern
        checkChip(patternGroup, pattern.name)
    }

    private fun checkChip(group: ChipGroup, tag: String) {
        for (index in 0 until group.childCount) {
            val chip = group.getChildAt(index) as? Chip ?: continue
            chip.isChecked = chip.tag == tag
        }
    }

    private fun startGeneration() {
        if (busy) return
        val source = currentSource()
        val prompt = promptInput.text.toString().trim()
        val key = keyInput.text.toString().trim()
        if (source != Source.OFFLINE && prompt.isEmpty()) {
            showError("Опишите фон словами.")
            promptInput.requestFocus()
            return
        }
        if (source == Source.KEY && key.isEmpty()) {
            showError("Введите API-ключ.")
            keyInput.requestFocus()
            return
        }

        val token = ++batchId
        val styleId = selectedStyleId
        // Офлайн-режим рисует сцену по словам описания («снег», «море»,
        // «ночь»), а слова ещё и подбирают палитру. Если сцена не узнана,
        // «Сцена» берёт случайную, а выбранный узор остаётся узором.
        val pattern = selectedPattern
        val palette = if (source == Source.OFFLINE && prompt.isNotEmpty()) {
            OfflineWallpaperGenerator.paletteForPrompt(prompt, offlinePalette)
        } else {
            offlinePalette
        }
        if (source == Source.OFFLINE) {
            val scene = if (pattern == OfflineWallpaperGenerator.Pattern.SCENE) {
                OfflineScenes.sceneForPrompt(prompt)?.name ?: "RANDOM"
            } else {
                "-"
            }
            Diag.d("WALLPAPER_GEN", "offline", "pattern" to pattern, "scene" to scene)
        }
        val settings = currentOfflineSettings()
        val random = Random()
        val seeds = LongArray(VARIANTS_PER_BATCH) { random.nextLong() }

        message.visibility = View.GONE
        generating = true
        updateBusyUi()
        setStatus(initialStatus(source))
        progress.isIndeterminate = true

        executor.execute {
            val results = ArrayList<Bitmap>()
            val errors = LinkedHashSet<String>()
            try {
                // Сетевой генератор понимает только английский: кириллическое
                // описание переводим офлайн-моделью, иначе сервис рисует
                // первое попавшееся. Офлайн-узорам перевод не нужен.
                val netPrompt = if (source == Source.OFFLINE) {
                    ""
                } else {
                    translatePromptIfNeeded(prompt, token)
                }
                for (index in 0 until VARIANTS_PER_BATCH) {
                    if (token != batchId || Thread.currentThread().isInterrupted) break
                    postStatus(progressStatus(source, index))
                    val bitmap = try {
                        if (source == Source.OFFLINE) {
                            // Набор из четырёх картинок с одним узором и
                            // палитрой выглядел как четыре копии. Меняем
                            // узор и сдвиг оттенка у каждого варианта.
                            val patterns = OfflineWallpaperGenerator.Pattern.values()
                                .filter { it != OfflineWallpaperGenerator.Pattern.SCENE }
                            val variantPattern = if (pattern == OfflineWallpaperGenerator.Pattern.SCENE) {
                                OfflineWallpaperGenerator.Pattern.SCENE
                            } else {
                                patterns[(patterns.indexOf(pattern) + index) % patterns.size]
                            }
                            val variantSettings = if (index == 0) {
                                settings
                            } else {
                                settings.copy(
                                    hueShift = (settings.hueShift + index * 37) % 360
                                )
                            }
                            OfflineWallpaperGenerator.generate(
                                variantPattern,
                                seeds[index],
                                palette,
                                OFFLINE_WIDTH,
                                OFFLINE_HEIGHT,
                                variantSettings,
                                prompt
                            )
                        } else {
                            val providerId = if (source == Source.KEY) {
                                ImageProviders.CUSTOM_KEY
                            } else {
                                ImageProviders.FREE
                            }
                            ImageProviders.create(providerId).generate(
                                this,
                                ImageRequest(
                                    // Бесплатная Sana понимает только простую
                                    // подсказку; FLUX по ключу — подробную.
                                    prompt = WallpaperStyles.buildPrompt(
                                        netPrompt,
                                        styleId,
                                        detailed = source == Source.KEY
                                    ),
                                    seed = seeds[index],
                                    width = NETWORK_WIDTH,
                                    height = NETWORK_HEIGHT,
                                    apiKey = if (source == Source.KEY) key else null
                                )
                            )
                        }
                    } catch (t: Throwable) {
                        if (token != batchId) break
                        val text = (t as? ImageProviderException)?.userMessage
                            ?: "Не удалось получить изображение."
                        errors.add(text)
                        Diag.e("WALLPAPER_GEN", "variant failed", t, "variant" to (index + 1))
                        // Один сбой не должен отменять остальные варианты:
                        // продолжаем, а в конце честно скажем, сколько вышло.
                        continue
                    }
                    if (token != batchId) {
                        bitmap.recycle()
                        break
                    }
                    results.add(bitmap)
                    postStatus(successStatus(source, results.size))
                }
            } finally {
                val snapshot = ArrayList(results)
                if (token != batchId) {
                    snapshot.forEach { if (!it.isRecycled) it.recycle() }
                } else {
                    handler.post {
                        if (token == batchId) {
                            finishBatch(source, snapshot, errors.toList())
                        } else {
                            snapshot.forEach { if (!it.isRecycled) it.recycle() }
                        }
                    }
                }
            }
        }
    }

    private fun finishBatch(
        source: Source,
        results: List<Bitmap>,
        errors: List<String>
    ) {
        generating = false
        if (results.isNotEmpty()) {
            showVariants(results)
            if (errors.isEmpty()) {
                showMessage("Готово: ${results.size} варианта. Выберите один.", error = false)
            } else {
                showMessage(
                    "Получено ${results.size} из $VARIANTS_PER_BATCH. ${errors.first()}",
                    error = true
                )
            }
            updateBusyUi()
            return
        }

        val text = errors.firstOrNull() ?: "Не удалось получить изображение."
        if (source != Source.OFFLINE) {
            val random = Random()
            offlineSeed = random.nextLong()
            offlinePalette = OfflineWallpaperGenerator.randomHarmonicPalette(random)
            selectPattern(OfflineWallpaperGenerator.randomPattern(random))
            sourceGroup.check(R.id.generator_source_offline)
            updateOfflineLabels()
            startGeneration()
            showMessage("$text Включаем офлайн-генератор.", error = true)
        } else {
            showError(text)
            updateBusyUi()
        }
    }

    // ---------- Перевод описания ----------

    /** Есть ли в описании кириллица: сетевой генератор понимает только английский. */
    private fun hasCyrillic(text: String): Boolean = text.any {
        it in 'а'..'я' || it in 'А'..'Я' || it == 'ё' || it == 'Ё'
    }

    /**
     * Описание на английском уходит на сервер как есть, на русском —
     * переводится офлайн-моделью ML Kit, при необходимости скачанной
     * на месте. Не получилось — уходит оригинал: сервис получит что есть.
     *
     * Вызывается из фонового потока; ответы ML Kit приходят на главном,
     * поэтому здесь ожидание на защёлке.
     */
    private fun translatePromptIfNeeded(text: String, token: Int): String {
        if (!hasCyrillic(text)) return text
        return try {
            postStatus("Переводим описание на английский…")
            val translated = translateWithMlKit(text)
            if (token != batchId) text else translated
        } catch (t: Throwable) {
            Diag.e("WALLPAPER_GEN", "prompt translate failed", t)
            text
        }
    }

    /** Перевод ru→en: без модели модель докачивается и перевод пробуется снова. */
    private fun translateWithMlKit(text: String): String {
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(TranslationLanguages.RUSSIAN)
            .setTargetLanguage(TranslationLanguages.ENGLISH)
            .build()
        val translator = Translation.getClient(options)
        try {
            return try {
                awaitTask(translator.translate(text), TRANSLATE_TIMEOUT_MS)
            } catch (first: Throwable) {
                Diag.d("WALLPAPER_GEN", "direct translate failed, downloading model")
                postStatus("Скачиваем модель перевода…")
                awaitTask(
                    RemoteModelManager.getInstance().download(
                        TranslateRemoteModel.Builder(TranslationLanguages.RUSSIAN).build(),
                        DownloadConditions.Builder().build()
                    ),
                    MODEL_DOWNLOAD_TIMEOUT_MS
                )
                // Модель скачана сами: отмечаем, чтобы список моделей
                // в настройках её видел.
                TranslationModels.markDownloaded(this, TranslationLanguages.RUSSIAN)
                awaitTask(translator.translate(text), TRANSLATE_TIMEOUT_MS)
            }
        } finally {
            try {
                translator.close()
            } catch (_: Throwable) {
            }
        }
    }

    /** Ожидание асинхронной задачи ML Kit: результат или исключение. */
    private fun <T> awaitTask(task: Task<T>, timeoutMs: Long): T {
        val latch = CountDownLatch(1)
        val result = arrayOfNulls<Any>(1)
        val failure = arrayOfNulls<Throwable>(1)
        task
            .addOnSuccessListener { value ->
                result[0] = value
                latch.countDown()
            }
            .addOnFailureListener { error ->
                failure[0] = error
                latch.countDown()
            }
        if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            throw IllegalStateException("mlkit task timed out")
        }
        failure[0]?.let { throw it }
        @Suppress("UNCHECKED_CAST")
        return result[0] as T
    }

    private fun postStatus(text: String) {
        handler.post {
            if (!busy) return@post
            status.text = text
        }
    }

    private fun initialStatus(source: Source): String = when (source) {
        Source.FREE -> "Первый вариант бесплатного сервиса…"
        Source.KEY -> "Отправляем описание с вашим ключом…"
        Source.OFFLINE -> "Рисуем на устройстве…"
    }

    private fun progressStatus(source: Source, index: Int): String {
        val number = index + 1
        return when (source) {
            Source.FREE -> "Бесплатный сервис: вариант $number из $VARIANTS_PER_BATCH. " +
                "Между запросами сервис просит подождать."
            Source.KEY -> "Вариант $number из $VARIANTS_PER_BATCH…"
            Source.OFFLINE -> "Рисуем вариант $number из $VARIANTS_PER_BATCH…"
        }
    }

    private fun successStatus(source: Source, count: Int): String = when (source) {
        Source.FREE -> "Получено $count из $VARIANTS_PER_BATCH."
        Source.KEY -> "Получено $count из $VARIANTS_PER_BATCH."
        Source.OFFLINE -> "Готово $count из $VARIANTS_PER_BATCH."
    }

    // ---------- Превью офлайн-генератора ----------

    private fun currentOfflineSettings(): OfflineWallpaperGenerator.Settings =
        OfflineWallpaperGenerator.Settings(
            hueShift = colorsSeek.progress,
            angle = angleSeek.progress,
            density = densitySeek.progress,
            grain = grainSeek.progress
        )

    private fun offlineSliderListener(): SeekBar.OnSeekBarChangeListener =
        object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(
                seekBar: SeekBar?,
                progress: Int,
                fromUser: Boolean
            ) {
                if (!fromUser) return
                updateOfflineLabels()
                if (currentSource() == Source.OFFLINE) schedulePreview()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        }

    private fun updateOfflineLabels() {
        colorsValue.text = "${colorsSeek.progress}°"
        angleValue.text = "${angleSeek.progress}°"
        densityValue.text = "${densitySeek.progress}%"
        grainValue.text = "${grainSeek.progress}%"
    }

    /**
     * Планирует перерисовку превью: ползунок двигается часто, а рисование
     * стоит усилий, поэтому превью обновляется не чаще раза в 100 мс.
     */
    private fun schedulePreview() {
        if (previewPending) return
        val delay = (previewRenderAt + PREVIEW_THROTTLE_MS - SystemClock.uptimeMillis())
            .coerceAtLeast(0)
        previewPending = true
        handler.postDelayed({
            previewPending = false
            renderPreview()
        }, delay)
    }

    /** Рисует превью в фоне: главный поток ждёт только показа картинки. */
    private fun renderPreview() {
        previewRenderAt = SystemClock.uptimeMillis()
        val token = ++previewJob
        val pattern = selectedPattern
        val seed = offlineSeed
        val prompt = promptInput.text.toString().trim()
        val palette = if (prompt.isNotEmpty()) {
            OfflineWallpaperGenerator.paletteForPrompt(prompt, offlinePalette)
        } else {
            offlinePalette
        }
        val settings = currentOfflineSettings()
        executor.execute {
            val bitmap = try {
                OfflineWallpaperGenerator.generate(
                    pattern,
                    seed,
                    palette,
                    OFFLINE_PREVIEW_WIDTH,
                    OFFLINE_PREVIEW_HEIGHT,
                    settings,
                    prompt
                )
            } catch (t: Throwable) {
                Diag.e("WALLPAPER_GEN", "preview render failed", t)
                null
            }
            handler.post {
                if (token != previewJob || isDestroyed) {
                    if (bitmap != null && !bitmap.isRecycled) bitmap.recycle()
                    return@post
                }
                previewBitmap = bitmap
                if (bitmap != null) previewImage.setImageBitmap(bitmap)
                updateBusyUi()
            }
        }
    }

    // ---------- Варианты ----------

    private fun showVariants(bitmaps: List<Bitmap>) {
        clearVariants()
        variants.addAll(bitmaps)
        val gap = dp(8)
        for (start in bitmaps.indices step 2) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = gap }
            }
            for (offset in 0..1) {
                val index = start + offset
                if (index < bitmaps.size) {
                    val image = ImageView(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(132), 1f).apply {
                            if (offset == 0) marginEnd = gap
                        }
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        clipToOutline = true
                        background = roundedColor(R.color.app_tile, dp(16).toFloat())
                        setImageBitmap(bitmaps[index])
                        contentDescription = "Вариант ${index + 1}"
                        setOnClickListener { selectVariant(index) }
                    }
                    row.addView(image)
                    variantViews.add(image)
                } else {
                    row.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                    })
                }
            }
            variantsBox.addView(row)
        }
        selectedIndex = 0
        updateSelection()
    }

    private fun selectVariant(index: Int) {
        if (index !in variants.indices) return
        selectedIndex = index
        updateSelection()
    }

    private fun updateSelection() {
        for (index in variantViews.indices) {
            val selected = index == selectedIndex
            val border = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.TRANSPARENT)
                cornerRadius = dp(16).toFloat()
                setStroke(
                    if (selected) dp(3) else dp(1),
                    appColor(if (selected) R.color.app_accent else R.color.app_card_stroke)
                )
            }
            variantViews[index].foreground = border
        }
        updateBusyUi()
    }

    private fun clearVariants() {
        variantsBox.removeAllViews()
        variantViews.clear()
        for (bitmap in variants) {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
        variants.clear()
        selectedIndex = -1
        applyButton.isEnabled = false
    }

    // ---------- Сохранение ----------

    /**
     * Сохраняет выбранный вариант, а без него — текущий офлайн-фон,
     * в «Мои обои»: PNG в приватной папке, не больше тридцати.
     * С `makeTheme = true` ещё и собирает тему под цвет фона.
     */
    private fun saveCurrent(makeTheme: Boolean) {
        if (busy) return
        val chosen = variants.getOrNull(selectedIndex)
        if (chosen == null && currentSource() != Source.OFFLINE) return
        if (!WallpaperStore.canAdd(this)) {
            showError("В «Моих обоях» уже ${WallpaperLimits.MAX_WALLPAPERS} фонов. Удалите лишние.")
            return
        }
        val id = "gen_${System.currentTimeMillis()}"
        if (makeTheme) applying = true else saving = true
        updateBusyUi()
        progress.isIndeterminate = true
        setStatus("Сохраняем фон…")
        message.visibility = View.GONE

        val pattern = selectedPattern
        val seed = offlineSeed
        val prompt = promptInput.text.toString().trim()
        val palette = if (prompt.isNotEmpty()) {
            OfflineWallpaperGenerator.paletteForPrompt(prompt, offlinePalette)
        } else {
            offlinePalette
        }
        val offlineSettings = currentOfflineSettings()
        executor.execute {
            val bitmap = chosen ?: try {
                OfflineWallpaperGenerator.generate(
                    pattern,
                    seed,
                    palette,
                    OFFLINE_WIDTH,
                    OFFLINE_HEIGHT,
                    offlineSettings,
                    prompt
                )
            } catch (t: Throwable) {
                Diag.e("WALLPAPER_GEN", "full render failed", t)
                null
            }
            if (bitmap == null) {
                handler.post {
                    applying = false
                    saving = false
                    showError("Не удалось сохранить фон.")
                    updateBusyUi()
                }
                return@execute
            }
            val saved = WallpaperLoader.saveGeneratedImage(this, id, bitmap)
            if (chosen == null && !bitmap.isRecycled) bitmap.recycle()
            handler.post {
                if (!saved) {
                    applying = false
                    saving = false
                    showError("Не удалось сохранить фон.")
                    updateBusyUi()
                    return@post
                }
                val entry = WallpaperSettings(
                    id = id,
                    name = WallpaperStore.nextName(this)
                )
                if (!WallpaperStore.save(this, entry)) {
                    applying = false
                    saving = false
                    showError("Не удалось сохранить обои.")
                    updateBusyUi()
                    return@post
                }
                WallpaperStore.select(this, id)
                WallpaperCache.clear()
                if (!makeTheme) {
                    saving = false
                    updateBusyUi()
                    showMessage("Фон сохранён в «Мои обои».", error = false)
                    Toast.makeText(this, "Сохранено в «Мои обои»", Toast.LENGTH_SHORT).show()
                    return@post
                }
                setStatus("Собираем тему…")
                WallpaperLoader.buildThemeAsync(this, id, ThemeStore.current(this)) { theme ->
                    applying = false
                    updateBusyUi()
                    if (theme == null) {
                        Toast.makeText(
                            this,
                            "Фон сохранён в «Мои обои», но тему собрать не удалось",
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        val stored = ThemeStore.saveUserTheme(this, theme)
                        Toast.makeText(
                            this,
                            "Сохранено в «Мои обои». Тема: ${stored.name}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    finish()
                }
            }
        }
    }

    // ---------- Палитра из одного цвета ----------

    /** Нижний лист с выбором цвета: палитра собирается из одного оттенка. */
    private fun showSingleColorSheet() {
        if (busy) return
        val dialog = BottomSheetDialog(this, R.style.Theme_EmptyKeyboard_BottomSheet)
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(20))
        }
        sheet.addView(View(this).apply {
            background = roundedColor(R.color.app_card_stroke, dp(2).toFloat())
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12)
            }
        })
        sheet.addView(TextView(this).apply {
            text = "Палитра из одного цвета"
            textSize = 18f
            setTextColor(appColor(R.color.app_text_primary))
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        })
        sheet.addView(TextView(this).apply {
            text = "Выберите цвет — палитра соберётся из его оттенков."
            textSize = 13f
            setTextColor(appColor(R.color.app_text_secondary))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        })

        val hsv = floatArrayOf(0f, 0.6f, 1f)
        Color.colorToHSV(offlinePalette.colors.firstOrNull() ?: 0xFFD7A86E.toInt(), hsv)
        var picked = Color.HSVToColor(hsv)
        val circle = View(this).apply {
            background = colorCircle(picked)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
        }

        val palette = HsvPaletteView(this).apply {
            hue = hsv[0]
            saturation = hsv[1]
        }
        sheet.addView(FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(190)
            ).apply { topMargin = dp(12) }
            addView(palette, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
        })

        val brightnessRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }
        brightnessRow.addView(TextView(this).apply {
            text = "Яркость"
            textSize = 14f
            setTextColor(appColor(R.color.app_text_secondary))
            layoutParams = LinearLayout.LayoutParams(dp(78), ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        val brightnessSeek = SeekBar(this).apply {
            max = 100
            progress = (hsv[2] * 100).toInt().coerceIn(0, 100)
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            progressTintList = ContextCompat.getColorStateList(context, R.color.app_accent)
            thumbTintList = ContextCompat.getColorStateList(context, R.color.app_accent)
        }
        val brightnessValue = TextView(this).apply {
            text = "${brightnessSeek.progress}%"
            textSize = 14f
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setTextColor(appColor(R.color.app_text_primary))
            layoutParams = LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        brightnessRow.addView(brightnessSeek)
        brightnessRow.addView(brightnessValue)
        sheet.addView(brightnessRow)

        val applyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        applyRow.addView(circle)
        applyRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f)
        })
        applyRow.addView(Button(this).apply {
            text = "Готово"
            isAllCaps = false
            textSize = 14f
            setTextColor(appColor(R.color.app_on_accent))
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setSingleLine(true)
            background = roundedColor(R.color.app_accent, dp(14).toFloat())
            backgroundTintList = null
            layoutParams = LinearLayout.LayoutParams(dp(132), dp(48))
            setOnClickListener {
                offlinePalette = OfflineWallpaperGenerator.paletteFromColor(picked)
                dialog.dismiss()
                schedulePreview()
            }
        })
        sheet.addView(applyRow)

        fun push(color: Int) {
            picked = color
            circle.background = colorCircle(color)
        }
        palette.onColorChanged = { hue, saturation ->
            hsv[0] = hue
            hsv[1] = saturation
            push(Color.HSVToColor(hsv))
        }
        brightnessSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                hsv[2] = progress / 100f
                brightnessValue.text = "$progress%"
                push(Color.HSVToColor(hsv))
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        dialog.setContentView(sheet)
        dialog.setOnShowListener {
            val sheetView = dialog.findViewById<View>(
                com.google.android.material.R.id.design_bottom_sheet
            )
            val radius = dp(20).toFloat()
            sheetView?.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(appColor(R.color.app_card))
                cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
            }
        }
        dialog.window?.setDimAmount(0.55f)
        dialog.show()
    }

    private fun colorCircle(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        setStroke(dp(1), appColor(R.color.app_card_stroke))
    }

    // ---------- Состояние экрана ----------

    private fun updateBusyUi() {
        busy = generating || applying || saving
        progressRow.visibility = if (busy) View.VISIBLE else View.GONE
        generateButton.isEnabled = !busy
        randomButton.isEnabled = !busy
        singleColorButton.isEnabled = !busy
        saveButton.isEnabled = !busy
        promptInput.isEnabled = !busy
        keyInput.isEnabled = !busy
        setGroupEnabled(sourceGroup, !busy)
        setGroupEnabled(styleGroup, !busy)
        setGroupEnabled(patternGroup, !busy)
        setGroupEnabled(offlinePanel, !busy)
        moreButton.isEnabled = !busy && variants.isNotEmpty()
        applyButton.isEnabled = !busy && (
            selectedIndex in variants.indices ||
                (currentSource() == Source.OFFLINE && previewBitmap != null)
            )
    }

    private fun setGroupEnabled(group: ViewGroup, enabled: Boolean) {
        group.isEnabled = enabled
        for (index in 0 until group.childCount) {
            group.getChildAt(index).isEnabled = enabled
        }
    }

    private fun setStatus(text: String) {
        status.text = text
    }

    private fun showMessage(text: String, error: Boolean) {
        message.text = text
        message.setTextColor(
            appColor(if (error) R.color.app_danger_text else R.color.app_text_secondary)
        )
        message.visibility = View.VISIBLE
    }

    private fun showError(text: String) {
        showMessage(text, error = true)
        Snackbar.make(root, text, Snackbar.LENGTH_LONG).show()
    }

    // ---------- Помощники ----------

    private fun appColor(colorRes: Int): Int = ContextCompat.getColor(this, colorRes)

    private fun roundedColor(colorRes: Int, radius: Float) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(appColor(colorRes))
        cornerRadius = radius
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()
}
