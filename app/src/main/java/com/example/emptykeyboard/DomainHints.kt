package com.example.emptykeyboard

/**
 * Домены и расширения для подсказок в полях адреса и почтового адреса.
 *
 * Список зашит в приложение: он не зависит от того, что пользователь вводил,
 * поэтому ничего лишнего на диске не хранится. Порядок в списках — это
 * порядок частоты: первые идут самыми частыми.
 */
internal object DomainHints {

    /** Домены: подставляются и в адрес сайта, и в почтовый адрес. */
    val DOMAINS: List<String> = listOf(
        "gmail.com",
        "mail.ru",
        "yandex.ru",
        "yandex.com",
        "outlook.com",
        "hotmail.com",
        "icloud.com",
        "live.com",
        "proton.me",
        "protonmail.com",
        "bk.ru",
        "list.ru",
        "inbox.ru",
        "rambler.ru",
        "ukr.net",
        "ya.ru",
        "me.com",
        "mail.com",
        "zoho.com",
        "fastmail.com",
        "aol.com",
        "yandex.by",
        "google.com",
        "wikipedia.org",
        "github.com",
        "youtube.com",
        "amazon.com",
        "microsoft.com",
        "apple.com"
    )

    /** Расширения (домены верхнего уровня): подставляются после точки. */
    val EXTENSIONS: List<String> = listOf(
        "com",
        "ru",
        "net",
        "org",
        "info",
        "biz",
        "io",
        "co",
        "me",
        "app",
        "dev",
        "site",
        "online",
        "shop",
        "store",
        "tech",
        "cloud",
        "xyz",
        "edu",
        "gov",
        "uk",
        "de",
        "fr",
        "it",
        "es",
        "us",
        "рф"
    )

    /** Домены, начинающиеся с набранного начала. */
    fun domainsStartingWith(prefix: String): List<String> {
        if (prefix.isEmpty()) return DOMAINS
        val lower = prefix.lowercase()
        return DOMAINS.filter { it.startsWith(lower) }
    }

    /** Расширения, начинающиеся с набранного начала. */
    fun extensionsStartingWith(prefix: String): List<String> {
        if (prefix.isEmpty()) return EXTENSIONS
        val lower = prefix.lowercase()
        return EXTENSIONS.filter { it.startsWith(lower) }
    }
}
