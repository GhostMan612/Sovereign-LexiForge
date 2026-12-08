// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.theme

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import javax.xml.parsers.DocumentBuilderFactory

/** Checks the committed resources, not the optional unpacked source directory. */
class AssetPackResourcesTest {
    private val main = listOf(
        File("src/main"), File("app/src/main"), File("android/app/src/main"),
    ).first { File(it, "AndroidManifest.xml").isFile }.canonicalFile
    private val res = File(main, "res")
    private val repo = File(main, "../../../..").canonicalFile
    private val androidNamespace = "http://schemas.android.com/apk/res/android"

    private fun xml(file: File) = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
    }.newDocumentBuilder().parse(file)

    @Test fun `every image-backed background choice has a bundled WebP`() {
        val choices = mapOf(
            AppBackgroundTheme.OBSIDIAN_PARCHMENT to "bg_opt_obsidian_parchment",
            AppBackgroundTheme.COSMIC_ROOTS to "bg_opt_cosmic_roots",
            AppBackgroundTheme.MIDNIGHT_SOUNDWAVE to "bg_opt_midnight_soundwave",
            AppBackgroundTheme.VELVET_FILIGREE to "bg_menu_velvet_filigree",
        )
        assertEquals(AppBackgroundTheme.entries.toSet(), choices.keys + AppBackgroundTheme.PURE_OBSIDIAN)
        assertNull(AppBackgroundTheme.PURE_OBSIDIAN.drawableRes)
        choices.forEach { (theme, name) ->
            assertNotNull(theme.drawableRes)
            val bytes = File(res, "drawable-nodpi/$name.webp").readBytes()
            assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
            assertEquals("WEBP", String(bytes, 8, 4, Charsets.US_ASCII))
        }
        listOf("bg_splash_title", "bg_loading_transition", "ic_lexiforge_emblem").forEach { name ->
            assertTrue("$name must be packaged", File(res, "drawable-nodpi/$name.webp").length() > 0)
        }
    }

    @Test fun `adaptive launchers resolve the supplied bitmap rather than a shadowing legacy vector`() {
        assertFalse(File(res, "drawable/ic_launcher_foreground.xml").exists())
        assertTrue(File(res, "drawable-xxxhdpi/ic_launcher_foreground.png").length() > 0)
        listOf("ic_launcher", "ic_launcher_round").forEach { name ->
            val document = xml(File(res, "mipmap-anydpi-v26/$name.xml"))
            assertEquals("adaptive-icon", document.documentElement.tagName)
            val foreground = document.getElementsByTagName("foreground").item(0).attributes
            val background = document.getElementsByTagName("background").item(0).attributes
            assertEquals("@drawable/ic_launcher_foreground", foreground.getNamedItemNS(androidNamespace, "drawable").nodeValue)
            assertEquals("@color/ic_launcher_background", background.getNamedItemNS(androidNamespace, "drawable").nodeValue)
            listOf("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi").forEach { density ->
                assertTrue(File(res, "mipmap-$density/$name.png").length() > 0)
            }
        }
    }

    @Test fun `manifest uses the distinct standard and round launchers`() {
        val application = xml(File(main, "AndroidManifest.xml")).getElementsByTagName("application").item(0)
        assertEquals("@mipmap/ic_launcher", application.attributes.getNamedItemNS(androidNamespace, "icon").nodeValue)
        assertEquals("@mipmap/ic_launcher_round", application.attributes.getNamedItemNS(androidNamespace, "roundIcon").nodeValue)
    }

    @Test fun `all ten bundled font faces are SFNT fonts and ship with full notices`() {
        val names = listOf(
            "inter_regular.otf", "inter_medium.otf", "inter_semibold.otf", "inter_bold.otf",
            "noto_serif_regular.ttf", "noto_serif_italic.ttf", "noto_serif_bold.ttf", "noto_serif_bold_italic.ttf",
            "noto_sans_mono_regular.ttf", "noto_sans_mono_bold.ttf",
        )
        names.forEach { name ->
            val bytes = File(res, "font/$name").readBytes()
            val signature = ByteBuffer.wrap(bytes, 0, 4).int
            assertTrue("$name must be a real OpenType/TrueType font", signature == 0x00010000 || signature == 0x4f54544f)
        }
        val notice = File(main, "assets/licenses/fonts-OFL-1.1.txt").readText()
        listOf(
            "Inter Project Authors", "Noto Serif", "Noto Sans Mono", "Copyright 2015 Google LLC.",
            "SIL OPEN FONT LICENSE Version 1.1", "PERMISSION AND CONDITIONS", "TERMINATION", "DISCLAIMER",
        ).forEach { required -> assertTrue("Missing font notice: $required", notice.contains(required)) }
    }

    @Test fun `third-party notices asset ships and names every license family`() {
        val notice = File(main, "assets/licenses/third-party-notices.txt").readText()
        listOf(
            "Qwen Research License", "Qwen is licensed under the Qwen RESEARCH LICENSE AGREEMENT",
            "Apache-2.0", "llama.cpp", "MIT",
            "CC BY-SA 4.0", "CMUdict", "Open English WordNet",
            "SIL Open Font License 1.1", "pyphen", "LGPL-2.1-or-later",
        ).forEach { required -> assertTrue("Missing third-party notice: $required", notice.contains(required)) }
    }

    @Test fun `all six era crests are Android vector resources`() {
        listOf("pie", "greek", "latin", "old_french", "old_english", "old_norse").forEach { era ->
            val document = xml(File(res, "drawable/crest_$era.xml"))
            assertEquals("vector", document.documentElement.tagName)
            assertTrue(document.getElementsByTagName("path").length > 0)
        }
    }

    @Test fun `committed Play Store graphics have the required PNG dimensions`() {
        val expected = mapOf(
            "play_store_icon_512x512.png" to (512 to 512),
            "play_store_feature_graphic_1024x500.png" to (1024 to 500),
        )
        expected.forEach { (name, dimensions) ->
            val bytes = File(repo, "docs/play-store/$name").readBytes()
            assertEquals("PNG", String(bytes, 1, 3, Charsets.US_ASCII))
            assertEquals(dimensions.first, ByteBuffer.wrap(bytes, 16, 4).int)
            assertEquals(dimensions.second, ByteBuffer.wrap(bytes, 20, 4).int)
        }
    }

    @Test fun `splash theme wires the crest and the launcher drawable`() {
        // P6 template layers 1 + 2: the Splash theme (parent
        // Theme.SplashScreen) carries the system-splash icon/background and
        // the layer-list windowBackground; the manifest puts MainActivity on
        // it; MainActivity switches back to the app theme in onCreate.
        val themes = xml(File(res, "values/themes.xml"))
        val styles = themes.getElementsByTagName("style")
        var splash: org.w3c.dom.Element? = null
        for (i in 0 until styles.length) {
            val style = styles.item(i) as org.w3c.dom.Element
            if (style.getAttribute("name") == "Theme.SovereignLexiForge.Splash") splash = style
        }
        assertNotNull("Splash theme must exist", splash)
        assertEquals("Theme.SplashScreen", splash!!.getAttribute("parent"))
        val items = mutableMapOf<String, String>()
        val children = splash.getElementsByTagName("item")
        for (i in 0 until children.length) {
            val item = children.item(i) as org.w3c.dom.Element
            items[item.getAttribute("name")] = item.textContent.trim()
        }
        assertEquals("@drawable/splash_background", items["android:windowBackground"])
        assertEquals("#0B0D12", items["windowSplashScreenBackground"])
        assertEquals("@drawable/emblem_lexiforge_crest", items["windowSplashScreenAnimatedIcon"])
        assertEquals("#0B0D12", items["windowSplashScreenIconBackgroundColor"])

        // Layer-list: ObsidianBg base + the centred vector crest.
        val layerList = xml(File(res, "drawable/splash_background.xml"))
        assertEquals("layer-list", layerList.documentElement.tagName)
        val solids = layerList.getElementsByTagName("solid")
        assertEquals(1, solids.length)
        assertEquals(
            "#0B0D12",
            solids.item(0).attributes.getNamedItemNS(androidNamespace, "color").nodeValue,
        )
        var crestItem = false
        val layerItems = layerList.getElementsByTagName("item")
        for (i in 0 until layerItems.length) {
            val attrs = layerItems.item(i).attributes
            if (attrs.getNamedItemNS(androidNamespace, "drawable")?.nodeValue == "@drawable/emblem_lexiforge_crest") {
                crestItem = true
                assertEquals("center", attrs.getNamedItemNS(androidNamespace, "gravity").nodeValue)
            }
        }
        assertTrue("splash_background must centre the crest", crestItem)
        val crest = xml(File(res, "drawable/emblem_lexiforge_crest.xml"))
        assertEquals("vector", crest.documentElement.tagName)
        assertTrue(crest.getElementsByTagName("path").length > 0)

        // Manifest: MainActivity launches on the Splash theme.
        val manifest = xml(File(main, "AndroidManifest.xml"))
        val activities = manifest.getElementsByTagName("activity")
        assertEquals(1, activities.length)
        assertEquals(
            "@style/Theme.SovereignLexiForge.Splash",
            activities.item(0).attributes.getNamedItemNS(androidNamespace, "theme").nodeValue,
        )

        // MainActivity switches back to the app theme after
        // installSplashScreen() captures the splash config and before
        // super.onCreate().
        val activitySrc = File(main, "java/com/sovereign/lexiforge/MainActivity.kt").readText()
        val installAt = activitySrc.indexOf("installSplashScreen()")
        val switchAt = activitySrc.indexOf("setTheme(R.style.Theme_SovereignLexiForge)")
        val superAt = activitySrc.indexOf("super.onCreate(savedInstanceState)")
        assertTrue(installAt >= 0 && switchAt > installAt && superAt > switchAt)
    }
}

