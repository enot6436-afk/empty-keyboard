# Карта проекта

## Главное

| Параметр | Значение |
| --- | --- |
| Название | EmptyKeyboard (в интерфейсе — «Моя клавиатура») |
| Пакет | `com.example.emptykeyboard` |
| IME-сервис | `com.example.emptykeyboard/.EmptyKeyboardService` |
| Язык | Kotlin, UI — обычные View (не Compose) |
| minSdk / targetSdk / compileSdk | 24 / 34 / 34 |
| Версия | versionCode 4, versionName 1.3 |
| ABI | `arm64-v8a`, `armeabi-v7a` (x86_64 нет — эмулятор видит только debug) |
| Git | [enot6436-afk/empty-keyboard](https://github.com/enot6436-afk/empty-keyboard) |
| Подпись | `release.jks` + `keystore.properties` в корне (в git не попадают) |

## Дерево

```
/home/void/keyboard/
├── app/
│   ├── build.gradle.kts          настройки модуля: SDK, ABI, R8, подпись
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── assets/           словари, n-граммы, нейросеть, темы
│       │   ├── java/com/example/emptykeyboard/   весь Kotlin-код (90 файлов)
│       │   └── res/              строки, drawable, layout, values
│       ├── test/                 269 JVM-тестов
│       └── androidTest/          10 файлов / 13 инструментальных тестов
├── lm/                           исходные словари и модели (35 МБ, в APK не входят)
├── tools/                        python-скрипты сборки словарей и ассетов
├── keyboard_backup8/             старая копия проекта (52 МБ) — не трогать
├── ARCHITECTURE.md               подробная архитектура (105 КБ)
├── README.md                     описание для пользователя
├── build.gradle.kts, settings.gradle.kts, gradle.properties, gradlew
├── local.properties              путь к Android SDK (не коммитится)
├── keystore.properties + release.jks   ключ release-подписи
└── docs/, journal/               эта документация
```

## Где что искать

| Нужно | Смотреть |
| --- | --- |
| Точка входа IME, состояние клавиатуры | `EmptyKeyboardService.kt` |
| Построение клавиш и рядов | `KeyboardViewBuilder.kt`, `KeyboardLayout.kt` |
| Нажатия, долгие нажатия, свайпы | `KeyboardTouchHandler.kt`, `KeyGestures.kt`, `KeyPopup.kt` |
| Ввод текста, Backspace, автозамена | `InputActions.kt` |
| Подсказки: кандидаты и оценки | `SuggestionPipeline.kt`, `SuggestionEngine.kt` |
| Словарь, n-граммы, нейросеть | `WordDictionary.kt`, `SuggestionEngine.kt`, `NeuralReranker.kt`, `AssetPack.kt` |
| Тема, цвета, фоны, иконки | `KeyboardStyler.kt`, `KeyboardTheme.kt`, `ThemeStore.kt`, `Contrast.kt` |
| Обои и генерация фона | `Wallpaper*.kt`, `ImageProvider.kt`, `OfflineWallpaperGenerator.kt` |
| Верхняя панель и её кнопки | `KeyboardToolbar.kt`, `ClipboardPanel.kt`, `TranslationPanel.kt`, `VoiceInput.kt`, `ReplyPanel.kt` |
| Экраны настроек | `MainActivity.kt`, `ThemesActivity.kt`, `ThemesTab.kt`, `WallpapersTab.kt`, `SnippetsTab.kt`, `WallpaperGeneratorActivity.kt` |
| Строки интерфейса | `app/src/main/res/values/strings.xml` (542 строки) |
| Все настройки (prefs) | ключи `PREF_*` в `KeyboardTypes.kt` + `Prefs.kt` |

## Ассеты

`app/src/main/assets` (11 МБ, `du -sh`):

| Файл | Что это |
| --- | --- |
| `dict_ru.bin.br`, `dict_en.bin.br` | словари частот, brotli |
| `ngrams_ru.bin.br` | n-граммы русского корпуса |
| `ngrams_en.bin.br` | n-граммы английского корпуса |
| `neural_ru.tflite.br` + `neural_ru.map.br` | нейросеть-переранжировщик и словарь эмбеддингов |
| `themes/*.json` | 39 встроенных тем |
| `ATTRIBUTION.md` | источники словарей и моделей |

`lm/` — исходники, из которых собраны `.br` (в APK не попадают). Пересборка:

```sh
python3 tools/build_lm.py --langs ru --src /tmp/lmsrc --out lm --verify
python3 tools/compress_assets.py
```

## Сборки

| Артефакт | Размер | Дата |
| --- | --- | --- |
| `app/build/outputs/apk/debug/app-debug.apk` | 43,2 МБ | 06.12.2026 |
| `app/build/outputs/apk/release/app-release.apk` | см. `12-size.md` | — |

Debug установлен на эмулятор и используется для проверок. Release без
x86_64 на эмулятор не ставится: для эмулятора собирается debug-вариант.
