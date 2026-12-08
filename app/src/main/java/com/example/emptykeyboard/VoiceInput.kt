package com.example.emptykeyboard

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat

/**
 * Голосовой ввод через системный распознаватель речи.
 *
 * Кнопка микрофона стоит справа в строке подсказок. Нажатие запускает распознавание
 * с языком текущей раскладки, распознанный текст вставляется в поле ввода.
 * Пока идёт запись, подсказки заменяются индикатором записи и кнопкой «Стоп».
 *
 * Распознавание идёт на устройстве, если там есть офлайновый движок: сеть тогда
 * не нужна. Если движка для языка нет, запись переходит на обычный системный
 * распознаватель, которому сеть нужна; аудио при этом может уйти за пределы
 * устройства. Какой режим получился, показывают настройки приложения
 * (`VoiceRecognition`).
 *
 * Перед первой записью в онлайн-режиме показывается однократное предупреждение.
 * Офлайн-режим запускается без лишнего диалога.
 *
 * Разрешение на микрофон здесь не запрашивается: из сервиса диалог разрешения
 * показать нельзя. Пока разрешения нет, кнопка открывает приложение на экране
 * с запросом разрешения.
 *
 * В полях паролей микрофон не включается: `isSensitiveInput()` проверяется
 * и до старта записи, и при нажатии на кнопку.
 */
internal class VoiceInput(private val service: EmptyKeyboardService) {

    companion object {
        /** Действие, которым приложение открывает экран запроса разрешения на микрофон. */
        const val ACTION_REQUEST_PERMISSION = "com.example.emptykeyboard.action.REQUEST_MIC_PERMISSION"

        /** Флаг в интенте: открыть сразу экран запроса разрешения. */
        const val EXTRA_REQUEST_PERMISSION = "request_microphone_permission"

        /** Цвет точки индикатора записи. */
        val RECORD_COLOR: Int = Color.parseColor("#E53935")

        /** Длительность пульсации точки индикатора, мс. */
        const val PULSE_DURATION_MS = 600L
    }

    /** Кнопка микрофона со своей строкой подсказок: у каждой страницы своя. */
    private class Entry(
        val button: ImageView,
        val container: FrameLayout,
        val suggestions: View,
        val panel: LinearLayout,
        val dot: View,
        val label: TextView,
        val notice: LinearLayout,
        val noticeText: TextView,
        val noticeAllow: Button,
        val noticeCancel: Button
    ) {
        var pulse: ObjectAnimator? = null
    }

    private val entries = mutableListOf<Entry>()

    private var recognizer: SpeechRecognizer? = null
    private var recording = false

    /** Показано ли предупреждение о возможной передаче аудио в сеть. */
    private var onlineNoticeVisible = false

    /** Режим, в котором работает текущий распознаватель. */
    private var currentMode: VoiceRecognition.Mode? = null

    /**
     * Язык, для которого офлайновый движок не подошёл: дальше через сеть.
     *
     * Хранится язык, а не простой флаг: сменилась раскладка — офлайн можно
     * попробовать снова.
     */
    private var offlineFailedTag: String? = null

    /** Номер сессии записи: поздние ответы прошлой сессии игнорируются. */
    private var sessionId = 0

