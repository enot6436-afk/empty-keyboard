package com.example.emptykeyboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/**
 * Один элемент истории буфера обмена.
 *
 * [ephemeral] — текст похож на номер карты или одноразовый код: он живёт
 * только в памяти и стирается через минуту, на диск не попадает.
 */
internal data class ClipboardItem(
    val text: String,
    val pinned: Boolean = false,
    val timestamp: Long = 0L,
    val ephemeral: Boolean = false
)

/**
 * История буфера обмена.
 *
 * Пока жив сервис, слушает `ClipboardManager.OnPrimaryClipChangedListener` и
 * складывает последние копирования в приватные настройки приложения.
 * Текст из полей паролей не сохраняется, наружу ничего не отправляется.
 *
 * Приватность поверх истории: клип с пометкой sensitive и копирования
 * пароль-менеджеров не сохраняются вовсе, а текст, похожий на номер карты
 * или одноразовый код, живёт только в памяти и стирается через минуту.
 * Тем, кто прошёл проверки, сообщается капсуле в строке подсказок.
 */
internal class ClipboardHistory(private val service: EmptyKeyboardService) {

    companion object {
        /** Сколько последних копирований хранится без закрепления. */
        const val MAX_HISTORY_SIZE = 20

        /** Ограничение длины одного сохранённого текста. */
        const val MAX_TEXT_LENGTH = 2000

        /** Имя приватных настроек с историей. */
        const val PREFS_NAME = "clipboard_history"

        /** Через сколько минут стирается из памяти текст, похожий на код карты. */
        const val EPHEMERAL_WIPE_MS = 60_000L

        /**
         * Приложения-пароль-менеджеры: их копирования не показываются и
         * не сохраняются. Список — лучшая попытка: источник клипа Android
         * не сообщает, остаётся проверять приложение текущего поля.
         */
        private val PASSWORD_MANAGER_PACKAGES = setOf(
            "com.x8bit.bitwarden",
            "com.bitwarden.authenticator",
            "com.1password.android",
            "com.agilebits.onepassword.android",
            "com.lastpass.lpandroid",
            "com.dashlane",
            "com.dashlane.android",
            "com.keepassdroid",
            "keepass2android.keepass2android",
            "com.protonpass.android",
            "com.google.android.apps.passwordmanager"
        )

        private const val KEY_ITEMS = "items"

        /**
         * Приложение — пароль-менеджер: его копирования не сохраняются.
         *
         * Проверка вынесена в чистый предикат, чтобы список пакетов был
         * закреплён тестом приватности без устройства.
         */
        internal fun isPasswordManagerPackage(packageName: String): Boolean =
            packageName in PASSWORD_MANAGER_PACKAGES

        /**
         * Похож ли текст на номер карты или одноразовый код: только цифры и
         * разделители, 13–19 цифр — карта, 4–8 — одноразовый код. Такой текст
         * живёт только в памяти и на диск не пишется.
         */
        internal fun looksLikeSecretCode(text: String): Boolean {
            val trimmed = text.trim()
            if (trimmed.isEmpty() || trimmed.length > 25) return false
            if (!trimmed.all { it.isDigit() || it == ' ' || it == '-' || it == '.' }) return false
            val digits = trimmed.count { it.isDigit() }
            return digits in 13..19 || digits in 4..8
        }

        /**
         * Текущий текст буфера, если поле не парольное. Отдельная функция
         * нужна, чтобы гейт проверялся тестом без Android-сервиса.
         */
        internal fun currentTextIfAllowed(passwordField: Boolean, read: () -> String?): String? {
            if (passwordField) return null
            return read()
        }

        /**
         * Текст клипа, прошедший проверку sensitive. При `sensitive = true`
         * выходит до [ClipData.getItemAt] и `coerceToText`: содержимое клипа
         * не материализуется. Вынесено в companion, чтобы JVM-тест подал
         * ClipData с подсчётом вызовов.
         */
        internal fun readClipTextIfAllowed(
            clip: ClipData,
            sensitive: Boolean,
            coerceToText: (ClipData.Item) -> CharSequence?
        ): String? {
            if (sensitive) return null
            if (clip.itemCount <= 0) return null
            if (!isTextClip(clip)) return null
            val item = try {
                clip.getItemAt(0)
            } catch (t: Throwable) {
                Diag.e("KB", "clip item read failed", t)
                null
            } ?: return null
            val text = try {
                coerceToText(item)?.toString().orEmpty()
            } catch (t: Throwable) {
                Diag.e("KB", "clip text read failed", t)
                ""
            }
            return text.trim().takeIf { it.isNotEmpty() }
        }

        /** Текстовый клип: обычный текст или HTML. */
        internal fun isTextClip(clip: ClipData): Boolean {
            val description = clip.description ?: return false
            return description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
                description.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
        }
    }

