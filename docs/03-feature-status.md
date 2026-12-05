# Что есть и в каком состоянии

Легенда:

- ✅ — проверено на эмуляторе в этой сессии;
- 🟡 — код есть, в этой сессии не проверялось;
- ❌ — нет.

## Клавиатура

| Функция | Статус | Где |
| --- | --- | --- |
| Показ клавиатуры как IME | ✅ | `EmptyKeyboardService` |
| Русская и английская раскладки | ✅ | `KeyboardLayout.kt` |
| Ввод букв, `D/KB`-лог нажатий | ✅ | `KeyboardTouchHandler`, `InputActions` |
| Переключение языка кнопкой-глобусом | ✅ (debug) | `KeyGestures`, `KeyboardStyler` |
| Цифровой ряд, страницы символов | 🟡 | `KeyboardLayout` |
| Shift / Caps Lock | 🟡 | `KeyboardTouchHandler` |
| Пузырь над буквой, варианты по долгому нажатию | 🟡 | `KeyPopup` |
| Свайп-ввод по буквам | ✅ | `SwipeType` |
| Смена языка свайпом по пробелу | 🟡 | `KeyGestures` |
| Звуки и вибрация | 🟡 | `KeySounds`, `KeySoundSynth` |
| Анимации нажатия (волна, искры, след, подсветка) | 🟡 | `KeyFx` |
| Верхняя панель (буфер, перевод, голос, ответ) | 🟡 | `KeyboardToolbar` и панели |

## Подсказки

| Функция | Статус | Где |
| --- | --- | --- |
| Словарь RU/EN | 🟡 | `WordDictionary`, `AssetPack` |
| N-граммы | 🟡 | `SuggestionEngine` |
| Нейросеть-переранжировщик | 🟡 | `NeuralReranker` (модель в assets) |
| Пользовательская модель и обучение | 🟡 | `UserModel` |
| Исправление по попаданиям пальца | 🟡 | `TouchModel`, `SuggestionPipeline` |
| Автозамена | 🟡 | `InputActions`, `SuggestionPipeline` |
| Восстановление «ё» | 🟡 | `SuggestionEngine` |
| Вычисления и перевод единиц в подсказках | 🟡 | `ExpressionHints`, `UnitConverter` |
| Перевод слова из чужой раскладки | 🟡 | `LayoutTranslation` |
| Домены в адресных полях | 🟡 | `DomainHints` |

## Дополнительно

| Функция | Статус | Где |
| --- | --- | --- |
| История буфера обмена | 🟡 | `ClipboardHistory`, `ClipboardPanel` |
| Свежие скриншоты | ✅ | `RecentScreenshot` |
| Голосовой ввод | 🟡 | `VoiceInput`, `VoiceRecognition` |
| Перевод на устройстве (ML Kit) | 🟡 | `Translation*` |
| Ответ на сообщение по своему API-ключу | 🟡 | `Reply*` |
| Сниппеты | 🟡 | `Snippet*` |
| 39 встроенных тем | 🟡 | `assets/themes`, `ThemeStore` |
| Свои темы, редактор, экспорт/импорт | 🟡 | `ThemesTab`, `ThemesActivity` |
| Обои из галереи, настройка, кэш | ✅ | `Wallpaper*`, `WallpapersTab` |
| Иконка приложения (adaptive) | ✅ | `mipmap-anydpi-v26`, `AndroidManifest.xml` |
| Живые обои | 🟡 | `AnimatedWallpaper` |
| Генерация фона (сеть + офлайн) | ✅ | `WallpaperGeneratorActivity`, `ImageProvider`, `OfflineWallpaperGenerator`, `OfflineScenes` |
| Тема «под цвет обоев» | 🟡 | `WallpaperTheme` |
| Сниппеты: импорт/экспорт JSON | 🟡 | `SnippetFiles`, `SnippetsTab` |

## Чего нет

| Чего нет | Комментарий |
| --- | --- |
| Git-репозитория | История и откат сейчас недоступны, см. `04-known-issues.md`. |
| CI | Сборка и тесты запускаются вручную. |
| UI- и инструментальных тестов | `app/src/androidTest` пуст, проверка только руками на эмуляторе. |
| Лицензии | Файла `LICENSE` нет. |
| Политики конфиденциальности | Отдельного файла нет — нужна для Google Play. |
| Store-листинга | Иконок, скриншотов, описания для Play нет. |
| x86_64 в release | На эмулятор ставится только debug-сборка. |
| Рекламы и телеметрии | И это хорошо: их нет и не должно появиться. |
