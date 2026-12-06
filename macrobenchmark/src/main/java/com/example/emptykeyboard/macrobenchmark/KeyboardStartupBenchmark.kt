package com.example.emptykeyboard.macrobenchmark

import android.content.ComponentName
import android.content.Intent
import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P7: цена показа клавиатуры в кадрах.
 *
 * Замеряется нажатие на обычное поле в debug-активности с полями: IME-окно
 * принадлежит тому же процессу приложения, поэтому FrameTimingMetric
 * учитывает и его кадры.
 *
 * Активность запускается через shell, а не через `startActivityAndWait`:
 * Macrobenchmark 1.3.3 ищет процесс по `pgrep -l`, а на этом эмуляторе
 * (API 37) имя процесса обрезается до 15 символов, и проверка завершения
 * запуска ложно падает. На сам FrameTimingMetric это не влияет.
 *
 * Это эмулятор x86_64, не ARM-устройство: числа нужны для сравнения
 * «до/после» на одной машине, а не как абсолютный ориентир.
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class KeyboardStartupBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun showKeyboard() = benchmarkRule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(
            FrameTimingMetric(),
            // P7: длительность синхронной подготовки клавиатуры. Именно она
            // сокращается переносом буфера, подсказок и панелей после кадра.
            TraceSectionMetric("keyboard_on_start_input_view")
        ),
        iterations = 7,
        startupMode = StartupMode.WARM,
        // API 37-эмулятор новее, чем умеет ставить профиль profileinstaller
        // 1.4.0, поэтому профиль здесь не ставим: замеряем чистое открытие,
        // без подмешивания эффекта установки профиля. На устройстве
        // Baseline Profile применяется обычным путём.
        compilationMode = CompilationMode.Partial(
            baselineProfileMode = BaselineProfileMode.Disable,
            warmupIterations = 3
        ),
        setupBlock = {
            pressHome()
            // После переустановок система может вернуть свою клавиатуру.
            val ime = "$PACKAGE/.EmptyKeyboardService"
            device.executeShellCommand("ime enable $ime")
            device.executeShellCommand("ime set $ime")
            // Активность уже открыта к началу измерения: замеряем только
            // показ клавиатуры, а не cold start чужого экрана.
            device.executeShellCommand(
                "am start -W -n $PACKAGE/.TestFieldActivity"
            )
            device.wait(Until.findObject(By.desc(TestFields.PLAIN)), 5_000)
                ?: error("plain field not found")
        }
    ) {
        val field = device.wait(Until.findObject(By.desc(TestFields.PLAIN)), 5_000)
            ?: error("plain field not found")
        field.click()
        // Ждём клавишу клавиатуры: кнопки есть только в IME-окне.
        device.wait(
            Until.hasObject(By.pkg(packageName).clazz("android.widget.Button")),
            5_000
        )
    }

    private companion object {
        const val PACKAGE = "com.example.emptykeyboard"
    }

    /** Имена полей совпадают с TestFieldActivity из src/debug. */
    private object TestFields {
        const val PLAIN = "plain"
    }
}