    /**
     * Привязывает кнопку микрофона к строке подсказок и строит панель записи.
     */
    fun attach(button: ImageView, container: FrameLayout, suggestions: View) {
        try {
            val dot = View(service).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(RECORD_COLOR)
                }
                layoutParams = LinearLayout.LayoutParams(
                    service.dp(10),
                    service.dp(10)
                ).apply {
                    marginEnd = service.dp(8)
                }
            }
            val label = TextView(service).apply {
                text = service.getString(R.string.voice_recording)
                setTextColor(service.styler.rowTextColor())
                textSize = 13f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    marginEnd = service.dp(8)
                }
            }
            val stop = Button(service).apply {
                text = service.getString(R.string.voice_stop)
                isAllCaps = false
                textSize = 12f
                minWidth = 0
                minHeight = 0
                setPadding(service.dp(12), 0, service.dp(12), 0)
                setTextColor(service.styler.accentTextColor())
                background = service.styler.makeVoiceStopBackground()
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    service.dp(28)
                )
                setOnClickListener { stop() }
            }
            val panel = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                visibility = View.GONE
                setPadding(service.dp(10), 0, service.dp(10), 0)
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
                addView(dot)
                addView(label)
                addView(stop)
            }
            val noticeText = TextView(service).apply {
                text = service.getString(R.string.voice_online_notice)
                setTextColor(service.styler.rowTextColor())
                textSize = 12f
                maxLines = 4
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            val noticeCancel = Button(service).apply {
                text = service.getString(R.string.voice_online_notice_cancel)
                isAllCaps = false
                textSize = 12f
                minWidth = 0
                minHeight = 0
                setPadding(service.dp(10), 0, service.dp(10), 0)
                setTextColor(service.styler.rowTextColor())
                background = service.styler.makeSuggestionBackground(false)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    service.dp(28)
                )
                setOnClickListener { hideOnlineNotice() }
            }
            val noticeAllow = Button(service).apply {
                text = service.getString(R.string.voice_online_notice_allow)
                isAllCaps = false
                textSize = 12f
                minWidth = 0
                minHeight = 0
                setPadding(service.dp(10), 0, service.dp(10), 0)
                setTextColor(service.styler.accentTextColor())
                background = service.styler.makeVoiceStopBackground()
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    service.dp(28)
                ).apply {
                    marginStart = service.dp(6)
                }
                setOnClickListener { acceptOnlineNotice() }
            }
            val noticeButtons = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = service.dp(4)
                }
                addView(noticeCancel)
                addView(noticeAllow)
            }
            val notice = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                setPadding(service.dp(10), service.dp(2), service.dp(10), service.dp(2))
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
                addView(noticeText)
                addView(noticeButtons)
            }
            container.addView(panel)
            container.addView(notice)
            entries.add(
                Entry(
                    button,
                    container,
                    suggestions,
                    panel,
                    dot,
                    label,
                    notice,
                    noticeText,
                    noticeAllow,
                    noticeCancel
                )
            )
            button.setOnClickListener { toggle() }
            updateAvailability()
        } catch (t: Throwable) {
            Diag.e("KB", "voice input attach failed", t)
        }
    }

    /** Забывает панели: клавиатура перестроена, контейнеры прежние. */
    fun reset() {
        stopRecording()
        entries.clear()
    }

    /** Идёт ли запись сейчас. */
    fun isRecording(): Boolean = recording

    /** Панель записи или предупреждение сейчас на экране. */
    fun isVisiblePanel(): Boolean = entries.any { it.panel.visibility == View.VISIBLE || it.notice.visibility == View.VISIBLE }

    /**
     * Нажатие на кнопку микрофона: начать запись или остановить её.
     */
    fun toggle() {
        if (recording) {
            stop()
        } else if (onlineNoticeVisible) {
            // Повторное нажатие на микрофон закрывает предупреждение.
            hideOnlineNotice()
        } else {
            start()
        }
    }

    private fun start() {
        // В полях паролей микрофон не включается.
        if (service.isSensitiveInput()) {
            showToast(service.getString(R.string.voice_password_blocked))
            return
        }
        if (!hasPermission()) {
            openPermissionScreen()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(service)) {
            showToast(service.getString(R.string.voice_unavailable))
            return
        }
        val engine = ensureRecognizer()
        if (engine == null) {
            showToast(service.getString(R.string.voice_unavailable))
            return
        }
        if (currentMode == VoiceRecognition.Mode.ONLINE && !onlineNoticeAccepted()) {
            // Аудио уйдёт в системный сервис: сначала спрашиваем один раз.
            showOnlineNotice()
            return
        }
        try {
            sessionId++
            engine.setRecognitionListener(createListener(sessionId))
            engine.startListening(buildIntent())
            recording = true
            showPanel()
        } catch (t: Throwable) {
            Diag.e("KB", "speech recognition start failed", t)
            recording = false
            hidePanel()
            showToast(service.getString(R.string.voice_unavailable))
        }
    }

    /** Останавливает запись и убирает панель индикатора. */
    fun stop() {
        if (!recording) return
        stopRecording()
    }

    /** Освобождает распознаватель: сервис уничтожен. */
    fun release() {
        stopRecording()
        destroyRecognizer()
        entries.clear()
    }

    /**
     * Доступность кнопки микрофона: в поле пароля кнопка неактивна.
     */
    fun updateAvailability() {
        val sensitive = service.isSensitiveInput()
        if (sensitive && recording) {
            // Поле оказалось паролем во время записи: микрофон выключаем.
            stopRecording()
        }
        for (entry in entries) {
            entry.button.isEnabled = !sensitive
            entry.button.alpha = if (sensitive) 0.35f else 1f
        }
        applyTheme()
    }

    /** Перекрашивает кнопку микрофона и панель записи под текущую тему. */
    fun applyTheme() {
        try {
            for (entry in entries) {
                entry.button.background = service.styler.makeSuggestionBackground(recording)
                entry.button.setImageTintList(
                    ColorStateList.valueOf(service.styler.voiceIconTint(recording))
                )
                entry.label.setTextColor(service.styler.rowTextColor())
                entry.noticeText.setTextColor(service.styler.rowTextColor())
                entry.noticeCancel.setTextColor(service.styler.rowTextColor())
                entry.noticeCancel.background = service.styler.makeSuggestionBackground(false)
                entry.noticeAllow.setTextColor(service.styler.accentTextColor())
                entry.noticeAllow.background = service.styler.makeVoiceStopBackground()
                (entry.panel.getChildAt(2) as? Button)?.let { stopButton ->
                    stopButton.setTextColor(service.styler.accentTextColor())
                    stopButton.background = service.styler.makeVoiceStopBackground()
                }
            }
        } catch (t: Throwable) {
            Diag.e("KB", "voice input theme failed", t)
        }
    }

    private fun stopRecording() {
        recording = false
        // Поздние ответы прошлой сессии не должны трогать новую запись.
        sessionId++
        try {
            recognizer?.cancel()
        } catch (t: Throwable) {
            Diag.e("KB", "speech recognition cancel failed", t)
        }
        hidePanel()
    }

    private fun ensureRecognizer(): SpeechRecognizer? {
        val wanted = desiredMode()
        try {
            val existing = recognizer
            if (existing != null && currentMode == wanted) return existing
            // Язык раскладки сменился или режим другой: распознаватель пересоздаём.
            destroyRecognizer()
            val engine: SpeechRecognizer
            val actual: VoiceRecognition.Mode
            if (wanted == VoiceRecognition.Mode.OFFLINE) {
                val offline = try {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(service)
                } catch (t: Throwable) {
                    Diag.e("KB", "on-device recognizer create failed", t)
                    null
                }
                if (offline != null) {
                    engine = offline
                    actual = VoiceRecognition.Mode.OFFLINE
                } else {
                    engine = SpeechRecognizer.createSpeechRecognizer(service)
                    actual = VoiceRecognition.Mode.ONLINE
                }
            } else {
                engine = SpeechRecognizer.createSpeechRecognizer(service)
                actual = VoiceRecognition.Mode.ONLINE
            }
            recognizer = engine
            currentMode = actual
            return engine
        } catch (t: Throwable) {
            Diag.e("KB", "speech recognizer create failed", t)
            destroyRecognizer()
            return null
        }
    }

    /**
     * Режим, в котором стоит работать сейчас: офлайн, если движок есть.
     *
     * Если офлайн для этого языка уже не подошёл, идём через сеть.
     */
    private fun desiredMode(): VoiceRecognition.Mode =
        if (offlineFailedTag == languageTag()) {
            VoiceRecognition.Mode.ONLINE
        } else {
            VoiceRecognition.modeFor(service, languageTag())
        }

    /** Убирает распознаватель: освобождает сервис распознавания. */
    private fun destroyRecognizer() {
        try {
            recognizer?.destroy()
        } catch (t: Throwable) {
            Diag.e("KB", "speech recognizer destroy failed", t)
        }
        recognizer = null
        currentMode = null
    }

    /**
     * Повторяет запись через обычный системный распознаватель.
     *
     * Офлайновый движок может не знать нужного языка: тогда запись идёт
     * через сеть, как и раньше.
     */
    private fun retryOnline() {
        if (!recording) return
        offlineFailedTag = languageTag()
        destroyRecognizer()
        if (!onlineNoticeAccepted()) {
            // Офлайн не справился: перед переходом в сеть показываем
            // предупреждение, если пользователь ещё его не принял.
            recording = false
            hidePanel()
            showOnlineNotice()
            return
        }
        val engine = ensureRecognizer()
        if (engine == null) {
            recording = false
            hidePanel()
            showToast(service.getString(R.string.voice_unavailable))
            return
        }
        try {
            sessionId++
            engine.setRecognitionListener(createListener(sessionId))
            engine.startListening(buildIntent())
            showPanel()
        } catch (t: Throwable) {
            Diag.e("KB", "speech recognition retry failed", t)
            recording = false
            hidePanel()
            showToast(service.getString(R.string.voice_unavailable))
        }
    }

    /** Язык распознавания — по текущей раскладке клавиатуры. */
    private fun buildIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(
            RecognizerIntent.EXTRA_LANGUAGE_MODEL,
            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
        )
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag())
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag())
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, service.packageName)
        if (VoiceRecognition.onDeviceAvailable(service)) {
            // На устройстве есть офлайновый движок: просим распознавать без сети.
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
    }

    private fun languageTag(): String =
        VoiceRecognition.tag(service.language == EmptyKeyboardService.Language.RU)

    private fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            service,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    /**
     * Открывает приложение на экране запроса разрешения: диалог разрешения
     * из сервиса показать нельзя.
     */
    private fun openPermissionScreen() {
        try {
            val intent = Intent(VoiceInput.ACTION_REQUEST_PERMISSION).apply {
                setPackage(service.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(VoiceInput.EXTRA_REQUEST_PERMISSION, true)
            }
            service.startActivity(intent)
        } catch (t: Throwable) {
            Diag.e("KB", "mic permission screen open failed", t)
            showToast(service.getString(R.string.voice_open_permission_failed))
        }
    }

    private fun showPanel() {
        // Панель буфера обмена и запись несовместимы: буфер закрываем.
        service.clipboardPanel.closeAll()
        // Панель перевода и запись несовместимы: перевод закрываем.
        service.translationPanel.closeAll()
        // Панель ответа и запись несовместимы: ответ закрываем.
        service.replyPanel.closeAll()
        // Панель эмодзи и запись несовместимы: эмодзи закрываем.
        service.emojiPanel.closeAll()
        // Кнопка сниппета тоже уступает строку подсказок.
        service.snippetPanel.hide()
        for (entry in entries) {
            entry.panel.visibility = View.VISIBLE
            entry.suggestions.visibility = View.GONE
            startPulse(entry)
        }
        applyTheme()
        // Панель записи выше строки подсказок: без пересчёта окно остаётся
        // старой высоты и выталкивает нижний ряд клавиш за край экрана.
        service.requestKeyboardWindowResize()
    }

    private fun hidePanel() {
        val clipboardOpen = service.clipboardPanel.isAnyOpen()
        val translationOpen = service.translationPanel.isAnyOpen()
        val replyOpen = service.replyPanel.isAnyOpen()
        val emojiOpen = service.emojiPanel.isAnyOpen()
        onlineNoticeVisible = false
        for (entry in entries) {
            entry.panel.visibility = View.GONE
            entry.notice.visibility = View.GONE
            if (!clipboardOpen && !translationOpen && !replyOpen && !emojiOpen) {
                entry.suggestions.visibility = View.VISIBLE
            }
            stopPulse(entry)
        }
        applyTheme()
        // Строка подсказок снова обычной высоты: окно должно сжаться,
        // иначе под клавиатурой останется пустая полоса.
        service.requestKeyboardWindowResize()
    }

    /**
     * Предупреждение перед первой онлайн-записью.
     *
     * Показывается вместо строки подсказок; панели закрываются так же, как
     * при обычном старте записи. Офлайн-режим этот путь не проходит.
     */
    private fun showOnlineNotice() {
        onlineNoticeVisible = true
        service.clipboardPanel.closeAll()
        service.translationPanel.closeAll()
        service.replyPanel.closeAll()
        service.emojiPanel.closeAll()
        service.snippetPanel.hide()
        for (entry in entries) {
            entry.panel.visibility = View.GONE
            entry.notice.visibility = View.VISIBLE
            entry.suggestions.visibility = View.GONE
            stopPulse(entry)
        }
        applyTheme()
        service.requestKeyboardWindowResize()
        Diag.i("KB", "voice_online_notice_shown")
    }

    /** Закрывает предупреждение и возвращает строку подсказок. */
    private fun hideOnlineNotice() {
        if (!onlineNoticeVisible) return
        onlineNoticeVisible = false
        val clipboardOpen = service.clipboardPanel.isAnyOpen()
        val translationOpen = service.translationPanel.isAnyOpen()
        val replyOpen = service.replyPanel.isAnyOpen()
        val emojiOpen = service.emojiPanel.isAnyOpen()
        for (entry in entries) {
            entry.notice.visibility = View.GONE
            if (!clipboardOpen && !translationOpen && !replyOpen && !emojiOpen) {
                entry.suggestions.visibility = View.VISIBLE
            }
        }
        applyTheme()
        service.requestKeyboardWindowResize()
    }

    /** Пользователь согласился: запоминаем и повторяем попытку записи. */
    private fun acceptOnlineNotice() {
        service.prefs.edit().putBoolean(PREF_VOICE_ONLINE_NOTICE_ACCEPTED, true).apply()
        hideOnlineNotice()
        Diag.i("KB", "voice_online_notice_accepted")
        start()
    }

    /** Принято ли предупреждение раньше. */
    private fun onlineNoticeAccepted(): Boolean = try {
        service.prefs.getBoolean(PREF_VOICE_ONLINE_NOTICE_ACCEPTED, false)
    } catch (t: Throwable) {
        Diag.e("KB", "voice online notice pref failed", t)
        false
    }

    /** Точка индикатора мигает, пока идёт запись. */
    private fun startPulse(entry: Entry) {
        stopPulse(entry)
        val animator = ObjectAnimator.ofFloat(entry.dot, View.ALPHA, 1f, 0.25f).apply {
            duration = PULSE_DURATION_MS
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
        }
        entry.pulse = animator
        animator.start()
    }

    private fun stopPulse(entry: Entry) {
        entry.pulse?.cancel()
        entry.pulse = null
        entry.dot.animate().cancel()
        entry.dot.alpha = 1f
    }

    private fun showToast(message: String) {
        try {
            Toast.makeText(service, message, Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Diag.e("KB", "voice toast failed", t)
        }
    }

    /**
     * Слушатель на одну сессию записи: ответы прошлой сессии игнорируются.
     */
    private fun createListener(id: Int) = object : RecognitionListener {
        private fun isCurrent(): Boolean = id == sessionId && recording

        override fun onReadyForSpeech(params: Bundle?) {
            if (!isCurrent()) return
            for (entry in entries) {
                entry.label.text = service.getString(R.string.voice_listening)
            }
        }

        override fun onBeginningOfSpeech() {
        }

        override fun onRmsChanged(rmsdB: Float) {
        }

        override fun onBufferReceived(buffer: ByteArray?) {
        }

        override fun onEndOfSpeech() {
        }

        override fun onError(error: Int) {
            if (!isCurrent()) return
            Diag.e("KB", "speech recognition error", "error" to error)
            if (currentMode == VoiceRecognition.Mode.OFFLINE && canFallbackToOnline(error)) {
                // Офлайновый движок не справился: пробуем через сеть.
                service.uiHandler.post { retryOnline() }
                return
            }
            recording = false
            hidePanel()
            showToast(errorMessage(error))
            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                openPermissionScreen()
            }
        }

        override fun onResults(results: Bundle?) {
            if (!isCurrent()) return
            val text = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            recording = false
            hidePanel()
            if (text.isEmpty()) {
                showToast(service.getString(R.string.voice_no_match))
                return
            }
            service.inputActions.commitVoiceText(text)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!isCurrent()) return
            val text = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (text.isEmpty()) return
            for (entry in entries) {
                entry.label.text = text
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {
        }
    }

    private fun errorMessage(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
            service.getString(R.string.voice_permission_missing)
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            service.getString(R.string.voice_network_error)
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
            service.getString(R.string.voice_busy)
        else -> service.getString(R.string.voice_no_match)
    }

    /**
     * Стоит ли при ошибке офлайна попробовать обычный системный распознаватель.
     *
     * Не повторяем при нехватке прав и при занятом распознавателе: там повтор
     * ничего не изменит, а пользователь увидит понятное сообщение.
     */
    private fun canFallbackToOnline(error: Int): Boolean =
        error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS &&
            error != SpeechRecognizer.ERROR_RECOGNIZER_BUSY
}
