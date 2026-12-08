package com.example.emptykeyboard

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * BK-35, второй срез: текст остаётся в том поле, которое в фокусе, и не
 * переезжает в соседнее поле при переключении.
 *
 * Парольное поле может скрывать текст от accessibility, поэтому его
 * содержимое не читается. Проверяется сохранность обычного поля.
 */
@RunWith(AndroidJUnit4::class)
class MultiFieldIsolationTest : ImeTestBase() {

    @Test
    fun textStaysInFocusedFieldWhenSwitching() {
        launchTestFields()

        // Обычное поле: набираем три метки.
        openField(TestFieldActivity.FIELD_PLAIN)
        clearField(TestFieldActivity.FIELD_PLAIN)
        val plainMarks = List(3) { tapAnyLetterKey() }
        SystemClock.sleep(400)
        val plainBefore = fieldText(TestFieldActivity.FIELD_PLAIN)
        assertTrue(
            "Plain field must contain all typed letters $plainMarks, got '$plainBefore'",
            plainMarks.all { plainBefore.contains(it, ignoreCase = true) }
        )

        // Парольное поле: набираем две другие метки, текст не читаем.
        openField(TestFieldActivity.FIELD_PASSWORD)
        clearField(TestFieldActivity.FIELD_PASSWORD)
        val passwordMarks = List(2) { tapAnyLetterKey() }
        SystemClock.sleep(500)

        // Возвращаемся: текст обычного поля обязан остаться прежним.
        openField(TestFieldActivity.FIELD_PLAIN)
        val plainAfterSwitch = fieldText(TestFieldActivity.FIELD_PLAIN)
        assertTrue(
            "Plain field must keep all original letters $plainMarks after switching, got '$plainAfterSwitch'",
            plainMarks.all { plainAfterSwitch.contains(it, ignoreCase = true) }
        )
        assertEquals(
            "Plain field text must not change while typing in password field; " +
                "before '$plainBefore', after '$plainAfterSwitch'",
            plainBefore,
            plainAfterSwitch
        )
        // Метки пароля сравниваем с исходными метками обычного поля: буква,
        // которая уже была в обычном поле, не считается утечкой.
        passwordMarks
            .filter { pwd -> plainMarks.none { it.equals(pwd, ignoreCase = true) } }
            .forEach { pwd ->
                assertFalse(
                    "Password letter '$pwd' must not move into the plain field, got '$plainAfterSwitch'",
                    plainAfterSwitch.contains(pwd, ignoreCase = true)
                )
            }

        // Ещё одна метка в обычном поле: текст растёт ровно на один символ.
        val extraMark = tapAnyLetterKey()
        SystemClock.sleep(400)
        val plainFinal = fieldText(TestFieldActivity.FIELD_PLAIN)
        assertEquals(
            "Plain field must grow by exactly one letter ('$extraMark'); " +
                "before '$plainAfterSwitch', after '$plainFinal'",
            plainAfterSwitch.length + 1,
            plainFinal.length
        )
        assertTrue(
            "Plain field must still contain all original letters $plainMarks, got '$plainFinal'",
            plainMarks.all { plainFinal.contains(it, ignoreCase = true) }
        )
        assertTrue(
            "Plain field must contain the newly typed letter '$extraMark', got '$plainFinal'",
            plainFinal.contains(extraMark, ignoreCase = true)
        )
    }
}
