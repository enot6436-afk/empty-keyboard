package com.example.emptykeyboard

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.StrictMode
import android.os.Trace
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.view.WindowCompat

class EmptyKeyboardService : InputMethodService() {

    internal enum class Language { RU, EN }
    internal enum class Page { LETTERS, SYMBOLS_1, SYMBOLS_2 }

    internal val styler: KeyboardStyler by lazy { KeyboardStyler(this) }
    internal val keyPopup: KeyPopup by lazy { KeyPopup(this) }
    internal val viewBuilder: KeyboardViewBuilder by lazy { KeyboardViewBuilder(this) }
    internal val suggestionEngine: SuggestionEngine by lazy { SuggestionEngine(this) }
    internal val inputActions: InputActions by lazy { InputActions(this) }
    internal val touchHandler: KeyboardTouchHandler by lazy { KeyboardTouchHandler(this) }
    internal val touchModel: TouchModel by lazy { TouchModel() }
    internal val gestures: KeyGestures by lazy { KeyGestures(this) }
    internal val clipboardHistory: ClipboardHistory by lazy { ClipboardHistory(this) }
    internal val clipboardPanel: ClipboardPanel by lazy { ClipboardPanel(this) }
    internal val toolbar: KeyboardToolbar by lazy { KeyboardToolbar(this) }
    internal val recentScreenshots: RecentScreenshots by lazy { RecentScreenshots(this) }
    internal val snippetExpander: SnippetExpander by lazy {
        SnippetExpander(clipboard = { clipboardHistory.currentText() })
    }
    internal val snippetPanel: SnippetPanel by lazy { SnippetPanel(this) }
    internal val voiceInput: VoiceInput by lazy { VoiceInput(this) }
    internal val translationEngine: TranslationEngine by lazy { TranslationEngine(this) }
    internal val translationPanel: TranslationPanel by lazy { TranslationPanel(this) }
    internal val replyPanel: ReplyPanel by lazy { ReplyPanel(this) }
    internal val emojiPanel: EmojiPanel by lazy { EmojiPanel(this) }
    internal val keySounds: KeySounds by lazy { KeySounds(this) }
    internal val swipeEngine: SwipeEngine by lazy { SwipeEngine(this) }
    // Как и остальные компоненты — лениво: KeyFx сразу строит View, а View
    // требует уже привязанный к сервису контекст. В конструкторе сервиса
    // контекста ещё нет, eager-инициализация падает с NPE.
    internal val keyFx: KeyFx by lazy { KeyFx(this) }

    internal var keyboardTheme: KeyboardTheme = ThemeDefaults.fallback

    /**
     * Версия оформления: растёт, когда меняется что-то, влияющее на вид
     * (тема, обои, эффекты, стиль анимации). [KeyboardStyler] пропускает
     * повторное применение, если версия и корень вида не менялись.
     */
    internal var styleRevision: Int = 0
        private set

    /** Снимок настроек с прошлого показа: по нему видно, что менять. */
    private var lastRuntimeSettings: RuntimeSettings? = null

    /** Пометить оформление изменившимся: следующий показ его пересоберёт. */
    internal fun markStyleDirty() {
        styleRevision++
    }

    /**
     * Обои клавиатуры: настройки выбранных обоев.
     *
     * Читаются из приватной папки приложения: в сеть клавиатура не ходит.
     */
    @Volatile
    internal var wallpaperSettings: WallpaperSettings? = null

    /** Готовая картинка обоев: с затемнением и размытием. */
    @Volatile
    internal var wallpaperBitmap: Bitmap? = null

    /** Средний цвет обоев: им подкрашивается текст на прозрачных клавишах. */
    @Volatile
    internal var wallpaperAverageColor: Int? = null

    internal var language = Language.RU
    internal var page = Page.LETTERS

    internal var shiftOnce = false
    internal var capsLock = false
    internal var lastShiftPressTime = 0L

    internal val keyEntries = mutableListOf<KeyEntry>()
    internal val letterButtons = mutableListOf<Pair<Button, String>>()
    internal val shiftButtons = mutableListOf<Button>()
    internal val suggestionButtons = mutableListOf<Button>()
    internal val suggestionRows = mutableListOf<LinearLayout>()
    internal val clipboardButtons = mutableListOf<ImageView>()
    internal val snippetButtons = mutableListOf<Button>()
    internal val keyRowViews = mutableListOf<LinearLayout>()

    /** ImageView иконок клавиш (глобус, Enter) по их кнопке. */
    internal val keyIconViews = mutableMapOf<Button, ImageView>()

    internal var lastBottomInsetPx = 0

    /** Верх клавиатуры на экране: последний переданный системе contentTopInsets. */
    internal var lastContentTopInsets = 0

    /** Верх клавиатуры на экране: последний переданный системе visibleTopInsets. */
    internal var lastVisibleTopInsets = 0

    /** Режим касаний окна: последний переданный системе touchableInsets. */
    internal var lastTouchableInsets = 0

    /** Область касаний окна: последний переданный системе touchableRegion. */
    internal var lastTouchableRegion = ""

    internal var keyboardRoot: LinearLayout? = null

    /**
     * Размер экрана и ориентация, под которые собран текущий вид.
     *
     * Высоты рядов зашиваются в `LayoutParams` при сборке по бюджету текущего
     * экрана. После поворота экран становится ниже, а уже собранные ряды
     * остаются портретными — поэтому по этой отметке видно, что вид надо
     * пересобрать (BK-65).
     */
    private var builtScreenWidth = 0
    private var builtScreenHeight = 0
    private var builtOrientation = Configuration.ORIENTATION_UNDEFINED

    internal var ruLettersView: LinearLayout? = null
    internal var enLettersView: LinearLayout? = null
    internal var symbols1View: LinearLayout? = null
    internal var symbols2View: LinearLayout? = null

    internal val uiHandler = Handler(Looper.getMainLooper())

    @Volatile
    internal var destroyed = false

    internal var lastSpaceTapTime = 0L

    internal lateinit var prefs: SharedPreferences
    private lateinit var layoutRepository: KeyboardLayoutRepository
    private var layoutBundle: LayoutBundle? = null
    private var loadedLayoutStamp = -1L

    private var vibrationEnabled = true
    private var soundEnabled = true
    internal var autocorrectEnabled = true

    /** Режим «Отладка синхронности»: метки времени от касания и среднее в углу. */
    @Volatile
    internal var syncDebugEnabled = false

    /** Показывать ли нецензурные слова в подсказках. */
    internal var profanitySuggestionsEnabled = true

    /** Переранжировать ли кандидатов n-грамм нейросетью. */
    internal var neuralSuggestionsEnabled = true

    /** Показывать ли подсказки. Выключено — клавиатура и не учится на вводе. */
    internal var suggestionsEnabled = true

    /**
     * Показывать ли капсулу свежескопированного текста в строке подсказок.
     *
     * После копирования капсула стоит в строке подсказок вместо подсказок:
     * пока не истечёт отведённое время или пока пользователь не напечатает
     * символ.
     */
    internal var clipboardCapsuleEnabled = true

