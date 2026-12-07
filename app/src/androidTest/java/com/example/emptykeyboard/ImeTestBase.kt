package com.example.emptykeyboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertTrue
import org.junit.Before

abstract class ImeTestBase {

    protected lateinit var device: UiDevice
    protected lateinit var targetContext: Context

    protected val pkg: String get() = targetContext.packageName
    protected val imeId: String get() = "$pkg/.EmptyKeyboardService"

    @Before
    open fun baseSetUp() {
        device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        ensureImeEnabledAndSelected()
        setBoolPref(PREF_SUGGESTIONS_ENABLED, true)
        setBoolPref("autocorrect", false)
        setBoolPref(PREF_SWIPE_TYPING, false)
        setBoolPref(PREF_CLIPBOARD_CAPSULE, true)
        setBoolPref(PREF_INCOGNITO, false)
    }

    protected fun ensureImeEnabledAndSelected() {
        device.executeShellCommand("ime enable $imeId")
        device.executeShellCommand("ime set $imeId")
        SystemClock.sleep(800)
        val current = Settings.Secure.getString(
            targetContext.contentResolver,
            Settings.Secure.DEFAULT_INPUT_METHOD
        )
        // Some devices need a second attempt.
        if (current == null || !current.contains(pkg)) {
            device.executeShellCommand("ime set $imeId")
            SystemClock.sleep(800)
        }
    }

