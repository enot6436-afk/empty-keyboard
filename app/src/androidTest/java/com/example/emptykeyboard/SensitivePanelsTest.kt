package com.example.emptykeyboard

import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * BK-13: поведенческая проверка голоса, перевода и ответа в поле пароля.
 *
 * Тест A смотрит на КОНЕЧНОЕ состояние: в пароле ни одна панель не открывается
 * и запись не начинается. Положительный контроль в обычном поле обязателен,
 * иначе тест ничего не доказывает. Факт `isEnabled == false` фиксируется
 * отдельно, но главный критерий — именно конечное состояние.
 *
 * Тест B — best-effort на уровне метода: панель открывается в обычном поле,
 * затем фокус уходит в пароль, и попытка действия не должна ни прочитать, ни
 * изменить парольное поле. Если панель при смене поля сбрасывается — это
 * честно фиксируется в отчёте, обход не выдумывается.
 *
 * Микрофон и реальную запись тест не требует: на CI эмулятор запускается
 * с `-noaudio`, `SpeechRecognizer` может быть недоступен.
 */
@RunWith(AndroidJUnit4::class)
class SensitivePanelsTest : ImeTestBase() {

    companion object {
        private const val TRANSLATION_DESC = "Перевести текст"
        private const val VOICE_DESC = "Голосовой ввод"
        private const val REPLY_DESC = "Ответить на сообщение"

        private const val TRANSLATION_TITLE = "Перевести на язык"
        private const val REPLY_TITLE = "Ответ на сообщение"
        private const val RECORDING_LABEL = "Запись…"
        private const val UNDO_BUTTON = "Отменить"

        /** Настройка списка скачанных моделей: обычная настройка приложения. */
        private const val DOWNLOADED_PREF = "translation_downloaded_languages"
        private const val ACTION_LANGUAGE_CODE = "ja"
        private const val ACTION_LANGUAGE_TITLE = "Японский"
    }

    @Before
    fun showToolbar() {
        // Панель тулбара должна быть развёрнута, иначе кнопок не найти.
        setBoolPref(PREF_TOOLBAR_COLLAPSED, false)
    }

    @After
    fun clearTranslationModels() {
        try {
            prefs().edit().remove(DOWNLOADED_PREF).commit()
        } catch (_: Throwable) {
            // Уборка настроек не должна ронять тест.
        }
    }

    // ------------------------------------------------------------------
    // Тест A: в пароле ни голос, ни перевод, ни ответ не запускаются.
    // ------------------------------------------------------------------

    @Test
    fun passwordFieldBlocksVoiceTranslateReply() {
        launchTestFields()
        openField(TestFieldActivity.FIELD_PLAIN)
        assertKeyboardShown()

        // --- Положительный контроль: в обычном поле панели открываются. ---
        openPanel(TRANSLATION_DESC, TRANSLATION_TITLE)
        closePanel(TRANSLATION_DESC, TRANSLATION_TITLE)
        assertKeyboardShown()

        openPanel(REPLY_DESC, REPLY_TITLE)
        closePanel(REPLY_DESC, REPLY_TITLE)
        assertKeyboardShown()

        // Дать окну устояться после закрытия панели.
        SystemClock.sleep(500)
        val mic = findNodeByDescContaining(VOICE_DESC)
        assertNotNull("Кнопка микрофона не найдена в обычном поле", mic)
        assertTrue("Кнопка микрофона в обычном поле должна быть активна", mic!!.isEnabled)

        // --- Пароль: каждая кнопка должна быть заблокирована. ---
        openField(TestFieldActivity.FIELD_PASSWORD)
        assertKeyboardShown()
        // Дать updateAvailability() отработать после смены поля.
        SystemClock.sleep(800)

        val cases = listOf(
            Triple(TRANSLATION_DESC, TRANSLATION_TITLE, "перевод"),
            Triple(VOICE_DESC, RECORDING_LABEL, "голос"),
            Triple(REPLY_DESC, REPLY_TITLE, "ответ")
        )
        // Факт неактивности кнопок фиксируется, но главный критерий — ниже:
        // конечное состояние после тапа.
        val disabledFacts = mutableListOf<Pair<String, Boolean>>()
        for ((desc, forbidden, name) in cases) {
            val node = findNodeByDescContaining(desc)
            assertNotNull("В поле пароля не найдена кнопка «$name»", node)
            disabledFacts.add(name to !node!!.isEnabled)
            val rect = Rect()
            node.getBoundsInScreen(rect)
            assertFalse("У кнопки «$name» пустые границы", rect.isEmpty)

            device.click(rect.centerX(), rect.centerY())
            SystemClock.sleep(600)

            assertFalse(
                "В поле пароля открылась панель или запись для «$name»",
                hasText(forbidden)
            )
            assertTrue(
                "После нажатия «$name» пропало поле пароля — возможен переход в другую активити",
                passwordFieldVisible()
            )
        }

        // Итог: ни одна панель не открыта, запись не идёт.
        assertFalse("Панель перевода не должна быть видна", hasText(TRANSLATION_TITLE))
        assertFalse("Панель ответа не должна быть видна", hasText(REPLY_TITLE))
        assertFalse("Запись голоса не должна идти", hasText(RECORDING_LABEL))
        for ((name, disabled) in disabledFacts) {
            assertTrue("Кнопка «$name» должна быть неактивна в поле пароля", disabled)
        }
    }

    // ------------------------------------------------------------------
    // Тест B: на уровне метода, best-effort.
    // ------------------------------------------------------------------

