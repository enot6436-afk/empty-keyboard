package com.example.emptykeyboard

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SwipeTypingTest : ImeTestBase() {

    @Test
    fun swipeAcrossRealKeysProducesWord() {
        // Enable swipe typing and force IME to reload prefs.
        setBoolPref(PREF_SWIPE_TYPING, true)

        launchTestFields()
        openField(TestFieldActivity.FIELD_PLAIN)
        clearField(TestFieldActivity.FIELD_PLAIN)
        // Force input view restart so EmptyKeyboardService.refreshRuntimeSettings() reads the pref.
        device.pressBack()
        SystemClock.sleep(300)
        ensureImeEnabledAndSelected()
        openField(TestFieldActivity.FIELD_PLAIN)
        clearField(TestFieldActivity.FIELD_PLAIN)
        waitForKeyboard()

        val points = pickSwipePoints()
        assertTrue("Need at least 4 letter key coordinates for swipe test. windows=${dumpWindowInfo()}", points.size >= 4)

        swipePolyline(points, stepsPerSegment = 14)
        SystemClock.sleep(1500)

        val text = fieldText(TestFieldActivity.FIELD_PLAIN).trim()
        assertTrue("Swipe should produce text, got '$text'", text.isNotEmpty())
        assertTrue("Swipe result should contain letters, got '$text'", text.any { it.isLetter() })
    }

    private data class P(val x: Int, val y: Int)

    /**
     * Pick real on-screen key centers from the current layout.
     * Prefers "hello" path when English keys are visible; otherwise uses
     * any 4 visible letter keys (still real view coordinates, no hardcoding).
     */
    private fun pickSwipePoints(): List<P> {
        val hello = listOf("h", "e", "l", "l", "o")
        if (hello.all { hasKey(it) }) return hello.map { center(it) }

        // Try switching to English once.
        ensureEnglishLayout()
        openField(TestFieldActivity.FIELD_PLAIN)
        waitForKeyboard()
        if (hello.all { hasKey(it) }) return hello.map { center(it) }

        // Fallback: collect visible single-letter key buttons from the IME window.
        val letterNodes = findNodes { n ->
            n.className?.toString() == "android.widget.Button" &&
                n.text?.toString()?.length == 1 &&
                n.text?.toString()?.first()?.isLetter() == true
        }
        val points = letterNodes.mapNotNull { n ->
            val r = Rect(); n.getBoundsInScreen(r)
            if (r.isEmpty) null else P(r.centerX(), r.centerY())
        }.distinct()
        // Pick 4 spread-out points to form a plausible swipe path.
        return when {
            points.size >= 4 -> listOf(points[0], points[points.size / 3], points[points.size * 2 / 3], points.last())
            else -> points
        }
    }

    private fun hasKey(label: String): Boolean = runCatching { findKeyByText(label, 700) }.isSuccess

    private fun center(label: String): P {
        val r = findKeyByText(label, 7000)
        return P(r.centerX(), r.centerY())
    }

    private fun swipePolyline(points: List<P>, stepsPerSegment: Int) {
        require(points.size >= 2)
        val all = mutableListOf<P>()
        for (i in 0 until points.lastIndex) {
            val a = points[i]
            val b = points[i + 1]
            for (s in 0 until stepsPerSegment) {
                val t = s.toFloat() / stepsPerSegment.toFloat()
                all.add(P((a.x + (b.x - a.x) * t).toInt(), (a.y + (b.y - a.y) * t).toInt()))
            }
        }
        all.add(points.last())
        device.executeShellCommand("input motionevent DOWN ${all.first().x} ${all.first().y}")
        for (p in all.drop(1).dropLast(1)) {
            device.executeShellCommand("input motionevent MOVE ${p.x} ${p.y}")
        }
        val last = all.last()
        device.executeShellCommand("input motionevent UP ${last.x} ${last.y}")
    }
}
