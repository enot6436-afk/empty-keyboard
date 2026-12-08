package com.example.emptykeyboard

import android.view.View
import android.widget.Button

/**
 * Кнопка сниппета в строке подсказок.
 *
 * Кнопка появляется, когда под курсором написан триггер — «;адрес» — и
 * раскрывает его по нажатию. Пока она видна, сами подсказки скрыты: при
 * триггере «;…» словесных подсказок всё равно нет.
 *
 * В полях паролей кнопки нет и сниппеты не раскрываются.
 */
internal class SnippetPanel(private val service: EmptyKeyboardService) {

    /** Строка подсказок: своя кнопка и контейнер подсказок. */
    private class PanelEntry(
        val button: Button,
        val suggestions: View
    )

    /** Строки подсказок: их по одной на страницу клавиатуры. */
    private val entries = mutableListOf<PanelEntry>()

    /** Сниппет, который сейчас подходит под набранное. */
    private var matched: Snippet? = null

    /** Привязывает кнопку к строке подсказок. */
    fun attach(button: Button, suggestions: View) {
        entries.add(PanelEntry(button, suggestions))
        button.setOnClickListener {
            try {
                expand()
            } catch (t: Throwable) {
                Diag.e("SNIPPET", "не удалось раскрыть сниппет", t)
            }
        }
        button.visibility = View.GONE
    }

    /** Забывает строки подсказок: клавиатура перестроена. */
    fun reset() {
        entries.clear()
        matched = null
    }

    /** Обновляет кнопку по тексту под курсором. */
    fun refresh() {
        val snippet = findMatch()
        matched = snippet
        for (entry in entries) {
            if (snippet == null) {
                entry.button.visibility = View.GONE
                showSuggestions(entry, true)
                continue
            }
            entry.button.text = SnippetFiles.PREFIX + snippet.trigger
            entry.button.visibility = View.VISIBLE
            showSuggestions(entry, false)
        }
    }

    /**
     * Прячет кнопку.
     *
     * Строку подсказок занимают другие панели: буфер обмена, перевод и
     * запись голоса. Подсказки они возвращают на место сами.
     */
    fun hide() {
        matched = null
        for (entry in entries) {
            entry.button.visibility = View.GONE
        }
    }

    /** Раскрывает найденный сниппет в поле ввода. */
    private fun expand() {
        if (service.isSensitiveInput()) return
        val snippet = matched ?: return
        val ic = service.currentInputConnection ?: return
        val before = service.getTextBeforeCursor(ic, 200)
        val trigger = SnippetTrigger.triggerOf(before) ?: return
        if (!snippet.trigger.equals(trigger, ignoreCase = true)) return
        ic.deleteSurroundingText(trigger.length + SnippetFiles.PREFIX.length, 0)
        service.inputActions.applySnippet(service.snippetExpander.expand(snippet.text))
    }

    /** Ищет сниппет под набранным триггером. */
    private fun findMatch(): Snippet? {
        if (service.isSensitiveInput()) return null
        // Пока сниппетов нет, в поле заходить не нужно: проверка идёт
        // на каждой букве, а текст из поля стоит запроса к приложению.
        val snippets = SnippetStore.list(service)
        if (snippets.isEmpty()) return null
        val ic = service.currentInputConnection ?: return null
        val before = service.getTextBeforeCursor(ic, 200)
        val trigger = SnippetTrigger.triggerOf(before) ?: return null
        return SnippetTrigger.bestMatch(snippets, trigger)
    }

    /**
     * Показывает или прячет сами подсказки.
     *
     * Панели буфера, перевода и записи голоса прячут подсказки сами: их
     * видимость здесь не трогается.
     */
    private fun showSuggestions(entry: PanelEntry, visible: Boolean) {
        if (visible) {
            if (service.clipboardPanel.isAnyOpen()) return
            if (service.translationPanel.isAnyOpen()) return
            if (service.replyPanel.isAnyOpen()) return
            if (service.emojiPanel.isAnyOpen()) return
            if (service.voiceInput.isVisiblePanel()) return
        }
        entry.suggestions.visibility = if (visible) View.VISIBLE else View.GONE
    }
}