    private val prefs: SharedPreferences =
        service.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Закреплённые элементы: они не удаляются очисткой истории. */
    private val pinnedItems = mutableListOf<ClipboardItem>()

    /** Последние копирования, без закреплённых. */
    private val recentItems = mutableListOf<ClipboardItem>()

    private val listeners = mutableListOf<() -> Unit>()

    /** Кто-то ждёт новый скопированный текст: капсула в строке подсказок. */
    private val captureListeners = mutableListOf<(String) -> Unit>()

    private var listening = false

    /** Слушатель уже видел изменение буфера: стартовое чтение больше не нужно. */
    @Volatile
    private var clipEventSeen = false

    /** Последний виденный текст буфера: по нему видно, что клип сменился. */
    @Volatile
    private var lastSeenClipText: String? = null

    /** Мутации истории идут и с главного потока, и из фоновой проверки. */
    private val historyLock = Any()

    private val clipChangedListener = ClipboardManager.OnPrimaryClipChangedListener {
        onPrimaryClipChanged()
    }

    init {
        load()
    }

    /** Начать следить за системным буфером. */
    fun start() {
        if (listening) return
        listening = true
        try {
            clipboardManager()?.addPrimaryClipChangedListener(clipChangedListener)
        } catch (t: Throwable) {
            Diag.e("KB", "clipboard listener registration failed", t)
        }
    }

    /** Перестать следить за системным буфером. */
    fun stop() {
        if (!listening) return
        listening = false
        try {
            clipboardManager()?.removePrimaryClipChangedListener(clipChangedListener)
        } catch (t: Throwable) {
            Diag.e("KB", "clipboard listener removal failed", t)
        }
    }

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    /** Подписка на новый скопированный текст: вызывается на главном потоке. */
    fun addCaptureListener(listener: (String) -> Unit) {
        captureListeners.add(listener)
    }

    /** Закреплённые элементы идут первыми, за ними последние копирования. */
    fun items(): List<ClipboardItem> = synchronized(historyLock) {
        pinnedItems + recentItems
    }

    /**
     * Текущий текст системного буфера. В парольном поле не читается:
     * содержимое буфера не должно участвовать в операции над паролем.
     */
    fun currentText(): String? {
        return currentTextIfAllowed(isPasswordField()) { readClipText() }
    }

    /** Закрепить элемент: он переезжает из истории в закреплённые. */
    fun pin(text: String) {
        synchronized(historyLock) {
            val item = recentItems.firstOrNull { it.text == text } ?: return
            recentItems.remove(item)
            pinnedItems.removeAll { it.text == text }
            pinnedItems.add(0, item.copy(pinned = true))
            save()
        }
        notifyChanged()
    }

    /** Удалить элемент из истории и из закреплённых. */
    fun delete(text: String) {
        synchronized(historyLock) {
            val removedRecent = recentItems.removeAll { it.text == text }
            val removedPinned = pinnedItems.removeAll { it.text == text }
            if (!removedRecent && !removedPinned) return
            save()
        }
        notifyChanged()
    }

    /** Очистить историю копирований. Закреплённые элементы остаются. */
    fun clearHistory() {
        synchronized(historyLock) {
            if (recentItems.isEmpty()) return
            recentItems.clear()
            save()
        }
        notifyChanged()
    }

    /**
     * Поле пароля: такой текст в историю не попадает.
     * Если поля нет (клавиатура свёрнута) — считаем, что пароль не вводится.
     */
    private fun isPasswordField(): Boolean = service.isSensitiveInput()