    @Test
    fun passwordFieldPanelsDoNotReadInput() {
        // Один скачанный язык делает список перевода непустым, чтобы в панели
        // появился настоящий кликабельный пункт. Это обычная настройка
        // приложения, а не тестовый крючок в продакшен-коде.
        prefs().edit().putStringSet(DOWNLOADED_PREF, setOf(ACTION_LANGUAGE_CODE)).commit()

        launchTestFields()
        openField(TestFieldActivity.FIELD_PLAIN)
        clearField(TestFieldActivity.FIELD_PLAIN)

        // Короткий маркер набирается нашей IME.
        val marker = buildString { repeat(3) { append(tapAnyLetterKey()) } }
        SystemClock.sleep(400)
        val plainText = fieldText(TestFieldActivity.FIELD_PLAIN)
        assertTrue(
            "Маркер не набрался в обычном поле (набрано '$marker', в поле '$plainText')",
            plainText.lowercase().contains(marker.take(1).lowercase())
        )

        // Панель перевода открывается в обычном поле; есть пункт языка.
        openPanel(TRANSLATION_DESC, TRANSLATION_TITLE)
        assertNotNull(
            "В списке языков нет пункта «$ACTION_LANGUAGE_TITLE» (positive control)",
            findNodeByText(ACTION_LANGUAGE_TITLE)
        )

        // Фокус уходит в парольное поле, панель остаётся открытой, если переживает.
        openField(TestFieldActivity.FIELD_PASSWORD)
        SystemClock.sleep(800)
        val passwordBefore = fieldText(TestFieldActivity.FIELD_PASSWORD)

        val survived = hasText(TRANSLATION_TITLE)
        println("BK13 panelSurvivedFieldSwitch=$survived")

        if (survived) {
            val action = findNodeByText(ACTION_LANGUAGE_TITLE)
            assertNotNull(
                "Панель пережила смену поля, но пункт «$ACTION_LANGUAGE_TITLE» пропал",
                action
            )
            val rect = Rect()
            action!!.getBoundsInScreen(rect)
            assertFalse("У пункта языка пустые границы", rect.isEmpty)
            device.click(rect.centerX(), rect.centerY())
            SystemClock.sleep(700)

            val passwordAfter = fieldText(TestFieldActivity.FIELD_PASSWORD)
            assertTrue(
                "Текст парольного поля изменился после попытки перевода",
                passwordAfter == passwordBefore
            )
            // Гейт возвращает управление до режима WORKING/UNDO.
            assertFalse(
                "Перевод запустился в поле пароля (появилась кнопка «$UNDO_BUTTON»)",
                hasText(UNDO_BUTTON)
            )
        } else {
            // Панель не пережила смену поля — фиксируем честно, обход не выдумываем.
            println("BK13 panelResetOnFieldSwitch=true")
            val passwordAfter = fieldText(TestFieldActivity.FIELD_PASSWORD)
            assertTrue(
                "Текст парольного поля изменился при смене поля",
                passwordAfter == passwordBefore
            )
        }

        // В любом случае в пароле не должно быть ответа или записи.
        assertFalse("Панель ответа не должна быть видна", hasText(REPLY_TITLE))
        assertFalse("Запись голоса не должна идти", hasText(RECORDING_LABEL))
    }

    // ------------------------------------------------------------------
    // Вспомогательные методы.
    // ------------------------------------------------------------------

    private fun prefs() = targetContext.getSharedPreferences(
        targetContext.packageName + "_preferences",
        Context.MODE_PRIVATE
    )

    /** Тап по узлу через его экранные координаты. */
    private fun tapNode(node: AccessibilityNodeInfo): Boolean {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.isEmpty) return false
        device.click(rect.centerX(), rect.centerY())
        return true
    }

    /**
     * Открывает панель тапом по её кнопке.
     *
     * Между панелями окно клавиатуры пересчитывается: координаты кнопок
     * сдвигаются. Поэтому перед тапом ждём, а при промахе повторяем со
     * свежими границами.
     */
    private fun openPanel(buttonDesc: String, title: String) {
        repeat(3) {
            SystemClock.sleep(400)
            val button = findNodeByDescContaining(buttonDesc)
            assertNotNull("Кнопка «$buttonDesc» не найдена", button)
            tapNode(button!!)
            if (waitForText(title, 2000)) return
        }
        assertTrue(
            "Панель «$title» не открылась в обычном поле; windows=${dumpWindowInfo()}",
            false
        )
    }

    /**
     * Закрывает панель повторным тапом по её кнопке.
     *
     * Панель меняет высоту окна клавиатуры, и координаты кнопки успевают
     * сдвинуться. Поэтому перед каждым тапом даём окну пересчитаться и
     * повторяем попытку со свежими границами.
     */
    private fun closePanel(buttonDesc: String, title: String) {
        repeat(3) {
            SystemClock.sleep(500)
            val button = findNodeByDescContaining(buttonDesc)
            assertNotNull("Кнопка «$buttonDesc» пропала, панель не закрыть", button)
            tapNode(button!!)
            if (waitForNoText(title, 1500)) return
        }
        assertTrue(
            "Панель «$title» не закрылась повторным тапом; windows=${dumpWindowInfo()}",
            false
        )
    }

    private fun hasText(text: String): Boolean = findNodeByText(text) != null

    /** Есть ли в парольном поле текстовый узел заголовка (панель/запись). */
    private fun passwordFieldVisible(): Boolean = findNode { node ->
        (node.contentDescription?.toString() ?: "") == TestFieldActivity.FIELD_PASSWORD
    } != null

    private fun waitForText(text: String, timeoutMs: Long): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (hasText(text)) return true
            SystemClock.sleep(150)
        }
        return false
    }

    private fun waitForNoText(text: String, timeoutMs: Long): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (!hasText(text)) return true
            SystemClock.sleep(150)
        }
        return false
    }
}
