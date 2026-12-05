package com.example.emptykeyboard

import android.app.Activity
import android.graphics.Typeface
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.view.ContextThemeWrapper

/**
 * Отладочная панель конвейера подсказок.
 *
 * Панель скрыта: открывается долгим нажатием на строку с версией на главном
 * экране приложения. Показывает, что конвейер посчитал: кандидатов, оценки
 * по каждому источнику и время каждого этапа.
 *
 * Данные берутся из `SuggestionDebugStore`: приложение и служба клавиатуры
 * живут в одном процессе, поэтому снимок последнего расчёта доступен прямо.
 */
internal object SuggestionDebugPanel {

    /**
     * Показать панель с последним расчётом конвейера.
     */
    fun show(activity: Activity) {
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 16), dp(activity, 12), dp(activity, 16), dp(activity, 12))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val text = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
            text = report()
        }
        val scroll = ScrollView(activity).apply {
            addView(text)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        content.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(activity, 380),
                1f
            )
        )

        val dialog = AlertDialog.Builder(
            ContextThemeWrapper(activity, R.style.Theme_EmptyKeyboard_Dialog_Main)
        )
            .setTitle("Конвейер подсказок")
            .setView(content)
            .setPositiveButton("Закрыть", null)
            .setNeutralButton("Обновить") { _, _ ->
                show(activity)
            }
            .create()
        dialog.show()
    }

    /**
     * Текст отчёта: состояние расчёта, кандидаты с оценками по источникам и
     * время каждого этапа.
     */
    private fun report(): String {
        val snapshot = SuggestionDebugStore.snapshot
        if (snapshot == null) {
            return "Расчётов ещё не было.\n" +
                "Откройте клавиатуру и наберите пару слов — здесь появится разбор."
        }
        val builder = StringBuilder()
        builder.append("язык: ").append(snapshot.language)
        builder.append("   контекст: ").append(snapshot.type)
        builder.append('\n')
        builder.append("контекст слов: ")
            .append(if (snapshot.context.isEmpty()) "—" else snapshot.context)
            .append('\n')
        builder.append("префикс: ")
            .append(if (snapshot.prefix.isEmpty()) "—" else snapshot.prefix)
            .append("   набрано: ")
            .append(if (snapshot.typed.isEmpty()) "—" else snapshot.typed)
            .append('\n')
        builder.append("автопоправка: ").append(snapshot.decision).append('\n')
        builder.append("время: ").append(snapshot.total).append(" мс")
        for ((stage, millis) in snapshot.timings) {
            builder.append(", ").append(stage).append(' ').append(millis).append(" мс")
        }
        builder.append('\n')
        builder.append("кандидатов: ").append(snapshot.lines.size).append('\n')
        builder.append('\n')
        for (line in snapshot.lines) {
            builder.append(line).append('\n')
        }
        return builder.toString()
    }

    private fun dp(activity: Activity, value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        activity.resources.displayMetrics
    ).toInt()
}
