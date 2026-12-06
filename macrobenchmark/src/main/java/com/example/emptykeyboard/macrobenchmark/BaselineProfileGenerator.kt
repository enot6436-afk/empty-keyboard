package com.example.emptykeyboard.macrobenchmark

import android.content.ComponentName
import android.content.Intent
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P7: генератор Baseline Profile для пути «открыть поле → показать клавиатуру →
 * нажать букву».
 *
 * Запуск на устройстве/эмуляторе:
 * `./gradlew :macrobenchmark:connectedBenchmarkAndroidTest \
 *   -Pandroid.testInstrumentationRunnerArguments.class=...BaselineProfileGenerator`
 * Затем профиль забирается с устройства (путь печатает правило) и кладётся в
 * `app/src/main/baseline-prof.txt`. Без устройства файл не генерируется, и это
 * честно указано в документации.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    @Test
    fun keyboardOpening() = baselineProfileRule.collect(
        packageName = PACKAGE,
        maxIterations = 5
    ) {
        pressHome()
        startActivityAndWait(Intent(Intent.ACTION_MAIN).apply {
            component = ComponentName(PACKAGE, "$PACKAGE.TestFieldActivity")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        })
        val field = device.wait(Until.findObject(By.desc("plain")), 5_000)
            ?: error("plain field not found")
        field.click()
        device.wait(Until.hasObject(By.pkg(packageName).clazz("android.widget.Button")), 5_000)
        // Несколько нажатий: в профиль попадает путь ввода, а не только показ.
        repeat(4) {
            val key = device.wait(Until.findObject(By.pkg(packageName).clazz("android.widget.Button")), 2_000)
            key?.click()
        }
        device.pressBack()
    }

    private companion object {
        const val PACKAGE = "com.example.emptykeyboard"
    }
}
