package com.example.emptykeyboard

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Точечные исключения Android Backup (P2).
 *
 * Проверяются оба XML-файла: `fullBackupContent` для API < 31 и
 * `dataExtractionRules` для API 31+, причём для cloud-backup и
 * device-transfer. Обычные настройки не исключаются.
 */
class BackupRulesTest {

    private data class Rule(val domain: String, val path: String)

    private val expected = setOf(
        Rule("sharedpref", "ek_secrets.xml"),
        Rule("sharedpref", "clipboard_history.xml"),
        Rule("file", "usermodel_ru.bin"),
        Rule("file", "usermodel_en.bin"),
        Rule("file", "snippets/")
    )

    @Test
    fun fullBackupRulesExcludeSensitiveData() {
        val root = parse(File("src/main/res/xml/backup_rules.xml")).documentElement
        val excludes = excludes(root)
        assertTrue(
            "в backup_rules.xml не хватает исключений: ${expected - excludes}",
            excludes.containsAll(expected)
        )
    }

    @Test
    fun dataExtractionRulesExcludeSensitiveDataForCloudAndTransfer() {
        val root = parse(File("src/main/res/xml/data_extraction_rules.xml")).documentElement
        val cloud = child(root, "cloud-backup")
        val transfer = child(root, "device-transfer")
        assertNotNull("нет секции cloud-backup", cloud)
        assertNotNull("нет секции device-transfer", transfer)

        for ((name, section) in listOf("cloud-backup" to cloud!!, "device-transfer" to transfer!!)) {
            val excludes = excludes(section)
            assertTrue(
                "в $name не хватает исключений: ${expected - excludes}",
                excludes.containsAll(expected)
            )
        }
    }

    @Test
    fun manifestKeepsBackupEnabledAndReferencesBothRules() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(
            "allowBackup должен остаться включённым",
            manifest.contains("""android:allowBackup="true"""")
        )
        assertTrue(
            "manifest должен ссылаться на backup_rules",
            manifest.contains("""android:fullBackupContent="@xml/backup_rules"""")
        )
        assertTrue(
            "manifest должен ссылаться на data_extraction_rules",
            manifest.contains("""android:dataExtractionRules="@xml/data_extraction_rules"""")
        )
    }

    @Test
    fun apiKeyUsesSeparatePreferencesFile() {
        val source = File("src/main/java/com/example/emptykeyboard/SecretStore.kt").readText()
        assertTrue(
            "ключ должен храниться в отдельном файле ek_secrets",
            source.contains("""const val PREFS_NAME = "ek_secrets"""")
        )
    }

    private fun parse(file: File): Document {
        val factory = DocumentBuilderFactory.newInstance()
        return factory.newDocumentBuilder().parse(file)
    }

    private fun excludes(parent: Element): Set<Rule> {
        val result = mutableSetOf<Rule>()
        val nodes = parent.getElementsByTagName("exclude")
        for (i in 0 until nodes.length) {
            val element = nodes.item(i) as Element
            result.add(Rule(element.getAttribute("domain"), element.getAttribute("path")))
        }
        return result
    }

    private fun child(parent: Element, name: String): Element? {
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            if (node is Element && node.tagName == name) return node
        }
        return null
    }
}
