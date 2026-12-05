package com.example.emptykeyboard

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.card.MaterialCardView

/** Тёмная ли тема сейчас — от этого зависит цвет значков в системных панелях. */
internal fun Context.isNightTheme(): Boolean =
    (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES

/**
 * Дополнительные состояния экранов: пустой список и информационная плашка.
 *
 * Вынесены из [SettingsRows], чтобы основной набор строк оставался компактным
 * и не превышал лимит в 500 строк.
 */
internal fun SettingsRows.addEmptyState(
    container: LinearLayout,
    textRes: Int,
    actionRes: Int? = null,
    onAction: (() -> Unit)? = null
) {
    val box = LinearLayout(context()).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(24), dp(24), dp(24), dp(24))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) }
    }
    box.addView(TextView(context()).apply {
        text = text(textRes)
        setTextColor(color(R.color.app_text_secondary))
        textSize = UiTokens.TEXT_HINT
        gravity = Gravity.CENTER
    })
    if (actionRes != null && onAction != null) {
        box.addView(TextView(context()).apply {
            text = text(actionRes)
            setTextColor(color(R.color.app_accent))
            textSize = UiTokens.TEXT_ROW_TITLE
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            minimumHeight = dp(UiTokens.TOUCH_MIN)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setOnClickListener { onAction() }
        })
    }
    container.addView(box)
}

/** Информационная плашка: пояснение к экрану или предупреждение. */
internal fun SettingsRows.addInfoBanner(container: LinearLayout, textRes: Int) {
    val card = MaterialCardView(context()).apply {
        setCardBackgroundColor(ContextCompat.getColor(context(), R.color.app_tile))
        radius = dp(UiTokens.RADIUS_ROW).toFloat()
        cardElevation = 0f
        setStrokeColor(color(R.color.app_card_stroke))
        setStrokeWidth(dp(1))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
    }
    card.addView(TextView(context()).apply {
        text = text(textRes)
        setTextColor(color(R.color.app_text_secondary))
        textSize = UiTokens.TEXT_HINT
        setPadding(dp(16), dp(12), dp(16), dp(12))
    })
    container.addView(card)
}

/** Фон строки с мягким ripple цвета акцента. */
internal fun rowBackground(context: Context): Drawable =
    android.graphics.drawable.RippleDrawable(
        ColorStateList.valueOf(ContextCompat.getColor(context, R.color.app_accent_soft)),
        null,
        null
    )

/** Системный фон клика без рамки — для кнопки «назад». */
internal fun borderlessBackground(context: Context): Drawable? {
    val typed = context.obtainStyledAttributes(
        intArrayOf(android.R.attr.selectableItemBackgroundBorderless)
    )
    return try {
        typed.getDrawable(0)
    } finally {
        typed.recycle()
    }
}
