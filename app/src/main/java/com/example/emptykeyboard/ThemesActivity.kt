package com.example.emptykeyboard

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup

class ThemesActivity : AppCompatActivity() {

    private enum class KeyRole { LETTER, DIGIT, SERVICE, SPACE, ENTER, SUGGESTION_SIDE, SUGGESTION_MID }

    private data class PreviewKey(val button: Button, val role: KeyRole)

    private data class ColorItem(
        val title: String,
        val get: (KeyboardTheme) -> Int,
        val update: (KeyboardTheme, Int) -> KeyboardTheme
    )

    private data class ColorCardRef(val item: ColorItem, val swatch: View, val hex: TextView)

    private var working: KeyboardTheme = ThemeDefaults.fallback
    private var editingCustomId: String? = null
    private var keyHeightDp = 48
    private var fontSp = 18
    private var updating = false

    private val previewKeys = mutableListOf<PreviewKey>()
    private val colorCards = mutableListOf<ColorCardRef>()
    private var suggestionRow: LinearLayout? = null

    private lateinit var previewKeyboard: LinearLayout
    private lateinit var colorCardsContainer: LinearLayout
    private lateinit var presetRow: LinearLayout
    private lateinit var deleteButton: Button

    companion object {

        private const val SELF_PREFS = "themes_ui"
        private const val KEY_KEY_HEIGHT = "key_height_dp"
        private const val KEY_FONT = "font_sp"

        private val COLOR_ITEMS = listOf(
            ColorItem("Фон клавиатуры", { it.colors.background }, { t, c -> t.copy(colors = t.colors.copy(background = c)) }),
            ColorItem("Буквы", { it.colors.keyFill }, { t, c -> t.copy(colors = t.colors.copy(keyFill = c)) }),
            ColorItem("Цифры", { it.colors.digitFill }, { t, c -> t.copy(colors = t.colors.copy(digitFill = c)) }),
            ColorItem("Служебные", { it.colors.specialFill }, { t, c -> t.copy(colors = t.colors.copy(specialFill = c)) }),
            ColorItem("Нажатая клавиша", { it.colors.keyFillPressed }, { t, c -> t.copy(colors = t.colors.copy(keyFillPressed = c)) }),
            ColorItem("Акцент", { it.colors.accent }, { t, c -> t.copy(colors = t.colors.copy(accent = c)) }),
            ColorItem("Текст", { it.colors.text }, { t, c -> t.copy(colors = t.colors.copy(text = c)) }),
            ColorItem("Текст служебных", { it.colors.specialText }, { t, c -> t.copy(colors = t.colors.copy(specialText = c)) }),
            ColorItem("Строка подсказок", { it.colors.suggestionBar }, { t, c -> t.copy(colors = t.colors.copy(suggestionBar = c)) }),
            ColorItem("Обводка", { it.colors.border }, { t, c -> t.copy(colors = t.colors.copy(border = c)) })
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_themes)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = false
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightNavigationBars = false

        val selfPrefs = getSharedPreferences(SELF_PREFS, MODE_PRIVATE)
        keyHeightDp = selfPrefs.getInt(KEY_KEY_HEIGHT, 48).coerceIn(28, 72)
        fontSp = selfPrefs.getInt(KEY_FONT, 18).coerceIn(10, 28)

        working = ThemeStore.current(this)

        previewKeyboard = findViewById(R.id.preview_keyboard)
        colorCardsContainer = findViewById(R.id.color_cards)
        presetRow = findViewById(R.id.preset_row)
        deleteButton = findViewById(R.id.btn_delete)

        applySystemInsets()
        buildPreview()
        buildColorCards()
        wireSliders()
        wireShapeChips()
        wirePanel()
        refreshAll()
    }

