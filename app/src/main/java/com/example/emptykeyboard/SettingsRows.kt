package com.example.emptykeyboard

import android.content.res.ColorStateList
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * Общие строки экранов настроек.
 *
 * Раньше эти строки собирались прямо в MainActivity. Теперь один набор
 * помощников используют все разделы: переключатель, выбор из списка,
 * переход, ползунок и заголовок группы.
 */
internal class SettingsRows(private val activity: MainActivity) {

    fun dp(value: Int): Int = activity.dp(value)

    fun color(res: Int): Int = ContextCompat.getColor(activity, res)

    fun text(res: Int, vararg args: Any): String = activity.getString(res, *args)

    fun context(): MainActivity = activity

    fun dialog(): AlertDialog.Builder = activity.mainDialogBuilder()

    /**
     * Каркас экрана: шапка с «назад», заголовок и прокручиваемое тело.
     *
     * Экраны разделов строятся кодом, как и остальные динамические экраны
     * приложения: отдельный XML на каждый раздел не нужен.
     */
    fun screen(
        title: String,
        onBack: () -> Unit,
        content: (LinearLayout) -> Unit
    ) {
        activity.applyMainSystemBars()
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.app_background))
        }

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(UiTokens.HEADER_HEIGHT)
            setPadding(
                dp(UiTokens.HEADER_PADDING_START),
                dp(UiTokens.SPACE_S),
                dp(UiTokens.HEADER_PADDING_END),
                dp(UiTokens.SPACE_S)
            )
        }
        val back = ImageButton(activity).apply {
            setImageResource(R.drawable.ic_arrow_back)
            imageTintList = ColorStateList.valueOf(color(R.color.app_text_primary))
            background = borderlessBackground(activity)
            contentDescription = text(R.string.settings_back)
            minimumWidth = dp(UiTokens.TOUCH_MIN)
            minimumHeight = dp(UiTokens.TOUCH_MIN)
            setPadding(dp(UiTokens.SPACE_M), dp(UiTokens.SPACE_M), dp(UiTokens.SPACE_M), dp(UiTokens.SPACE_M))
            setOnClickListener { onBack() }
        }
        header.addView(back)

        header.addView(TextView(activity).apply {
            this.text = title
            setTextColor(color(R.color.app_text_primary))
            textSize = UiTokens.TEXT_SCREEN_TITLE
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            ).apply { marginStart = dp(UiTokens.SPACE_XS) }
        })

        root.addView(header)

        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            overScrollMode = View.OVER_SCROLL_NEVER
            isFillViewport = true
            isVerticalScrollBarEnabled = false
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                dp(UiTokens.SCREEN_PADDING_H),
                dp(UiTokens.SCREEN_PADDING_TOP),
                dp(UiTokens.SCREEN_PADDING_H),
                dp(UiTokens.SCREEN_PADDING_BOTTOM)
            )
        }
        content(body)
        scroll.addView(body)
        root.addView(scroll)

        activity.setContentView(root)
        applyInsets(root)
    }

    private fun applyInsets(root: View) {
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

    /** Карточка-контейнер для группы строк. */
    fun card(container: LinearLayout, topMarginDp: Int = 0): LinearLayout {
        val card = MaterialCardView(activity).apply {
            setCardBackgroundColor(ColorStateList.valueOf(color(R.color.app_card)))
            radius = dp(UiTokens.RADIUS_CARD).toFloat()
            cardElevation = 0f
            setStrokeColor(color(R.color.app_card_stroke))
            setStrokeWidth(dp(1))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                if (topMarginDp > 0) topMargin = dp(topMarginDp)
            }
        }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                dp(UiTokens.SPACE_L),
                dp(UiTokens.SPACE_S),
                dp(UiTokens.SPACE_L),
                dp(UiTokens.SPACE_S)
            )
        }
        card.addView(content)
        container.addView(card)
        return content
    }

    /** Заголовок группы: «ЭФФЕКТЫ НАЖАТИЯ». */
    fun addSection(container: LinearLayout, titleRes: Int) {
        container.addView(TextView(activity).apply {
            text = text(titleRes)
            setTextColor(color(R.color.app_text_secondary))
            textSize = UiTokens.TEXT_GROUP_TITLE
            letterSpacing = 0.08f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(UiTokens.SPACE_XL), 0, dp(UiTokens.SPACE_S))
        })
    }

    /** Пояснение под группой строк. */
    fun addHint(container: LinearLayout, textRes: Int) {
        container.addView(TextView(activity).apply {
            text = text(textRes)
            setTextColor(color(R.color.app_text_secondary))
            textSize = UiTokens.TEXT_HINT
            setPadding(dp(UiTokens.SPACE_XS), dp(UiTokens.SPACE_S), dp(UiTokens.SPACE_XS), dp(2))
        })
    }

    /** Разделитель между строками одной группы. */
    fun addDivider(container: LinearLayout) {
        container.addView(View(activity).apply {
            setBackgroundColor(color(R.color.app_card_stroke))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(UiTokens.DIVIDER_HEIGHT)
            )
        })
    }

    /**
     * Строка добавляется в группу с разделителем сверху, чтобы внутри
     * карточки был один ритм, а не слипшиеся подписи.
     */
    private fun addRow(container: LinearLayout, row: View) {
        if (container.childCount > 0) addDivider(container)
        container.addView(row)
    }

    /** Обычная строка со списком вариантов. */
    fun addChoice(
        container: LinearLayout,
        titleRes: Int,
        hintRes: Int,
        options: List<Pair<String, String>>,
        selectedValue: String,
        onSelected: (String) -> Unit
    ) {
        var currentValue = selectedValue
        val row = rowRoot()
        val texts = textColumn()
        texts.addView(titleView(titleRes))
        val hint = TextView(activity).apply {
            setTextColor(color(R.color.app_text_secondary))
            textSize = UiTokens.TEXT_HINT
        }
        texts.addView(hint)
        row.addView(texts)
        row.addView(arrow(titleRes))
        addRow(container, row)

        fun currentLabel(): String =
            options.firstOrNull { it.first == currentValue }?.second
                ?: options.firstOrNull()?.second.orEmpty()

        hint.text = text(hintRes, currentLabel())

        row.setOnClickListener {
            val labels = options.map { it.second }.toTypedArray()
            val checked = options.indexOfFirst { it.first == currentValue }
            dialog()
                .setTitle(text(titleRes))
                .setSingleChoiceItems(labels, checked) { alert, which ->
                    val value = options.getOrNull(which)?.first ?: return@setSingleChoiceItems
                    currentValue = value
                    hint.text = text(hintRes, currentLabel())
                    onSelected(value)
                    alert.dismiss()
                }
                .setNegativeButton(text(R.string.main_cancel), null)
                .show()
        }
    }

    /** Строка-действие: заголовок, подпись и стрелка. Возвращает подпись. */
    fun addAction(
        container: LinearLayout,
        titleRes: Int,
        hint: CharSequence,
        onClick: () -> Unit
    ): TextView {
        val row = rowRoot()
        val texts = textColumn()
        texts.addView(titleView(titleRes))
        val hintView = TextView(activity).apply {
            text = hint
            setTextColor(color(R.color.app_text_secondary))
            textSize = UiTokens.TEXT_HINT
        }
        texts.addView(hintView)
        row.addView(texts)
        row.addView(arrow(titleRes))
        row.setOnClickListener { onClick() }
        addRow(container, row)
        return hintView
    }

    /** Строка-переход с иконкой: заголовок, подпись и стрелка. */
    fun addNavRow(
        container: LinearLayout,
        iconRes: Int,
        titleRes: Int,
        hintRes: Int,
        onClick: () -> Unit
    ) {
        val row = rowRoot()
        val icon = ImageView(activity).apply {
            setImageResource(iconRes)
            imageTintList = ColorStateList.valueOf(color(R.color.app_accent))
            layoutParams = LinearLayout.LayoutParams(
                dp(UiTokens.ICON_ROW),
                dp(UiTokens.ICON_ROW)
            ).apply { marginEnd = dp(UiTokens.SPACE_M) }
            contentDescription = text(titleRes)
        }
        row.addView(icon)
        val texts = textColumn()
        texts.addView(titleView(titleRes))
        texts.addView(TextView(activity).apply {
            text = text(hintRes)
            setTextColor(color(R.color.app_text_secondary))
            textSize = UiTokens.TEXT_HINT
        })
        row.addView(texts)
        row.addView(arrow(titleRes))
        row.setOnClickListener { onClick() }
        addRow(container, row)
    }

    /** Строка с переключателем и подписью. */
    fun addSwitch(
        container: LinearLayout,
        titleRes: Int,
        hintRes: Int,
        initialChecked: Boolean,
        onChanged: (Boolean) -> Unit
    ): MaterialSwitch {
        val row = rowRoot()
        val texts = textColumn()
        texts.addView(titleView(titleRes))
        texts.addView(TextView(activity).apply {
            text = text(hintRes)
            setTextColor(color(R.color.app_text_secondary))
            textSize = UiTokens.TEXT_HINT
        })
        val switch = MaterialSwitch(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            minimumHeight = dp(UiTokens.TOUCH_MIN)
            minimumWidth = dp(UiTokens.TOUCH_MIN)
            thumbTintList = ContextCompat.getColorStateList(
                activity,
                R.color.switch_thumb_tint
            )
            trackTintList = ContextCompat.getColorStateList(
                activity,
                R.color.switch_track_tint
            )
            contentDescription = text(titleRes)
            isChecked = initialChecked
        }
        row.addView(texts)
        row.addView(switch)
        addRow(container, row)
        switch.setOnCheckedChangeListener { _, checked -> onChanged(checked) }
        return switch
    }

    /** Строка с ползунком: подпись обновляется при движении. */
    fun addSlider(
        container: LinearLayout,
        titleRes: Int,
        value: Int,
        min: Int,
        max: Int,
        step: Int,
        hintFor: (Int) -> CharSequence,
        onChanged: (Int) -> Unit,
        onFinished: ((Int) -> Unit)? = null
    ) {
        val safeStep = step.coerceAtLeast(1)
        val safeMin = min
        val safeMax = if (max <= min) min + safeStep else max
        val clamped = value.coerceIn(safeMin, safeMax)
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = dp(UiTokens.ROW_MIN_HEIGHT)
            setPadding(0, dp(UiTokens.SPACE_XS), 0, dp(UiTokens.SPACE_XS))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val title = titleView(titleRes)
        val hint = TextView(activity).apply {
            text = hintFor(clamped)
            setTextColor(color(R.color.app_text_secondary))
            textSize = UiTokens.TEXT_HINT
        }
        val seek = SeekBar(activity).apply {
            this.max = (safeMax - safeMin) / safeStep
            progress = ((clamped - safeMin) / safeStep).coerceIn(0, this.max)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        row.addView(title)
        row.addView(hint)
        row.addView(seek)
        addRow(container, row)

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val current = safeMin + progress * safeStep
                hint.text = hintFor(current)
                if (fromUser) onChanged(current)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val progress = seekBar?.progress ?: return
                onFinished?.invoke(safeMin + progress * safeStep)
            }
        })
    }

    /** Строка без действия: название и значение (версия, статус). */
    fun addInfo(container: LinearLayout, title: CharSequence, value: CharSequence) {
        addStatusView(container, title).text = value
    }

    /** Строка статуса: возвращает поле значения, чтобы его можно было обновить. */
    fun addStatus(container: LinearLayout, titleRes: Int): TextView =
        addStatusView(container, text(titleRes))

    private fun addStatusView(container: LinearLayout, title: CharSequence): TextView {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = dp(UiTokens.ROW_MIN_HEIGHT)
            setPadding(0, dp(UiTokens.SPACE_XS), 0, dp(UiTokens.SPACE_XS))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        row.addView(TextView(activity).apply {
            text = title
            setTextColor(color(R.color.app_text_primary))
            textSize = UiTokens.TEXT_ROW_TITLE
        })
        val value = TextView(activity).apply {
            setTextColor(color(R.color.app_text_secondary))
            textSize = UiTokens.TEXT_HINT
        }
        row.addView(value)
        addRow(container, row)
        return value
    }

    private fun rowRoot(): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(UiTokens.ROW_MIN_HEIGHT)
        setPadding(0, dp(UiTokens.SPACE_XS), 0, dp(UiTokens.SPACE_XS))
        background = rowBackground(activity)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun textColumn(): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            0,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            1f
        )
    }

    private fun titleView(titleRes: Int): TextView = TextView(activity).apply {
        text = text(titleRes)
        setTextColor(color(R.color.app_text_primary))
        textSize = UiTokens.TEXT_ROW_TITLE
    }

    private fun arrow(titleRes: Int): ImageView = ImageView(activity).apply {
        setImageResource(R.drawable.ic_chevron_right)
        imageTintList = ContextCompat.getColorStateList(
            activity,
            R.color.app_text_secondary
        )
        contentDescription = text(titleRes)
    }
}