    protected fun launchTestFields() {
        val intent = Intent(targetContext, TestFieldActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        targetContext.startActivity(intent)
        val ok = device.wait(Until.hasObject(By.pkg(pkg).desc(TestFieldActivity.FIELD_PLAIN)), 5000)
        assertTrue("TestFieldActivity not visible", ok)
    }

    protected fun openField(desc: String) {
        val field = device.wait(Until.findObject(By.pkg(pkg).desc(desc)), 5000)
        if (field != null) {
            field.click()
        } else {
            // Поле может быть закрыто окном IME (например, после поворота на
            // низком ландшафтном экране): UiDevice его уже не находит, а
            // UiAutomation узел видит. Фокусируем через accessibility-действие.
            val node = waitForFieldNode(desc)
            if (!node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                throw AssertionError("Field not clickable: $desc; windows=${dumpWindowInfo()}")
            }
        }
        SystemClock.sleep(600)
        waitForKeyboard()
    }

    protected fun waitForField(desc: String, timeoutMs: Long = 5000): UiObject2 {
        val obj = device.wait(Until.findObject(By.pkg(pkg).desc(desc)), timeoutMs)
        assertTrue("Field not found: $desc; windows=${dumpWindowInfo()}", obj != null)
        return obj!!
    }

    /**
     * Ждёт узел поля через UiAutomation. Нужен, когда окно IME закрывает поле
     * и UiDevice перестаёт его находить, хотя узел остаётся в дереве.
     */
    protected fun waitForFieldNode(desc: String, timeoutMs: Long = 5000): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            val node = findNode {
                it.contentDescription?.toString() == desc &&
                    it.className?.toString() == "android.widget.EditText"
            }
            if (node != null) return node
            SystemClock.sleep(150)
        }
        throw AssertionError("Field node not found: $desc; windows=${dumpWindowInfo()}")
    }

    /**
     * Читает текст поля через UiAutomation.
     *
     * На низком ландшафтном экране IME может закрыть всё окно активности:
     * EditText остаётся в дереве доступности с текстом, но
     * UiDevice.findObject его уже не возвращает. Чтение через сырой узел
     * сохраняет проверку текста, а не ослабляет её.
     */
    protected fun fieldText(desc: String, timeoutMs: Long = 5000): String {
        val node = waitForFieldNode(desc, timeoutMs)
        return node.text?.toString() ?: ""
    }

    /**
     * Ждёт именно активное окно нашего пакета, а не просто наличие узла.
     */
    protected fun waitForActiveWindow(timeoutMs: Long = 8000) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            val active = try {
                InstrumentationRegistry.getInstrumentation().uiAutomation.windows
                    .firstOrNull { it.isActive && it.root?.packageName == pkg }
            } catch (_: Throwable) {
                null
            }
            if (active != null) return
            SystemClock.sleep(200)
        }
        throw AssertionError("Active window of $pkg not found; windows=${dumpWindowInfo()}")
    }

    protected fun clearField(desc: String) {
        openField(desc)
        waitForField(desc).click()
        SystemClock.sleep(150)
        device.executeShellCommand("input keyevent KEYCODE_MOVE_END")
        repeat(40) { device.executeShellCommand("input keyevent KEYCODE_DEL") }
        SystemClock.sleep(200)
    }

    protected fun waitForKeyboard(timeoutMs: Long = 8000) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (isKeyboardVisible()) return
            SystemClock.sleep(200)
        }
        assertTrue("Keyboard not visible. windows=${dumpWindowInfo()}", isKeyboardVisible())
    }

    protected fun isKeyboardVisible(): Boolean {
        return hasKeyboardSpace() || findLetterKey() != null
    }

    protected fun assertKeyboardShown() {
        assertTrue("Keyboard should be visible. windows=${dumpWindowInfo()}", isKeyboardVisible())
    }

    protected fun assertKeyboardHidden() {
        SystemClock.sleep(500)
        assertTrue("Keyboard should be hidden. windows=${dumpWindowInfo()}", !hasKeyboardSpace())
    }

    protected fun hasKeyboardKey(label: String): Boolean = findNodeByText(label) != null

    protected fun hasKeyboardSpace(): Boolean {
        return findNode { node ->
            val t = node.text?.toString().orEmpty()
            node.className?.toString() == "android.widget.Button" &&
                (t.contains("Русск") || t.contains("Engl") || t == "Пробел")
        } != null
    }

    protected fun findKeyByText(label: String, timeoutMs: Long = 5000): Rect {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            val node = findNodeByText(label)
            if (node != null) {
                val r = Rect()
                node.getBoundsInScreen(r)
                if (!r.isEmpty) return r
            }
            SystemClock.sleep(150)
        }
        throw AssertionError("Key not found: $label; windows=${dumpWindowInfo()}")
    }

    protected fun findKeyContaining(fragment: String, timeoutMs: Long = 5000): Rect {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            val node = findNode { n ->
                n.className?.toString() == "android.widget.Button" &&
                    (n.text?.toString().orEmpty().contains(fragment))
            }
            if (node != null) {
                val r = Rect()
                node.getBoundsInScreen(r)
                if (!r.isEmpty) return r
            }
            SystemClock.sleep(150)
        }
        throw AssertionError("Key containing not found: $fragment; windows=${dumpWindowInfo()}")
    }

    protected fun tapKey(label: String) {
        val r = findKeyByText(label)
        device.click(r.centerX(), r.centerY())
        SystemClock.sleep(150)
    }

    protected fun tapSpace() {
        val r = runCatching { findKeyContaining("Русск", 1000) }.getOrNull()
            ?: runCatching { findKeyContaining("Engl", 1000) }.getOrNull()
            ?: findKeyContaining("Пробел", 2000)
        device.click(r.centerX(), r.centerY())
        SystemClock.sleep(200)
    }

    /** Find any single-letter key button (layout-agnostic). */
    protected fun findLetterKey(): AccessibilityNodeInfo? {
        return findNode { n ->
            n.className?.toString() == "android.widget.Button" &&
                (n.text?.toString()?.length == 1) &&
                (n.text?.toString()?.first()?.isLetter() == true) &&
                // Строка подсказок — тоже Button с одной буквой, когда
                // подсказка короткая. У неё ровно 3 слота, у ряда клавиш
                // заметно больше: так подсказка не подменяет клавишу.
                (n.parent?.childCount ?: 0) >= 5
        }
    }

    protected fun tapAnyLetterKey(): String {
        val node = findLetterKey() ?: throw AssertionError("No letter key found; windows=${dumpWindowInfo()}")
        val r = Rect(); node.getBoundsInScreen(r)
        val label = node.text.toString()
        device.click(r.centerX(), r.centerY())
        SystemClock.sleep(150)
        return label
    }

    protected fun ensureEnglishLayout() {
        if (runCatching { findKeyContaining("Engl", 800) }.isSuccess) return
        val space = runCatching { findKeyContaining("Русск", 800) }.getOrNull()
        if (space != null) {
            swipeAcross(space)
            if (runCatching { findKeyContaining("Engl", 1500) }.isSuccess) return
            val space2 = runCatching { findKeyContaining("Русск", 800) }.getOrNull()
            if (space2 != null) swipeAcross(space2, reverse = true)
        }
    }

    protected fun ensureRussianLayout() {
        if (runCatching { findKeyContaining("Русск", 800) }.isSuccess) return
        val space = runCatching { findKeyContaining("Engl", 800) }.getOrNull() ?: return
        swipeAcross(space)
    }

    private fun swipeAcross(r: Rect, reverse: Boolean = false) {
        val y = r.centerY()
        val left = r.left + r.width() / 5
        val right = r.right - r.width() / 5
        if (reverse) device.swipe(right, y, left, y, 30) else device.swipe(left, y, right, y, 30)
        SystemClock.sleep(700)
    }

    protected fun setBoolPref(key: String, value: Boolean) {
        val prefs = targetContext.getSharedPreferences(
            targetContext.packageName + "_preferences",
            Context.MODE_PRIVATE
        )
        prefs.edit().putBoolean(key, value).commit()
    }

    protected fun setClipboard(text: String) {
        val cm = targetContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        runOnMain { cm.setPrimaryClip(ClipData.newPlainText("test", text)) }
        SystemClock.sleep(300)
    }

    protected fun runOnMain(block: () -> Unit) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
    }

    protected fun dumpWindowInfo(): String {
        return try {
            val wins = InstrumentationRegistry.getInstrumentation().uiAutomation.windows
            wins.joinToString(" | ") { w ->
                "type=${w.type} pkg=${w.root?.packageName} title=${w.title} active=${w.isActive}"
            }
        } catch (t: Throwable) {
            "unavailable:${t.javaClass.simpleName}"
        }
    }

    protected fun pressBack() {
        device.pressBack()
        SystemClock.sleep(400)
    }

    // ---- UiAutomation-based node lookup (sees IME window) ----

    protected fun findNodeByText(text: String): AccessibilityNodeInfo? {
        return findNode { (it.text?.toString() ?: "") == text }
    }

    protected fun findNodeByDescContaining(fragment: String): AccessibilityNodeInfo? {
        return findNode { (it.contentDescription?.toString() ?: "").contains(fragment) }
    }

    protected fun findNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        val windows = try {
            InstrumentationRegistry.getInstrumentation().uiAutomation.windows
        } catch (_: Throwable) {
            emptyList()
        }
        for (w in windows) {
            val root = try { w.root } catch (_: Throwable) { null } ?: continue
            val found = findNodeRecursive(root, predicate)
            if (found != null) return found
        }
        return null
    }

    protected fun findNodes(predicate: (AccessibilityNodeInfo) -> Boolean): List<AccessibilityNodeInfo> {
        val out = mutableListOf<AccessibilityNodeInfo>()
        val windows = try {
            InstrumentationRegistry.getInstrumentation().uiAutomation.windows
        } catch (_: Throwable) {
            emptyList()
        }
        for (w in windows) {
            val root = try { w.root } catch (_: Throwable) { null } ?: continue
            collectNodes(root, predicate, out)
        }
        return out
    }

    private fun collectNodes(node: AccessibilityNodeInfo, predicate: (AccessibilityNodeInfo) -> Boolean, out: MutableList<AccessibilityNodeInfo>) {
        if (predicate(node)) out.add(node)
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectNodes(child, predicate, out)
        }
    }

    private fun findNodeRecursive(node: AccessibilityNodeInfo, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (predicate(node)) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findNodeRecursive(child, predicate)
            if (found != null) return found
        }
        return null
    }
}
