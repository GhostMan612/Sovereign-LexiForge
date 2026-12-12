package com.sovereign.lexiforge.data.backup

import com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner
import org.junit.runner.RunWith
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * BU-P1 (audit #25): the backup-rules posture is exclude-everything until
 * BU-D5 is decided. Asserts the XML *contents*, not mere file existence:
 * all nine domains excluded in every section, zero includes anywhere, and
 * the manifest wiring (allowBackup stays false; both rules files
 * referenced). Domains per developer.android.com/identity/data/autobackup
 * (verified live 6 Dec 2026): file, database, sharedpref, external, root,
 * device_file, device_database, device_sharedpref, device_root.
 *
 * Pure JVM: reads the committed source files the way
 * [com.sovereign.lexiforge.ui.theme.AssetPackResourcesTest] does — no
 * Robolectric, no Android classes.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class BackupRulesTest {
    private val main = listOf(
        File("src/main"), File("app/src/main"), File("android/app/src/main"),
    ).first { File(it, "AndroidManifest.xml").isFile }.canonicalFile
    private val res = File(main, "res")
    private val androidNamespace = "http://schemas.android.com/apk/res/android"

    /** The nine domains the platform accepts in include/exclude rules. */
    private val allDomains = setOf(
        "file", "database", "sharedpref", "external", "root",
        "device_file", "device_database", "device_sharedpref", "device_root",
    )

    private fun xml(file: File): Document =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(file)

    private fun section(doc: Document, tag: String): Element {
        val nodes = doc.getElementsByTagName(tag)
        assertEquals("expected exactly one <$tag> section", 1, nodes.length)
        return nodes.item(0) as Element
    }

    private fun assertExcludeEverything(section: Element, label: String) {
        val excludes = section.getElementsByTagName("exclude")
        assertEquals(
            "$label: expected one exclude per domain",
            allDomains.size, excludes.length,
        )
        val domains = (0 until excludes.length).map { i ->
            val el = excludes.item(i) as Element
            assertEquals(
                "$label: exclude path must be the whole domain",
                ".", el.getAttribute("path"),
            )
            el.getAttribute("domain")
        }.toSet()
        assertEquals(
            "$label: excluded domains must be exactly the nine platform domains",
            allDomains, domains,
        )
        assertEquals(
            "$label: no includes may exist in an exclude-everything section",
            0, section.getElementsByTagName("include").length,
        )
    }

    @Test fun `data extraction rules exclude everything in both transfer modes`() {
        val doc = xml(File(res, "xml/data_extraction_rules.xml"))
        assertEquals("data-extraction-rules", doc.documentElement.tagName)
        assertExcludeEverything(section(doc, "cloud-backup"), "cloud-backup")
        assertExcludeEverything(section(doc, "device-transfer"), "device-transfer")
        assertEquals(
            "no cross-platform-transfer section is configured",
            0, doc.getElementsByTagName("cross-platform-transfer").length,
        )
    }

    @Test fun `backup rules exclude everything for API 26-30`() {
        val doc = xml(File(res, "xml/backup_rules.xml"))
        assertEquals("full-backup-content", doc.documentElement.tagName)
        assertExcludeEverything(doc.documentElement, "full-backup-content")
    }

    @Test fun `manifest keeps backups off and wires both rules files`() {
        val application =
            xml(File(main, "AndroidManifest.xml"))
                .getElementsByTagName("application").item(0)
        val attrs = application.attributes
        assertEquals("false", attrs.getNamedItemNS(androidNamespace, "allowBackup").nodeValue)
        assertEquals(
            "@xml/data_extraction_rules",
            attrs.getNamedItemNS(androidNamespace, "dataExtractionRules").nodeValue,
        )
        assertEquals(
            "@xml/backup_rules",
            attrs.getNamedItemNS(androidNamespace, "fullBackupContent").nodeValue,
        )
    }

    @Test fun `device-transfer exclusion covers the Keystore-wrapped secrets prefs`() {
        // lexiforge_secrets.xml holds API-key ciphertext whose Keystore key
        // never leaves the device (BU-m3); transferring it would only
        // manufacture a re-enter-your-key prompt. The sharedpref "." exclude
        // in device-transfer covers it — assert the domain explicitly.
        val doc = xml(File(res, "xml/data_extraction_rules.xml"))
        val transfer = section(doc, "device-transfer")
        val excludes = transfer.getElementsByTagName("exclude")
        val sharedpref = (0 until excludes.length).map { excludes.item(it) as Element }
            .firstOrNull { it.getAttribute("domain") == "sharedpref" }
        assertNotNull("device-transfer must exclude the sharedpref domain", sharedpref)
        assertEquals(".", sharedpref!!.getAttribute("path"))
    }
}
