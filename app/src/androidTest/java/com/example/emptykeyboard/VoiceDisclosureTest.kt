package com.example.emptykeyboard

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * BK-14.4: экран перед записью голоса честно говорит, что при отсутствии
 * офлайн-движка используется системный распознаватель и аудио может уйти
 * в интернет.
 *
 * Реальная запись и микрофон не нужны: проверяется только видимый текст
 * экрана разрешения. Запускать на устройстве можно с `-noaudio`.
 */
@RunWith(AndroidJUnit4::class)
class VoiceDisclosureTest {

    private val device: UiDevice
        get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @Test
    fun micPermissionScreenShowsNetworkDisclosureBeforeRecording() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, MainActivity::class.java).apply {
            action = VoiceInput.ACTION_REQUEST_PERMISSION
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            putExtra(VoiceInput.EXTRA_REQUEST_PERMISSION, true)
        }
        context.startActivity(intent)

        val title = device.wait(Until.findObject(By.text("Доступ к микрофону")), 8000)
        assertNotNull("Экран разрешения микрофона не открылся", title)

        val message = device.wait(
            Until.findObject(By.textContains("офлайн-распознавание")),
            8000
        )
        assertNotNull("На экране нет текста про офлайн-распознавание", message)

        val text = message!!.text.lowercase()
        assertTrue("Нет предупреждения об офлайне: $text", text.contains("офлайн"))
        assertTrue("Нет предупреждения об интернете: $text", text.contains("интернет"))
        assertTrue("Не назван системный распознаватель: $text", text.contains("системн"))
    }
}
