package com.example.emptykeyboard

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Мультитач при свайп-вводе: второй палец не должен превращать печать в слово.
 *
 * События подаются напрямую в окно IME через UiAutomation: так можно точно
 * проверить перекрытие пальцев (второй палец нажимается, пока первый держит).
 * Корень клавиатуры делит MotionEvent между кнопками, поэтому второй палец
 * доходит до обработчика отдельным ACTION_DOWN со своим pointerId.
 */
@RunWith(AndroidJUnit4::class)
class SwipeMultitouchTest : ImeTestBase() {

    @Test
    fun secondFingerCancelsSwipeAndBothLettersTyped() {
        prepareSwipeField()

        val first = keyCenter("в")
        // Второй палец после POINTER_DOWN идёт по центрам 5 букв: свайп
        // запрещён до поднятия всех пальцев, поэтому в поле только буквы.
        val path = listOf("а", "о", "и", "е", "т").map { keyCenter(it) }
        injectTwoFingerDrag(first, path)

        val text = fieldText(TestFieldActivity.FIELD_PLAIN).trim().lowercase()
        assertEquals("второй палец должен отменить свайп, а буквы — встать в поле", "ва", text)
        assertTrue("свайп не должен собирать слово из пути второго пальца: '$text'", text.length <= 2)
    }

    @Test
    fun singleSwipeStillProducesWord() {
        prepareSwipeField()

        val points = listOf(keyCenter("п"), keyCenter("р"), keyCenter("и"), keyCenter("в"), keyCenter("е"), keyCenter("т"))
        injectSwipe(points)

        val text = fieldText(TestFieldActivity.FIELD_PLAIN).trim().lowercase()
        assertEquals("одиночный свайп не должен ломаться", "привет", text)
    }

    private fun prepareSwipeField() {
        setBoolPref(PREF_SWIPE_TYPING, true)
        launchTestFields()
        openField(TestFieldActivity.FIELD_PLAIN)
        clearField(TestFieldActivity.FIELD_PLAIN)
        // Перезапуск, чтобы сервис перечитал настройку свайпа.
        device.pressBack()
        SystemClock.sleep(300)
        ensureImeEnabledAndSelected()
        openField(TestFieldActivity.FIELD_PLAIN)
        clearField(TestFieldActivity.FIELD_PLAIN)
        waitForKeyboard()
        ensureRussianLayoutForSwipe()
    }

    private fun ensureRussianLayoutForSwipe() {
        if (hasKey("в") && hasKey("а")) return
        ensureRussianLayout()
        waitForKeyboard()
        if (hasKey("в") && hasKey("а")) return
        // Попытка переключить раскладку через пробел с меткой языка.
        val space = runCatching { findKeyContaining("Engl", 700) }.getOrNull()
        if (space != null) {
            device.click(space.centerX(), space.centerY())
            SystemClock.sleep(400)
        }
        waitForKeyboard()
    }

    private fun hasKey(label: String): Boolean = runCatching { findKeyByText(label, 700) }.isSuccess

    private fun keyCenter(label: String): Point {
        val r = findKeyByText(label, 5000)
        return Point(r.centerX(), r.centerY())
    }

    private data class Point(val x: Int, val y: Int)

    private fun injectTwoFingerDrag(first: Point, path: List<Point>) {
        require(path.size >= 5) { "нужно вести второй палец минимум по 4 буквам" }
        val downTime = SystemClock.uptimeMillis()
        inject(
            event(
                downTime = downTime,
                eventTime = downTime,
                action = MotionEvent.ACTION_DOWN,
                points = listOf(first),
                actionIndex = 0
            )
        )
        sleep(60)

        val down2 = SystemClock.uptimeMillis()
        inject(
            event(
                downTime = downTime,
                eventTime = down2,
                action = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                points = listOf(first, path.first()),
                actionIndex = 1
            )
        )
        sleep(60)

        var t = down2
        for (point in path.drop(1)) {
            t += 45
            inject(
                event(
                    downTime = downTime,
                    eventTime = t,
                    action = MotionEvent.ACTION_MOVE,
                    points = listOf(first, point),
                    actionIndex = 0
                )
            )
            sleep(45)
        }

        val last = path.last()
        val up1 = SystemClock.uptimeMillis()
        inject(
            event(
                downTime = downTime,
                eventTime = up1,
                action = MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                points = listOf(first, last),
                actionIndex = 0
            )
        )
        sleep(40)

        val up2 = SystemClock.uptimeMillis()
        inject(
            event(
                downTime = downTime,
                eventTime = up2,
                action = MotionEvent.ACTION_UP,
                points = listOf(last),
                actionIndex = 0
            )
        )
        SystemClock.sleep(500)
    }

    private fun injectSwipe(points: List<Point>) {
        require(points.size >= 2)
        val downTime = SystemClock.uptimeMillis()
        inject(
            event(
                downTime = downTime,
                eventTime = downTime,
                action = MotionEvent.ACTION_DOWN,
                points = listOf(points.first()),
                actionIndex = 0
            )
        )
        var t = downTime
        for (index in 1 until points.lastIndex) {
            t += 35
            inject(
                event(
                    downTime = downTime,
                    eventTime = t,
                    action = MotionEvent.ACTION_MOVE,
                    points = listOf(points[index]),
                    actionIndex = 0
                )
            )
        }
        t += 35
        val last = points.last()
        inject(
            event(
                downTime = downTime,
                eventTime = t,
                action = MotionEvent.ACTION_UP,
                points = listOf(last),
                actionIndex = 0
            )
        )
        SystemClock.sleep(1200)
    }

    private fun event(
        downTime: Long,
        eventTime: Long,
        action: Int,
        points: List<Point>,
        actionIndex: Int
    ): MotionEvent {
        val props = Array(points.size) { i ->
            MotionEvent.PointerProperties().apply {
                id = i
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coords = Array(points.size) { i ->
            MotionEvent.PointerCoords().apply {
                x = points[i].x.toFloat()
                y = points[i].y.toFloat()
                pressure = 1f
                size = 1f
            }
        }
        return MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            points.size,
            props,
            coords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0
        )
    }

    private fun inject(event: MotionEvent) {
        try {
            val ok = InstrumentationRegistry.getInstrumentation().uiAutomation
                .injectInputEvent(event, true)
            assertTrue("injectInputEvent вернул false для action=${event.actionMasked}", ok)
        } finally {
            event.recycle()
        }
    }

    private fun sleep(ms: Long) {
        SystemClock.sleep(ms)
    }
}
