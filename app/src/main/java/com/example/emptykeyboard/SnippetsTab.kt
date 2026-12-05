package com.example.emptykeyboard

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/**
 * Экран «Сниппеты» внутри приложения.
 *
 * Здесь список коротких слов, которые раскрываются в текст: «;адрес» —
 * «ул. Ленина, 1». Список хранится локально, в приватной папке
 * приложения, и выгружается в файл JSON, который выбирает пользователь.
 */
class SnippetsTab(
    private val activity: AppCompatActivity,
    private val root: View,
    private val onImportSnippets: () -> Unit,
    private val onExportSnippets: () -> Unit
) {

    private lateinit var list: LinearLayout
    private lateinit var emptyLabel: TextView

    fun attach() {
        list = root.findViewById(R.id.snippets_list)
        emptyLabel = root.findViewById(R.id.snippets_empty)

        root.findViewById<View>(R.id.snippets_add).setOnClickListener { showEditor(null) }
        root.findViewById<View>(R.id.snippets_import).setOnClickListener { onImportSnippets() }
        root.findViewById<View>(R.id.snippets_export).setOnClickListener { onExportSnippets() }

        refresh()
    }

    /** Перерисовывает список: он меняется после правки и импорта. */
    fun refresh() {
        list.removeAllViews()
        val items = SnippetStore.list(activity)
        emptyLabel.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        for (snippet in items) {
            list.addView(createRow(snippet))
        }
    }

    /** Строка списка: триггер и текст, который он раскрывает в. */
    private fun createRow(snippet: Snippet): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            background = rounded(R.color.app_card, dp(14).toFloat())
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { showEditor(snippet) }
        }
        row.addView(TextView(activity).apply {
            text = SnippetFiles.PREFIX + snippet.trigger
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(appColor(R.color.app_text_primary))
        })
        row.addView(TextView(activity).apply {
            text = snippet.text
            textSize = 14f
            setTextColor(appColor(R.color.app_text_secondary))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        return row
    }

    /**
     * Редактор сниппета: триггер и текст.
     *
     * Для нового сниппета показываются только поля и «Сохранить», для
     * существующего — ещё и «Удалить».
     */
    private fun showEditor(existing: Snippet?) {
        val context = ContextThemeWrapper(activity, R.style.Theme_EmptyKeyboard_Dialog_Main)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), 0)
        }
        val triggerInput = EditText(context).apply {
            hint = "Слово без «;», например адрес"
            setSingleLine(true)
            setBackgroundResource(R.drawable.bg_input_field)
            setTextColor(appColor(R.color.app_text_primary))
            setHintTextColor(appColor(R.color.app_text_secondary))
            textSize = 15f
            setText(existing?.trigger.orEmpty())
        }
        val note = TextView(context).apply {
            text = activity.getString(R.string.snippets_variables)
            textSize = 13f
            setTextColor(appColor(R.color.app_text_secondary))
            setPadding(0, dp(4), 0, dp(4))
        }
        val textInput = EditText(context).apply {
            hint = "Текст, который подставится"
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setBackgroundResource(R.drawable.bg_input_field)
            setTextColor(appColor(R.color.app_text_primary))
            setHintTextColor(appColor(R.color.app_text_secondary))
            textSize = 15f
            setText(existing?.text.orEmpty())
        }
        container.addView(triggerInput)
        container.addView(note)
        container.addView(textInput)

        val builder = AlertDialog.Builder(context)
            .setTitle(
                if (existing == null) activity.getString(R.string.snippets_new)
                else activity.getString(R.string.snippets_edit)
            )
            .setView(container)
            .setPositiveButton(activity.getString(R.string.snippets_save), null)
            .setNegativeButton(activity.getString(R.string.main_cancel), null)
        if (existing != null) {
            builder.setNeutralButton(activity.getString(R.string.snippets_delete)) { _, _ ->
                delete(existing)
            }
        }
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val trigger = SnippetFiles.normalizeTrigger(triggerInput.text.toString())
                if (trigger.isEmpty()) {
                    triggerInput.error = activity.getString(R.string.snippets_trigger_required)
                    return@setOnClickListener
                }
                val text = textInput.text.toString()
                val snippet = existing?.copy(trigger = trigger, text = text)
                    ?: Snippet(id = SnippetStore.newId(), trigger = trigger, text = text)
                if (!SnippetStore.save(activity, snippet)) {
                    Toast.makeText(
                        activity,
                        activity.getString(R.string.snippets_save_failed),
                        Toast.LENGTH_SHORT
                    ).show()
                    return@setOnClickListener
                }
                refresh()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    /** Удаляет сниппет и убирает его из списка. */
    private fun delete(snippet: Snippet) {
        if (!SnippetStore.delete(activity, snippet.id)) {
            Toast.makeText(
                activity,
                activity.getString(R.string.snippets_delete_failed),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        refresh()
    }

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
