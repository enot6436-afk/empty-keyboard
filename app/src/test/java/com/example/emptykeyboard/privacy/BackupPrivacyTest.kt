package com.example.emptykeyboard.privacy

import com.example.emptykeyboard.ClipboardHistory
import com.example.emptykeyboard.EmptyKeyboardService.Language
import com.example.emptykeyboard.SecretStore
import com.example.emptykeyboard.SnippetStore
import com.example.emptykeyboard.SourceScan
import com.example.emptykeyboard.UserModel
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * P4: чувствительные данные не попадают в Android Backup.
 *
 * Пути берутся из констант кода, а не только из литералов: если имя файла
 * модели или prefs изменится, тест это заметит.
 */
class BackupPrivacyTest {

    private data class Rule(val domain: String, val path: String)

    private val sensitive = setOf(
        Rule("sharedpref", SecretStore.PREFS_NAME + ".xml"),
        Rule("sharedpref", ClipboardHistory.PREFS_NAME + ".xml"),
        Rule("file", "usermodel_${UserModel.code(Language.RU)}.bin"),
        Rule("file", "usermodel_${UserModel.code(Language.EN)}.bin"),
        Rule("file", SnippetStore.DIR_NAME + "/")
    )

    private val backupXml = File("src/main/res/xml/backup_rules.xml")
    private val extractionXml = File("src/main/res/xml/data_extraction_rules.xml")

    @Test
    fun fullBackupRulesExcludeEverySensitivePath() {
        val root = parse(backupXml).documentElement
        val excludes = excludes(root)
        assertTrue("нет исключений: ${sensitive - excludes}", excludes.containsAll(sensitive))
        assertTrue("в backup_rules.xml не должно быть include", includes(root).isEmpty())
    }

    @Test
    fun cloudBackupAndDeviceTransferExcludeEverySensitivePath() {
        val root = parse(extractionXml).documentElement
        val cloud = child(root, "cloud-backup")
        val transfer = child(root, "device-transfer")
        assertNotNull("нет cloud-backup", cloud)
        assertNotNull("нет device-transfer", transfer)
        for ((name, section) in listOf("cloud-backup" to cloud!!, "device-transfer" to transfer!!)) {
            val excludes = excludes(section)
            assertTrue("$name: нет исключений: ${sensitive - excludes}", excludes.containsAll(sensitive))
            assertTrue("$name: не должно быть include", includes(section).isEmpty())
        }
    }

    @Test
    fun ordinarySettingsStayInBackup() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(
            "allowBackup должен оставаться включённым для обычных настроек",
            manifest.contains("""android:allowBackup="true"""")
        )
        assertTrue(manifest.contains("""android:fullBackupContent="@xml/backup_rules""""))
        assertTrue(manifest.contains("""android:dataExtractionRules="@xml/data_extraction_rules""""))
        assertTrue(
            "открытый HTTP запрещён",
            manifest.contains("""android:usesCleartextTraffic="false"""")
        )
    }

    @Test
    fun sensitiveStorageNamesMatchTheExcludedFiles() {
        assertTrue(SecretStore.PREFS_NAME.isNotEmpty())
        assertTrue(ClipboardHistory.PREFS_NAME.isNotEmpty())
        assertTrue(SnippetStore.DIR_NAME == "snippets")
        assertTrue(
            "имя модели строится из usermodel_<код>.bin",
            Regex("""fun\s+modelFile\b[\s\S]{0,200}?usermodel_""")
                .containsMatchIn(SourceScan.source("UserModel.kt"))
        )
    }

    private fun parse(file: File): Document =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)

    private fun excludes(parent: Element): Set<Rule> = rules(parent, "exclude")

    private fun includes(parent: Element): Set<Rule> = rules(parent, "include")

    private fun rules(parent: Element, tag: String): Set<Rule> {
        val result = mutableSetOf<Rule>()
        val nodes = parent.getElementsByTagName(tag)
        for (index in 0 until nodes.length) {
            val element = nodes.item(index) as Element
            result.add(Rule(element.getAttribute("domain"), element.getAttribute("path")))
        }
        return result
    }

    private fun child(parent: Element, name: String): Element? {
        for (index in 0 until parent.childNodes.length) {
            val node = parent.childNodes.item(index)
            if (node is Element && node.tagName == name) return node
        }
        return null
    }
}