    /**
     * Источник клипа — пароль-менеджер: такое копирование не показывается
     * и не сохраняется. Источник Android не сообщает, поэтому проверяется
     * приложение поля, в котором клавиатура сейчас показана.
     */
    private fun isPasswordManagerSource(): Boolean {
        val packageName = service.currentInputEditorInfo?.packageName ?: return false
        return isPasswordManagerPackage(packageName)
    }

    private fun onPrimaryClipChanged() {
        if (service.destroyed) return
        clipEventSeen = true
        captureCurrentClip()
    }

    /**
     * Читает текущий клип и сохраняет его: текст, прошедший проверки
     * приватности, попадает в историю и уходит тем, кто ждёт капсулу.
     *
     * @param showCapsule false — клип читается при старте сервиса: капсула
     *   показывается, только если копирование совсем свежее; старый текст
     *   попадает лишь в историю, иначе он всплывает при каждом показе
     *   клавиатуры.
     */
    private fun captureCurrentClip(showCapsule: Boolean = true) {
        try {
            if (isPasswordField()) return
            if (isPasswordManagerSource()) return
            val read = readClip() ?: return
            lastSeenClipText = read.text
            if (read.sensitive) return
            if (!showCapsule) {
                val fresh = read.clipTimestampAt >= 0L &&
                    System.currentTimeMillis() - read.clipTimestampAt <=
                        ClipboardPanel.CAPSULE_MAX_SECONDS * 1000L
                if (!fresh) {
                    addText(read.text, showCapsule = false)
                    return
                }
            }
            addText(read.text)
        } catch (t: Throwable) {
            Diag.e("KB", "clipboard change failed", t)
        }
    }

    /**
     * Клип на момент старта сервиса: слушатель мог его не увидеть, если
     * сервис ещё не жил, когда текст копировали. Клавиатура, выбранная по
     * умолчанию, доступ к буферу имеет. Вызывается из `onStartInputView`.
     */
    fun captureStartupClipIfNeeded() {
        if (clipEventSeen) return
        captureCurrentClip(showCapsule = false)
    }

    /**
     * Фоновая проверка буфера после ввода: возвращает новый текст, если клип
     * сменился и проходит проверки приватности, иначе null.
     *
     * Вызывается из фонового потока, поэтому мутации истории под замком.
     */
    fun freshClipText(): String? {
        if (service.destroyed) return null
        if (isPasswordField()) return null
        if (isPasswordManagerSource()) return null
        val read = readClip() ?: return null
        val text = read.text
        val changed = text != lastSeenClipText
        lastSeenClipText = text
        if (!changed || read.sensitive) return null
        addText(text)
        return text
    }

    private fun addText(text: String, showCapsule: Boolean = true) {
        val clipped = text.take(MAX_TEXT_LENGTH)
        val ephemeral = looksLikeSecretCode(clipped)
        val now = System.currentTimeMillis()
        synchronized(historyLock) {
            val alreadyPinned = pinnedItems.firstOrNull { it.text == clipped }
            if (alreadyPinned != null) {
                pinnedItems.remove(alreadyPinned)
                pinnedItems.add(0, alreadyPinned.copy(timestamp = now))
                save()
                notifyChanged()
                if (showCapsule) notifyCaptured(clipped)
                return
            }
            recentItems.removeAll { it.text == clipped }
            recentItems.add(0, ClipboardItem(clipped, false, now, ephemeral))
            while (recentItems.size > MAX_HISTORY_SIZE) {
                recentItems.removeAt(recentItems.size - 1)
            }
            if (ephemeral) {
                scheduleEphemeralWipe(clipped)
            } else {
                save()
            }
        }
        notifyChanged()
        notifyCaptured(clipped)
    }

    /**
     * Текст, похожий на номер карты или одноразовый код: на диск не пишется
     * и через минуту стирается из памяти.
     */
    private fun scheduleEphemeralWipe(text: String) {
        service.uiHandler.postDelayed({
            if (service.destroyed) return@postDelayed
            synchronized(historyLock) {
                if (recentItems.removeAll { it.text == text && it.ephemeral }) {
                    notifyChanged()
                }
            }
        }, EPHEMERAL_WIPE_MS)
    }

