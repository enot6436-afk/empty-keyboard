package com.example.emptykeyboard

import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.animation.ObjectAnimator
import android.Manifest
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.snackbar.Snackbar
import kotlin.math.abs
import java.util.Locale
import java.util.UUID

class MainActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_ALLOW_EDIT_LETTERS = "allow_edit_letters"
        internal const val PREFS_EDITOR_ANIMATIONS = "editor_animations"
        private const val MAX_UNDO = 40
        private const val DRAG_GAP_DP = 14
        private const val STATE_EDITOR_ACTIVE = "editor_active"
        private const val STATE_LAYOUT_ID = "editor_layout_id"
        private const val STATE_SELECTED_KEY = "editor_selected_key"
        private const val STATE_THEMES_ACTIVE = "themes_active"
        private const val STATE_WALLPAPERS_ACTIVE = "wallpapers_active"
        private const val STATE_VOICE_ACTIVE = "voice_active"
        private const val STATE_TRANSLATION_ACTIVE = "translation_active"
        private const val STATE_SOUNDS_ACTIVE = "sounds_active"
        private const val STATE_SNIPPETS_ACTIVE = "snippets_active"
        private const val STATE_SETTINGS_ACTIVE = "settings_active"
        private const val STATE_SETTINGS_SECTION = "settings_section"
        private const val MENU_RESET = 1
        private const val MENU_ALLOW_LETTERS = 2
        private const val MENU_ANIMATIONS = 3
        private const val MENU_ROW_SETTINGS = 4
    }

    internal lateinit var sharedPrefs: SharedPreferences
    internal lateinit var layoutRepository: KeyboardLayoutRepository

    private var pendingThemePhoto = false
    private var pendingThemeExport: KeyboardTheme? = null

    /** Запрос разрешения на микрофон: из клавиатуры сюда попадают по нажатию кнопки. */
    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        micPermissionRequested = true
        Toast.makeText(
            this,
            if (granted) R.string.mic_permission_granted else R.string.mic_permission_denied,
            Toast.LENGTH_SHORT
        ).show()
        refreshMicPermissionState()
    }

    /**
     * Запрос разрешения на чтение галереи: капсула свежего скриншота.
     *
     * На Android 14+ система может дать доступ только к выбранным фото —
     * тогда свежие скриншоты клавиатура всё равно не увидит, и функция
     * остаётся выключенной.
     */
    private val mediaPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            sharedPrefs.edit()
                .putBoolean(PREF_RECENT_SCREENSHOTS, true)
                .putBoolean(PREF_SCREENSHOT_PERMISSION_BLOCKED, false)
                .apply()
            screenshotSwitch?.isChecked = true
            Toast.makeText(this, R.string.screenshot_permission_granted, Toast.LENGTH_SHORT)
                .show()
        } else {
            // Без доступа к галерее скриншоты не работают: выключаем
            // функцию, чтобы переключатель в настройках не показывал
            // включённое, чего на самом деле нет. Флаг запоминает, что
            // выключили не мы: когда доступ всё-таки дадут, функция
            // включится сама.
            sharedPrefs.edit()
                .putBoolean(PREF_RECENT_SCREENSHOTS, false)
                .putBoolean(PREF_SCREENSHOT_PERMISSION_BLOCKED, true)
                .apply()
            screenshotSwitch?.isChecked = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                Toast.makeText(this, R.string.screenshot_permission_selected_only, Toast.LENGTH_LONG)
                    .show()
            } else {
                Toast.makeText(this, R.string.screenshot_permission_denied, Toast.LENGTH_SHORT)
                    .show()
            }
        }
    }

    /** Выбор файла своего звука: копия кладётся в приватную папку. */
    private val soundFileLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) importCustomSoundFile(uri)
    }

    /** Выгрузка выученного в файл, который выбирает пользователь. */
    internal val exportModelLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) exportUserModel(uri)
    }

    /** Загрузка выученного из файла, который выбирает пользователь. */
    internal val importModelLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) importUserModel(uri)
    }

    /** Выгрузка сниппетов в файл JSON, который выбирает пользователь. */
    private val exportSnippetsLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val json = SnippetFiles.toJson(SnippetStore.list(this))
            contentResolver.openOutputStream(uri)?.use { output ->
                output.write(json.toByteArray(Charsets.UTF_8))
            }
            Toast.makeText(this, R.string.snippets_export_done, Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Diag.e("SNIPPET", "export failed", t)
            Toast.makeText(this, R.string.snippets_export_failed, Toast.LENGTH_SHORT).show()
        }
    }

    /** Загрузка сниппетов из файла JSON, который выбирает пользователь. */
    private val importSnippetsLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val text = contentResolver.openInputStream(uri)
                ?.bufferedReader()
                ?.use { it.readText() }
            if (text == null) {
                Toast.makeText(this, R.string.snippets_import_failed, Toast.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            val parsed = SnippetFiles.parse(text)
            if (parsed.isEmpty()) {
                Toast.makeText(this, R.string.snippets_import_failed, Toast.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            val added = SnippetStore.importAll(this, parsed)
            snippetsTab?.refresh()
            Toast.makeText(
                this,
                getString(R.string.snippets_import_done, added),
                Toast.LENGTH_SHORT
            ).show()
        } catch (t: Throwable) {
            Diag.e("SNIPPET", "import failed", t)
            Toast.makeText(this, R.string.snippets_import_failed, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Выбор картинки обоев: системный выборщик фотографий.
     *
     * Приложение забирает картинку один раз и кладёт копию в приватную
     * папку: дальше ни приложение, ни клавиатура в галерею не ходят.
     */
    private val wallpaperPickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            if (pendingThemePhoto && themesTab != null) themesTab?.onPhotoPicked(uri)
            else wallpapersTab?.onImagePicked(uri)
        }
        pendingThemePhoto = false
    }

    private val themeExportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val theme = pendingThemeExport
        pendingThemeExport = null
        if (uri == null || theme == null) return@registerForActivityResult
        try {
            contentResolver.openOutputStream(uri)?.use { output ->
                output.write(ThemeJson.toJson(theme).toByteArray(Charsets.UTF_8))
            }
            Toast.makeText(this, "Тема экспортирована", Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Diag.e("THEME", "export failed", t)
            Toast.makeText(this, "Не удалось экспортировать тему", Toast.LENGTH_SHORT).show()
        }
    }

    private val themeImportLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val text = contentResolver.openInputStream(uri)
                ?.bufferedReader()
                ?.use { it.readText() }
            val parsed = text?.let { ThemeJson.parse(it) }
            if (parsed == null) {
                Toast.makeText(this, "Не удалось прочитать тему", Toast.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            val stored = ThemeStore.saveUserTheme(
                this,
                parsed.copy(
                    id = "user_${System.currentTimeMillis()}",
                    category = ThemeDefaults.USER_CATEGORY,
                    isCustom = true
                )
            )
            themesTab?.refreshAfterImport()
            Toast.makeText(this, "Импортирована тема: ${stored.name}", Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Diag.e("THEME", "import failed", t)
            Toast.makeText(this, "Не удалось импортировать тему", Toast.LENGTH_SHORT).show()
        }
    }

    private var bundle: LayoutBundle? = null
    private var editorActive = false
    private var settingsActive = false
    private var settingsSection: String? = null
    private var themesActive = false
    private var wallpapersActive = false
    private var voiceActive = false
    private var translationActive = false
    private var soundsActive = false
    private var snippetsActive = false
    private var micPermissionRequested = false

    /** Переключатель «Показывать свежие скриншоты»: включается только с разрешением. */
    internal var screenshotSwitch: MaterialSwitch? = null
    internal var currentLayoutId = KeyboardLayoutIds.RU
    private var selectedKeyId: String? = null
    private var selectedRowIndex = -1

    private lateinit var translationDownloader: TranslationModelDownloader
    private val translationRows = mutableMapOf<String, TranslationRowView>()

    /** Проигрыватель для экрана «Звуки»: свой экземпляр на время экрана. */
    private var soundsPlayer: KeySounds? = null

    /** Строки наборов звуков: галочка и кнопка прослушивания. */
    private val soundSetRows = mutableMapOf<String, SoundSetRowView>()

    /** Строка набора звуков на экране «Звуки». */
    private class SoundSetRowView(
        val root: View,
        val check: ImageView,
        val subtitle: TextView
    )

    private val undoStack = ArrayDeque<LayoutBundle>()
    private val redoStack = ArrayDeque<LayoutBundle>()

    private lateinit var previewScroll: ScrollView
    private lateinit var previewContainer: LinearLayout
    private lateinit var chipsContainer: LinearLayout
    private lateinit var overlayHost: ViewGroup
    private var themesTab: ThemesTab? = null
    private var wallpapersTab: WallpapersTab? = null
    private var snippetsTab: SnippetsTab? = null

    private var keySheetDialog: BottomSheetDialog? = null
    private var rowSheetDialog: BottomSheetDialog? = null

    private val keyWrappers = mutableMapOf<String, FrameLayout>()
    private val keyButtons = mutableMapOf<String, Button>()
    private val rowViews = mutableListOf<RowViewEntry>()

    private val dragHandler = Handler(Looper.getMainLooper())
    private var dragActive = false
    private var dragKeyId: String? = null
    private var dragKey: Key? = null
    private var dragFromRow = -1
    private var dragFromIndex = -1
    private var dragSourceWrapper: FrameLayout? = null
    private var dragSourceButton: Button? = null
    private var dragSourceAlpha = 1f
    private var dragSourceBackground: Drawable? = null
    private var dragOverlay: Button? = null
    private var dragIndicator: View? = null
    private var dragLastRawX = 0f
    private var dragLastRawY = 0f
    private var dragTouchOffsetX = 0f
    private var dragTouchOffsetY = 0f
    private var dragTarget: DropTarget? = null
    private var highlightedRow: RowViewEntry? = null
    private var autoScrollSpeed = 0
    private var autoScrollRunnable: Runnable? = null
    private var lastMove: MoveRecord? = null
    private var moveSnackbar: Snackbar? = null

    private data class RowViewEntry(
        val rowIndex: Int,
        val rowLine: LinearLayout,
        val keysRow: LinearLayout,
        val keyIds: List<String>
    )

    private data class DropTarget(val rowIndex: Int, val insertIndex: Int)

    /** Строка языка на экране «Языки перевода». */
    private class TranslationRowView(
        val root: View,
        val status: TextView,
        val progress: ProgressBar,
        val action: Button
    )

    private data class MoveRecord(
        val keyId: String,
        val fromRow: Int,
        val fromIndex: Int,
        val toRow: Int,
        val toIndex: Int
    )

    private val shapeNames = listOf(
        "Скругленная",
        "Квадратная",
        "Круглая",
        "Надгробие"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        // Тема приложения читается до создания окон: иначе первый кадр
        // мигнёт светлым, а затем перерисуется в выбранную тему.
        applyStoredAppTheme()
        super.onCreate(savedInstanceState)
        sharedPrefs = Prefs.of(this)
        layoutRepository = KeyboardLayoutRepository(this)
        translationDownloader = TranslationModelDownloader(this)
        if (savedInstanceState?.getBoolean(STATE_EDITOR_ACTIVE, false) == true) {
            currentLayoutId = savedInstanceState.getString(STATE_LAYOUT_ID) ?: KeyboardLayoutIds.RU
            selectedKeyId = savedInstanceState.getString(STATE_SELECTED_KEY)
            showEditorScreen()
        } else if (savedInstanceState?.getBoolean(STATE_SETTINGS_ACTIVE, false) == true) {
            val section = savedInstanceState.getString(STATE_SETTINGS_SECTION)
            if (section == null) showSettingsHub() else showSettingsSection(section)
        } else if (savedInstanceState?.getBoolean(STATE_THEMES_ACTIVE, false) == true) {
            showThemesScreen()
        } else if (savedInstanceState?.getBoolean(STATE_WALLPAPERS_ACTIVE, false) == true) {
            showWallpapersScreen()
        } else if (savedInstanceState?.getBoolean(STATE_TRANSLATION_ACTIVE, false) == true ||
            isTranslationLanguagesRequest(intent)
        ) {
            showTranslationScreen()
        } else if (savedInstanceState?.getBoolean(STATE_SOUNDS_ACTIVE, false) == true) {
            showSoundsScreen()
        } else if (savedInstanceState?.getBoolean(STATE_SNIPPETS_ACTIVE, false) == true) {
            showSnippetsScreen()
        } else if (savedInstanceState?.getBoolean(STATE_VOICE_ACTIVE, false) == true ||
            isMicPermissionRequest(intent)
        ) {
            showMicPermissionScreen()
        } else if (isReplySettingsRequest(intent)) {
            showMainScreen()
            showReplyKeyDialog()
        } else {
            showMainScreen()
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (isTranslationLanguagesRequest(intent)) {
            showTranslationScreen()
            return
        }
        if (isReplySettingsRequest(intent)) {
            showMainScreen()
            showReplyKeyDialog()
            return
        }
        if (isMicPermissionRequest(intent)) {
            showMicPermissionScreen()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_EDITOR_ACTIVE, editorActive)
        outState.putBoolean(STATE_SETTINGS_ACTIVE, settingsActive)
        outState.putString(STATE_SETTINGS_SECTION, settingsSection)
        outState.putBoolean(STATE_THEMES_ACTIVE, themesActive)
        outState.putBoolean(STATE_WALLPAPERS_ACTIVE, wallpapersActive)
        outState.putBoolean(STATE_VOICE_ACTIVE, voiceActive)
        outState.putBoolean(STATE_TRANSLATION_ACTIVE, translationActive)
        outState.putBoolean(STATE_SOUNDS_ACTIVE, soundsActive)
        outState.putBoolean(STATE_SNIPPETS_ACTIVE, snippetsActive)
        if (editorActive) {
            outState.putString(STATE_LAYOUT_ID, currentLayoutId)
            outState.putString(STATE_SELECTED_KEY, selectedKeyId)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        maybeRequestScreenshotPermission()
        if (voiceActive) {
            refreshMicPermissionState()
        }
        if (translationActive) {
            refreshTranslationRows()
        }
        if (settingsActive && settingsSection == SettingsSections.APP) {
            // Пользователь мог вернуться из системных настроек: строка
            // разрешения должна показать новые значения, а не старые.
            showSettingsSection(SettingsSections.APP)
        }
        if (wallpapersActive) {
            wallpapersTab?.refresh()
        }
        if (snippetsActive) {
            snippetsTab?.refresh()
        }
        if (!editorActive && !settingsActive && !themesActive && !wallpapersActive && !voiceActive &&
            !translationActive && !soundsActive && !snippetsActive
        ) {
            refreshMainSteps()
        }
    }

    override fun onDestroy() {
        cleanupDrag()
        dismissSheets()
        soundsPlayer?.release()
        soundsPlayer = null
        super.onDestroy()
    }

    internal fun showMainScreen() {
        cleanupDrag()
        editorActive = false
        settingsActive = false
        settingsSection = null
        themesActive = false
        wallpapersActive = false
        voiceActive = false
        translationActive = false
        soundsActive = false
        snippetsActive = false
        themesTab = null
        snippetsTab = null
        wallpapersTab = null
        dismissSheets()
        soundsPlayer?.release()
        soundsPlayer = null
        screenshotSwitch = null
        selectedKeyId = null
        selectedRowIndex = -1
        WindowCompat.setDecorFitsSystemWindows(window, false)
        applyMainSystemBars()
        setContentView(R.layout.activity_main)
        applyMainInsets()

        bindMainHeader()
        bindMainPreview()
        bindMainSteps()
        bindMainTiles()
        bindMainFooter()
        refreshMainSteps()
    }

    /** Экран со списком всех разделов настроек. */
    internal fun showSettingsHub() {
        cleanupDrag()
        editorActive = false
        settingsActive = true
        settingsSection = null
        themesActive = false
        wallpapersActive = false
        voiceActive = false
        translationActive = false
        soundsActive = false
        snippetsActive = false
        themesTab = null
        snippetsTab = null
        wallpapersTab = null
        screenshotSwitch = null
        dismissSheets()
        selectedKeyId = null
        selectedRowIndex = -1
        SettingsScreens(this).showHub()
    }

    /** Настройки самого приложения: тема, язык, разрешения, «О приложении». */
    internal fun showAppSettings() {
        showSettingsSection(SettingsSections.APP)
    }

    /** Экран одного раздела настроек. */
    internal fun showSettingsSection(section: String) {
        if (!SettingsSections.isValid(section)) {
            showSettingsHub()
            return
        }
        cleanupDrag()
        editorActive = false
        settingsActive = true
        settingsSection = section
        themesActive = false
        wallpapersActive = false
        voiceActive = false
        translationActive = false
        soundsActive = false
        snippetsActive = false
        themesTab = null
        snippetsTab = null
        wallpapersTab = null
        screenshotSwitch = null
        dismissSheets()
        selectedKeyId = null
        selectedRowIndex = -1
        SettingsScreens(this).showSection(section)
    }

    /**
     * Экран запроса разрешения на микрофон.
     *
     * С клавиатуры сюда попадают по нажатию кнопки микрофона: диалог разрешения
     * из сервиса показать нельзя, поэтому запрос делает activity.
     */
    private fun showMicPermissionScreen() {
        cleanupDrag()
        editorActive = false
        themesActive = false
        wallpapersActive = false
        voiceActive = true
        soundsActive = false
        snippetsActive = false
        themesTab = null
        snippetsTab = null
        dismissSheets()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !isNightTheme()
        controller.isAppearanceLightNavigationBars = !isNightTheme()

        setContentView(R.layout.activity_mic_permission)

        findViewById<ImageButton>(R.id.mic_back).setOnClickListener {
            showMainScreen()
        }
        findViewById<Button>(R.id.mic_grant).setOnClickListener {
            requestMicPermission()
        }
        findViewById<TextView>(R.id.mic_settings_link).setOnClickListener {
            openAppSettings()
        }

        applyMicInsets()
        refreshMicPermissionState()
    }

    private fun applyMicInsets() {
        val root = findViewById<View>(R.id.mic_root)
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

    private fun requestMicPermission() {
        if (isMicPermissionGranted()) {
            refreshMicPermissionState()
            return
        }
        micPermissionRequested = true
        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    /** Состояние экрана: выдано ли разрешение и куда вести пользователя дальше. */
    private fun refreshMicPermissionState() {
        if (!voiceActive) return
        val granted = isMicPermissionGranted()
        val status = findViewById<TextView>(R.id.mic_status) ?: return
        val button = findViewById<Button>(R.id.mic_grant)
        val link = findViewById<TextView>(R.id.mic_settings_link)
        if (granted) {
            status.text = getString(R.string.mic_permission_granted)
            status.setTextColor(ContextCompat.getColor(this, R.color.app_success))
            button.isEnabled = false
            button.alpha = 0.6f
            link.visibility = View.GONE
            return
        }
        status.text = getString(R.string.mic_permission_needed)
        status.setTextColor(ContextCompat.getColor(this, R.color.app_text_secondary))
        button.isEnabled = true
        button.alpha = 1f
        // Если разрешение запретили навсегда, диалог больше не покажется:
        // предлагаем настройки приложения.
        val permanentlyDenied = micPermissionRequested &&
            !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
        link.visibility = if (permanentlyDenied) View.VISIBLE else View.GONE
    }

    private fun isMicPermissionGranted(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun isMicPermissionRequest(intent: Intent?): Boolean {
        if (intent == null) return false
        if (intent.action == VoiceInput.ACTION_REQUEST_PERMISSION) return true
        return intent.getBooleanExtra(VoiceInput.EXTRA_REQUEST_PERMISSION, false)
    }

    private fun openAppSettings() {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (t: Throwable) {
            Diag.e("KB", "open app settings failed", t)
        }
    }

    /**
     * Тема приложения: системная, светлая или тёмная.
     *
     * Клавиатура живёт в своей теме и этой настройкой не управляется — здесь
     * только окна приложения.
     */
    internal fun appThemeMode(): String =
        AppThemeModes.normalize(sharedPrefs.getString(PREF_APP_THEME, AppThemeModes.SYSTEM))

    internal fun setAppThemeMode(value: String) {
        val mode = AppThemeModes.normalize(value)
        if (mode == appThemeMode()) return
        sharedPrefs.edit().putString(PREF_APP_THEME, mode).apply()
        AppCompatDelegate.setDefaultNightMode(nightModeFor(mode))
    }

    private fun applyStoredAppTheme() {
        val mode = AppThemeModes.normalize(
            Prefs.of(this).getString(PREF_APP_THEME, AppThemeModes.SYSTEM)
        )
        AppCompatDelegate.setDefaultNightMode(nightModeFor(mode))
    }

    private fun nightModeFor(mode: String): Int = when (mode) {
        AppThemeModes.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
        AppThemeModes.DARK -> AppCompatDelegate.MODE_NIGHT_YES
        else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    }

    /** Разрешение на микрофон сейчас выдано. */
    internal fun isMicPermissionAllowed(): Boolean = isMicPermissionGranted()

    /** Запросить микрофон прямо из настроек приложения. */
    internal fun requestMicPermissionFromSettings() {
        requestMicPermission()
    }

    /** Разрешение на чтение галереи сейчас выдано. */
    internal fun isGalleryPermissionAllowed(): Boolean = hasMediaReadPermission(this)

    /** Запросить доступ к галерее прямо из настроек приложения. */
    internal fun requestGalleryPermissionFromSettings() {
        if (hasMediaReadPermission(this)) return
        try {
            mediaPermissionLauncher.launch(mediaReadPermission())
            sharedPrefs.edit().putBoolean(PREF_SCREENSHOT_PERMISSION_ASKED, true).apply()
        } catch (t: Throwable) {
            Diag.e("KB", "gallery permission request failed", t)
        }
    }

    /** Открыть системные настройки приложения (если диалог разрешения больше не показывается). */
    internal fun openSystemAppSettings() {
        openAppSettings()
    }

    internal fun applyMainSystemBars() {
        val background = ContextCompat.getColor(this, R.color.app_background)
        window.statusBarColor = background
        window.navigationBarColor = background
        window.setBackgroundDrawable(ColorDrawable(background))
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !isNightTheme()
        controller.isAppearanceLightNavigationBars = !isNightTheme()
    }

    private fun applyMainInsets() {
        val root = findViewById<View>(R.id.main_root)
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

    private fun bindMainHeader() {
        val theme = ThemeStore.current(this)
        findViewById<TextView>(R.id.main_subtitle).text = getString(
            R.string.main_theme_and_layout,
            theme.name,
            layoutDisplayName(currentLayoutId)
        )
    }

    private fun bindMainPreview() {
        val container = findViewById<LinearLayout>(R.id.main_preview)
        val theme = ThemeStore.current(this)
        KeyboardPreview(this).render(container, theme)
        applyWallpaperToPreview(container)
        findViewById<View>(R.id.main_preview_card).setOnClickListener {
            showThemesScreen()
        }
    }

    /**
     * Превью на главном экране показывает и обои: картинка ложится под
     * клавиши, а сами клавиши становятся прозрачными.
     *
     * Картинка готовится в фоне, превью обновляется, когда она готова.
     */
    private fun applyWallpaperToPreview(container: LinearLayout) {
        val settings = try {
            WallpaperStore.current(this)
        } catch (t: Throwable) {
            Diag.e("WALLPAPER", "cannot read wallpaper settings", t)
            null
        } ?: return
        WallpaperLoader.prepareAsync(this, settings) { bitmap ->
            if (bitmap == null) return@prepareAsync
            container.post {
                val width = container.width
                val height = container.height
                if (width <= 0 || height <= 0) return@post
                val theme = ThemeStore.current(this)
                val behind = WallpaperCache.averageColor(bitmap)
                val opacity = 100 - settings.safeKeyTransparency()
                KeyboardPreview(this).render(
                    container,
                    theme,
                    android.graphics.drawable.ColorDrawable(Color.TRANSPARENT),
                    opacity,
                    behind
                )
                val cropped = WallpaperCache.cropped(bitmap, settings, width, height)
                container.background = android.graphics.drawable.BitmapDrawable(resources, cropped).apply {
                    gravity = Gravity.FILL
                }
            }
        }
    }

    private fun bindMainSteps() {
        findViewById<View>(R.id.main_step_enable).setOnClickListener {
            val intent = Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        }

        findViewById<View>(R.id.main_step_select).setOnClickListener {
            try {
                val imm = getSystemService(InputMethodManager::class.java)
                imm?.showInputMethodPicker()
            } catch (t: Throwable) {
                Diag.e("KB", "showInputMethodPicker failed", t)
            }
        }

        val testInput = findViewById<EditText>(R.id.main_test_input)
        findViewById<View>(R.id.main_step_test).setOnClickListener {
            testInput.visibility =
                if (testInput.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            if (testInput.visibility == View.VISIBLE) {
                testInput.requestFocus()
            }
        }
        testInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                refreshMainSteps()
            }
        })
        testInput.setOnFocusChangeListener { _, _ -> refreshMainSteps() }
    }

    private fun bindMainTiles() {
        findViewById<View>(R.id.main_settings_button).setOnClickListener {
            showAppSettings()
        }
        findViewById<View>(R.id.main_keyboard_settings).setOnClickListener {
            showSettingsHub()
        }
    }

    /** Строка входа на экран «Звуки»: набор и громкость видны в подсказке. */
    /**
     * Диалог с API-ключом, адресом сервиса и моделью.
     *
     * Своего ключа у приложения нет, поэтому вводит его пользователь: он же
     * решает, на какой сервис уходит текст.
     */
    internal fun showReplyKeyDialog(onFinished: (() -> Unit)? = null) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), 0)
        }
        val key = ReplySettings.apiKey(this)
        val unreadable = ReplySettings.keyUnreadable(this)
        val keyInput = createReplyInput(
            key,
            getString(R.string.reply_key_hint),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            secret = true
        )
        val endpointInput = createReplyInput(
            ReplySettings.endpoint(this),
            getString(R.string.reply_endpoint_hint),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        )
        val modelInput = createReplyInput(
            ReplySettings.model(this),
            getString(R.string.reply_model_hint),
            InputType.TYPE_CLASS_TEXT
        )
        box.addView(keyInput)
        box.addView(endpointInput)
        box.addView(modelInput)
        mainDialogBuilder()
            .setTitle(R.string.reply_settings_title)
            .setMessage(
                if (unreadable) R.string.reply_key_lost_hint
                else R.string.reply_settings_hint
            )
            .setView(box)
            .setPositiveButton(R.string.reply_save) { _, _ ->
                val saved = ReplySettings.save(
                    this,
                    keyInput.text.toString(),
                    endpointInput.text.toString(),
                    modelInput.text.toString()
                )
                Toast.makeText(
                    this,
                    if (saved) R.string.reply_settings_saved
                    else R.string.reply_key_save_failed,
                    Toast.LENGTH_SHORT
                ).show()
                onFinished?.invoke()
            }
            .setNeutralButton(R.string.reply_delete_key) { _, _ ->
                ReplySettings.clear(this)
                Toast.makeText(this, R.string.reply_settings_deleted, Toast.LENGTH_SHORT).show()
                onFinished?.invoke()
            }
            .setNegativeButton(R.string.main_cancel, null)
            .show()
    }

    /** Поле ввода в диалоге настроек ответа. */
    private fun createReplyInput(
        value: String,
        hint: String,
        inputType: Int,
        secret: Boolean = false
    ): EditText = EditText(this).apply {
        setText(value)
        this.hint = hint
        // Сначала однострочный режим: setSingleLine меняет transformation
        // method, а inputType с паролем должен выставиться уже после него.
        setSingleLine()
        this.inputType = inputType
        if (secret) {
            // Ключ — не обычный текст: не подсказываем его и не сохраняем
            // состояние поля (оно попало бы в снимок Activity).
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            }
            setSaveEnabled(false)
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }

    /** Сколько места занимает выученное: «1,2 МБ». */
    internal fun learnedModelSize(): String {
        val bytes = UserModelStore.totalSize(this)
        if (bytes <= 0L) return getString(R.string.main_learned_size_empty)
        val megabytes = bytes / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f МБ", megabytes).replace('.', ',')
    }

    /** Выгружает выученное в файл, выбранный пользователем. */
    private fun exportUserModel(uri: Uri) {
        try {
            val stream = contentResolver.openOutputStream(uri)
                ?: throw IllegalStateException("не удалось открыть файл на запись")
            stream.use { output -> UserModelStore.export(this, output) }
            Toast.makeText(this, R.string.main_learned_export_done, Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Diag.e("KB", "export user model failed", t)
            Toast.makeText(this, R.string.main_learned_export_failed, Toast.LENGTH_SHORT).show()
        }
    }

    /** Загружает выученное из файла, выбранного пользователем. */
    private fun importUserModel(uri: Uri) {
        try {
            val stream = contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("не удалось открыть файл на чтение")
            val ok = stream.use { input -> UserModelStore.import(this, input) }
            Toast.makeText(
                this,
                if (ok) R.string.main_learned_import_done else R.string.main_learned_import_failed,
                Toast.LENGTH_SHORT
            ).show()
        } catch (t: Throwable) {
            Diag.e("KB", "import user model failed", t)
            Toast.makeText(this, R.string.main_learned_import_failed, Toast.LENGTH_SHORT).show()
        }
    }

    /** Строка настройки со списком вариантов: текущее значение показано серой подписью. */
    /**
     * Переключатель «Показывать свежие скриншоты».
     *
     * Без разрешения на чтение галереи функция остаётся выключенной:
     * сначала объясняем, зачем доступ, потом запрашиваем его.
     */
    internal fun onRecentScreenshotsToggled(checked: Boolean) {
        if (!checked) {
            sharedPrefs.edit()
                .putBoolean(PREF_RECENT_SCREENSHOTS, false)
                .putBoolean(PREF_SCREENSHOT_PERMISSION_BLOCKED, false)
                .apply()
            return
        }
        if (hasMediaReadPermission(this)) {
            sharedPrefs.edit()
                .putBoolean(PREF_RECENT_SCREENSHOTS, true)
                .putBoolean(PREF_SCREENSHOT_PERMISSION_BLOCKED, false)
                .apply()
            return
        }
        // Разрешения нет: переключатель возвращается, показываем объяснение.
        screenshotSwitch?.isChecked = false
        sharedPrefs.edit()
            .putBoolean(PREF_RECENT_SCREENSHOTS, false)
            .putBoolean(PREF_SCREENSHOT_PERMISSION_BLOCKED, true)
            .apply()
        showScreenshotPermissionDialog()
    }

    /** Объяснение перед запросом доступа к галерее. */
    private fun showScreenshotPermissionDialog() {
        mainDialogBuilder()
            .setTitle(getString(R.string.screenshot_permission_title))
            .setMessage(getString(R.string.screenshot_permission_message))
            .setPositiveButton(getString(R.string.screenshot_permission_request)) { _, _ ->
                mediaPermissionLauncher.launch(mediaReadPermission())
            }
            .setNegativeButton(getString(R.string.main_cancel), null)
            .show()
    }

    /** Какое разрешение запрашивать: READ_MEDIA_IMAGES на Android 13+, хранилище ниже. */
    private fun mediaReadPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    /**
     * Свежие скриншоты включены по умолчанию, но без разрешения на галерею
     * не работают. Когда функция включена, а разрешения ещё нет, оно
     * запрашивается один раз при показе приложения — скриншоты начинают
     * появляться сами, без поиска переключателя в настройках.
     */
    private fun maybeRequestScreenshotPermission() {
        repairOldScreenshotState()
        val blocked = sharedPrefs.getBoolean(PREF_SCREENSHOT_PERMISSION_BLOCKED, false)
        if (hasMediaReadPermission(this)) {
            // Доступ дали уже после отказа: функция включается сама.
            if (blocked) {
                sharedPrefs.edit()
                    .putBoolean(PREF_RECENT_SCREENSHOTS, true)
                    .putBoolean(PREF_SCREENSHOT_PERMISSION_BLOCKED, false)
                    .apply()
            }
            return
        }
        // Пользователь сам выключил скриншоты — не навязываемся.
        if (!sharedPrefs.getBoolean(PREF_RECENT_SCREENSHOTS, true) && !blocked) return
        if (sharedPrefs.getBoolean(PREF_SCREENSHOT_PERMISSION_ASKED, false)) return
        try {
            mediaPermissionLauncher.launch(mediaReadPermission())
            // Отметка только после успешного запроса: если система не дала
            // показать диалог, спросим при следующем показе приложения.
            sharedPrefs.edit().putBoolean(PREF_SCREENSHOT_PERMISSION_ASKED, true).apply()
        } catch (t: Throwable) {
            Diag.e("KB", "screenshot permission request failed", t)
        }
    }

    /**
     * Старые сборки выключали скриншоты при отказе в доступе и оставляли
     * их выключенными даже после того, как доступ выдали в настройках.
     * Один раз исправляем это состояние: если доступ уже есть, а функция
     * выключена и её выключили не кнопкой пользователя — включаем.
     */
    private fun repairOldScreenshotState() {
        if (sharedPrefs.getBoolean(PREF_SCREENSHOT_STATE_REPAIRED, false)) return
        val needsRepair = hasMediaReadPermission(this) &&
            !sharedPrefs.getBoolean(PREF_RECENT_SCREENSHOTS, true) &&
            sharedPrefs.getBoolean(PREF_SCREENSHOT_PERMISSION_ASKED, false) &&
            !sharedPrefs.getBoolean(PREF_SCREENSHOT_PERMISSION_BLOCKED, false)
        val editor = sharedPrefs.edit().putBoolean(PREF_SCREENSHOT_STATE_REPAIRED, true)
        if (needsRepair) editor.putBoolean(PREF_RECENT_SCREENSHOTS, true)
        editor.apply()
    }

    private fun bindMainFooter() {
        findViewById<TextView>(R.id.main_version).text =
            getString(R.string.main_version, appVersionName())
        // Отладочная панель конвейера подсказок: по долгому нажатию на версию.
        findViewById<TextView>(R.id.main_version).setOnLongClickListener {
            try {
                SuggestionDebugPanel.show(this)
            } catch (t: Throwable) {
                Diag.e("KB", "отладочная панель не открылась", t)
            }
            true
        }
    }

    /** Очистка выученного: словарь пользователя и n-граммы из файлов модели. */
    internal fun confirmClearLearnedWords() {
        mainDialogBuilder()
            .setTitle(getString(R.string.main_clear_learned_title))
            .setMessage(getString(R.string.main_clear_learned_message))
            .setPositiveButton(getString(R.string.main_clear_learned_confirm)) { _, _ ->
                SuggestionEngine.clearLearnedData(this, sharedPrefs)
                Toast.makeText(this, R.string.main_clear_learned_done, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(getString(R.string.main_cancel), null)
            .show()
    }

    internal fun appVersionName(): String = try {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0"
    } catch (t: Throwable) {
        "1.0"
    }

    internal fun confirmResetAllSettings() {
        mainDialogBuilder()
            .setTitle(getString(R.string.main_reset_title))
            .setMessage(getString(R.string.main_reset_message))
            .setPositiveButton(getString(R.string.main_reset_confirm)) { _, _ ->
                // Полный сброс "как после установки": чистим все настройки,
                // пользовательские данные приложения и кеши, затем
                // перезапускаем приложение в чистом состоянии.
                try {
                    WallpaperCache.clear()
                } catch (_: Throwable) {}
                try {
                    com.example.emptykeyboard.ThemeBackgroundCache.clear()
                } catch (_: Throwable) {}

                // SharedPreferences (все файлы, включая служебные).
                runCatching {
                    val prefsDir = java.io.File(applicationInfo.dataDir, "shared_prefs")
                    prefsDir.listFiles()?.forEach { file ->
                        runCatching {
                            val name = file.name.removeSuffix(".xml")
                            getSharedPreferences(name, MODE_PRIVATE).edit().clear().commit()
                        }
                        runCatching { file.delete() }
                    }
                }

                // Внутренние данные/кеши приложения.
                fun wipeDir(dir: java.io.File?) {
                    dir?.listFiles()?.forEach { child -> runCatching { child.deleteRecursively() } }
                }
                wipeDir(filesDir)
                wipeDir(cacheDir)
                wipeDir(codeCacheDir)
                wipeDir(externalCacheDir)
                wipeDir(java.io.File(applicationInfo.dataDir, "databases"))
                wipeDir(java.io.File(applicationInfo.dataDir, "no_backup"))
                // На случай нестандартных директорий.
                runCatching {
                    java.io.File(applicationInfo.dataDir).listFiles()?.forEach { child ->
                        if (child.name != "lib") runCatching { child.deleteRecursively() }
                    }
                }

                Toast.makeText(this, "Настройки сброшены. Перезапуск…", Toast.LENGTH_SHORT).show()
                val intent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                }
                startActivity(intent)
                finishAffinity()
            }
            .setNegativeButton(getString(R.string.main_cancel), null)
            .show()
    }

    private fun mainContext(): ContextThemeWrapper =
        ContextThemeWrapper(this, R.style.Theme_EmptyKeyboard_Dialog_Main)

    internal fun mainDialogBuilder(): AlertDialog.Builder =
        AlertDialog.Builder(mainContext())

    private fun refreshMainSteps() {
        val testInput = findViewById<EditText>(R.id.main_test_input)
        val enabled = isKeyboardEnabled()
        val selected = isKeyboardSelected()
        val tested = testInput.text.isNotBlank()

        setStepState(R.id.main_step_enable_number, R.id.main_step_enable_check, enabled)
        setStepState(R.id.main_step_select_number, R.id.main_step_select_check, selected)
        setStepState(R.id.main_step_test_number, R.id.main_step_test_check, tested)

        val allDone = enabled && selected && tested
        val typing = testInput.hasFocus()
        findViewById<View>(R.id.main_steps).visibility =
            if (allDone && !typing) View.GONE else View.VISIBLE
        findViewById<View>(R.id.main_start_done).visibility =
            if (allDone) View.VISIBLE else View.GONE
    }

    private fun setStepState(numberId: Int, checkId: Int, done: Boolean) {
        findViewById<View>(numberId).visibility = if (done) View.GONE else View.VISIBLE
        findViewById<View>(checkId).visibility = if (done) View.VISIBLE else View.GONE
    }

    private fun isKeyboardEnabled(): Boolean {
        return try {
            val imm = getSystemService(InputMethodManager::class.java) ?: return false
            val target = android.content.ComponentName(this, EmptyKeyboardService::class.java)
            imm.enabledInputMethodList.any { it.id == target.flattenToShortString() }
        } catch (t: Throwable) {
            Diag.e("KB", "enabledInputMethodList failed", t)
            false
        }
    }

    private fun isKeyboardSelected(): Boolean {
        return try {
            val current = Settings.Secure.getString(
                contentResolver,
                Settings.Secure.DEFAULT_INPUT_METHOD
            )
            if (current.isNullOrEmpty()) return false
            val target = android.content.ComponentName(this, EmptyKeyboardService::class.java)
            android.content.ComponentName.unflattenFromString(current) == target
        } catch (t: Throwable) {
            Diag.e("KB", "DEFAULT_INPUT_METHOD failed", t)
            false
        }
    }

    internal fun showThemesScreen() {
        cleanupDrag()
        editorActive = false
        settingsActive = false
        settingsSection = null
        themesActive = true
        voiceActive = false
        translationActive = false
        soundsActive = false
        snippetsActive = false
        dismissSheets()
        selectedKeyId = null
        selectedRowIndex = -1
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !isNightTheme()
        controller.isAppearanceLightNavigationBars = !isNightTheme()

        setContentView(R.layout.activity_themes_tab)

        findViewById<ImageButton>(R.id.themes_back).setOnClickListener {
            showSettingsSection(SettingsSections.APPEARANCE)
        }

        applyThemesInsets()

        themesTab = ThemesTab(
            activity = this,
            root = findViewById(R.id.themes_root),
            onPickPhoto = {
                pendingThemePhoto = true
                wallpaperPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onOpenWallpapers = { showWallpapersScreen() },
            onImportTheme = {
                themeImportLauncher.launch(
                    arrayOf("application/json", "text/plain", "application/octet-stream")
                )
            },
            onExportTheme = { theme ->
                pendingThemeExport = theme
                themeExportLauncher.launch(ThemeFiles.fileName(theme.id))
            }
        ).also { it.attach() }
    }

    private fun applyThemesInsets() {
        val root = findViewById<View>(R.id.themes_root)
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

    /**
     * Экран «Обои».
     *
     * Здесь берётся картинка из галереи и настраивается: масштаб, сдвиг,
     * затемнение, размытие и прозрачность клавиш. Копия картинки кладётся
     * в приватную папку приложения, и клавиатура читает её оттуда же.
     */
    internal fun showWallpapersScreen() {
        cleanupDrag()
        editorActive = false
        themesActive = false
        settingsActive = false
        settingsSection = null
        wallpapersActive = true
        voiceActive = false
        translationActive = false
        soundsActive = false
        snippetsActive = false
        themesTab = null
        snippetsTab = null
        wallpapersTab = null
        dismissSheets()
        selectedKeyId = null
        selectedRowIndex = -1
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !isNightTheme()
        controller.isAppearanceLightNavigationBars = !isNightTheme()

        setContentView(R.layout.activity_wallpapers_tab)

        findViewById<ImageButton>(R.id.wallpapers_back).setOnClickListener {
            showSettingsSection(SettingsSections.APPEARANCE)
        }

        applyWallpapersInsets()

        wallpapersTab = WallpapersTab(
            activity = this,
            root = findViewById(R.id.wallpapers_root),
            onPickImage = {
                wallpaperPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onGenerate = {
                startActivity(Intent(this, WallpaperGeneratorActivity::class.java))
            }
        ).also { it.attach() }
    }

    private fun applyWallpapersInsets() {
        val root = findViewById<View>(R.id.wallpapers_root)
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

    /**
     * Экран «Сниппеты».
     *
     * Здесь список коротких слов, которые раскрываются в текст: «;адрес» —
     * «ул. Ленина, 1». Список лежит в приватной папке приложения, выгрузка
     * и загрузка — в файл JSON, который выбирает пользователь.
     */
    internal fun showSnippetsScreen() {
        cleanupDrag()
        editorActive = false
        themesActive = false
        wallpapersActive = false
        voiceActive = false
        translationActive = false
        soundsActive = false
        settingsActive = false
        settingsSection = null
        snippetsActive = true
        themesTab = null
        wallpapersTab = null
        snippetsTab = null
        dismissSheets()
        selectedKeyId = null
        selectedRowIndex = -1
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !isNightTheme()
        controller.isAppearanceLightNavigationBars = !isNightTheme()

        setContentView(R.layout.activity_snippets_tab)

        findViewById<ImageButton>(R.id.snippets_back).setOnClickListener {
            showSettingsSection(SettingsSections.TOOLS)
        }

        applySnippetsInsets()

        snippetsTab = SnippetsTab(
            activity = this,
            root = findViewById(R.id.snippets_root),
            onImportSnippets = {
                importSnippetsLauncher.launch(
                    arrayOf("application/json", "text/plain", "application/octet-stream")
                )
            },
            onExportSnippets = {
                exportSnippetsLauncher.launch(SnippetFiles.FILE_NAME)
            }
        ).also { it.attach() }
    }

    private fun applySnippetsInsets() {
        val root = findViewById<View>(R.id.snippets_root)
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

    /**
     * Экран «Языки перевода».
     *
     * Здесь качаются языковые модели: с этого экрана есть сеть, у самой
     * клавиатуры её нет. После скачивания перевод работает офлайн.
     */
    internal fun showTranslationScreen() {
        cleanupDrag()
        editorActive = false
        themesActive = false
        wallpapersActive = false
        voiceActive = false
        settingsActive = false
        settingsSection = null
        translationActive = true
        soundsActive = false
        themesTab = null
        snippetsTab = null
        dismissSheets()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !isNightTheme()
        controller.isAppearanceLightNavigationBars = !isNightTheme()

        setContentView(R.layout.activity_translation_languages)

        findViewById<ImageButton>(R.id.translation_back).setOnClickListener {
            showSettingsSection(SettingsSections.TOOLS)
        }

        applyTranslationInsets()
        buildTranslationList()
    }

    private fun applyTranslationInsets() {
        val root = findViewById<View>(R.id.translation_root)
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

    /** Список языков: по строке на язык со статусом и кнопкой. */
    private fun buildTranslationList() {
        val container = findViewById<LinearLayout>(R.id.translation_list)
        container.removeAllViews()
        translationRows.clear()
        for (language in TranslationLanguages.ALL) {
            val row = createTranslationRow(language)
            container.addView(row.root)
            translationRows[language.code] = row
        }
        refreshTranslationRows()
    }

    private fun createTranslationRow(language: TranslationLanguage): TranslationRowView {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = translationRowBackground()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            )
        }
        texts.addView(TextView(this).apply {
            text = language.title
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.app_text_primary))
            textSize = 16f
        })
        val status = TextView(this).apply {
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.app_text_secondary))
            textSize = 13f
        }
        texts.addView(status)
        val action = Button(this).apply {
            text = getString(R.string.translation_download)
            isAllCaps = false
            textSize = 13f
            minWidth = 0
            minHeight = 0
            setPadding(dp(12), 0, dp(12), 0)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.app_on_accent))
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_accent_button)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(48)
            )
            setOnClickListener { onTranslationAction(language) }
        }
        line.addView(texts)
        line.addView(action)
        root.addView(line)
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            progressTintList = ContextCompat.getColorStateList(
                this@MainActivity,
                R.color.app_accent
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(4)
            ).apply {
                topMargin = dp(8)
            }
        }
        root.addView(progress)
        return TranslationRowView(root, status, progress, action)
    }

    private fun translationRowBackground(): Drawable = GradientDrawable().apply {
        setColor(ContextCompat.getColor(this@MainActivity, R.color.app_tile))
        cornerRadius = dp(16).toFloat()
        setStroke(dp(1), ContextCompat.getColor(this@MainActivity, R.color.app_card_stroke))
    }

    /** Скачивание или удаление языка: зависит от текущего состояния модели. */
    private fun onTranslationAction(language: TranslationLanguage) {
        if (!TranslationModels.hasOwnModel(language.code)) {
            // У английского отдельной модели нет: скачивать и удалять нечего.
            return
        }
        if (TranslationModels.isDownloaded(this, language.code)) {
            confirmDeleteLanguage(language)
        } else {
            startLanguageDownload(language)
        }
    }

    private fun startLanguageDownload(language: TranslationLanguage) {
        val row = translationRows[language.code] ?: return
        row.action.isEnabled = false
        row.progress.visibility = View.VISIBLE
        row.progress.progress = 0
        translationDownloader.download(language, object : TranslationModelDownloader.Listener {
            override fun onProgress(percent: Int, downloadedBytes: Long) {
                row.progress.progress = percent
                row.status.text = getString(R.string.translation_downloading, percent)
            }

            override fun onSuccess(language: TranslationLanguage) {
                row.action.isEnabled = true
                row.progress.visibility = View.GONE
                refreshTranslationRows()
                Toast.makeText(
                    this@MainActivity,
                    R.string.translation_download_done,
                    Toast.LENGTH_SHORT
                ).show()
            }

            override fun onFailure(language: TranslationLanguage, error: Exception) {
                row.action.isEnabled = true
                row.progress.visibility = View.GONE
                refreshTranslationRows()
                Toast.makeText(
                    this@MainActivity,
                    R.string.translation_download_failed,
                    Toast.LENGTH_SHORT
                ).show()
            }
        })
    }

    private fun confirmDeleteLanguage(language: TranslationLanguage) {
        mainDialogBuilder()
            .setTitle(language.title)
            .setMessage(getString(R.string.translation_delete_message, language.title))
            .setPositiveButton(getString(R.string.translation_delete)) { _, _ ->
                deleteLanguage(language)
            }
            .setNegativeButton(getString(R.string.main_cancel), null)
            .show()
    }

    private fun deleteLanguage(language: TranslationLanguage) {
        translationDownloader.delete(language, object : TranslationModelDownloader.DeleteListener {
            override fun onDeleted(language: TranslationLanguage) {
                refreshTranslationRows()
                Toast.makeText(
                    this@MainActivity,
                    R.string.translation_delete_done,
                    Toast.LENGTH_SHORT
                ).show()
            }

            override fun onDeleteFailure(language: TranslationLanguage, error: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    R.string.translation_delete_failed,
                    Toast.LENGTH_SHORT
                ).show()
            }
        })
    }

    /** Обновляет статусы языков: скачан, размер или примерный объём. */
    private fun refreshTranslationRows() {
        for (language in TranslationLanguages.ALL) {
            val row = translationRows[language.code] ?: continue
            if (!TranslationModels.hasOwnModel(language.code)) {
                // Английский входит в модель любого другого языка.
                row.status.text = getString(R.string.translation_english_builtin)
                row.action.visibility = View.GONE
                row.progress.visibility = View.GONE
                continue
            }
            val downloaded = TranslationModels.isDownloaded(this, language.code)
            row.status.text = if (downloaded) {
                getString(
                    R.string.translation_downloaded,
                    formatModelSize(TranslationModels.modelSizeBytes(this, language.code))
                )
            } else {
                getString(
                    R.string.translation_not_downloaded,
                    TranslationModels.APPROXIMATE_SIZE_MB
                )
            }
            row.action.visibility = View.VISIBLE
            row.action.text = getString(
                if (downloaded) R.string.translation_delete else R.string.translation_download
            )
        }
    }

    /** Размер модели для показа: «28,4 МБ». */
    private fun formatModelSize(bytes: Long): String {
        val megabytes = bytes / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f МБ", megabytes).replace('.', ',')
    }

    /** Запрос экрана языков: с клавиатуры сюда попадают по кнопке перевода. */
    private fun isTranslationLanguagesRequest(intent: Intent?): Boolean =
        intent?.action == TranslationLanguages.ACTION_OPEN_LANGUAGES

    /** Запрос настроек ответа: с клавиатуры сюда попадают по кнопке ответа. */
    private fun isReplySettingsRequest(intent: Intent?): Boolean =
        intent?.action == ReplySettings.ACTION_OPEN_SETTINGS

    /** Строка с переключателем для экрана звуков. */
    private fun addSwitchRow(
        container: LinearLayout,
        titleRes: Int,
        hintRes: Int,
        checked: Boolean,
        onChanged: (Boolean) -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(0, dp(4), 0, dp(4))
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            )
        }
        texts.addView(TextView(this).apply {
            text = getString(titleRes)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.app_text_primary))
            textSize = 15f
        })
        texts.addView(TextView(this).apply {
            text = getString(hintRes)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.app_text_secondary))
            textSize = 13f
        })
        row.addView(texts)
        val switch = MaterialSwitch(this).apply {
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            thumbTintList = ContextCompat.getColorStateList(
                this@MainActivity,
                R.color.switch_thumb_tint
            )
            trackTintList = ContextCompat.getColorStateList(
                this@MainActivity,
                R.color.switch_track_tint
            )
            contentDescription = getString(titleRes)
            isChecked = checked
        }
        switch.setOnCheckedChangeListener { _, value -> onChanged(value) }
        row.addView(switch)
        container.addView(row)
    }

    /**
     * Экран «Звуки».
     *
     * Главный выключатель здесь тот же «Звук клавиш», что и на главном экране.
     * Наборы синтезируются на устройстве, свой звук копируется в приватную папку.
     */
    internal fun showSoundsScreen() {
        cleanupDrag()
        editorActive = false
        themesActive = false
        wallpapersActive = false
        voiceActive = false
        translationActive = false
        settingsActive = false
        settingsSection = null
        soundsActive = true
        snippetsActive = false
        themesTab = null
        snippetsTab = null
        dismissSheets()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !isNightTheme()
        controller.isAppearanceLightNavigationBars = !isNightTheme()

        setContentView(R.layout.activity_key_sounds)

        findViewById<ImageButton>(R.id.sounds_back).setOnClickListener {
            showSettingsSection(SettingsSections.TYPING)
        }

        applySoundsInsets()
        buildSoundsScreen()
    }

    private fun applySoundsInsets() {
        val root = findViewById<View>(R.id.sounds_root)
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

    /** Сборка экрана «Звуки»: выключатель, громкость, наборы и свой звук. */
    private fun buildSoundsScreen() {
        soundsPlayer?.release()
        val player = KeySounds(this).also {
            it.updateFromPrefs(sharedPrefs)
            it.preload()
        }
        soundsPlayer = player

        val container = findViewById<LinearLayout>(R.id.sounds_rows)
        container.removeAllViews()
        soundSetRows.clear()

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = soundsCardBackground()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        // Главный выключатель — тот же «Звук клавиш», что на главном экране.
        addSwitchRow(
            controls,
            R.string.main_switch_sound,
            R.string.main_switch_sound_hint,
            sharedPrefs.getBoolean("sound", true)
        ) { checked ->
            sharedPrefs.edit().putBoolean("sound", checked).apply()
            player.updateFromPrefs(sharedPrefs)
        }

        controls.addView(createVolumeRow())

        addSwitchRow(
            controls,
            R.string.sounds_letters_only,
            R.string.sounds_letters_only_hint,
            sharedPrefs.getBoolean(KeySoundPrefs.LETTERS_ONLY, false)
        ) { checked ->
            sharedPrefs.edit().putBoolean(KeySoundPrefs.LETTERS_ONLY, checked).apply()
            player.updateFromPrefs(sharedPrefs)
        }
        container.addView(controls)

        addSoundsSectionLabel(container, getString(R.string.sounds_section_sets))

        for (set in KeySoundSets.ALL) {
            val row = createSoundSetRow(set)
            soundSetRows[set.id] = row
            container.addView(row.root)
        }

        val customRow = createCustomSoundRow()
        soundSetRows[KeySoundSets.CUSTOM_ID] = customRow
        container.addView(customRow.root)

        refreshSoundSetSelection()
        refreshCustomSoundRow()
    }

    /** Громкость: строка с текущим процентом и ползунком. */
    private fun createVolumeRow(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        line.addView(TextView(this).apply {
            text = getString(R.string.sounds_volume)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.app_text_primary))
            textSize = 15f
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            )
        })
        val value = TextView(this).apply {
            text = getString(
                R.string.sounds_volume_value,
                sharedPrefs.getInt(KeySoundPrefs.VOLUME, KeySoundPrefs.DEFAULT_VOLUME)
            )
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.app_text_secondary))
            textSize = 13f
        }
        line.addView(value)
        row.addView(line)
        val seek = SeekBar(this).apply {
            max = 100
            progress = sharedPrefs.getInt(KeySoundPrefs.VOLUME, KeySoundPrefs.DEFAULT_VOLUME)
            progressTintList = ContextCompat.getColorStateList(this@MainActivity, R.color.app_accent)
            thumbTintList = ContextCompat.getColorStateList(this@MainActivity, R.color.app_accent)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                value.text = getString(R.string.sounds_volume_value, progress)
                if (fromUser) {
                    sharedPrefs.edit().putInt(KeySoundPrefs.VOLUME, progress).apply()
                    soundsPlayer?.updateFromPrefs(sharedPrefs)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        row.addView(seek)
        return row
    }

    /** Строка набора: галочка выбора, название и кнопка прослушивания. */
    private fun createSoundSetRow(set: KeySoundSet): SoundSetRowView {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = soundsRowBackground(selected = false)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }
        val check = ImageView(this).apply {
            setImageResource(R.drawable.ic_check)
            imageTintList = ContextCompat.getColorStateList(this@MainActivity, R.color.app_accent)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                rightMargin = dp(8)
            }
            contentDescription = getString(R.string.sounds_select)
        }
        root.addView(check)
        root.addView(TextView(this).apply {
            text = set.title
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.app_text_primary))
            textSize = 16f
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            )
        })
        val play = ImageButton(this).apply {
            setImageResource(R.drawable.ic_play)
            imageTintList = ContextCompat.getColorStateList(
                this@MainActivity,
                R.color.app_on_accent
            )
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_accent_button)
            contentDescription = getString(R.string.sounds_play)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        }
        play.setOnClickListener { soundsPlayer?.playPreview(set.id) }
        root.addView(play)
        root.setOnClickListener { selectSoundSet(set.id) }
        return SoundSetRowView(root, check, subtitle = TextView(this))
    }

    /** Свой звук из файла: копия в приватную папку, играет для всех клавиш. */
    private fun createCustomSoundRow(): SoundSetRowView {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(12))
            background = soundsRowBackground(selected = false)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val check = ImageView(this).apply {
            setImageResource(R.drawable.ic_check)
            imageTintList = ContextCompat.getColorStateList(this@MainActivity, R.color.app_accent)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                rightMargin = dp(8)
            }
            contentDescription = getString(R.string.sounds_select)
        }
        line.addView(check)
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            )
        }
        texts.addView(TextView(this).apply {
            text = getString(R.string.sounds_custom_title)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.app_text_primary))
            textSize = 16f
        })
        val subtitle = TextView(this).apply {
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.app_text_secondary))
            textSize = 13f
        }
        texts.addView(subtitle)
        line.addView(texts)
        val play = ImageButton(this).apply {
            setImageResource(R.drawable.ic_play)
            imageTintList = ContextCompat.getColorStateList(
                this@MainActivity,
                R.color.app_on_accent
            )
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_accent_button)
            contentDescription = getString(R.string.sounds_play)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        }
        play.setOnClickListener {
            if (soundsPlayer?.hasCustomSound() == true) {
                soundsPlayer?.playPreview(KeySoundSets.CUSTOM_ID)
            } else {
                openSoundFilePicker()
            }
        }
        line.addView(play)
        root.addView(line)
        val pick = Button(this).apply {
            text = getString(R.string.sounds_custom_pick)
            isAllCaps = false
            textSize = 13f
            minWidth = 0
            minHeight = 0
            setPadding(dp(14), 0, dp(14), 0)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.app_on_accent))
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_accent_button)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(48)
            ).apply {
                topMargin = dp(10)
                gravity = Gravity.END
            }
        }
        pick.setOnClickListener { openSoundFilePicker() }
        root.addView(pick)
        root.setOnClickListener {
            if (soundsPlayer?.hasCustomSound() == true) {
                selectSoundSet(KeySoundSets.CUSTOM_ID)
            } else {
                openSoundFilePicker()
            }
        }
        return SoundSetRowView(root, check, subtitle)
    }

    private fun openSoundFilePicker() {
        try {
            soundFileLauncher.launch("audio/*")
        } catch (t: Throwable) {
            Diag.e("KB", "sound picker failed", t)
            Toast.makeText(this, R.string.sounds_custom_failed, Toast.LENGTH_SHORT).show()
        }
    }

    /** Копирование выбранного файла в приватную папку и выбор набора «Свой звук». */
    private fun importCustomSoundFile(uri: Uri) {
        if (!soundsActive) return
        val player = soundsPlayer ?: return
        player.importCustomSound(uri) { ok ->
            if (!soundsActive) return@importCustomSound
            if (ok) {
                sharedPrefs.edit()
                    .putString(KeySoundPrefs.SET, KeySoundSets.CUSTOM_ID)
                    .apply()
                player.updateFromPrefs(sharedPrefs)
                refreshSoundSetSelection()
                refreshCustomSoundRow()
                Toast.makeText(this, R.string.sounds_custom_imported, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, R.string.sounds_custom_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun selectSoundSet(id: String) {
        sharedPrefs.edit().putString(KeySoundPrefs.SET, id).apply()
        soundsPlayer?.updateFromPrefs(sharedPrefs)
        refreshSoundSetSelection()
        soundsPlayer?.playPreview(id)
    }

    /** Подсветка выбранного набора и статус своего звука. */
    private fun refreshSoundSetSelection() {
        val selected = KeySoundSets.normalize(sharedPrefs.getString(KeySoundPrefs.SET, null))
        for ((setId, row) in soundSetRows) {
            row.check.visibility = if (setId == selected) View.VISIBLE else View.GONE
            row.root.background = soundsRowBackground(setId == selected)
        }
    }

    private fun refreshCustomSoundRow() {
        val row = soundSetRows[KeySoundSets.CUSTOM_ID] ?: return
        val name = soundsPlayer?.customSoundName()
        row.subtitle.text = if (name != null) {
            getString(R.string.sounds_custom_file, name)
        } else {
            getString(R.string.sounds_custom_none)
        }
    }

    private fun soundsRowBackground(selected: Boolean): GradientDrawable =
        GradientDrawable().apply {
            setColor(ContextCompat.getColor(this@MainActivity, R.color.app_tile))
            cornerRadius = dp(16).toFloat()
            setStroke(
                dp(1),
                ContextCompat.getColor(
                    this@MainActivity,
                    if (selected) R.color.app_accent else R.color.app_card_stroke
                )
            )
        }

    private fun soundsCardBackground(): GradientDrawable =
        GradientDrawable().apply {
            setColor(ContextCompat.getColor(this@MainActivity, R.color.app_card))
            cornerRadius = dp(16).toFloat()
            setStroke(dp(1), ContextCompat.getColor(this@MainActivity, R.color.app_card_stroke))
        }

    private fun addSoundsSectionLabel(container: LinearLayout, text: String) {
        container.addView(TextView(this).apply {
            this.text = text
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.app_text_secondary))
            textSize = 13f
            letterSpacing = 0.08f
            setPadding(dp(4), dp(14), dp(4), dp(4))
        })
    }

    internal fun showEditorScreen() {
        settingsActive = false
        settingsSection = null
        editorActive = true
        themesActive = false
        wallpapersActive = false
        voiceActive = false
        translationActive = false
        soundsActive = false
        snippetsActive = false
        themesTab = null
        snippetsTab = null
        dismissSheets()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !isNightTheme()
        controller.isAppearanceLightNavigationBars = !isNightTheme()

        setContentView(R.layout.activity_layout_editor)

        bundle = layoutRepository.load()
        undoStack.clear()
        redoStack.clear()
        if (bundle?.layouts?.containsKey(currentLayoutId) != true) {
            currentLayoutId = KeyboardLayoutIds.RU
        }
        val currentBundle = bundle
        if (selectedKeyId != null && currentBundle != null) {
            val layout = currentBundle.layouts[currentLayoutId]
            val position = layout?.let { findKey(it, selectedKeyId!!) }
            if (position == null) {
                selectedKeyId = null
                selectedRowIndex = -1
            } else {
                selectedRowIndex = position.row
            }
        }

        previewScroll = findViewById(R.id.editor_scroll)
        previewContainer = findViewById(R.id.editor_preview)
        chipsContainer = findViewById(R.id.editor_chips)
        overlayHost = findViewById(android.R.id.content)

        findViewById<ImageButton>(R.id.editor_back).setOnClickListener {
            showSettingsSection(SettingsSections.APPEARANCE)
        }
        findViewById<ImageButton>(R.id.editor_undo).setOnClickListener { undo() }
        findViewById<ImageButton>(R.id.editor_redo).setOnClickListener { redo() }
        findViewById<ImageButton>(R.id.editor_menu).setOnClickListener {
            showEditorMenu(it)
        }

        findViewById<Button>(R.id.editor_add_key).setOnClickListener {
            showAddKeyDialog(selectedRowIndex)
        }
        findViewById<Button>(R.id.editor_add_row).setOnClickListener {
            addRow()
        }

        previewContainer.setOnClickListener {
            clearSelection()
        }

        applyEditorInsets()
        buildChips()
        rebuildPreview()
    }

    private fun applyEditorInsets() {
        val root = findViewById<View>(R.id.editor_root)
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

    private fun showEditorMenu(anchor: View) {
        // Меню строится на теме приложения: собственный overlay-контекст
        // оставлял белый фон и белый текст — пункты были не видны.
        val popup = PopupMenu(
            androidx.appcompat.view.ContextThemeWrapper(this, R.style.Theme_EmptyKeyboard_Popup),
            anchor
        )
        popup.menu.add(0, MENU_ROW_SETTINGS, 0, "Настроить ряд…")
        popup.menu.add(0, MENU_RESET, 1, "Сбросить к стандартной")
        val allowItem = popup.menu.add(0, MENU_ALLOW_LETTERS, 2, "Разрешить менять буквы")
        allowItem.isCheckable = true
        allowItem.isChecked = isAllowEditLetters()
        val animationsItem = popup.menu.add(0, MENU_ANIMATIONS, 3, "Анимации")
        animationsItem.isCheckable = true
        animationsItem.isChecked = isEditorAnimationsEnabled()
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_ROW_SETTINGS -> {
                    showRowPicker()
                    true
                }
                MENU_RESET -> {
                    confirmReset()
                    true
                }
                MENU_ALLOW_LETTERS -> {
                    toggleAllowEditLetters()
                    true
                }
                MENU_ANIMATIONS -> {
                    sharedPrefs.edit()
                        .putBoolean(PREFS_EDITOR_ANIMATIONS, !isEditorAnimationsEnabled())
                        .apply()
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun toggleAllowEditLetters() {
        if (isAllowEditLetters()) {
            sharedPrefs.edit().putBoolean(PREFS_ALLOW_EDIT_LETTERS, false).apply()
            if (selectedKeyId != null) {
                val layout = currentLayout()
                val position = layout?.let { findKey(it, selectedKeyId!!) }
                if (position != null && !canModify(position.key)) {
                    selectedKeyId = null
                    selectedRowIndex = -1
                }
            }
            rebuildPreview()
            return
        }
        darkDialogBuilder()
            .setTitle("Разрешить менять буквы?")
            .setMessage(
                "Буквы можно будет удалять и менять в настройках. " +
                    "Это может сломать раскладку. Продолжить?"
            )
            .setPositiveButton("Включить") { _, _ ->
                sharedPrefs.edit().putBoolean(PREFS_ALLOW_EDIT_LETTERS, true).apply()
                rebuildPreview()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun isAllowEditLetters(): Boolean =
        sharedPrefs.getBoolean(PREFS_ALLOW_EDIT_LETTERS, false)

    internal fun isEditorAnimationsEnabled(): Boolean =
        sharedPrefs.getBoolean(PREFS_EDITOR_ANIMATIONS, true)

    private fun currentLayout(): KeyboardLayout? {
        val currentBundle = bundle ?: layoutRepository.load().also { bundle = it }
        return currentBundle.layouts[currentLayoutId]
    }

    private fun layoutIds(): List<String> {
        val currentBundle = bundle ?: return KeyboardLayoutIds.ordered
        val result = mutableListOf<String>()
        for (id in KeyboardLayoutIds.ordered) {
            if (currentBundle.layouts.containsKey(id)) result.add(id)
        }
        for (id in currentBundle.layouts.keys) {
            if (!result.contains(id)) result.add(id)
        }
        return result
    }

    private fun layoutDisplayName(id: String): String = when (id) {
        KeyboardLayoutIds.RU -> "Русская"
        KeyboardLayoutIds.EN -> "English"
        KeyboardLayoutIds.SYMBOLS_1 -> "Символы 1"
        KeyboardLayoutIds.SYMBOLS_2 -> "Символы 2"
        else -> {
            val name = bundle?.layouts?.get(id)?.name.orEmpty()
            if (name.isBlank()) "Своя" else name
        }
    }

    private fun buildChips() {
        lastMove = null
        dismissMoveSnackbar()
        chipsContainer.removeAllViews()
        for (id in layoutIds()) {
            val chip = createChip(layoutDisplayName(id), id == currentLayoutId)
            chip.setOnClickListener { switchLayout(id) }
            chipsContainer.addView(chip)
        }
        val plus = createChip("+", false)
        plus.contentDescription = "Добавить раскладку"
        plus.setOnClickListener { showAddLayoutDialog() }
        chipsContainer.addView(plus)
    }

    private fun createChip(label: String, selected: Boolean): Button {
        val chip = Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            setSingleLine(true)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            minWidth = 0
            minHeight = 0
            setPadding(dp(14), 0, dp(14), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(48)
            ).apply {
                setMargins(0, 0, dp(8), 0)
            }
            setTextColor(color(if (selected) R.color.app_on_accent else R.color.app_text_primary))
            background = chipBackground(selected)
        }
        return chip
    }

    private fun chipBackground(selected: Boolean): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(color(if (selected) R.color.app_accent else R.color.app_card))
            if (!selected) {
                setStroke(dp(1), color(R.color.app_card_stroke))
            }
        }

    private fun switchLayout(layoutId: String) {
        if (layoutId == currentLayoutId) return
        dismissSheets()
        currentLayoutId = layoutId
        selectedKeyId = null
        selectedRowIndex = -1
        buildChips()
        rebuildPreview()
        previewScroll.scrollTo(0, 0)
    }

    private fun showAddLayoutDialog() {
        val context = darkContext()
        val input = EditText(context).apply {
            hint = "Название раскладки"
            setSingleLine(true)
            setTextColor(color(R.color.app_text_primary))
            setHintTextColor(color(R.color.app_text_secondary))
            textSize = 14f
        }
        AlertDialog.Builder(context)
            .setTitle("Новая раскладка")
            .setView(input)
            .setPositiveButton("Создать") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { "Своя" }
                addLayout(name)
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun addLayout(name: String) {
        pushUndo()
        val base = currentLayout()
        val newId = "custom_${UUID.randomUUID()}"
        val layout = KeyboardLayout(newId, name = name)
        if (base != null) {
            for (row in base.rows) {
                layout.rows.add(row.copyRow())
            }
        }
        if (layout.rows.isEmpty()) {
            layout.rows.add(KeyRow(48f))
        }
        bundle?.layouts?.put(newId, layout)
        currentLayoutId = newId
        selectedKeyId = null
        selectedRowIndex = -1
        saveBundle()
        buildChips()
        rebuildPreview()
        previewScroll.scrollTo(0, 0)
    }

    private fun rebuildPreview() {
        cleanupDrag()
        previewContainer.removeAllViews()
        keyWrappers.clear()
        keyButtons.clear()
        rowViews.clear()
        val layout = currentLayout() ?: return
        if (layout.rows.isEmpty()) {
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(24), dp(48), dp(24), dp(48))
            }
            empty.addView(TextView(this).apply {
                text = getString(R.string.editor_empty_rows)
                setTextColor(color(R.color.app_text_secondary))
                textSize = 15f
                gravity = Gravity.CENTER
            })
            empty.addView(Button(this).apply {
                text = getString(R.string.editor_empty_add_row)
                isAllCaps = false
                minHeight = dp(48)
                setOnClickListener { addRow() }
            })
            previewContainer.addView(empty)
            return
        }

        for (rowIndex in layout.rows.indices) {
            val row = layout.rows[rowIndex]
            val rowLine = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(row.height.toInt().coerceAtLeast(28))
                ).apply {
                    bottomMargin = dp(row.rowSpacing.toInt().coerceIn(0, 16))
                }
            }

            // Узкая колонка слева, как раньше, но вместо точек — карандаш:
            // открывает настройки этого ряда. Клавиатура остаётся своего
            // обычного размера, а не растягивается на весь экран.
            val handle = ImageButton(this).apply {
                setImageResource(R.drawable.ic_edit)
                imageTintList = ColorStateList.valueOf(color(R.color.app_text_secondary))
                background = null
                contentDescription = getString(R.string.editor_row_handle_desc, rowIndex + 1)
                isClickable = true
                isFocusable = true
                setPadding(dp(10), dp(10), dp(10), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    dp(44),
                    LinearLayout.LayoutParams.MATCH_PARENT
                ).apply {
                    marginEnd = dp(4)
                }
                setOnClickListener { showRowSheet(rowIndex) }
            }
            rowLine.addView(handle)

            val scale = row.widthScale.coerceIn(0.7f, 1.1f)
            val totalWeight = row.keys.sumOf { it.weight.toDouble() }.toFloat()
            val keysRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    1f
                )
                if (scale != 1f && totalWeight > 0f) {
                    weightSum = totalWeight / scale
                }
            }
            val keyIds = mutableListOf<String>()
            for (key in row.keys) {
                keyIds.add(key.id)
                keysRow.addView(createEditorKeyView(key, rowIndex, row))
            }
            if (row.keys.isEmpty()) {
                keysRow.addView(TextView(this).apply {
                    text = getString(R.string.editor_empty_keys)
                    setTextColor(color(R.color.app_text_secondary))
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setPadding(dp(8), 0, dp(8), 0)
                })
            }
            rowLine.addView(keysRow)
            previewContainer.addView(rowLine)
            rowViews.add(RowViewEntry(rowIndex, rowLine, keysRow, keyIds))
        }
    }

    private fun createEditorKeyView(key: Key, rowIndex: Int, row: KeyRow): View {
        val locked = !canModify(key)
        val gap = row.gap?.toInt()?.coerceIn(0, 16) ?: 2
        val effectiveFont = if (key.fontSizeCustom) key.fontSize else row.fontSize
        val effectiveShape = if (key.shapeCustom) key.shape else row.shape ?: key.shape
        val effectiveBackground = key.backgroundColor ?: row.backgroundColor
        val wrapper = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.MATCH_PARENT,
                key.weight.coerceAtLeast(0.2f)
            ).apply {
                setMargins(dp(gap), dp(2), dp(gap), dp(2))
            }
            setPadding(dp(2), dp(2), dp(2), dp(2))
            background = if (selectedKeyId == key.id) selectedKeyFrame() else null
        }

        val button = Button(this).apply {
            text = key.label
            isAllCaps = false
            setTextColor(parseColor(key.textColor ?: brownFallbackText(), brownFallbackText()))
            textSize = effectiveFont.coerceIn(10f, 42f)
            setSingleLine(true)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minWidth = 0
            minHeight = 0
            setPadding(
                if (locked) dp(8) else dp(2),
                dp(1),
                if (locked) dp(10) else dp(2),
                dp(1)
            )
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            background = editorKeyBackground(key, false, effectiveShape, effectiveBackground)
            alpha = when {
                locked -> 0.6f
                row.hidden -> 0.35f
                key.hidden -> 0.4f
                else -> 1f
            }
            isLongClickable = false
            isClickable = true
            setOnClickListener { selectKey(key.id, rowIndex) }
            setOnTouchListener(makeKeyTouchListener(key, rowIndex, wrapper, this))
        }
        wrapper.addView(button)
        keyWrappers[key.id] = wrapper
        keyButtons[key.id] = button

        if (locked) {
            val lock = ImageView(this).apply {
                setImageResource(R.drawable.ic_lock)
                alpha = 0.9f
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = FrameLayout.LayoutParams(dp(12), dp(12), Gravity.TOP or Gravity.END).apply {
                    topMargin = dp(2)
                    rightMargin = dp(2)
                }
                setOnClickListener { selectKey(key.id, rowIndex) }
            }
            wrapper.addView(lock)
        }

        return wrapper
    }

    private fun makeKeyTouchListener(
        key: Key,
        rowIndex: Int,
        wrapper: FrameLayout,
        button: Button
    ): View.OnTouchListener {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var longPressPosted = false
        var longPressFired = false

        val longPress = Runnable {
            longPressFired = true
            if (!dragActive) {
                startKeyDrag(button, wrapper, key, rowIndex, downRawX, downRawY)
            }
        }

        fun cancelLongPress() {
            if (longPressPosted) {
                dragHandler.removeCallbacks(longPress)
                longPressPosted = false
            }
        }

        return View.OnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    longPressFired = false
                    button.isPressed = true
                    longPressPosted = true
                    dragHandler.postDelayed(longPress, 250L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragActive && dragKeyId == key.id) {
                        updateDrag(event.rawX, event.rawY)
                        true
                    } else {
                        if (abs(event.rawX - downRawX) > touchSlop ||
                            abs(event.rawY - downRawY) > touchSlop
                        ) {
                            cancelLongPress()
                            button.isPressed = false
                        }
                        false
                    }
                }
                MotionEvent.ACTION_UP -> {
                    cancelLongPress()
                    button.isPressed = false
                    if (dragActive && dragKeyId == key.id) {
                        finishDrag()
                    } else if (!longPressFired &&
                        abs(event.rawX - downRawX) <= touchSlop &&
                        abs(event.rawY - downRawY) <= touchSlop
                    ) {
                        selectKey(key.id, rowIndex)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    cancelLongPress()
                    button.isPressed = false
                    if (dragActive && dragKeyId == key.id) {
                        cleanupDrag()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun startKeyDrag(
        button: Button,
        wrapper: FrameLayout,
        key: Key,
        rowIndex: Int,
        downRawX: Float,
        downRawY: Float
    ) {
        if (dragActive) return
        if (!canModify(key)) {
            denyKeyDrag(wrapper)
            return
        }
        val layout = currentLayout() ?: return
        val source = findKey(layout, key.id) ?: return
        if (source.row != rowIndex) return

        dragActive = true
        dragKeyId = key.id
        dragKey = key
        dragFromRow = source.row
        dragFromIndex = source.index
        dragSourceWrapper = wrapper
        dragSourceButton = button
        dragSourceAlpha = button.alpha
        dragSourceBackground = wrapper.background
        dragLastRawX = downRawX
        dragLastRawY = downRawY
        dragTarget = null
        highlightedRow = null
        previewScroll.requestDisallowInterceptTouchEvent(true)

        val buttonLocation = IntArray(2)
        button.getLocationOnScreen(buttonLocation)
        val hostLocation = IntArray(2)
        overlayHost.getLocationOnScreen(hostLocation)
        dragTouchOffsetX = downRawX - buttonLocation[0]
        dragTouchOffsetY = downRawY - buttonLocation[1]

        wrapper.background = ghostFrame()
        if (isEditorAnimationsEnabled()) {
            button.animate().alpha(0.18f).setDuration(90L).start()
        } else {
            button.alpha = 0.18f
        }
        vibrate(22L)

        val overlay = Button(this).apply {
            text = key.label
            isAllCaps = false
            setTextColor(parseColor(key.textColor ?: brownFallbackText(), brownFallbackText()))
            textSize = key.fontSize.coerceIn(14f, 42f)
            setSingleLine(true)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minWidth = 0
            minHeight = 0
            setPadding(dp(2), dp(1), dp(2), dp(1))
            background = editorKeyBackground(key, false)
            alpha = 0.85f
            elevation = dp(16).toFloat()
            isClickable = false
            isFocusable = false
            layoutParams = FrameLayout.LayoutParams(
                button.width.coerceAtLeast(dp(24)),
                button.height.coerceAtLeast(dp(28))
            ).apply {
                leftMargin = buttonLocation[0] - hostLocation[0]
                topMargin = buttonLocation[1] - hostLocation[1]
            }
            translationY = -dp(10).toFloat()
        }
        overlayHost.addView(overlay)
        dragOverlay = overlay
        if (isEditorAnimationsEnabled()) {
            overlay.animate()
                .scaleX(1.15f)
                .scaleY(1.15f)
                .setDuration(150L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        } else {
            overlay.scaleX = 1.15f
            overlay.scaleY = 1.15f
        }
    }

    private fun denyKeyDrag(wrapper: View) {
        vibrate(45L)
        if (isEditorAnimationsEnabled()) {
            ObjectAnimator.ofFloat(
                wrapper,
                View.TRANSLATION_X,
                0f,
                -dp(6).toFloat(),
                dp(6).toFloat(),
                -dp(4).toFloat(),
                dp(4).toFloat(),
                0f
            ).setDuration(200L).start()
        }
        Toast.makeText(this, "Эту клавишу нельзя перетаскивать", Toast.LENGTH_SHORT).show()
    }

    private fun updateDrag(rawX: Float, rawY: Float) {
        dragLastRawX = rawX
        dragLastRawY = rawY
        moveOverlayTo(rawX, rawY)
        updateAutoScroll(rawY)
        refreshDragTarget()
    }

    private fun moveOverlayTo(rawX: Float, rawY: Float) {
        val overlay = dragOverlay ?: return
        val hostLocation = IntArray(2)
        overlayHost.getLocationOnScreen(hostLocation)
        val params = overlay.layoutParams as FrameLayout.LayoutParams
        params.leftMargin = (rawX - hostLocation[0] - dragTouchOffsetX).toInt()
        params.topMargin = (rawY - hostLocation[1] - dragTouchOffsetY).toInt()
        overlay.layoutParams = params
    }

    private fun refreshDragTarget() {
        if (!dragActive) return
        val row = findRowAt(dragLastRawY)
        val next = row?.let {
            DropTarget(it.rowIndex, findInsertIndex(it, dragLastRawX))
        }
        if (next != dragTarget) {
            dragTarget = next
            applyDragTarget(next)
        }
    }

    private fun findRowAt(rawY: Float): RowViewEntry? {
        var closest: RowViewEntry? = null
        var closestDistance = Float.MAX_VALUE
        for (row in rowViews) {
            val location = IntArray(2)
            row.keysRow.getLocationOnScreen(location)
            val top = location[1].toFloat()
            val bottom = top + row.keysRow.height
            if (rawY >= top - dp(10) && rawY <= bottom + dp(10)) return row
            val center = (top + bottom) / 2f
            val distance = abs(rawY - center)
            if (distance < closestDistance) {
                closestDistance = distance
                closest = row
            }
        }
        return if (closestDistance <= dp(34)) closest else null
    }

    private fun findInsertIndex(row: RowViewEntry, rawX: Float): Int {
        for (index in row.keyIds.indices) {
            val wrapper = keyWrappers[row.keyIds[index]] ?: continue
            val location = IntArray(2)
            wrapper.getLocationOnScreen(location)
            val unshiftedLeft = location[0] - wrapper.translationX
            if (rawX < unshiftedLeft + wrapper.width / 2f) return index
        }
        return row.keyIds.size
    }

    private fun applyDragTarget(target: DropTarget?) {
        resetRowShifts()
        hideDropIndicator()
        if (target == null) return

        val row = rowViews.firstOrNull { it.rowIndex == target.rowIndex } ?: return
        if (!isValidTarget(target)) return
        row.rowLine.setBackgroundColor(color(R.color.app_accent_soft))
        highlightedRow = row

        for (entry in rowViews) {
            for (index in entry.keyIds.indices) {
                val id = entry.keyIds[index]
                if (id == dragKeyId) continue
                val wrapper = keyWrappers[id] ?: continue
                val shift = if (entry.rowIndex == target.rowIndex && index >= target.insertIndex) {
                    dp(DRAG_GAP_DP).toFloat()
                } else {
                    0f
                }
                animateWrapperShift(wrapper, shift)
            }
        }
        showDropIndicator(target, row)
    }

    private fun isValidTarget(target: DropTarget): Boolean {
        val key = dragKey ?: return false
        if (!canModify(key)) return false
        val layout = currentLayout() ?: return false
        val row = layout.rows.getOrNull(target.rowIndex) ?: return false
        if (target.insertIndex < 0 || target.insertIndex > row.keys.size) return false
        if (dragFromRow == target.rowIndex) {
            if (target.insertIndex == dragFromIndex ||
                target.insertIndex == dragFromIndex + 1
            ) {
                return false
            }
        }
        for (index in target.insertIndex until row.keys.size) {
            val targetKey = row.keys[index]
            if (targetKey.id == dragKeyId) continue
            if (targetKey.type == KeyType.LETTER && !canModify(targetKey)) return false
        }
        return true
    }

    private fun animateWrapperShift(wrapper: View, target: Float) {
        wrapper.animate().cancel()
        if (isEditorAnimationsEnabled()) {
            wrapper.animate()
                .translationX(target)
                .setDuration(120L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        } else {
            wrapper.translationX = target
        }
    }

    private fun resetRowShifts() {
        for (row in rowViews) {
            row.rowLine.setBackgroundColor(Color.TRANSPARENT)
            for (id in row.keyIds) {
                val wrapper = keyWrappers[id] ?: continue
                animateWrapperShift(wrapper, 0f)
            }
        }
        highlightedRow = null
    }

    private fun showDropIndicator(target: DropTarget, row: RowViewEntry) {
        val indicator = dragIndicator ?: View(this).apply {
            background = GradientDrawable().apply {
                setColor(color(R.color.app_accent))
                cornerRadius = dp(2).toFloat()
            }
            elevation = dp(18).toFloat()
            layoutParams = FrameLayout.LayoutParams(dp(4), dp(28))
        }
        if (indicator.parent == null) overlayHost.addView(indicator)
        dragIndicator = indicator

        val hostLocation = IntArray(2)
        overlayHost.getLocationOnScreen(hostLocation)
        val rowLocation = IntArray(2)
        row.keysRow.getLocationOnScreen(rowLocation)

        val indicatorX: Int
        if (target.insertIndex < row.keyIds.size) {
            val wrapper = keyWrappers[row.keyIds[target.insertIndex]]
            if (wrapper != null) {
                val wrapperLocation = IntArray(2)
                wrapper.getLocationOnScreen(wrapperLocation)
                indicatorX = wrapperLocation[0] - wrapper.translationX.toInt()
            } else {
                indicatorX = rowLocation[0]
            }
        } else if (row.keyIds.isEmpty()) {
            indicatorX = rowLocation[0]
        } else {
            indicatorX = rowLocation[0] + row.keysRow.width
        }

        indicator.layoutParams = FrameLayout.LayoutParams(dp(4), row.keysRow.height).apply {
            leftMargin = indicatorX - hostLocation[0] - dp(2)
            topMargin = rowLocation[1] - hostLocation[1]
        }
        indicator.visibility = View.VISIBLE
        indicator.alpha = 1f
    }

    private fun hideDropIndicator() {
        val indicator = dragIndicator ?: return
        indicator.visibility = View.GONE
    }

    private fun updateAutoScroll(rawY: Float) {
        if (!isEditorAnimationsEnabled()) {
            stopAutoScroll()
            return
        }
        val location = IntArray(2)
        previewScroll.getLocationOnScreen(location)
        val topEdge = location[1] + dp(64)
        val bottomEdge = location[1] + previewScroll.height - dp(64)
        val maxSpeed = dp(18)
        autoScrollSpeed = when {
            rawY < topEdge -> -((topEdge - rawY) / dp(48).coerceAtLeast(1) * maxSpeed)
                .toInt().coerceIn(-maxSpeed, -2)
            rawY > bottomEdge -> ((rawY - bottomEdge) / dp(48).coerceAtLeast(1) * maxSpeed)
                .toInt().coerceIn(2, maxSpeed)
            else -> 0
        }
        if (autoScrollSpeed == 0) stopAutoScroll() else startAutoScroll()
    }

    private fun startAutoScroll() {
        if (autoScrollRunnable != null) return
        val runnable = object : Runnable {
            override fun run() {
                if (!dragActive || autoScrollSpeed == 0) {
                    autoScrollRunnable = null
                    return
                }
                val before = previewScroll.scrollY
                previewScroll.scrollBy(0, autoScrollSpeed)
                if (previewScroll.scrollY != before) {
                    refreshDragTarget()
                }
                dragHandler.postDelayed(this, 16L)
            }
        }
        autoScrollRunnable = runnable
        dragHandler.post(runnable)
    }

    private fun stopAutoScroll() {
        autoScrollSpeed = 0
        autoScrollRunnable?.let { dragHandler.removeCallbacks(it) }
        autoScrollRunnable = null
    }

    private fun finishDrag() {
        stopAutoScroll()
        val target = dragTarget
        if (target != null && isValidTarget(target)) {
            if (isEditorAnimationsEnabled()) {
                animateOverlayToTarget(target) { commitDrop(target) }
            } else {
                commitDrop(target)
            }
        } else {
            if (isEditorAnimationsEnabled()) {
                animateOverlayBack { cleanupDrag() }
            } else {
                cleanupDrag()
            }
        }
    }

    private fun animateOverlayToTarget(target: DropTarget, onEnd: () -> Unit) {
        val overlay = dragOverlay ?: return onEnd()
        val row = rowViews.firstOrNull { it.rowIndex == target.rowIndex }
        val hostLocation = IntArray(2)
        overlayHost.getLocationOnScreen(hostLocation)
        val targetX: Int
        val targetY: Int
        if (row != null) {
            val rowLocation = IntArray(2)
            row.keysRow.getLocationOnScreen(rowLocation)
            targetY = rowLocation[1] - hostLocation[1]
            val wrapper = if (target.insertIndex < row.keyIds.size) {
                keyWrappers[row.keyIds[target.insertIndex]]
            } else {
                null
            }
            targetX = if (wrapper != null) {
                val wrapperLocation = IntArray(2)
                wrapper.getLocationOnScreen(wrapperLocation)
                wrapperLocation[0] - wrapper.translationX.toInt() - hostLocation[0]
            } else if (row.keyIds.isEmpty()) {
                rowLocation[0] - hostLocation[0]
            } else {
                rowLocation[0] + row.keysRow.width - hostLocation[0] - overlay.width
            }
        } else {
            targetX = (overlay.layoutParams as FrameLayout.LayoutParams).leftMargin
            targetY = (overlay.layoutParams as FrameLayout.LayoutParams).topMargin
        }
        overlay.animate()
            .x(targetX.toFloat())
            .y(targetY.toFloat())
            .scaleX(1f)
            .scaleY(1f)
            .alpha(0f)
            .setDuration(200L)
            .setInterpolator(OvershootInterpolator())
            .withEndAction(onEnd)
            .start()
    }

    private fun animateOverlayBack(onEnd: () -> Unit) {
        val overlay = dragOverlay ?: return onEnd()
        val button = dragSourceButton ?: return onEnd()
        val hostLocation = IntArray(2)
        overlayHost.getLocationOnScreen(hostLocation)
        val buttonLocation = IntArray(2)
        button.getLocationOnScreen(buttonLocation)
        val targetX = buttonLocation[0] - hostLocation[0]
        val targetY = buttonLocation[1] - hostLocation[1]
        overlay.animate()
            .x(targetX.toFloat())
            .y(targetY.toFloat())
            .scaleX(1f)
            .scaleY(1f)
            .alpha(0f)
            .setDuration(180L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction(onEnd)
            .start()
    }

    private fun commitDrop(target: DropTarget) {
        val keyId = dragKeyId
        val sourceRow = dragFromRow
        val sourceIndex = dragFromIndex
        cleanupDrag()
        if (keyId == null) return
        val layout = currentLayout() ?: return
        val row = layout.rows.getOrNull(target.rowIndex) ?: return
        val fromKeys = layout.rows.getOrNull(sourceRow)?.keys ?: return
        if (sourceIndex !in fromKeys.indices || fromKeys[sourceIndex].id != keyId) return

        var insertIndex = target.insertIndex
        if (sourceRow == target.rowIndex && sourceIndex < insertIndex) {
            insertIndex--
        }
        insertIndex = insertIndex.coerceIn(0, row.keys.size)
        pushUndo()
        val moved = fromKeys.removeAt(sourceIndex)
        moved.rowHeight = row.height
        row.keys.add(insertIndex.coerceAtMost(row.keys.size), moved)
        lastMove = MoveRecord(keyId, sourceRow, sourceIndex, target.rowIndex, insertIndex)
        saveBundle()
        rebuildPreview()
        showMoveSnackbar()
    }

    private fun showMoveSnackbar() {
        val root = findViewById<View>(R.id.editor_root) ?: return
        dismissMoveSnackbar()
        val snackbar = Snackbar.make(root, "Клавиша перемещена", Snackbar.LENGTH_LONG)
            .setAction("Отменить") { undoLastMove() }
            .setBackgroundTint(color(R.color.app_card))
            .setTextColor(color(R.color.app_text_primary))
            .setActionTextColor(color(R.color.app_accent))
        moveSnackbar = snackbar
        snackbar.show()
    }

    private fun dismissMoveSnackbar() {
        moveSnackbar?.dismiss()
        moveSnackbar = null
    }

    private fun undoLastMove() {
        val record = lastMove ?: return
        val current = bundle ?: return
        dismissMoveSnackbar()
        val currentRow = current.layouts[currentLayoutId]?.rows?.getOrNull(record.toRow) ?: return
        val key = currentRow.keys.getOrNull(record.toIndex) ?: return
        if (key.id != record.keyId) return

        val startLocation = IntArray(2)
        val startWrapper = keyWrappers[record.keyId]
        startWrapper?.getLocationOnScreen(startLocation)
        val startWidth = startWrapper?.width ?: dp(40)
        val startHeight = startWrapper?.height ?: dp(40)

        val previous = undoStack.removeLastOrNull() ?: return
        dismissSheets()
        redoStack.addLast(current.copyBundle())
        bundle = previous
        layoutRepository.save(previous)
        if (!previous.layouts.containsKey(currentLayoutId)) {
            currentLayoutId = KeyboardLayoutIds.RU
        }
        selectedKeyId = null
        selectedRowIndex = -1
        buildChips()
        rebuildPreview()

        val endWrapper = keyWrappers[record.keyId] ?: return
        val endLocation = IntArray(2)
        endWrapper.getLocationOnScreen(endLocation)

        if (!isEditorAnimationsEnabled()) return
        val overlay = Button(this).apply {
            text = key.label
            isAllCaps = false
            setTextColor(parseColor(key.textColor ?: brownFallbackText(), brownFallbackText()))
            textSize = key.fontSize.coerceIn(14f, 42f)
            setSingleLine(true)
            maxLines = 1
            minWidth = 0
            minHeight = 0
            setPadding(dp(2), dp(1), dp(2), dp(1))
            background = editorKeyBackground(key, false)
            alpha = 0.9f
            elevation = dp(12).toFloat()
            isClickable = false
            isFocusable = false
        }
        val hostLocation = IntArray(2)
        overlayHost.getLocationOnScreen(hostLocation)
        overlay.layoutParams = FrameLayout.LayoutParams(startWidth, startHeight).apply {
            leftMargin = startLocation[0] - hostLocation[0]
            topMargin = startLocation[1] - hostLocation[1]
        }
        overlayHost.addView(overlay)
        endWrapper.alpha = 0f

        val targetX = endLocation[0] - hostLocation[0]
        val targetY = endLocation[1] - hostLocation[1]
        overlay.animate()
            .x(targetX.toFloat())
            .y(targetY.toFloat())
            .setDuration(220L)
            .setInterpolator(OvershootInterpolator())
            .withEndAction {
                overlayHost.removeView(overlay)
                endWrapper.alpha = 1f
            }
            .start()
    }

    private fun cleanupDrag() {
        stopAutoScroll()
        dragHandler.removeCallbacksAndMessages(null)
        if (::overlayHost.isInitialized) {
            dragOverlay?.let { overlayHost.removeView(it) }
            dragIndicator?.let { overlayHost.removeView(it) }
        }
        dragOverlay = null
        dragIndicator = null
        resetRowShifts()
        val wrapper = dragSourceWrapper
        val button = dragSourceButton
        if (wrapper != null) {
            wrapper.background = dragSourceBackground
            button?.alpha = dragSourceAlpha
        }
        dragActive = false
        dragKeyId = null
        dragKey = null
        dragFromRow = -1
        dragFromIndex = -1
        dragSourceWrapper = null
        dragSourceButton = null
        dragTarget = null
        dragTouchOffsetX = 0f
        dragTouchOffsetY = 0f
        if (::previewScroll.isInitialized) {
            previewScroll.requestDisallowInterceptTouchEvent(false)
        }
    }

    private fun ghostFrame(): GradientDrawable =
        GradientDrawable().apply {
            setColor(withAlpha(color(R.color.app_accent), 0x22))
            setStroke(dp(2), color(R.color.app_accent), dp(5).toFloat(), dp(4).toFloat())
            cornerRadius = dp(12).toFloat()
        }

    private fun vibrate(milliseconds: Long) {
        if (!sharedPrefs.getBoolean("vibration", true)) return
        try {
            val vibrator = getSystemService(Vibrator::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createOneShot(milliseconds, 90))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(milliseconds)
            }
        } catch (t: Throwable) {
            Diag.e("KB", "editor vibration failed", t)
        }
    }

    private fun selectedKeyFrame(): GradientDrawable =
        GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            setStroke(dp(2), color(R.color.app_accent))
            cornerRadius = dp(12).toFloat()
        }

    private fun dropTargetFrame(): GradientDrawable =
        GradientDrawable().apply {
            setColor(withAlpha(color(R.color.app_accent), 0x33))
            setStroke(dp(2), color(R.color.app_accent))
            cornerRadius = dp(12).toFloat()
        }

    private data class KeyPosition(val row: Int, val index: Int, val key: Key)

    private fun findKey(layout: KeyboardLayout, keyId: String): KeyPosition? {
        for (rowIndex in layout.rows.indices) {
            val keys = layout.rows[rowIndex].keys
            for (keyIndex in keys.indices) {
                if (keys[keyIndex].id == keyId) {
                    return KeyPosition(rowIndex, keyIndex, keys[keyIndex])
                }
            }
        }
        return null
    }

    private fun canModify(key: Key): Boolean {
        if (key.type != KeyType.LETTER) return true
        return isAllowEditLetters()
    }

    private fun dropOnKey(sourceId: String, targetId: String) {
        if (sourceId == targetId) return
        val layout = currentLayout() ?: return
        val source = findKey(layout, sourceId) ?: return
        val target = findKey(layout, targetId) ?: return
        if (source.key.type == KeyType.LETTER || !canModify(source.key)) {
            Toast.makeText(this, "Эту клавишу нельзя перемещать", Toast.LENGTH_SHORT).show()
            return
        }
        if (!canModify(target.key)) {
            Toast.makeText(this, "Нельзя менять местами с буквой", Toast.LENGTH_SHORT).show()
            return
        }
        pushUndo()
        val sourceKey = source.key
        val targetKey = target.key
        layout.rows[source.row].keys[source.index] = targetKey
        layout.rows[target.row].keys[target.index] = sourceKey
        sourceKey.rowHeight = layout.rows[target.row].height
        targetKey.rowHeight = layout.rows[source.row].height
        saveBundle()
        rebuildPreview()
    }

    private fun dropOnRow(sourceId: String, rowIndex: Int) {
        val layout = currentLayout() ?: return
        val source = findKey(layout, sourceId) ?: return
        val targetRow = layout.rows.getOrNull(rowIndex) ?: return
        if (source.key.type == KeyType.LETTER || !canModify(source.key)) {
            Toast.makeText(this, "Эту клавишу нельзя перемещать", Toast.LENGTH_SHORT).show()
            return
        }
        pushUndo()
        val moved = layout.rows[source.row].keys.removeAt(source.index)
        moved.rowHeight = targetRow.height
        targetRow.keys.add(moved)
        saveBundle()
        rebuildPreview()
    }

    private fun selectKey(keyId: String, rowIndex: Int) {
        val layout = currentLayout() ?: return
        val position = findKey(layout, keyId) ?: return
        selectedKeyId = keyId
        selectedRowIndex = rowIndex
        rebuildPreview()
        showKeySheet(position.key, layout.rows.getOrNull(rowIndex))
    }

    private fun clearSelection() {
        if (selectedKeyId == null) return
        selectedKeyId = null
        selectedRowIndex = -1
        rebuildPreview()
    }

    private fun showKeySheet(key: Key, row: KeyRow? = null) {
        keySheetDialog?.dismiss()
        val (dialog, content) = createBottomSheet(R.layout.bottom_sheet_key)
        keySheetDialog = dialog
        dialog.setOnDismissListener {
            if (keySheetDialog === dialog) keySheetDialog = null
        }

        val locked = !canModify(key)
        val title = content.findViewById<TextView>(R.id.sheet_key_title)
        val note = content.findViewById<TextView>(R.id.sheet_key_note)
        val textFields = content.findViewById<LinearLayout>(R.id.sheet_text_fields)
        val labelInput = content.findViewById<EditText>(R.id.sheet_label)
        val shiftInput = content.findViewById<EditText>(R.id.sheet_shift)
        val longPressInput = content.findViewById<EditText>(R.id.sheet_long_press)
        val outputInput = content.findViewById<EditText>(R.id.sheet_output)
        val hiddenCheck = content.findViewById<CheckBox>(R.id.sheet_hidden)
        val bgInput = content.findViewById<EditText>(R.id.sheet_bg_color)
        val textColorInput = content.findViewById<EditText>(R.id.sheet_text_color)
        val fontSeek = content.findViewById<SeekBar>(R.id.sheet_font_seek)
        val fontValue = content.findViewById<TextView>(R.id.sheet_font_value)
        val weightSeek = content.findViewById<SeekBar>(R.id.sheet_weight_seek)
        val weightValue = content.findViewById<TextView>(R.id.sheet_weight_value)
        val shapeSpinner = content.findViewById<Spinner>(R.id.sheet_shape_spinner)
        val deleteButton = content.findViewById<Button>(R.id.sheet_delete)

        title.text = if (locked) "Буква (только внешний вид)" else "Клавиша"
        note.visibility = if (locked) View.VISIBLE else View.GONE
        textFields.visibility = if (locked) View.GONE else View.VISIBLE
        deleteButton.visibility = if (locked) View.GONE else View.VISIBLE

        labelInput.setText(key.label)
        shiftInput.setText(key.shiftLabel)
        longPressInput.setText(key.longPress)
        outputInput.setText(if (key.type == KeyType.ACTION) key.action else key.output)
        hiddenCheck.isChecked = key.hidden
        val effectiveBackground = key.backgroundColor ?: row?.backgroundColor
        val effectiveShape = if (key.shapeCustom) key.shape else row?.shape ?: key.shape
        val effectiveFont = if (key.fontSizeCustom) key.fontSize else row?.fontSize ?: key.fontSize
        bgInput.setText(effectiveBackground.orEmpty())
        textColorInput.setText(key.textColor.orEmpty())

        fontSeek.progress = (effectiveFont.toInt() - 10).coerceIn(0, 32)
        fontValue.text = (fontSeek.progress + 10).toString()
        weightSeek.progress = ((key.weight * 100).toInt() - 50).coerceIn(0, 470)
        weightValue.text = String.format(Locale.US, "%.1f", (weightSeek.progress + 50) / 100f)

        shapeSpinner.adapter = ArrayAdapter(
            darkContext(),
            android.R.layout.simple_spinner_item,
            shapeNames
        ).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        shapeSpinner.setSelection(effectiveShape.ordinal.coerceIn(0, shapeNames.size - 1))

        fontSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                fontValue.text = (progress + 10).toString()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        weightSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                weightValue.text = String.format(Locale.US, "%.1f", (progress + 50) / 100f)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        content.findViewById<Button>(R.id.sheet_apply).setOnClickListener {
            applyKeyChanges(
                keyId = key.id,
                locked = locked,
                label = labelInput.text.toString(),
                shiftLabel = shiftInput.text.toString(),
                longPress = longPressInput.text.toString(),
                output = outputInput.text.toString(),
                hidden = hiddenCheck.isChecked,
                backgroundColor = bgInput.text.toString(),
                textColor = textColorInput.text.toString(),
                fontSize = (fontSeek.progress + 10).toFloat(),
                weight = (weightSeek.progress + 50) / 100f,
                shape = KeyShape.values().getOrElse(shapeSpinner.selectedItemPosition) {
                    KeyShape.ROUNDED
                }
            )
            dialog.dismiss()
        }
        deleteButton.setOnClickListener {
            deleteSelectedKey()
            dialog.dismiss()
        }
        content.findViewById<Button>(R.id.sheet_close).setOnClickListener {
            dialog.dismiss()
        }
    }

    private fun applyKeyChanges(
        keyId: String,
        locked: Boolean,
        label: String,
        shiftLabel: String,
        longPress: String,
        output: String,
        hidden: Boolean,
        backgroundColor: String,
        textColor: String,
        fontSize: Float,
        weight: Float,
        shape: KeyShape
    ) {
        val layout = currentLayout() ?: return
        val position = findKey(layout, keyId) ?: return
        val key = position.key
        pushUndo()

        if (!locked) {
            if (label.isNotEmpty()) {
                key.label = label
            }
            key.shiftLabel = shiftLabel
            key.longPress = longPress
            if (key.type != KeyType.ACTION) {
                key.output = output.ifEmpty { key.label }
            }
            key.hidden = hidden
        }

        key.backgroundColor = validColorOrNull(backgroundColor, key.backgroundColor)
        key.textColor = validColorOrNull(textColor, key.textColor)
        key.fontSize = fontSize
        key.fontSizeCustom = true
        key.weight = weight
        key.shape = shape
        key.shapeCustom = true

        saveBundle()
        rebuildPreview()
    }

    private fun showRowPicker() {
        val layout = currentLayout() ?: return
        if (layout.rows.isEmpty()) {
            Toast.makeText(this, "В раскладке нет рядов", Toast.LENGTH_SHORT).show()
            return
        }
        if (layout.rows.size == 1) {
            showRowSheet(0)
            return
        }
        val labels = layout.rows.mapIndexed { index, row ->
            val keys = row.keys.count { !it.hidden }
            val suffix = if (row.hidden) " · скрыт" else ""
            "Ряд ${index + 1} · ${row.height.toInt()} dp · $keys кл.$suffix"
        }.toTypedArray()
        darkDialogBuilder()
            .setTitle("Настройки ряда")
            .setItems(labels) { _, which -> showRowSheet(which) }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showRowSheet(rowIndex: Int) {
        val layout = currentLayout() ?: return
        val row = layout.rows.getOrNull(rowIndex) ?: return
        rowSheetDialog?.dismiss()
        val (dialog, content) = createBottomSheet(R.layout.bottom_sheet_row)
        rowSheetDialog = dialog
        dialog.setOnDismissListener {
            if (rowSheetDialog === dialog) rowSheetDialog = null
        }

        content.findViewById<TextView>(R.id.sheet_row_title).text = "Ряд ${rowIndex + 1}"
        val heightSeek = content.findViewById<SeekBar>(R.id.sheet_row_height_seek)
        val heightValue = content.findViewById<TextView>(R.id.sheet_row_height_value)
        val widthSeek = content.findViewById<SeekBar>(R.id.sheet_row_width_seek)
        val widthValue = content.findViewById<TextView>(R.id.sheet_row_width_value)
        val fontSeek = content.findViewById<SeekBar>(R.id.sheet_row_font_seek)
        val fontValue = content.findViewById<TextView>(R.id.sheet_row_font_value)
        val gapSeek = content.findViewById<SeekBar>(R.id.sheet_row_gap_seek)
        val gapValue = content.findViewById<TextView>(R.id.sheet_row_gap_value)
        val spacingSeek = content.findViewById<SeekBar>(R.id.sheet_row_spacing_seek)
        val spacingValue = content.findViewById<TextView>(R.id.sheet_row_spacing_value)
        val bgInput = content.findViewById<EditText>(R.id.sheet_row_bg_color)
        val shapeSpinner = content.findViewById<Spinner>(R.id.sheet_row_shape_spinner)
        val hiddenCheck = content.findViewById<CheckBox>(R.id.sheet_row_hidden)

        heightSeek.max = 60
        heightSeek.progress = (row.height.toInt() - 30).coerceIn(0, 60)
        heightValue.text = (heightSeek.progress + 30).toString()

        widthSeek.max = 40
        widthSeek.progress = ((row.widthScale * 100).toInt() - 70).coerceIn(0, 40)
        widthValue.text = "${widthSeek.progress + 70}%"

        fontSeek.max = 32
        fontSeek.progress = (row.fontSize.toInt() - 10).coerceIn(0, 32)
        fontValue.text = (fontSeek.progress + 10).toString()

        val themeGap = ThemeStore.current(this).gap.toInt().coerceIn(0, 16)
        gapSeek.max = 16
        gapSeek.progress = (row.gap?.toInt() ?: themeGap).coerceIn(0, 16)
        gapValue.text = gapSeek.progress.toString()

        spacingSeek.max = 16
        spacingSeek.progress = row.rowSpacing.toInt().coerceIn(0, 16)
        spacingValue.text = spacingSeek.progress.toString()

        bgInput.setText(row.backgroundColor.orEmpty())
        hiddenCheck.isChecked = row.hidden

        val shapeLabels = listOf("Как в теме") + shapeNames
        shapeSpinner.adapter = ArrayAdapter(
            darkContext(),
            android.R.layout.simple_spinner_item,
            shapeLabels
        ).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        shapeSpinner.setSelection((row.shape?.ordinal?.plus(1)) ?: 0)

        val commit = {
            applyRowSettings(
                rowIndex = rowIndex,
                height = heightSeek.progress + 30,
                widthScale = (widthSeek.progress + 70) / 100f,
                fontSize = (fontSeek.progress + 10).toFloat(),
                gap = gapSeek.progress.toFloat(),
                rowSpacing = spacingSeek.progress.toFloat(),
                backgroundColor = bgInput.text.toString(),
                shape = if (shapeSpinner.selectedItemPosition <= 0) {
                    null
                } else {
                    KeyShape.values().getOrNull(shapeSpinner.selectedItemPosition - 1)
                },
                hidden = hiddenCheck.isChecked
            )
        }

        // Пока лист открыт, ползунки меняют только черновик: раскладка
        // остаётся прежней. Всё применяется одной кнопкой «Применить»,
        // закрытие без неё изменения отменяет.
        heightSeek.setOnSeekBarChangeListener(simpleSeekListener { progress ->
            heightValue.text = (progress + 30).toString()
        })
        widthSeek.setOnSeekBarChangeListener(simpleSeekListener { progress ->
            widthValue.text = "${progress + 70}%"
        })
        fontSeek.setOnSeekBarChangeListener(simpleSeekListener { progress ->
            fontValue.text = (progress + 10).toString()
        })
        gapSeek.setOnSeekBarChangeListener(simpleSeekListener { progress ->
            gapValue.text = progress.toString()
        })
        spacingSeek.setOnSeekBarChangeListener(simpleSeekListener { progress ->
            spacingValue.text = progress.toString()
        })

        content.findViewById<Button>(R.id.sheet_row_apply).setOnClickListener {
            commit()
            dialog.dismiss()
            Toast.makeText(this, R.string.sheet_row_applied, Toast.LENGTH_SHORT).show()
        }
        content.findViewById<Button>(R.id.sheet_row_add_above).setOnClickListener {
            dialog.dismiss()
            addRowAt(rowIndex)
        }
        content.findViewById<Button>(R.id.sheet_row_add_below).setOnClickListener {
            dialog.dismiss()
            addRowAt(rowIndex + 1)
        }
        content.findViewById<Button>(R.id.sheet_row_add_key).setOnClickListener {
            dialog.dismiss()
            showAddKeyDialog(rowIndex)
        }
        val deleteButton = content.findViewById<Button>(R.id.sheet_row_delete)
        val protectedRow = rowHasProtectedKeys(row)
        deleteButton.isEnabled = !protectedRow
        deleteButton.alpha = if (protectedRow) 0.45f else 1f
        deleteButton.setOnClickListener {
            if (protectedRow) {
                Toast.makeText(this, "В ряду есть защищённые буквы", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            dialog.dismiss()
            confirmDeleteRow(rowIndex)
        }
        content.findViewById<Button>(R.id.sheet_row_close).setOnClickListener {
            dialog.dismiss()
        }
    }

    private fun simpleSeekListener(
        onProgress: (Int) -> Unit
    ): SeekBar.OnSeekBarChangeListener = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
            onProgress(progress)
        }

        override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

        override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
    }

    private fun rowHasProtectedKeys(row: KeyRow): Boolean =
        !isAllowEditLetters() && row.keys.any { it.type == KeyType.LETTER }

    private fun applyRowSettings(
        rowIndex: Int,
        height: Int,
        widthScale: Float,
        fontSize: Float,
        gap: Float,
        rowSpacing: Float,
        backgroundColor: String,
        shape: KeyShape?,
        hidden: Boolean
    ) {
        val layout = currentLayout() ?: return
        val row = layout.rows.getOrNull(rowIndex) ?: return
        val safeWidth = widthScale.coerceIn(0.7f, 1.1f)
        val safeFont = fontSize.coerceIn(10f, 42f)
        val safeGap = gap.coerceIn(0f, 16f)
        val safeSpacing = rowSpacing.coerceIn(0f, 16f)
        val safeHeight = height.coerceIn(30, 90)
        val safeColor = validColorOrNull(backgroundColor, row.backgroundColor)
        val changed = abs(row.height - safeHeight.toFloat()) > 0.01f ||
            abs(row.widthScale - safeWidth) > 0.001f ||
            abs(row.fontSize - safeFont) > 0.01f ||
            (row.gap ?: -1f) != safeGap ||
            abs(row.rowSpacing - safeSpacing) > 0.01f ||
            row.backgroundColor != safeColor ||
            row.shape != shape ||
            row.hidden != hidden
        if (!changed) return
        pushUndo()
        row.height = safeHeight.toFloat()
        row.widthScale = safeWidth
        row.fontSize = safeFont
        row.gap = safeGap
        row.rowSpacing = safeSpacing
        row.backgroundColor = safeColor
        row.shape = shape
        row.hidden = hidden
        for (key in row.keys) {
            key.rowHeight = row.height
        }
        saveBundle()
        rebuildPreview()
    }

    private fun deleteSelectedKey() {
        val keyId = selectedKeyId ?: return
        val layout = currentLayout() ?: return
        val position = findKey(layout, keyId) ?: return
        if (!canModify(position.key)) {
            Toast.makeText(this, "Буквы удалять нельзя", Toast.LENGTH_SHORT).show()
            return
        }
        pushUndo()
        layout.rows[position.row].keys.removeAt(position.index)
        selectedKeyId = null
        selectedRowIndex = -1
        saveBundle()
        rebuildPreview()
    }

    private fun confirmDeleteRow(rowIndex: Int) {
        val layout = currentLayout() ?: return
        if (layout.rows.size <= 1) {
            Toast.makeText(this, "Нельзя удалить последний ряд", Toast.LENGTH_SHORT).show()
            return
        }
        val row = layout.rows.getOrNull(rowIndex) ?: return
        if (rowHasProtectedKeys(row)) {
            Toast.makeText(this, "В ряду есть защищённые буквы", Toast.LENGTH_SHORT).show()
            return
        }
        darkDialogBuilder()
            .setTitle("Удалить ряд?")
            .setMessage("Ряд ${rowIndex + 1} и все его клавиши будут удалены.")
            .setPositiveButton("Удалить") { _, _ -> deleteRow(rowIndex) }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun deleteRow(rowIndex: Int) {
        val layout = currentLayout() ?: return
        if (layout.rows.size <= 1) {
            Toast.makeText(this, "Нельзя удалить последний ряд", Toast.LENGTH_SHORT).show()
            return
        }
        val row = layout.rows.getOrNull(rowIndex) ?: return
        if (rowHasProtectedKeys(row)) {
            Toast.makeText(this, "В ряду есть защищённые буквы", Toast.LENGTH_SHORT).show()
            return
        }
        pushUndo()
        layout.rows.removeAt(rowIndex)
        selectedKeyId = null
        selectedRowIndex = -1
        saveBundle()
        rebuildPreview()
    }

    private fun addRow() {
        val layout = currentLayout() ?: return
        addRowAt(layout.rows.size)
    }

    private fun addRowAt(index: Int) {
        val layout = currentLayout() ?: return
        pushUndo()
        val safeIndex = index.coerceIn(0, layout.rows.size)
        layout.rows.add(safeIndex, KeyRow(48f))
        saveBundle()
        rebuildPreview()
    }

    private fun showAddKeyDialog(targetRowIndex: Int = -1) {
        darkDialogBuilder()
            .setTitle("Добавить клавишу")
            .setItems(
                arrayOf(
                    "Символ или знак",
                    "Свой текст или фраза",
                    "Эмодзи",
                    "Спецдействие"
                )
            ) { _, which ->
                when (which) {
                    0 -> askForText("Новый символ", "Введите символ") {
                        addTextKey(it, targetRowIndex)
                    }
                    1 -> askForText("Текст или фраза", "Введите текст") {
                        addTextKey(it, targetRowIndex)
                    }
                    2 -> askForText("Эмодзи", "Введите или вставьте эмодзи") {
                        addTextKey(it, targetRowIndex)
                    }
                    3 -> showAddActionDialog(targetRowIndex)
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun askForText(title: String, hint: String, onValue: (String) -> Unit) {
        val context = darkContext()
        val input = EditText(context).apply {
            this.hint = hint
            setSingleLine(true)
            setTextColor(color(R.color.app_text_primary))
            setHintTextColor(color(R.color.app_text_secondary))
            textSize = 14f
        }
        AlertDialog.Builder(context)
            .setTitle(title)
            .setView(input)
            .setPositiveButton("Добавить") { _, _ ->
                val value = input.text.toString()
                if (value.isNotEmpty()) onValue(value)
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showAddActionDialog(targetRowIndex: Int) {
        val labels = arrayOf(
            "Shift",
            "Backspace",
            "Enter",
            "Пробел",
            "Страница ?123",
            "Вторая страница символов",
            "К буквам (АБВ)",
            "Сменить язык"
        )
        val actions = arrayOf(
            KeyActions.SHIFT,
            KeyActions.BACKSPACE,
            KeyActions.ENTER,
            KeyActions.SPACE,
            KeyActions.PAGE_SYMBOLS1,
            KeyActions.PAGE_SYMBOLS2,
            KeyActions.PAGE_LETTERS,
            KeyActions.LANGUAGE
        )
        val actionLabels = arrayOf("⇧", "⌫", "⏎", "Пробел", "?123", "=\\<", "АБВ", "🌐")
        darkDialogBuilder()
            .setTitle("Спецдействие")
            .setItems(labels) { _, which ->
                addActionKey(actionLabels[which], actions[which], targetRowIndex)
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun addTextKey(value: String, targetRowIndex: Int) {
        addKey(
            type = KeyType.SPECIAL,
            label = value,
            output = value,
            action = "",
            targetRowIndex = targetRowIndex
        )
    }

    private fun addActionKey(label: String, action: String, targetRowIndex: Int) {
        addKey(
            type = KeyType.ACTION,
            label = label,
            output = action,
            action = action,
            targetRowIndex = targetRowIndex
        )
    }

    private fun addKey(
        type: KeyType,
        label: String,
        output: String,
        action: String,
        targetRowIndex: Int = -1
    ) {
        val layout = currentLayout() ?: return
        pushUndo()
        if (layout.rows.isEmpty()) {
            layout.rows.add(KeyRow(48f))
        }
        val rowIndex = when {
            targetRowIndex in layout.rows.indices -> targetRowIndex
            selectedRowIndex in layout.rows.indices -> selectedRowIndex
            else -> layout.rows.size - 1
        }
        val row = layout.rows[rowIndex]
        val key = Key(
            id = "custom_${UUID.randomUUID()}",
            type = type,
            label = label,
            output = output,
            weight = 1.2f,
            rowHeight = row.height,
            fontSize = 18f,
            shape = KeyShape.ROUNDED,
            action = action
        )
        row.keys.add(key)
        saveBundle()
        rebuildPreview()
        selectKey(key.id, rowIndex)
    }

    private fun confirmReset() {
        dismissSheets()
        darkDialogBuilder()
            .setTitle("Сбросить к стандартной?")
            .setMessage("Все раскладки вернутся к встроенным настройкам.")
            .setPositiveButton("Сбросить") { _, _ ->
                pushUndo()
                bundle = LayoutBundle(KeyboardLayoutDefaults.all())
                currentLayoutId = KeyboardLayoutIds.RU
                selectedKeyId = null
                selectedRowIndex = -1
                layoutRepository.save(bundle!!)
                buildChips()
                rebuildPreview()
                previewScroll.scrollTo(0, 0)
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun saveBundle() {
        bundle?.let { layoutRepository.save(it) }
    }

    private fun pushUndo() {
        val current = bundle ?: return
        lastMove = null
        dismissMoveSnackbar()
        undoStack.addLast(current.copyBundle())
        while (undoStack.size > MAX_UNDO) {
            undoStack.removeFirst()
        }
        redoStack.clear()
    }

    private fun undo() {
        val previous = undoStack.removeLastOrNull()
        if (previous == null) {
            Toast.makeText(this, "Нечего отменять", Toast.LENGTH_SHORT).show()
            return
        }
        dismissSheets()
        bundle?.let { redoStack.addLast(it.copyBundle()) }
        bundle = previous
        layoutRepository.save(previous)
        if (!previous.layouts.containsKey(currentLayoutId)) {
            currentLayoutId = KeyboardLayoutIds.RU
        }
        selectedKeyId = null
        selectedRowIndex = -1
        buildChips()
        rebuildPreview()
    }

    private fun redo() {
        val next = redoStack.removeLastOrNull()
        if (next == null) {
            Toast.makeText(this, "Нечего повторять", Toast.LENGTH_SHORT).show()
            return
        }
        dismissSheets()
        bundle?.let { undoStack.addLast(it.copyBundle()) }
        bundle = next
        layoutRepository.save(next)
        if (!next.layouts.containsKey(currentLayoutId)) {
            currentLayoutId = KeyboardLayoutIds.RU
        }
        selectedKeyId = null
        selectedRowIndex = -1
        buildChips()
        rebuildPreview()
    }

    private fun createBottomSheet(layoutRes: Int): Pair<BottomSheetDialog, View> {
        val dialog = BottomSheetDialog(this, R.style.Theme_EmptyKeyboard_BottomSheet)
        val content = layoutInflater.inflate(layoutRes, null, false)
        dialog.setContentView(content)
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            sheet?.background = ColorDrawable(Color.TRANSPARENT)
        }
        dialog.window?.setDimAmount(0.55f)
        dialog.show()
        return dialog to content
    }

    private fun dismissSheets() {
        keySheetDialog?.dismiss()
        keySheetDialog = null
        rowSheetDialog?.dismiss()
        rowSheetDialog = null
    }

    private fun darkContext(): ContextThemeWrapper =
        ContextThemeWrapper(this, R.style.Theme_EmptyKeyboard_Dialog)

    private fun darkDialogBuilder(): AlertDialog.Builder =
        AlertDialog.Builder(darkContext())

    private fun editorKeyBackground(
        key: Key,
        pressed: Boolean,
        shape: KeyShape = key.shape,
        backgroundColor: String? = key.backgroundColor
    ): GradientDrawable {
        val brown = ThemeDefaults.fallback
        val defaultColor = when {
            key.type == KeyType.ACTION && key.action == KeyActions.ENTER -> brown.accentColor
            key.type == KeyType.LETTER -> brown.letterKeyColor
            else -> brown.serviceKeyColor
        }
        val defaultHex = themeColorHex(defaultColor)
        val color = if (pressed) {
            brown.pressedColor
        } else {
            parseColor(backgroundColor ?: defaultHex, defaultHex)
        }
        return GradientDrawable().apply {
            setColor(color)
            when (shape) {
                KeyShape.SQUARE -> cornerRadius = 0f
                KeyShape.CIRCLE -> cornerRadius = dp(28).toFloat()
                KeyShape.GRAVE -> {
                    val top = dp(18).toFloat()
                    val bottom = dp(2).toFloat()
                    cornerRadii = floatArrayOf(
                        top, top, top, top,
                        bottom, bottom, bottom, bottom
                    )
                }
                KeyShape.ROUNDED -> cornerRadius = dp(10).toFloat()
            }
        }
    }

    private fun validColorOrNull(value: String, old: String?): String? {
        if (value.isBlank()) return null
        return try {
            Color.parseColor(value.trim())
            value.trim()
        } catch (_: Throwable) {
            old
        }
    }

    private fun color(colorRes: Int): Int = ContextCompat.getColor(this, colorRes)

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha shl 24)

    private fun themeColorHex(value: Int): String = String.format("#%06X", 0xFFFFFF and value)

    private fun brownFallbackText(): String = themeColorHex(ThemeDefaults.fallback.textColor)

    private fun parseColor(value: String, fallback: String): Int =
        try {
            Color.parseColor(value)
        } catch (t: Throwable) {
            Color.parseColor(fallback)
        }

    internal fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            editorActive || themesActive || wallpapersActive ->
                showSettingsSection(SettingsSections.APPEARANCE)
            soundsActive ->
                showSettingsSection(SettingsSections.TYPING)
            translationActive || snippetsActive ->
                showSettingsSection(SettingsSections.TOOLS)
            voiceActive -> showSettingsSection(SettingsSections.TOOLS)
            settingsActive -> {
                when (settingsSection) {
                    null, SettingsSections.APP -> showMainScreen()
                    SettingsSections.ABOUT -> showAppSettings()
                    else -> showSettingsHub()
                }
            }
            else -> {
                @Suppress("DEPRECATION")
                super.onBackPressed()
            }
        }
    }
}
