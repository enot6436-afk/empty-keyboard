package com.example.emptykeyboard

/**
 * Набор эмодзи для панели клавиатуры.
 *
 * Эмодзи собраны по категориям и хранятся строками-константами: ассеты и
 * новые зависимости не нужны. Порядок категорий и первый эмодзи смайлов
 * используются тестом.
 */
internal object EmojiCatalog {

    data class Category(val title: String, val emojis: List<String>)

    private fun split(value: String): List<String> = value.trim().split(Regex("\\s+"))

    val SMILEYS: List<String> = split(
        "😀 😃 😄 😁 😆 😅 🤣 😂 🙂 🙃 😉 😊 😇 🥰 😍 🤩 😘 😗 😚 😙 " +
            "😋 😛 😜 🤪 😝 🤑 🤗 🤭 🤫 🤔 🤐 🤨 😐 😑 😶 😏 😒 🙄 😬 " +
            "😮‍💨 🤥 😌 😔 😪 🤤 😴"
    )

    val GESTURES: List<String> = split(
        "👍 👎 👌 🤌 🤏 ✌️ 🤞 🤟 🤘 🤙 👋 🤚 🖐️ ✋ 🖖 👊 ✊ 🤛 🤜 " +
            "👏 🙌 👐 🤲 🙏 💪"
    )

    val HEARTS: List<String> = split(
        "❤️ 🧡 💛 💚 💙 💜 🖤 🤍 🤎 💔 ❤️‍🔥 ❤️‍🩹 ❣️ 💕 💞 💓 💗 💖 💘 💝 💟"
    )

    val ANIMALS: List<String> = split(
        "🐶 🐱 🐭 🐹 🐰 🦊 🐻 🐼 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🐔 🐧 🐦 " +
            "🦆 🦉 🐴 🦄 🐝 🐢"
    )

    val FOOD: List<String> = split(
        "🍏 🍎 🍐 🍊 🍋 🍌 🍉 🍇 🍓 🍒 🍑 🥭 🍍 🥥 🥝 🍅 🥑 🍔 🍟 " +
            "🍕 🌭 🍿 🍩 🍪"
    )

    val ACTIVITIES: List<String> = split(
        "⚽ 🏀 🏈 ⚾ 🎾 🏐 🏓 🏸 🥅 🎯 🎮 🎲 🎸 🎧 🎬 🎨 🏆 🥇 🎉 🎊"
    )

    val TRAVEL: List<String> = split(
        "🚗 🚕 🚙 🚌 🚎 🏎️ 🚓 🚑 🚒 🚐 🚚 🚜 🚲 🛵 🏍️ ✈️ 🚀 🚁 ⛵ 🚦"
    )

    val OBJECTS: List<String> = split(
        "⌚ 📱 💻 ⌨️ 🖥️ 🖨️ 📷 📞 ☎️ 📺 📻 ⏰ 💡 🔦 📚 ✏️ 💼 📁 🔑 🔒"
    )

    val SYMBOLS: List<String> = split(
        "✅ ❌ ❓ ❗ ⭐ 🌟 🔥 💯 ✨ 🎵 ☀️ 🌙 ☁️ 🌈 ❄️ ⚡ 💧 ☕ 🎁 💬"
    )

    val CATEGORIES: List<Category> = listOf(
        Category("Смайлы", SMILEYS),
        Category("Жесты", GESTURES),
        Category("Сердца", HEARTS),
        Category("Животные", ANIMALS),
        Category("Еда", FOOD),
        Category("Активности", ACTIVITIES),
        Category("Транспорт", TRAVEL),
        Category("Предметы", OBJECTS),
        Category("Символы", SYMBOLS)
    )

    /** Все эмодзи одним списком: удобно для проверок. */
    val ALL: List<String> = CATEGORIES.flatMap { it.emojis }
}