    /**
     * Один прочитанный клип: текст, пометка «не сохранять и не показывать»
     * и момент копирования. Момент знает система с Android 13; ниже —
     * неизвестен (-1), и свежесть клипа при старте не определить.
     */
    private class ClipRead(
        val text: String,
        val sensitive: Boolean,
        val clipTimestampAt: Long
    )

    private fun readClip(): ClipRead? {
        val manager = clipboardManager() ?: return null
        val clip = try {
            manager.primaryClip
        } catch (t: Throwable) {
            Diag.e("KB", "primary clip read failed", t)
            null
        } ?: return null
        val sensitive = isSensitiveClip(clip)
        val trimmed = readClipTextIfAllowed(clip, sensitive) { item ->
            item.coerceToText(service)
        } ?: return null
        return ClipRead(trimmed, sensitive, clipTimestampAt(clip))
    }

    /** Момент копирования от системы: Android 13 и новее, иначе -1. */
    private fun clipTimestampAt(clip: ClipData): Long = if (
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    ) {
        try {
            clip.description?.timestamp ?: -1L
        } catch (_: Throwable) {
            -1L
        }
    } else {
        -1L
    }

    /**
     * Клип помечен источником как чувствительный: пароли и коды из
     * пароль-менеджеров. Android 13 и новее.
     */
    private fun isSensitiveClip(clip: ClipData): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val description = clip.description ?: return false
        val extras = description.extras ?: return false
        return extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false)
    }

    private fun readClipText(): String? = readClip()?.text

    private fun clipboardManager(): ClipboardManager? = try {
        service.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    } catch (t: Throwable) {
        Diag.e("KB", "clipboard service unavailable", t)
        null
    }

    private fun notifyChanged() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            service.uiHandler.post { if (!service.destroyed) notifyChanged() }
            return
        }
        for (listener in listeners.toList()) {
            try {
                listener()
            } catch (t: Throwable) {
                Diag.e("KB", "clipboard listener failed", t)
            }
        }
    }

    /** Новый скопированный текст тем, кто ждёт капсулу: только главный поток. */
    private fun notifyCaptured(text: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            service.uiHandler.post { if (!service.destroyed) notifyCaptured(text) }
            return
        }
        for (listener in captureListeners.toList()) {
            try {
                listener(text)
            } catch (t: Throwable) {
                Diag.e("KB", "clipboard capture listener failed", t)
            }
        }
    }

    private fun load() {
        try {
            val raw = prefs.getString(KEY_ITEMS, null) ?: return
            val array = JSONArray(raw)
            for (index in 0 until array.length()) {
                val obj = array.optJSONObject(index) ?: continue
                val text = obj.optString("text", "")
                if (text.isEmpty()) continue
                val item = ClipboardItem(
                    text = text,
                    pinned = obj.optBoolean("pinned", false),
                    timestamp = obj.optLong("ts", 0L)
                )
                if (item.pinned) {
                    pinnedItems.add(item)
                } else {
                    recentItems.add(item)
                }
            }
            // Свежие лежат в начале списка, поэтому лишние убираем с конца.
            while (recentItems.size > MAX_HISTORY_SIZE) {
                recentItems.removeAt(recentItems.size - 1)
            }
        } catch (t: Throwable) {
            Diag.e("KB", "clipboard history load failed", t)
        }
    }

    private fun save() {
        try {
            val array = JSONArray()
            for (item in pinnedItems) array.put(itemToJson(item))
            // Тексты, похожие на карты и коды, в памяти только: на диск не пишем.
            for (item in recentItems) {
                if (!item.ephemeral) array.put(itemToJson(item))
            }
            prefs.edit().putString(KEY_ITEMS, array.toString()).apply()
        } catch (t: Throwable) {
            Diag.e("KB", "clipboard history save failed", t)
        }
    }

    private fun itemToJson(item: ClipboardItem): JSONObject = JSONObject().apply {
        put("text", item.text)
        put("pinned", item.pinned)
        put("ts", item.timestamp)
    }
}