    /** Сколько секунд капсула скопированного текста держится в строке. */
    internal var clipboardCapsuleSeconds = ClipboardPanel.CAPSULE_DEFAULT_SECONDS

    /**
     * Показывать ли капсулу свежего скриншота в полосе вставки.
     *
     * По умолчанию включена: скриншоты не покидают устройство. Работает
     * после выдачи разрешения на чтение галереи (его запрашивает
     * MainActivity).
     */
    internal var recentScreenshotsEnabled = true

    /** Сколько секунд капсула свежего скриншота держится в строке. */
    internal var screenshotCapsuleSeconds = RecentScreenshots.CAPSULE_DEFAULT_SECONDS

    /**
     * Свайп-ввод: слово вводится путём пальца по буквам.
     *
     * Выключено — буква вводится при нажатии, как всегда.
     */
    internal var swipeTypingEnabled = false

    /** След пальца при свайпе: линия цветом акцента. */
    internal var swipeTrailEnabled = true

    /** Клавиша-глобус слева от пробела: по умолчанию выключена. */
    internal var globeKeyEnabled = false

    /** Быстрый свайп по пробелу меняет язык: по умолчанию включён. */
    internal var spaceSwipeLanguageEnabled = true

    /**
     * Символы вариантов на клавишах: мелкая подсказка в углу и панель
     * вариантов при удержании. Выключено — удержание ничего не открывает.
     */
    internal var keySymbolsEnabled = true

    /** Порог долгого нажатия: через сколько миллисекунд открываются варианты. */
    internal var longPressDelayMs = DEFAULT_LONG_PRESS_DELAY_MS.toLong()

    /** Подсказка о свайпе по пробелу сейчас показана на пробеле. */
    internal var spaceSwipeHintVisible = false

    /** Какая клавиатура построена сейчас: с глобусом или без. */
    internal var builtGlobeKey: Boolean? = null

    /**
     * Считать ли выражения и переводить ли единицы.
     *
     * Результат вычисления встаёт первым в строке подсказок: набрано
     * «25*4» — показан результат.
     */
    internal var calculatorEnabled = true

    /**
     * Вставлять ли «выражение=результат» вместо одного результата.
     *
     * Выключено: «25*4» превращается в «100». Включено: в «25*4=100».
     */
    internal var calculatorShowsExpression = false

    /** Приватный режим: клавиатура ничего не запоминает и не учится. */
    internal var incognitoMode = false

    /**
     * Учитывать ли приложение: по нему определяется, где пишет пользователь —
     * в чате, в заметках, в поиске или в почте.
     */
    internal var appContextEnabled = true

    /**
     * Контекст текущего поля: приложение, тип поля и его подсказка.
     *
     * Обновляется при каждом показе клавиатуры и решает, какие подсказки
     * показывать и в какой срез пользовательской модели учиться.
     */
    @Volatile
    internal var currentInputContext: InputContext = InputContext.EMPTY

    /** Стиль анимации нажатия, заданный в настройках. */
    internal var animationStyle: String = KeyboardAnimationStyles.POPUP

    /** Интенсивность эффекта по стилям, проценты 0–100. */
    internal val fxIntensity = HashMap<String, Int>()

    /** Цвет эффекта по стилям; 0 — акцент темы. */
    internal val fxColor = HashMap<String, Int>()

    /** Интенсивность эффекта стиля, проценты. */
    internal fun fxIntensityOf(style: String): Int = fxIntensity[style] ?: DEFAULT_FX_INTENSITY

    /** Цвет эффекта стиля: из настроек или акцент темы. */
    internal fun fxColorFor(style: String): Int {
        fxColor[style]?.takeIf { it != 0 }?.let { return it }
        return keyboardTheme.accentColor
    }

    /** Служебный буфер: экранное положение клавиши для наложения эффектов. */
    internal val keyFxLocation = IntArray(2)

    /** Размер пузыря над буквой, заданный в настройках. */
    internal var popupSize: String = KeyboardPopupSizes.MEDIUM

    /** Включены ли анимированные обои. По умолчанию выключены. */
    internal var animatedWallpaperEnabled = false

    /** Вид анимированных обоев: градиент, снег, дождь или звёзды. */
    internal var animatedWallpaperStyle: String = AnimatedWallpaperStyles.GRADIENT

    /** Режим экономии батареи для анимированных обоев. */
    internal var animatedWallpaperBatterySaver = false

    /** Текущий живой фон: анимируется только пока окно клавиатуры на экране. */
    internal var animatedWallpaperDrawable: AnimatedWallpaperDrawable? = null

    /** Окно клавиатуры показано: анимация обоев и профили работают. */
    private var keyboardWindowVisible = false

    /** Проверка профилей «День»/«Ночь», пока клавиатура на экране. */
    private val profileCheckRunnable = Runnable {
        refreshProfileThemeIfNeeded()
        scheduleProfileCheck()
    }

    /** Подсказка о свайпе по пробелу убирается по таймеру. */
    private val hideSpaceHintRunnable = Runnable {
        spaceSwipeHintVisible = false
        styler.applySpaceCaptions()
    }

    private val fadeInterpolator = DecelerateInterpolator()

    internal val suggestionBackgrounds = mutableListOf<Pair<Drawable, Drawable>>()

    /** Ряды верхней панели: по одному на страницу. */
    internal val toolbarRows = mutableListOf<LinearLayout>()

    /**
     * Верхняя панель спрятана: остаются одни подсказки.
     *
     * Состояние живёт в настройках, поэтому панель остаётся спрятанной и
     * после перезапуска клавиатуры.
     */
    internal var toolbarCollapsed = false

    internal val shiftActive: Boolean
        get() = shiftOnce || capsLock