    private fun applySystemInsets() {
        val scroll = findViewById<View>(R.id.themes_scroll)
        val panel = findViewById<View>(R.id.bottom_panel)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(0, bars.top, 0, 0)
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(panel) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(dp(16), dp(10), dp(16), bars.bottom + dp(10))
            insets
        }
        ViewCompat.requestApplyInsets(scroll)
        ViewCompat.requestApplyInsets(panel)
    }

    // ---------- Preview ----------

    private fun buildPreview() {
        previewKeyboard.removeAllViews()
        previewKeys.clear()

        val suggestion = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(working.gap.toInt().coerceAtLeast(0)) + dp(2) }
        }
        suggestionRow = suggestion
        val words = listOf("это", "привет", "очень")
        for (index in 0 until 3) {
            val role = if (index == 1) KeyRole.SUGGESTION_MID else KeyRole.SUGGESTION_SIDE
            val button = createPreviewButton(role, 1f)
            button.text = words[index]
            button.textSize = (fontSp - 4).coerceAtLeast(11).toFloat()
            suggestion.addView(button)
        }
        previewKeyboard.addView(suggestion)

        addPreviewRow("1234567890".map { it.toString() }, KeyRole.DIGIT, 1f)
        addPreviewRow(listOf("й", "ц", "у", "к", "е", "н", "г", "ш", "щ", "з", "х"), KeyRole.LETTER, 1f)
        addPreviewRow(listOf("ф", "ы", "в", "а", "п", "р", "о", "л", "д", "ж", "э"), KeyRole.LETTER, 1f)

        val row3 = newPreviewRow()
        row3.addView(createPreviewButton(KeyRole.SERVICE, 1.5f).apply { text = "⇧" })
        for (label in listOf("я", "ч", "с", "м", "и", "т", "ь", "б", "ю")) {
            row3.addView(createPreviewButton(KeyRole.LETTER, 1f).apply { text = label })
        }
        row3.addView(createPreviewButton(KeyRole.SERVICE, 1.5f).apply { text = "⌫" })
        previewKeyboard.addView(row3)

        val bottom = newPreviewRow()
        bottom.addView(createPreviewButton(KeyRole.SERVICE, 1.3f).apply { text = "?123" })
        bottom.addView(createPreviewButton(KeyRole.SERVICE, 1f).apply { text = "," })
        bottom.addView(createPreviewButton(KeyRole.SPACE, 3f).apply { text = "Русский" })
        bottom.addView(createPreviewButton(KeyRole.SERVICE, 1f).apply { text = "?" })
        bottom.addView(createPreviewButton(KeyRole.ENTER, 1.4f).apply { text = "⏎" })
        previewKeyboard.addView(bottom)
    }

    private fun addPreviewRow(labels: List<String>, role: KeyRole, weight: Float) {
        val row = newPreviewRow()
        for (label in labels) {
            row.addView(createPreviewButton(role, weight).apply { text = label })
        }
        previewKeyboard.addView(row)
    }

    private fun newPreviewRow(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

    private fun createPreviewButton(role: KeyRole, weight: Float): Button {
        val button = Button(this).apply {
            isAllCaps = false
            minWidth = 0
            minHeight = 0
            setPadding(dp(2), 0, dp(2), 0)
            textSize = fontSp.toFloat()
            layoutParams = LinearLayout.LayoutParams(0, dp(keyHeightDp), weight)
        }
        previewKeys.add(PreviewKey(button, role))
        return button
    }

    private fun previewCornerRadiusPx(): Float =
        when (working.shape) {
            "circle" -> dp(28).toFloat()
            "square" -> 0f
            else -> dp(working.cornerRadius.toInt().coerceIn(0, 40)).toFloat()
        }

    private fun previewKeyColor(role: KeyRole): Int = when (role) {
        KeyRole.LETTER -> working.colors.keyFill
        KeyRole.DIGIT -> working.colors.digitFill
        KeyRole.SERVICE, KeyRole.SPACE -> working.colors.specialFill
        KeyRole.ENTER -> working.colors.accent
        KeyRole.SUGGESTION_SIDE -> working.colors.suggestionBar
        KeyRole.SUGGESTION_MID -> working.colors.accent
    }

    private fun previewTextColor(role: KeyRole): Int {
        val preferred = when (role) {
            KeyRole.SERVICE, KeyRole.SPACE, KeyRole.SUGGESTION_MID -> working.colors.specialText
            else -> working.colors.text
        }
        return Contrast.readableOn(previewKeyColor(role), preferred)
    }

    private fun refreshPreview() {
        previewKeyboard.background = GradientDrawable().apply {
            setColor(working.colors.background)
            cornerRadius = dp(16).toFloat()
        }
        val g = dp(working.gap.toInt().coerceAtLeast(0))
        suggestionRow?.let { row ->
            row.background = GradientDrawable().apply {
                setColor(working.colors.suggestionBar)
                cornerRadius = previewCornerRadiusPx().coerceAtMost(dp(10).toFloat())
            }
            (row.layoutParams as LinearLayout.LayoutParams).setMargins(0, 0, 0, g + dp(2))
        }
        for (entry in previewKeys) {
            val button = entry.button
            button.setTextColor(previewTextColor(entry.role))
            button.textSize = if (entry.role == KeyRole.SUGGESTION_SIDE || entry.role == KeyRole.SUGGESTION_MID) {
                (fontSp - 4).coerceAtLeast(11).toFloat()
            } else {
                fontSp.toFloat()
            }
            button.background = GradientDrawable().apply {
                setColor(previewKeyColor(entry.role))
                cornerRadius = previewCornerRadiusPx()
            }
            val lp = button.layoutParams as LinearLayout.LayoutParams
            lp.setMargins(g, g, g, g)
            lp.height = dp(keyHeightDp)
            button.layoutParams = lp
        }
    }

    // ---------- Color cards ----------

    private fun buildColorCards() {
        colorCardsContainer.removeAllViews()
        colorCards.clear()
        for (item in COLOR_ITEMS) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                foreground = selectableForeground()
                background = rounded(R.color.app_card, dp(14).toFloat())
                setPadding(dp(14), dp(10), dp(14), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            val title = TextView(this).apply {
                text = item.title
                textSize = 16f
                setTextColor(appColor(R.color.app_text_primary))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val swatch = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) }
            }
            val hex = TextView(this).apply {
                textSize = 14f
                setTextColor(appColor(R.color.app_text_secondary))
                typeface = Typeface.MONOSPACE
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(title)
            row.addView(swatch)
            row.addView(hex)
            row.setOnClickListener { showColorPickerSheet(item) }
            colorCardsContainer.addView(row)
            colorCards.add(ColorCardRef(item, swatch, hex))
        }
    }

    private fun selectableForeground(): android.graphics.drawable.Drawable? =
        try {
            val a = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
            val d = a.getDrawable(0)
            a.recycle()
            d
        } catch (_: Throwable) {
            null
        }

    private fun refreshColorCards() {
        for (card in colorCards) {
            val color = card.item.get(working)
            card.swatch.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                setStroke(dp(1), appColor(R.color.app_card_stroke))
            }
            card.hex.text = colorToHex(color)
        }
    }

    private fun colorToHex(color: Int): String = String.format("#%06X", 0xFFFFFF and color)

    // ---------- HSV color picker sheet ----------

    private fun showColorPickerSheet(item: ColorItem) {
        val dialog = BottomSheetDialog(this, R.style.Theme_EmptyKeyboard_BottomSheet)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(20))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val grabber = View(this).apply {
            background = rounded(R.color.app_card_stroke, dp(2).toFloat())
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12)
            }
        }
        root.addView(grabber)

        root.addView(TextView(this).apply {
            text = item.title
            textSize = 18f
            setTextColor(appColor(R.color.app_text_primary))
            setTypeface(typeface, Typeface.BOLD)
        })

        val hsv = floatArrayOf(0f, 0f, 1f)
        Color.colorToHSV(item.get(working), hsv)
        val current = intArrayOf(item.get(working))
        var syncing = false

        val palette = HsvPaletteView(this).apply {
            hue = hsv[0]
            saturation = hsv[1]
        }
        val paletteFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(190)
            ).apply { topMargin = dp(12) }
        }
        paletteFrame.addView(palette, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        root.addView(paletteFrame)

        val brightnessRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }
        val brightnessLabel = TextView(this).apply {
            text = "Яркость"
            textSize = 14f
            setTextColor(appColor(R.color.app_text_secondary))
            layoutParams = LinearLayout.LayoutParams(dp(78), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val brightnessSeek = SeekBar(this).apply {
            max = 100
            progress = (hsv[2] * 100).toInt().coerceIn(0, 100)
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            progressTintList = android.content.res.ColorStateList.valueOf(appColor(R.color.app_accent))
            thumbTintList = android.content.res.ColorStateList.valueOf(appColor(R.color.app_accent))
        }
        val brightnessValue = TextView(this).apply {
            textSize = 14f
            setTextColor(appColor(R.color.app_text_primary))
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            layoutParams = LinearLayout.LayoutParams(dp(48), LinearLayout.LayoutParams.WRAP_CONTENT)
            text = "${brightnessSeek.progress}%"
        }
        brightnessRow.addView(brightnessLabel)
        brightnessRow.addView(brightnessSeek)
        brightnessRow.addView(brightnessValue)
        root.addView(brightnessRow)

        val hexRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        val hexLabel = TextView(this).apply {
            text = "HEX"
            textSize = 14f
            setTextColor(appColor(R.color.app_text_secondary))
            layoutParams = LinearLayout.LayoutParams(dp(78), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val hexInput = EditText(this).apply {
            setText(colorToHex(current[0]))
            setTextColor(appColor(R.color.app_text_primary))
            setHintTextColor(appColor(R.color.app_text_secondary))
            hint = "#RRGGBB"
            textSize = 14f
            typeface = Typeface.MONOSPACE
            setSingleLine(true)
            background = rounded(R.color.app_tile, dp(10).toFloat())
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        hexRow.addView(hexLabel)
        hexRow.addView(hexInput)
        root.addView(hexRow)

        val applyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        val previewCircle = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(current[0])
                setStroke(dp(2), appColor(R.color.app_card_stroke))
            }
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        }
        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f)
        }
        val doneButton = Button(this).apply {
            text = "Готово"
            isAllCaps = false
            textSize = 14f
            setTextColor(appColor(R.color.app_on_accent))
            setTypeface(typeface, Typeface.BOLD)
            setSingleLine(true)
            background = rounded(R.color.app_accent, dp(14).toFloat())
            layoutParams = LinearLayout.LayoutParams(dp(132), dp(48))
        }
        applyRow.addView(previewCircle)
        applyRow.addView(spacer)
        applyRow.addView(doneButton)
        root.addView(applyRow)

        fun pushColor(color: Int, updateHex: Boolean, updateSeek: Boolean) {
            current[0] = color
            previewCircle.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                setStroke(dp(2), appColor(R.color.app_card_stroke))
            }
            if (updateHex) {
                syncing = true
                hexInput.setText(colorToHex(color))
                hexInput.setSelection(hexInput.text?.length ?: 0)
                syncing = false
            }
            if (updateSeek) {
                syncing = true
                brightnessSeek.progress = (hsv[2] * 100).toInt().coerceIn(0, 100)
                brightnessValue.text = "${brightnessSeek.progress}%"
                syncing = false
            }
            working = item.update(working, color)
            saveWorking()
        }

        palette.onColorChanged = { h, s ->
            hsv[0] = h
            hsv[1] = s
            pushColor(Color.HSVToColor(hsv), updateHex = true, updateSeek = false)
        }
        brightnessSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || syncing) return
                hsv[2] = progress / 100f
                brightnessValue.text = "$progress%"
                pushColor(Color.HSVToColor(hsv), updateHex = true, updateSeek = false)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        hexInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncing) return
                val text = s?.toString()?.trim() ?: return
                val parsed = try {
                    Color.parseColor(text)
                } catch (_: Throwable) {
                    return
                }
                Color.colorToHSV(parsed, hsv)
                palette.hue = hsv[0]
                palette.saturation = hsv[1]
                palette.invalidate()
                pushColor(parsed, updateHex = false, updateSeek = true)
            }
        })
        doneButton.setOnClickListener { dialog.dismiss() }

        dialog.setContentView(root)
        dialog.show()
    }

    // ---------- Preset cards ----------

    private fun buildPresetCards() {
        presetRow.removeAllViews()
        val entries = ThemeStore.builtInThemes(this) + ThemeStore.userThemes(this)
        for ((index, theme) in entries.withIndex()) {
            if (index > 0) {
                presetRow.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(10), dp(1))
                })
            }
            presetRow.addView(createPresetCard(theme))
        }
    }

    private fun createPresetCard(theme: KeyboardTheme): FrameLayout {
        val selected = theme.id == working.id
        val card = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(96), dp(64))
            isClickable = true
            isFocusable = true
            foreground = selectableForeground()
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(theme.colors.background)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(if (selected) 2 else 1), appColor(if (selected) R.color.app_accent else R.color.app_card_stroke))
            }
            setOnClickListener { selectTheme(theme) }
            contentDescription = theme.name
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        row1.addView(miniBar(theme.colors.keyFill, 18, 10))
        row1.addView(miniBar(theme.colors.keyFill, 18, 10))
        row1.addView(miniBar(theme.colors.specialFill, 18, 10))
        content.addView(row1)
        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(3) }
        }
        row2.addView(miniBar(theme.colors.specialFill, 26, 10))
        row2.addView(miniBar(theme.colors.accent, 16, 10))
        content.addView(row2)
        val name = TextView(this).apply {
            text = theme.name
            textSize = 14f
            setTextColor(theme.colors.text)
            gravity = Gravity.CENTER
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(3) }
        }
        content.addView(name)
        card.addView(content, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        val check = TextView(this).apply {
            text = "✓"
            textSize = 14f
            setTextColor(appColor(R.color.app_accent))
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            visibility = if (selected) View.VISIBLE else View.GONE
            layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(3)
                marginEnd = dp(4)
            }
        }
        card.addView(check)
        return card
    }

    private fun miniBar(color: Int, widthDp: Int, heightDp: Int): View =
        View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(color)
                cornerRadius = dp(4).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(dp(widthDp), dp(heightDp)).apply {
                marginStart = dp(2)
                marginEnd = dp(2)
            }
        }

    private fun selectTheme(theme: KeyboardTheme) {
        working = theme
        val profilesWereOn = ThemeProfiles.isEnabled(this)
        if (theme.isCustom) {
            editingCustomId = theme.id
            ThemeStore.selectUser(this, theme.id)
        } else {
            editingCustomId = null
            ThemeStore.selectBuiltIn(this, theme.id)
        }
        refreshAll()
        val message = if (profilesWereOn) {
            "Тема: ${theme.name}. Профили «День/Ночь» выключены"
        } else {
            "Тема: ${theme.name}"
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    // ---------- Sliders, chips, bottom panel ----------

    private fun wireSliders() {
        val radiusSeek = findViewById<SeekBar>(R.id.sb_radius)
        val radiusValue = findViewById<TextView>(R.id.tv_radius_value)
        radiusSeek.setOnSeekBarChangeListener(seekListener { progress, fromUser ->
            if (!fromUser) return@seekListener
            radiusValue.text = "${progress}dp"
            working = working.copy(key = working.key.copy(radius = progress.toFloat()))
            saveWorking()
        })

        val gapSeek = findViewById<SeekBar>(R.id.sb_gap)
        val gapValue = findViewById<TextView>(R.id.tv_gap_value)
        gapSeek.setOnSeekBarChangeListener(seekListener { progress, fromUser ->
            if (!fromUser) return@seekListener
            gapValue.text = "${progress}dp"
            working = working.copy(key = working.key.copy(gap = progress.toFloat()))
            saveWorking()
        })

        val heightSeek = findViewById<SeekBar>(R.id.sb_key_height)
        val heightValue = findViewById<TextView>(R.id.tv_key_height_value)
        heightSeek.setOnSeekBarChangeListener(seekListener { progress, fromUser ->
            if (!fromUser) return@seekListener
            keyHeightDp = 28 + progress
            heightValue.text = "${keyHeightDp}dp"
            getSharedPreferences(SELF_PREFS, MODE_PRIVATE).edit().putInt(KEY_KEY_HEIGHT, keyHeightDp).apply()
            refreshPreview()
        })

        val fontSeek = findViewById<SeekBar>(R.id.sb_font)
        val fontValue = findViewById<TextView>(R.id.tv_font_value)
        fontSeek.setOnSeekBarChangeListener(seekListener { progress, fromUser ->
            if (!fromUser) return@seekListener
            fontSp = 10 + progress
            fontValue.text = "${fontSp}sp"
            getSharedPreferences(SELF_PREFS, MODE_PRIVATE).edit().putInt(KEY_FONT, fontSp).apply()
            refreshPreview()
        })
    }

    private fun seekListener(onChange: (Int, Boolean) -> Unit): SeekBar.OnSeekBarChangeListener =
        object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) =
                onChange(progress, fromUser)
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        }

    private fun wireShapeChips() {
        val chipGroup = findViewById<ChipGroup>(R.id.shape_chips)
        val chipRounded = findViewById<Chip>(R.id.chip_rounded)
        val chipCircle = findViewById<Chip>(R.id.chip_circle)
        val chipSquare = findViewById<Chip>(R.id.chip_square)
        for (chip in listOf(chipRounded, chipCircle, chipSquare)) {
            chip.chipBackgroundColor = android.content.res.ColorStateList(
                arrayOf(
                    intArrayOf(android.R.attr.state_checked),
                    intArrayOf()
                ),
                intArrayOf(appColor(R.color.app_accent), appColor(R.color.app_tile))
            )
            chip.setTextColor(android.content.res.ColorStateList(
                arrayOf(
                    intArrayOf(android.R.attr.state_checked),
                    intArrayOf()
                ),
                intArrayOf(appColor(R.color.app_on_accent), appColor(R.color.app_text_primary))
            ))
            chip.chipStrokeColor = android.content.res.ColorStateList.valueOf(appColor(R.color.app_card_stroke))
            chip.chipStrokeWidth = dp(1).toFloat()
            chip.setEnsureMinTouchTargetSize(false)
            chip.isAllCaps = false
        }
        chipGroup.setOnCheckedStateChangeListener { _, checkedIds ->
            if (updating) return@setOnCheckedStateChangeListener
            val shape = when (checkedIds.firstOrNull()) {
                R.id.chip_circle -> "circle"
                R.id.chip_square -> "square"
                else -> "rounded"
            }
            working = working.copy(key = working.key.copy(shape = shape))
            saveWorking()
        }
    }

    private fun wirePanel() {
        val saveButton = findViewById<Button>(R.id.btn_save_custom)
        val resetButton = findViewById<Button>(R.id.btn_reset)
        saveButton.background = rounded(R.color.app_accent, dp(14).toFloat())
        resetButton.background = rounded(R.color.app_card, dp(14).toFloat()).apply { setStroke(dp(1), appColor(R.color.app_card_stroke)) }
        deleteButton.background = rounded(R.color.app_danger, dp(14).toFloat())
        saveButton.setOnClickListener { showSaveDialog() }
        resetButton.setOnClickListener {
            working = ThemeStore.current(this)
            editingCustomId = null
            refreshAll()
            Toast.makeText(this, "Изменения сброшены", Toast.LENGTH_SHORT).show()
        }
        deleteButton.setOnClickListener { confirmDelete() }
    }

    private fun showSaveDialog() {
        val input = EditText(this).apply {
            hint = "Название темы"
            setTextColor(appColor(R.color.app_text_primary))
            setHintTextColor(appColor(R.color.app_text_secondary))
            setSingleLine(true)
            textSize = 16f
        }
        val container = FrameLayout(this).apply {
            setPadding(dp(20), dp(4), dp(20), 0)
            addView(input)
        }
        AlertDialog.Builder(this, R.style.Theme_EmptyKeyboard_Dialog)
            .setTitle("Сохранить как свою")
            .setView(container)
            .setPositiveButton("Сохранить") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) {
                    Toast.makeText(this, "Введите название", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val id = "user_${System.currentTimeMillis()}"
                val theme = working.copy(
                    id = id,
                    name = name,
                    category = ThemeDefaults.USER_CATEGORY,
                    isCustom = true
                )
                val stored = ThemeStore.saveUserTheme(this, theme)
                working = stored
                editingCustomId = stored.id
                refreshAll()
                Toast.makeText(this, "Сохранено: $name", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun confirmDelete() {
        val theme = working
        if (!theme.isCustom) return
        AlertDialog.Builder(this, R.style.Theme_EmptyKeyboard_Dialog)
            .setTitle("Удалить тему?")
            .setMessage("«${theme.name}» будет удалена безвозвратно.")
            .setPositiveButton("Удалить") { _, _ ->
                ThemeStore.deleteUserTheme(this, theme.id)
                working = ThemeStore.current(this)
                editingCustomId = null
                refreshAll()
                Toast.makeText(this, "Удалено: ${theme.name}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    // ---------- Refresh ----------

    private fun refreshAll() {
        refreshPreview()
        refreshColorCards()
        refreshSliders()
        refreshChips()
        buildPresetCards()
        refreshPanel()
    }

    private fun refreshSliders() {
        updating = true
        findViewById<SeekBar>(R.id.sb_radius).progress = working.cornerRadius.toInt().coerceIn(0, 40)
        findViewById<TextView>(R.id.tv_radius_value).text = "${working.cornerRadius.toInt()}dp"
        findViewById<SeekBar>(R.id.sb_gap).progress = working.gap.toInt().coerceIn(0, 10)
        findViewById<TextView>(R.id.tv_gap_value).text = "${working.gap.toInt()}dp"
        findViewById<SeekBar>(R.id.sb_key_height).progress = (keyHeightDp - 28).coerceIn(0, 44)
        findViewById<TextView>(R.id.tv_key_height_value).text = "${keyHeightDp}dp"
        findViewById<SeekBar>(R.id.sb_font).progress = (fontSp - 10).coerceIn(0, 18)
        findViewById<TextView>(R.id.tv_font_value).text = "${fontSp}sp"
        updating = false
    }

    private fun refreshChips() {
        updating = true
        val chipGroup = findViewById<ChipGroup>(R.id.shape_chips)
        val target = when (working.shape) {
            "circle" -> R.id.chip_circle
            "square" -> R.id.chip_square
            else -> R.id.chip_rounded
        }
        chipGroup.check(target)
        updating = false
    }

    private fun refreshPanel() {
        deleteButton.visibility = if (working.isCustom) View.VISIBLE else View.GONE
    }

    private fun saveWorking() {
        val t = working.copy(isCustom = true)
        val customId = editingCustomId
        val stored = if (customId != null) {
            ThemeStore.saveUserTheme(this, t.copy(id = customId))
        } else {
            ThemeStore.saveUserTheme(this, t.copy(id = "user_${System.currentTimeMillis()}"))
        }
        working = stored
        editingCustomId = stored.id
        refreshPreview()
        refreshColorCards()
        refreshPanel()
    }

    // ---------- Helpers ----------

    private fun appColor(colorRes: Int): Int = ContextCompat.getColor(this, colorRes)

    private fun rounded(colorRes: Int, radius: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(appColor(colorRes))
            cornerRadius = radius
        }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()
}
