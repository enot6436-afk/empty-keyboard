# Сборка, установка, проверка

## Сборка

```sh
cd /home/void/keyboard
./gradlew assembleDebug     # debug APK
./gradlew assembleRelease   # release APK (R8, подпись если есть ключ)
./gradlew testDebugUnitTest # JVM-тесты (269 в 38 наборах)
```

Артефакты:

- debug: `app/build/outputs/apk/debug/app-debug.apk`
- release: `app/build/outputs/apk/release/app-release.apk` (или `...-unsigned.apk`)

Подпись release: `keystore.properties` + `release.jks` в корне. Если ключа нет,
сборка не падает — получается неподписанный APK.

## Установка на эмулятор

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell ime enable com.example.emptykeyboard/.EmptyKeyboardService
adb shell ime set    com.example.emptykeyboard/.EmptyKeyboardService
```

Проверить, что IME выбран:

```sh
adb shell settings get secure default_input_method
adb shell dumpsys input_method | grep -E 'mCurMethodId|mInputShown'
```

Если система сбросила IME на Google-клавиатуру — повторить `ime set`.

## Проверка клавиатуры

1. Открыть любое поле ввода (SMS, заметки).
2. Тап по полю — клавиатура должна показаться.
3. Окно IME:

```sh
adb shell dumpsys window windows | awk '/InputMethod/{f=1} f&&/Frames:/{print; exit}'
```

4. Тапы по буквам и лог:

```sh
adb logcat -c
adb shell input tap 120 1900
adb logcat -d | grep -E 'D/KB|FATAL|AndroidRuntime'
```

`D/KB ... down/commit` появляется, если в настройках включён `debug_touch`
(ключ `debug_touch`). Подпись пустая у глобуса — это нормально.

5. Ошибки:

```sh
adb logcat -d | grep -c 'FATAL EXCEPTION'
adb logcat -d | grep -c 'ANR in'
```

## Проверка настроек через prefs

Быстрый способ включить/выключить функцию без похода по меню:

```sh
adb shell am force-stop com.example.emptykeyboard
adb shell "run-as com.example.emptykeyboard cat shared_prefs/com.example.emptykeyboard_preferences.xml"
```

Файл: `shared_prefs/com.example.emptykeyboard_preferences.xml`. Например,
глобус: `<boolean name="globe_key" value="true" />`. После правки prefs
перезапустить IME (force-stop) — сервис перечитает настройки при следующем
показе.

## Тесты

JVM-тесты: `app/src/test/java/com/example/emptykeyboard` и подпакет
`privacy` — **269 тестов в 38 наборах**, включая `AssetPackTest`,
`LanguageAssetsTest`, `RuntimeSettingsTest`, тесты тем, подсказок,
приватности и логов. Файлов с `@Test` — 35.

Инструментальные тесты (с P5): `app/src/androidTest/java/...` —
`ImeLifecycleTest`, `ClipboardPrivacyTest`, `PasswordPrivacyTest`,
`ReplyKeyFieldTest`, `SwipeTypingTest`, `SensitivePanelsTest`,
`SwipeMultitouchTest`, `MultiFieldIsolationTest`, `MainStepsTest`,
`VoiceDisclosureTest`, `ScreenshotCacheRuntimeTest`, `EmojiPanelTest` и база `ImeTestBase`.

## Macrobenchmark (P7)

Модуль `:macrobenchmark` собирается только под `benchmark`-вариант `app`
(правила release, R8, без отладки, x86_64, отладочная подпись). Замер
показа клавиатуры:

```sh
adb shell input keyevent KEYCODE_HOME
./gradlew :macrobenchmark:connectedBenchmarkAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.example.emptykeyboard.macrobenchmark.KeyboardStartupBenchmark \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR,LOW-BATTERY
```

Результат в JSON:
`macrobenchmark/build/outputs/connected_android_test_additional_output/benchmark/connected/<устройство>/*-benchmarkData.json`.
Метрики: `FrameTimingMetric` и `TraceSectionMetric` для секции
`keyboard_on_start_input_view`.

Baseline Profile: `app/src/main/baseline-prof.txt`; пересобрать release с
ним — обычный `assembleRelease`. Генератор `BaselineProfileGenerator` есть в
модуле, но на эмуляторе API 37 профиль через profileinstaller 1.4.0 не
устанавливается; текущий профиль снят вручную с debug-прогона. Замеры и
профиль — только для сравнения на одной машине; эмулятор x86_64 не заменяет
ARM-устройство.

## Диагностика

| Симптом | Что смотреть |
| --- | --- |
| Клавиатура не появляется | `settings get secure default_input_method`, `dumpsys input_method` |
| Нажатия не доходят | окно IME в `dumpsys window`, логи `D/KB`, `D/INSETS` |
| Тема не применилась | `THEME`, `layout reload failed` |
| Подсказки пустые | `SuggestionDebugPanel` (долгое нажатие на версию в приложении) |
| Падение при старте | `adb logcat -b crash`, `FATAL EXCEPTION` |