    override fun onCreate() {
        super.onCreate()
        enableStrictModeInDebug()
        prefs = Prefs.of(this)
        refreshRuntimeSettings()
        layoutRepository = KeyboardLayoutRepository(this)
        keyboardTheme = try { ThemeStore.current(this) } catch (t: Throwable) {
            Diag.e("KB", "theme_init_failed", t)
            ThemeDefaults.fallback
        }
        // Вибрация: vibrator и эффект нажатия готовятся один раз при старте.
        // На каждом нажатии — ни getSystemService, ни проверок версий, ни
        // создания объектов: только vib.vibrate(готовый эффект).
        try {
            // VIBRATOR_SERVICE работает на всех API 24+; VibratorManager (API 31)
            // не вводим, чтобы не менять проверенный путь вибрации.
            @Suppress("DEPRECATION")
            val vib = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            if (vib != null && vib.hasVibrator()) {
                vibrator = vib
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    pressVibration = VibrationEffect.createOneShot(
                        KEY_VIBRATION_MS,
                        VibrationEffect.DEFAULT_AMPLITUDE
                    )
                } else {
                    legacyVibration = true
                }
            }
        } catch (t: Throwable) {
            Diag.e("KB", "vibrator_init_failed", t)
        }
        try {
            layoutBundle = layoutRepository.load()
            loadedLayoutStamp = layoutRepository.lastModified()
        } catch (t: Throwable) {
            Diag.e("KB", "layout_load_failed", t)
            layoutBundle = LayoutBundle(KeyboardLayoutDefaults.all())
        }
        suggestionEngine.requestDictionaryLoad()
        clipboardHistory.start()
        // Голосовой ввод: какие языки распознаются без сети, узнаём заранее.
        // Проверка идёт через сервис распознавания, поэтому она не должна
        // задерживать показ клавиатуры.
        uiHandler.post { VoiceRecognition.refresh(this) }
        // Звуки: кеш синтезируется и грузится в SoundPool в фоне, ввод не ждёт.
        keySounds.updateFromPrefs(prefs)
        keySounds.preload()
        // Смена стиля и настроек эффектов применяется сразу, без перепоказа.
        prefs.registerOnSharedPreferenceChangeListener(fxPrefListener)
    }

    /**
     * P7: в debug-сборке StrictMode пишет в Logcat обращения к диску и сети
     * с главного потока. Только журнал, без падения: путь показа клавиатуры
     * исторически читает настройки и темы с диска, и это не должно ломать
     * отладку. В release проверка не включается.
     */
    private fun enableStrictModeInDebug() {
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        try {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .detectNetwork()
                    .detectCustomSlowCalls()
                    .penaltyLog()
                    .build()
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectLeakedSqlLiteObjects()
                    .detectLeakedClosableObjects()
                    .penaltyLog()
                    .build()
            )
        } catch (t: Throwable) {
            Diag.e("KB", "strict_mode_init_failed", t)
        }
    }

    /**
     * Слушатель настроек эффектов: стиль, интенсивность и цвет применяются
     * в тот же момент, когда пользователь их меняет в приложении.
     */
    private val fxPrefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when {
            key == PREF_ANIMATION_STYLE -> {
                animationStyle = prefs.getString(PREF_ANIMATION_STYLE, KeyboardAnimationStyles.POPUP)
                    ?: KeyboardAnimationStyles.POPUP
                markStyleDirty()
            }
            key != null && key.startsWith(PREF_FX_INTENSITY_PREFIX) -> {
                val style = key.removePrefix(PREF_FX_INTENSITY_PREFIX)
                fxIntensity[style] = prefs.getInt(key, DEFAULT_FX_INTENSITY).coerceIn(0, 100)
                markStyleDirty()
                // Фоны нажатия собираются заранее: сила свечения подсветки
                // вшита в них, поэтому интенсивность пересобирает фоны.
                if (style == KeyboardAnimationStyles.HIGHLIGHT) rebuildKeyBackgrounds()
            }
            key != null && key.startsWith(PREF_FX_COLOR_PREFIX) -> {
                fxColor[key.removePrefix(PREF_FX_COLOR_PREFIX)] = prefs.getInt(key, 0)
                markStyleDirty()
            }
        }
    }

    /** Пересборка фонов клавиш: новая интенсивность подсветки. */
    private fun rebuildKeyBackgrounds() {
        try {
            for (entry in keyEntries) styler.refreshEntryBackgrounds(entry)
        } catch (t: Throwable) {
            Diag.e("KB", "fx_bg_rebuild_failed", t)
        }
    }

    override fun onCreateInputView(): View {
        val cached = keyboardRoot
        // После поворота экран становится ниже (BK-65). Высоты рядов уже
        // зашиты в старый вид по бюджету портрета, поэтому такой вид не
        // годится: собираем клавиатуру заново под текущий экран.
        val view = if (cached == null || keyboardLayoutStale()) {
            (cached?.parent as? ViewGroup)?.removeView(cached)
            viewBuilder.createKeyboardView().also {
                keyboardRoot = it
                noteKeyboardBuilt()
            }
        } else {
            cached
        }
        // После поворота/смены конфигурации система может заново добавить
        // тот же корневой View: отсоединяем от старого родителя, иначе будет
        // IllegalStateException "child already has a parent".
        (view.parent as? ViewGroup)?.removeView(view)
        ensureKeyboardRootHeight(view)
        logLayoutState("onCreateInputView")
        return view
    }

    /**
     * Вид собран под другой экран/ориентацию, чем текущий.
     *
     * Пока вид ни разу не собирался, отметка пустая: пересборкой занимается
     * обычный путь создания вида, а не эта проверка.
     */
    private fun keyboardLayoutStale(): Boolean {
        if (builtScreenWidth <= 0 || builtScreenHeight <= 0) return false
        return builtScreenWidth != screenWidthPx() ||
            builtScreenHeight != screenHeightPx() ||
            builtOrientation != currentOrientation()
    }

    /** Запоминает экран, под который собраны высоты рядов текущего вида. */
    private fun noteKeyboardBuilt() {
        builtScreenWidth = screenWidthPx()
        builtScreenHeight = screenHeightPx()
        builtOrientation = currentOrientation()
    }

    /**
     * Ориентация по фактическим размерам дисплея.
     *
     * `configuration.orientation` при повороте обновляется позже размеров:
     * если собирать клавиатуру по нему, в ландшафте остаются портретные
     * высоты (BK-69). Размеры дисплея уже верные, поэтому ориентация
     * выводится из них.
     */
    private fun currentOrientation(): Int =
        if (isLandscapeScreen()) Configuration.ORIENTATION_LANDSCAPE
        else Configuration.ORIENTATION_PORTRAIT

    /** Экран сейчас в ландшафте: ширина больше высоты. */
    internal fun isLandscapeScreen(): Boolean = screenWidthPx() > screenHeightPx()

    /**
     * Корень клавиатуры в окне метода ввода: ширина во всю окно, высота по
     * содержимому.
     *
     * MATCH_PARENT по высоте растянул бы окно метода ввода на весь экран, а
     * инсеты от такого окна считаются неверно. Система добавляет корень в
     * окно сама с высотой по содержимому, но после любой пересборки
     * раскладки высоту проверяем заново.
     */
    internal fun ensureKeyboardRootHeight(root: View) {
        try {
            val params = root.layoutParams ?: return
            var changed = false
            if (params.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
                params.height = ViewGroup.LayoutParams.WRAP_CONTENT
                changed = true
            }
            // Система добавляет корень в свой FrameLayout без gravity и
            // пересоздаёт LayoutParams. Прижимаем корень к низу окна: если
            // окно не сжалось под короткую страницу, клавиатура останется
            // внизу, а не уедет к верхнему краю.
            if (params is android.widget.FrameLayout.LayoutParams &&
                params.gravity != Gravity.BOTTOM
            ) {
                params.gravity = Gravity.BOTTOM
                changed = true
            }
            if (changed) root.layoutParams = params
        } catch (t: Throwable) {
            Diag.e("KB", "root_height_fix_failed", t)
        }
    }

    override fun onStartInputView(editorInfo: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(editorInfo, restarting)
        // P7: отдельная секция трассировки для Macrobenchmark. В ней только
        // синхронная работа, нужная для первого кадра; отложенная — ниже.
        Trace.beginSection("keyboard_on_start_input_view")
        // Быстрый путь: настройки, контекст, тема и геометрия. Всё, что не
        // нужно для первого кадра (буфер, подсказки, доступность панелей,
        // журналы), уходит после него — см. deferredStart ниже.
        refreshRuntimeSettings()
        applyInputContext(editorInfo)
        // Чувствительное поле: панель/чипы буфера не должны оставаться с
        // прошлого обычного поля. Историю не трогаем — только UI.
        if (isSensitiveInput()) {
            clipboardPanel.closeAll()
            emojiPanel.closeAll()
        }
        // Действие Enter из поля: лог и иконка клавиши обновляются до
        // оформления, чтобы иконка встала при первом же показе.
        inputActions.updateEnterState(editorInfo)
        try {
            val nextTheme = ThemeStore.current(this)
            if (nextTheme != keyboardTheme) {
                keyboardTheme = nextTheme
                markStyleDirty()
                Diag.d("THEME", "apply_start", "id" to keyboardTheme.id)
            }
            reloadLayoutsIfChanged()
            // Оформление берёт уже прочитанные обои; сами обои и картинка
            // читаются после первого кадра (deferredStart).
            styler.applyThemeToKeyboard()
        } catch (t: Throwable) {
            Diag.e("THEME", "apply_failed", t)
            keyboardTheme = ThemeDefaults.fallback
            markStyleDirty()
            try { styler.applyThemeToKeyboard() } catch (_: Throwable) {}
        }
        try {
            resetInteractionState()
            keyPopup.popupBroken = false
            applyPageVisibility()
            touchHandler.updateShiftVisual()
            refreshSpaceSwipeHint()
        } catch (t: Throwable) {
            Diag.e("THEME", "apply_failed", t)
        }
        Trace.endSection()
        val root = keyboardRoot
        val deferredStart = Runnable {
            if (destroyed) return@Runnable
            try {
                // Обои: файлы настроек и картинка читаются уже после первого
                // кадра. Если что-то изменилось, стиль применится повторно.
                refreshWallpaper()
                styler.applyThemeToKeyboard()
                suggestionEngine.resetTraining()
                // Поиск свежего скриншота: запрос к MediaStore после первого
                // кадра, а не до него.
                recentScreenshots.checkNow()
                // Клип мог появиться, пока сервиса не было на слуху: если
                // слушатель буфера ничего не видел, читаем буфер сами —
                // клавиатура, выбранная по умолчанию, доступ к нему имеет.
                clipboardHistory.captureStartupClipIfNeeded()
                clipboardPanel.onInputViewStarted()
                suggestionEngine.updateSuggestions()
                snippetPanel.refresh()
                voiceInput.updateAvailability()
                translationPanel.updateAvailability()
                replyPanel.updateAvailability()
                emojiPanel.updateAvailability()
                startAnimatedWallpaper()
                scheduleProfileCheck()
                logLayoutState("onStartInputView")
                // После раскладки видно настоящие высоты рядов и строки подсказок.
                root?.post { logLayoutState("onStartInputView laid out") }
                // И инсеты окна: после раскладки система посчитала их по рамке.
                root?.post { logInsetsAfterLayout("onStartInputView") }
            } catch (t: Throwable) {
                Diag.e("THEME", "deferred_start_failed", t)
            }
        }
        // 32 мс — примерно два кадра: первый кадр клавиатуры успевает
        // нарисоваться до чтения буфера, сниппетов и журналов.
        uiHandler.postDelayed(deferredStart, DEFERRED_START_MS)
    }

    /**
     * Инсеты окна клавиатуры.
     *
     * Система спрашивает, сколько места заняла клавиатура: по этому числу
     * приложение под ней сжимается и не закрывается.
     *
     * Значения отдаются в координатах окна метода ввода, а не экрана: так их
     * считает сама система (см. `InputMethodService.Insets`: «relative to the
     * top edge of the input method window»). Экранные координаты здесь были
     * ошибкой: система считала, что клавиатура закрывает весь экран, и
     * touchable-регион окна оказывался пустым — нажатия уходили в
     * приложение под клавиатурой, а поле ввода не поднималось над ней.
     *
     * `touchableInsets` и `touchableRegion` руками не трогаем: их считает
     * `super` по рамке окна, иначе окно перестаёт получать касания.
     */
    override fun onComputeInsets(outInsets: InputMethodService.Insets) {
        super.onComputeInsets(outInsets)
        val top = keyboardTopInWindow()
        outInsets.contentTopInsets = top
        outInsets.visibleTopInsets = top
        // Окно могло остаться выше содержимого. Тогда над клавиатурой
        // прозрачная полоса, и касания в ней должны уходить в приложение,
        // а не в пустую часть окна клавиатуры.
        if (top > 0) {
            val decor = getWindow()?.window?.decorView
            if (decor != null && decor.width > 0 && decor.height > 0) {
                outInsets.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_REGION
                outInsets.touchableRegion.set(0, top, decor.width, decor.height)
            }
        }
        lastContentTopInsets = top
        lastVisibleTopInsets = top
        lastTouchableInsets = outInsets.touchableInsets
        lastTouchableRegion = outInsets.touchableRegion.bounds.toString()
        Diag.d(
            "INSETS", "compute",
            "contentTop" to top,
            "visibleTop" to top,
            "touchableInsets" to outInsets.touchableInsets,
            "screenH" to screenHeightPx(),
            "windowH" to imeWindowHeightPx(),
            "rootTop" to (keyboardRoot?.top ?: -1),
            "rootH" to (keyboardRoot?.height ?: 0)
        )
    }

    /**
     * Клавиатура не переходит в полноэкранный режим.
     *
     * По умолчанию система в ландшафте растягивает окно метода ввода на весь
     * экран: клавиатура уезжает наверх, а приложение под ней закрывается.
     */
    override fun onEvaluateFullscreenMode(): Boolean = false

    /**
     * Верх клавиатуры в координатах окна метода ввода.
     *
     * Это смещение корня внутри окна, а не его положение на экране: инсеты
     * система читает от верхнего края окна. Пока корень не размещён, смещение
     * нулевое — система переспросит инсеты позже.
     */
    private fun keyboardTopInWindow(): Int = keyboardRoot?.top ?: 0

    /**
     * Высота окна метода ввода: рамка, в которой живёт корневой вид.
     *
     * Нужна для диагностики инсетов: по ней видно, сколько места на экране
     * заняла клавиатура.
     */
    internal fun imeWindowHeightPx(): Int = try {
        getWindow()?.window?.decorView?.height ?: 0
    } catch (_: Throwable) {
        keyboardRoot?.height ?: 0
    }

    /**
     * Состояние инсетов окна одной строкой: для логов и разбора на
     * устройстве.
     */
    private fun insetsState(stage: String): String {
        val root = keyboardRoot
        return "$stage: contentTopInsets=$lastContentTopInsets " +
            "visibleTopInsets=$lastVisibleTopInsets touchableInsets=$lastTouchableInsets " +
            "touchableRegion=$lastTouchableRegion screen=${screenHeightPx()}px " +
            "window=${imeWindowHeightPx()}px rootView.top=${root?.top} " +
            "rootView.height=${root?.height}"
    }

    /**
     * Инсеты после первой раскладки.
     *
     * Логируются один раз: к этому моменту корень уже размещён и система
     * посчитала инсеты по его рамке.
     */
    private var insetsLoggedAfterLayout = false

    /** Сколько раз ждали раскладку, прежде чем записать инсеты. */
    private var insetsLayoutWaits = 0

    private fun logInsetsAfterLayout(stage: String) {
        if (insetsLoggedAfterLayout) return
        val root = keyboardRoot ?: return
        if (root.height <= 0 && insetsLayoutWaits < 5) {
            insetsLayoutWaits++
            root.postDelayed({ logInsetsAfterLayout(stage) }, INSETS_LAYOUT_WAIT_MS)
            return
        }
        insetsLoggedAfterLayout = true
        Diag.d("INSETS", "after_layout", "stage" to stage, "bottomInset" to lastBottomInsetPx, "contentTop" to lastContentTopInsets)
    }

    /**
     * Высота экрана в пикселях: по ней считается потолок высоты клавиатуры.
     */
    /** Режим навигации: жесты (2), две или три кнопки. */
    internal fun isGestureNavigation(): Boolean = try {
        android.provider.Settings.Secure.getInt(
            contentResolver,
            "navigation_mode",
            0
        ) == 2
    } catch (_: Throwable) {
        false
    }

    internal fun screenHeightPx(): Int = try {
        resources.displayMetrics.heightPixels
    } catch (_: Throwable) {
        0
    }

    /** Ширина экрана в пикселях: вместе с высотой задаёт отметку сборки вида. */
    internal fun screenWidthPx(): Int = try {
        resources.displayMetrics.widthPixels
    } catch (_: Throwable) {
        0
    }

    /**
     * Потолок высоты клавиатуры: доля экрана, которую может занять окно.
     *
     * Больше этой доли клавиатура не занимает никогда: иначе окно метода
     * ввода растягивается на весь экран, а ряды уходят за его верхний край.
     * Рядам достаётся эта доля минус подсказки и верхняя панель.
     */
    internal fun keyboardHeightBudgetPx(): Int {
        val screen = screenHeightPx()
        return if (screen <= 0) 0 else (screen * MAX_KEYBOARD_HEIGHT_RATIO).toInt()
    }

    /**
     * Диагностика раскладки: размеры корня, рядов и строки подсказок.
     *
     * Нужна, когда клавиатура занимает не своё место: видно, какая высота
     * досталась корню, сколько занимает каждый ряд, какая высота экрана и
     * какие инсеты видит система.
     */
    internal fun logLayoutState(stage: String) {
        try {
            val root = keyboardRoot
            val params = root?.layoutParams
            val rows = keyRowViews.map { it.height }
            val hints = suggestionRows.map { it.height }
            Diag.d(
                "LAYOUT", "state_summary",
                "stage" to stage,
                "rootW" to (root?.width ?: 0),
                "rootH" to (root?.height ?: 0),
                "screenH" to screenHeightPx(),
                "budget" to keyboardHeightBudgetPx(),
                "rows" to rows.size,
                "hints" to hints.size,
                "bottomInset" to lastBottomInsetPx,
                "contentTop" to lastContentTopInsets,
                "visibleTop" to lastVisibleTopInsets
            )
            val loc = IntArray(2)
            for (entry in keyEntries) {
                if (!entry.spec.id.contains("page") && !entry.spec.id.contains("letters")) continue
                entry.button.getLocationOnScreen(loc)
                Diag.d(
                    "LAYOUT", "key_pos",
                    "id" to entry.spec.id,
                    "shown" to entry.button.isShown,
                    "x" to loc[0],
                    "y" to loc[1],
                    "w" to entry.button.width,
                    "h" to entry.button.height
                )
            }
        } catch (t: Throwable) {
            Diag.e("LAYOUT", "log_failed", t, "stage" to stage)
        }
    }

    /** Имя размера в LayoutParams: MATCH_PARENT, WRAP_CONTENT или пиксели. */
    private fun sizeName(size: Int?): String = when (size) {
        null -> "?"
        ViewGroup.LayoutParams.MATCH_PARENT -> "MATCH_PARENT"
        ViewGroup.LayoutParams.WRAP_CONTENT -> "WRAP_CONTENT"
        else -> "${size}px"
    }

    /**
     * Обои клавиатуры: настройки и картинка.
     *
     * Настройки читаются из приватной папки приложения, картинка
     * декодируется в фоне: пока она готовится, клавиатура показывает фон
     * темы, а потом картинка встаёт на место.
     */
    private fun refreshWallpaper() {
        val previous = wallpaperSettings
        val settings = try {
            WallpaperStore.current(this)
        } catch (t: Throwable) {
            Diag.e("WALLPAPER", "read_settings_failed", t)
            null
        }
        // Ничего не поменялось и картинка уже готова: не читаем файлы и не
        // применяем оформление заново. Если картинка ещё не пришла или не
        // прочиталась, запрос повторяется.
        if (settings == previous && (settings == null || wallpaperBitmap != null)) return
        wallpaperSettings = settings
        if (settings == null) {
            if (previous != null) {
                wallpaperBitmap = null
                wallpaperAverageColor = null
                markStyleDirty()
            }
            return
        }
        if (settings != previous) markStyleDirty()
        val stamp = settings.id
        WallpaperLoader.prepareAsync(this, settings) { bitmap ->
            if (destroyed) return@prepareAsync
            if (wallpaperSettings?.id != stamp) return@prepareAsync
            wallpaperBitmap = bitmap
            wallpaperAverageColor = bitmap?.let { WallpaperCache.averageColor(it) }
            markStyleDirty()
            try {
                styler.applyThemeToKeyboard()
            } catch (t: Throwable) {
                Diag.e("WALLPAPER", "apply_failed", t)
            }
        }
    }

    /**
     * Живой фон: установка, запуск и остановка.
     *
     * Кадры анимации идут только пока окно клавиатуры на экране. При смене
     * темы или настроек старый фон останавливается и заменяется новым.
     */
    internal fun installAnimatedWallpaper(drawable: AnimatedWallpaperDrawable?) {
        val current = animatedWallpaperDrawable
        if (current === drawable) {
            if (drawable != null && keyboardWindowVisible) drawable.start()
            return
        }
        current?.stop()
        animatedWallpaperDrawable = drawable
        if (drawable != null && keyboardWindowVisible) drawable.start()
    }

    private fun startAnimatedWallpaper() {
        if (!animatedWallpaperEnabled || !keyboardWindowVisible) return
        animatedWallpaperDrawable?.start()
    }

    private fun stopAnimatedWallpaper() {
        animatedWallpaperDrawable?.stop()
    }

    /** Плавное появление клавиатуры: только прозрачность, ввод не ждёт. */
    private fun fadeInKeyboard() {
        val root = keyboardRoot ?: return
        try {
            root.animate().cancel()
            root.alpha = 0f
            root.animate()
                .alpha(1f)
                .setDuration(KEYBOARD_FADE_MS)
                .setInterpolator(fadeInterpolator)
                .start()
        } catch (t: Throwable) {
            root.alpha = 1f
            Diag.e("KB", "fade_in_failed", t)
        }
    }

    /**
     * Профили «День»/«Ночь»: пока клавиатура на экране, раз в минуту
     * проверяем, не пора ли сменить тему по времени.
     */
    private fun scheduleProfileCheck() {
        uiHandler.removeCallbacks(profileCheckRunnable)
        if (!keyboardWindowVisible || destroyed) return
        uiHandler.postDelayed(profileCheckRunnable, PROFILE_CHECK_INTERVAL_MS)
    }

    private fun cancelProfileCheck() {
        uiHandler.removeCallbacks(profileCheckRunnable)
    }

    private fun refreshProfileThemeIfNeeded() {
        if (!ThemeProfiles.isEnabled(this)) return
        try {
            val next = ThemeStore.current(this)
            if (next == keyboardTheme) return
            keyboardTheme = next
            markStyleDirty()
            styler.applyThemeToKeyboard()
            Diag.d("THEME", "profile_switched", "id" to next.id)
        } catch (t: Throwable) {
            Diag.e("THEME", "profile_switch_failed", t)
        }
    }

    /**
     * Определяет контекст ввода: приложение, тип поля и его подсказка.
     *
     * При смене приложения или типа поля контекст слов сбрасывается: фраза,
     * начатая в чате, не продолжается в заметках, и в модель она не попадает
     * дважды.
     */
    private fun applyInputContext(editorInfo: EditorInfo?) {
        val previous = currentInputContext
        val context = InputContextClassifier.context(
            packageName = editorInfo?.packageName.orEmpty(),
            inputType = editorInfo?.inputType ?: InputType.TYPE_NULL,
            imeOptions = editorInfo?.imeOptions ?: 0,
            hintText = editorInfo?.hintText?.toString().orEmpty(),
            fieldName = editorInfo?.fieldName?.toString().orEmpty(),
            useApp = appContextEnabled
        )
        currentInputContext = context
        val appChanged = previous.packageName.isNotEmpty() &&
            context.packageName.isNotEmpty() &&
            previous.packageName != context.packageName
        val typeChanged = previous.type != context.type
        if (appChanged || typeChanged) {
            suggestionEngine.resetTraining()
            Diag.i("KB", "input_context_changed", "typeChanged" to typeChanged, "appChanged" to appChanged)
        }
    }

    private fun refreshRuntimeSettings() {
        // Один снимок вместо десятков отдельных get*: SharedPreferences
        // блокируется и ищет по карте на каждое обращение.
        val snapshot = RuntimeSettings.read(prefs)
        val previous = lastRuntimeSettings
        if (previous != null && snapshot.hasStyleChanges(previous)) markStyleDirty()
        lastRuntimeSettings = snapshot

        vibrationEnabled = snapshot.vibrationEnabled
        soundEnabled = snapshot.soundEnabled
        syncDebugEnabled = snapshot.syncDebugEnabled
        autocorrectEnabled = snapshot.autocorrectEnabled
        profanitySuggestionsEnabled = snapshot.profanitySuggestionsEnabled
        neuralSuggestionsEnabled = snapshot.neuralSuggestionsEnabled
        suggestionsEnabled = snapshot.suggestionsEnabled
        clipboardCapsuleEnabled = snapshot.clipboardCapsuleEnabled
        clipboardCapsuleSeconds = snapshot.clipboardCapsuleSeconds
        recentScreenshotsEnabled = snapshot.recentScreenshotsEnabled
        screenshotCapsuleSeconds = snapshot.screenshotCapsuleSeconds
        // Наблюдение за галереей включается только с разрешением и настройкой;
        // без них функция целиком выключена. Сам поиск скриншота — после
        // первого кадра, в deferredStart: запрос к MediaStore не бесплатный.
        recentScreenshots.updateObservation(checkNow = false)
        swipeTypingEnabled = snapshot.swipeTypingEnabled
        swipeTrailEnabled = snapshot.swipeTrailEnabled
        globeKeyEnabled = snapshot.globeKeyEnabled
        spaceSwipeLanguageEnabled = snapshot.spaceSwipeLanguageEnabled
        keySymbolsEnabled = snapshot.keySymbolsEnabled
        toolbarCollapsed = snapshot.toolbarCollapsed
        longPressDelayMs = snapshot.longPressDelayMs
        calculatorEnabled = snapshot.calculatorEnabled
        calculatorShowsExpression = snapshot.calculatorShowsExpression
        incognitoMode = snapshot.incognitoMode
        appContextEnabled = snapshot.appContextEnabled
        animationStyle = snapshot.animationStyle
        popupSize = snapshot.popupSize
        fxIntensity.clear()
        fxIntensity.putAll(snapshot.fxIntensity)
        fxColor.clear()
        fxColor.putAll(snapshot.fxColor)
        animatedWallpaperEnabled = snapshot.animatedWallpaperEnabled
        animatedWallpaperStyle = snapshot.animatedWallpaperStyle
        animatedWallpaperBatterySaver = snapshot.animatedWallpaperBatterySaver
        keySounds.updateFromPrefs(
            enabled = snapshot.soundEnabled,
            set = snapshot.soundSet,
            volumePercent = snapshot.soundVolumePercent,
            lettersOnly = snapshot.soundLettersOnly
        )
        if (!syncDebugEnabled) touchHandler.syncDebug.setEnabled(false)
        applyOrientation()
    }

    /**
     * Ориентация экрана: модель попаданий своя для портрета и ландшафта.
     *
     * В ландшафте клавиатура устроена иначе, и палец попадает по клавишам
     * иначе — поэтому у модели две отдельные статистики.
     */
    private fun applyOrientation() {
        val landscape = isLandscapeScreen()
        if (touchModel.isLandscape() != landscape) {
            touchModel.setLandscape(landscape)
            touchHandler.invalidateGeometry()
        }
    }


    private fun reloadLayoutsIfChanged() {
        val stamp = layoutRepository.lastModified()
        if (stamp == loadedLayoutStamp && keyboardRoot != null &&
            builtGlobeKey == globeKeyEnabled && !keyboardLayoutStale()
        ) {
            return
        }
        try {
            layoutBundle = layoutRepository.load()
            loadedLayoutStamp = layoutRepository.lastModified()
        } catch (t: Throwable) {
            Diag.e("KB", "layout_reload_failed", t)
            layoutBundle = LayoutBundle(KeyboardLayoutDefaults.all())
        }
        // Пересборка вида не должна ронять показ клавиатуры: если она не
        // удалась, пробуем ещё раз (первый сбой мог оставить вид
        // недособранным). Признак сборки меняется только после успеха,
        // поэтому следующий показ тоже повторит попытку.
        if (!rebuildKeyboardView()) {
            Diag.w("KB", "rebuild_retry")
            if (!rebuildKeyboardView()) {
                Diag.e("KB", "rebuild_failed_twice")
            }
        }
    }

    /** Собирает вид заново и ставит его в окно. Возвращает успех. */
    private fun rebuildKeyboardView(): Boolean {
        return try {
            val newRoot = viewBuilder.createKeyboardView()
            keyboardRoot = newRoot
            noteKeyboardBuilt()
            setInputView(newRoot)
            ensureKeyboardRootHeight(newRoot)
            true
        } catch (t: Throwable) {
            Diag.e("KB", "rebuild_failed", t)
            false
        }
    }

    internal fun currentLayoutBundle(): LayoutBundle {
        val existing = layoutBundle
        if (existing != null) return existing
        val loaded = try {
            layoutRepository.load()
        } catch (t: Throwable) {
            Diag.e("KB", "layout_load_failed", t)
            LayoutBundle(KeyboardLayoutDefaults.all())
        }
        layoutBundle = loaded
        loadedLayoutStamp = layoutRepository.lastModified()
        return loaded
    }

    override fun onWindowShown() {
        super.onWindowShown()
        keyboardWindowVisible = true
        startAnimatedWallpaper()
        fadeInKeyboard()
        scheduleProfileCheck()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        keyboardWindowVisible = false
        stopAnimatedWallpaper()
        cancelProfileCheck()
        resetInteractionState()
        voiceInput.stop()
        translationPanel.closeAll()
        replyPanel.closeAll()
        emojiPanel.closeAll()
        suggestionEngine.invalidate()
        super.onFinishInputView(finishingInput)
    }

    override fun onWindowHidden() {
        keyboardWindowVisible = false
        stopAnimatedWallpaper()
        cancelProfileCheck()
        resetInteractionState()
        voiceInput.stop()
        translationPanel.closeAll()
        replyPanel.closeAll()
        emojiPanel.closeAll()
        super.onWindowHidden()
    }

    override fun onDestroy() {
        destroyed = true
        keyboardWindowVisible = false
        stopAnimatedWallpaper()
        cancelProfileCheck()
        suggestionEngine.invalidate()
        uiHandler.removeCallbacksAndMessages(null)
        gestures.dispose()
        inputActions.dispose()
        clipboardPanel.release()
        recentScreenshots.release()
        clipboardHistory.stop()
        voiceInput.release()
        translationPanel.reset()
        replyPanel.release()
        emojiPanel.reset()
        keySounds.release()
        swipeEngine.shutdown()
        resetInteractionState()
        keyPopup.dropPopupWindow()
        suggestionEngine.shutdown()
        try {
            prefs.unregisterOnSharedPreferenceChangeListener(fxPrefListener)
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(
            oldSelStart,
            oldSelEnd,
            newSelStart,
            newSelEnd,
            candidatesStart,
            candidatesEnd
        )
        // Локальная копия текста сверяется с полем: если поле изменили мимо
        // клавиатуры (курсор сдвинули, текст поправили), копия сбрасывается,
        // и откат автозамены больше не срабатывает.
        inputActions.syncLocalCopy()
        suggestionEngine.updateSuggestions()
        translationPanel.updateUndoState()
    }

    internal fun applyPageVisibility() {
        val target = when (page) {
            Page.LETTERS -> if (language == Language.RU) ruLettersView else enLettersView
            Page.SYMBOLS_1 -> symbols1View
            Page.SYMBOLS_2 -> symbols2View
        }
        for (view in listOf(ruLettersView, enLettersView, symbols1View, symbols2View)) {
            view?.visibility = if (view === target) View.VISIBLE else View.GONE
        }
        val root = keyboardRoot
        root?.minimumHeight = 0
        root?.requestLayout()
        // Высота страниц разная (у букв больше рядов): окно нужно
        // пересчитать, иначе после ?123 остаётся пустая полоса снизу.
        requestKeyboardWindowResize()
    }

    internal fun changePage(newPage: Page) {
        page = newPage
        applyPageVisibility()
        touchHandler.updateShiftVisual()
        touchHandler.invalidateGeometry()
        suggestionEngine.updateSuggestions()
        // Доп. пересчёт после смены страницы (?123/буквы): высота разная.
        keyboardRoot?.post { requestKeyboardWindowResize() }
    }

    internal fun toggleLanguage() {
        language = if (language == Language.RU) Language.EN else Language.RU
        Diag.i("KB", "language_switch", "lang" to (if (language == Language.RU) "RU" else "EN"))
        page = Page.LETTERS
        shiftOnce = false
        capsLock = false
        applyPageVisibility()
        touchHandler.updateShiftVisual()
        touchHandler.invalidateGeometry()
        touchModel.clearWord()
        try {
            suggestionEngine.updateSuggestions()
        } catch (t: Throwable) {
            // Смена языка уже состоялась: сбой подсказок не должен
            // оставлять клавиатуру в подвешенном состоянии.
            Diag.e("KB", "suggestions_after_lang_switch_failed", t)
        }
    }

    private fun resetInteractionState() {
        keyPopup.cancelScheduledDismiss()
        keyPopup.dismissPopups()
        touchHandler.cancelAllPointers()
        touchHandler.clearSuggestionPointers()
        touchHandler.invalidateGeometry()
        touchModel.clearWord()
        gestures.cancelLongPress()
        gestures.cancelPageKeyLongPress()
        inputActions.cancelBackspaceRepeat()
        // Поле могло смениться: копия текста и откат автозамены больше не
        // по адресу.
        inputActions.resetFieldState()
        keyPopup.activePopupKey = null
        keyPopup.popupGestureActive = false
        gestures.resetGestureState()
        lastSpaceTapTime = 0L
        touchHandler.resetAllKeyVisuals()
        cancelSpaceSwipeHint()
    }

    /**
     * Подсказка о свайпе по пробелу: показывается под подписью первые
     * десять показов клавиатуры и убирается через три секунды.
     *
     * Счётчик показов лежит в настройках и растёт, только пока подсказка
     * действительно показывается — то есть при включённом свайпе языка.
     */
    private fun refreshSpaceSwipeHint() {
        uiHandler.removeCallbacks(hideSpaceHintRunnable)
        spaceSwipeHintVisible = false
        if (spaceSwipeLanguageEnabled && !destroyed) {
            val shows = prefs.getInt(PREF_SPACE_SWIPE_HINT_SHOWS, 0)
            if (shows < SPACE_SWIPE_HINT_MAX_SHOWS) {
                prefs.edit().putInt(PREF_SPACE_SWIPE_HINT_SHOWS, shows + 1).apply()
                spaceSwipeHintVisible = true
                uiHandler.postDelayed(hideSpaceHintRunnable, SPACE_SWIPE_HINT_MS)
            }
        }
        styler.applySpaceCaptions()
    }

    private fun cancelSpaceSwipeHint() {
        uiHandler.removeCallbacks(hideSpaceHintRunnable)
        spaceSwipeHintVisible = false
    }

    internal fun configureWindow() {
        try {
            val window = getWindow().window ?: return
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            window.setGravity(Gravity.BOTTOM)
            window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
            window.addFlags(WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH)
            styler.applyWindowBackground()
        } catch (_: Throwable) {
        }
    }

    /**
     * Пересчитывает высоту окна клавиатуры по содержимому.
     *
     * Панель буфера обмена выше строки подсказок. Когда она закрывается,
     * вид перекладывается, но окно метода ввода остаётся прежней высоты:
     * ряды клавиш прижимаются к верху, а снизу остаётся пустая полоса.
     * Поэтому окну задаётся высота видимой страницы: у `?123` рядов меньше,
     * у свёрнутой панели нет её строки. Высота считается из содержимого,
     * а не берётся фиксированной — клавиши не растягиваются.
     * Повторные вызовы после раскладки нужны, чтобы поймать окончательный
     * размер содержимого.
     */
    internal fun requestKeyboardWindowResize() {
        try {
            val root = keyboardRoot ?: return

            // Высота видимой страницы: у ?123 меньше рядов, у свёрнутой
            // панели нет строки панели. Меряем именно её, чтобы окно не
            // оставалось высотой от прошлой раскладки.
            fun visibleContentHeightPx(): Int {
                val width = (getWindow()?.window?.decorView?.width?.takeIf { it > 0 }
                    ?: root.width.takeIf { it > 0 }
                    ?: resources.displayMetrics.widthPixels)
                val wSpec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
                val hSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                val visiblePage = when (page) {
                    Page.LETTERS -> if (language == Language.RU) ruLettersView else enLettersView
                    Page.SYMBOLS_1 -> symbols1View
                    Page.SYMBOLS_2 -> symbols2View
                }
                if (visiblePage != null) {
                    visiblePage.measure(wSpec, hSpec)
                    return (visiblePage.measuredHeight + root.paddingTop + root.paddingBottom)
                        .coerceAtLeast(1)
                }
                root.measure(wSpec, hSpec)
                return root.measuredHeight.coerceAtLeast(1)
            }

            fun applyResize() {
                if (destroyed) return
                ensureKeyboardRootHeight(root)
                root.minimumHeight = 0
                root.requestLayout()
                val window = getWindow()?.window ?: return
                window.decorView.minimumHeight = 0

                val desired = visibleContentHeightPx()
                // Меняем и layout, и attributes: на части устройств IME-окно
                // игнорирует только один из способов.
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, desired)
                val lp = window.attributes
                lp.width = WindowManager.LayoutParams.MATCH_PARENT
                lp.height = desired
                lp.gravity = android.view.Gravity.BOTTOM
                window.attributes = lp

                root.invalidate()
                window.decorView.requestLayout()
            }

            applyResize()
            root.post {
                try { applyResize() } catch (_: Throwable) {}
                root.post {
                    try { applyResize() } catch (_: Throwable) {}
                }
                uiHandler.postDelayed({ try { applyResize() } catch (_: Throwable) {} }, 60)
                uiHandler.postDelayed({ try { applyResize() } catch (_: Throwable) {} }, 160)
                uiHandler.postDelayed({ try { applyResize() } catch (_: Throwable) {} }, 320)
            }
        } catch (t: Throwable) {
            Diag.e("KB", "window_resize_failed", t)
        }
    }

    internal fun getTextBeforeCursor(ic: InputConnection?, length: Int): String {
        return try {
            ic?.getTextBeforeCursor(length, 0)?.toString() ?: ""
        } catch (t: Throwable) {
            Diag.e("KB", "get_text_before_cursor_failed", t)
            ""
        }
    }

    internal fun getTextAfterCursor(ic: InputConnection?, length: Int): String {
        return try {
            ic?.getTextAfterCursor(length, 0)?.toString() ?: ""
        } catch (t: Throwable) {
            Diag.e("KB", "get_text_after_cursor_failed", t)
            ""
        }
    }

    /**
     * Чувствительное поле (пароль): функции с текстом должны быть выключены.
     * Проверка единая — см. [SensitiveInput].
     */
    internal fun isSensitiveInput(): Boolean {
        val info = currentInputEditorInfo ?: return false
        return SensitiveInput.isSensitive(info.inputType, info.imeOptions)
    }

    /** Поле просит не показывать подсказки (флаг или пароль). */
    internal fun suggestionsBlocked(): Boolean {
        val info = currentInputEditorInfo ?: return false
        return SensitiveInput.blocksSuggestions(info.inputType, info.imeOptions)
    }

    /** Поле просит не учиться (флаг «не учиться» или пароль). */
    internal fun learningBlocked(): Boolean {
        val info = currentInputEditorInfo ?: return false
        return SensitiveInput.blocksLearning(info.inputType, info.imeOptions)
    }

    /** Вибрация нажатия: vibrator и эффект созданы один раз при старте. */
    private var vibrator: Vibrator? = null
    private var pressVibration: VibrationEffect? = null
    private var legacyVibration = false

    /** Вибрация нажатия: короткий отклик, готовый эффект без аллокаций. */
    internal fun playVibration() {
        try {
            if (!vibrationEnabled) return
            val vib = vibrator ?: return
            val effect = pressVibration
            if (effect != null) {
                vib.vibrate(effect)
            } else if (legacyVibration) {
                @Suppress("DEPRECATION")
                vib.vibrate(KEY_VIBRATION_MS)
            }
        } catch (t: Throwable) {
            Diag.e("KB", "vibration_failed", t)
        }
    }

    /** Только звук нажатия, без вибрации: вызывается после ввода символа. */
    internal fun playKeySound(kind: KeySoundKind, letterKey: Boolean = true) {
        if (!soundEnabled) return
        keySounds.play(kind, letterKey)
    }

    /**
     * Отклик нажатия: звук и вибрация. Звук играет своим набором (буква,
     * пробел, Backspace, Enter) через SoundPool — сэмплы уже в пуле,
     * вибрация своим готовым эффектом; ни то, ни другое ввод не блокирует.
     */
    internal fun playFeedback(
        kind: KeySoundKind = KeySoundKind.LETTER,
        letterKey: Boolean = true
    ) {
        playKeySound(kind, letterKey)
        playVibration()
    }

    internal fun dp(value: Int): Int {
        val dm = try { resources.displayMetrics } catch (_: Throwable) { null } ?: return value.coerceAtLeast(0)
        return try {
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), dm).toInt().coerceAtLeast(0)
        } catch (_: Throwable) { value.coerceAtLeast(0) }
    }

    /**
     * Зазор между клавишами в пикселях. Рисуется внутри фона кнопки, а не внешним
     * отступом: сама кнопка занимает всю ячейку, поэтому касание в зазоре тоже
     * нажимает клавишу.
     */
    internal fun gapPx(): Int = dp(keyboardTheme.gap.toInt().coerceAtLeast(0))

    private companion object {
        /** Длительность плавного появления клавиатуры. */
        const val KEYBOARD_FADE_MS = 120L

        /** Какую долю экрана могут занимать ряды клавиатуры. */
        const val MAX_KEYBOARD_HEIGHT_RATIO = 0.45f

        /** Длительность вибрации нажатия, миллисекунды. */
        const val KEY_VIBRATION_MS = 13L

        /** Сколько ждать раскладку перед записью инсетов, миллисекунды. */
        const val INSETS_LAYOUT_WAIT_MS = 100L

        /** Как часто проверять профили «День»/«Ночь», пока клавиатура на экране. */
        const val PROFILE_CHECK_INTERVAL_MS = 60_000L

        /**
         * Задержка несрочной работы после показа, миллисекунды. Примерно два
         * кадра: первый кадр клавиатуры успевает нарисоваться.
         */
        const val DEFERRED_START_MS = 32L

        /** Сколько показов клавиатуры подряд показывается подсказка о свайпе. */
        const val SPACE_SWIPE_HINT_MAX_SHOWS = 10

        /** Сколько держится подсказка о свайпе по пробелу, миллисекунды. */
        const val SPACE_SWIPE_HINT_MS = 3000L
    }
}
