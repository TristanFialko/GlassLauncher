package com.glasslauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class NativeHomeConfigTest {
    private fun card(id: String = "", match: String = "", vararg ids: String) =
        NativeHomeConfig.Card().also { it.id = id; it.match = match; it.ids.addAll(ids) }

    private fun installed(vararg p: Pair<String, String>) = linkedMapOf(*p)

    @Test fun configuredIdWins() {
        val k = card("a.b", "x", "c.d")
        assertEquals("a.b", NativeHomeConfig.resolve(k, installed("c.d" to "X", "a.b" to "Y")))
    }

    @Test fun firstInstalledOfIds() {
        val k = card("missing", "", "n.one", "n.two")
        assertEquals("n.two", NativeHomeConfig.resolve(k, installed("n.two" to "T")))
    }

    @Test fun nameMatchSkipsHiddenPrefixes() {
        val k = card("", "^netflix$")
        val apps = installed("com.samsung.netflix" to "Netflix", "org.tizen.x" to "Netflix", "DU.TV.PRODA.n" to "Netflix", "com.netflix.ninja" to "netflix")
        assertEquals("com.netflix.ninja", NativeHomeConfig.resolve(k, apps))
    }

    @Test fun nullWhenNothingMatches() {
        assertNull(NativeHomeConfig.resolve(card("a", "zzz", "b"), installed("c" to "Other")))
        assertNull(NativeHomeConfig.resolve(card(), installed("c" to "Other")))
    }

    @Test fun initials() {
        assertEquals("PV", NativeHomeConfig.initials("Prime Video"))
        assertEquals("Y", NativeHomeConfig.initials("youtube"))
        assertEquals("AB", NativeHomeConfig.initials("  alpha  beta gamma "))
    }

    @Test fun parsesShippedHomeJson() {
        val cfg = NativeHomeConfig.parse(File("src/main/assets/nativeui/home.json").readText())
        assertEquals(3, cfg.rows.size)
        assertEquals(listOf(6, 5, 5), cfg.rows.map { it.cards.size })
        assertEquals("Nuvio", cfg.rows[0].cards[0].name)
        assertEquals("com.nuvio.app", cfg.rows[0].cards[0].id)
        assertEquals("icons/nuvio.png", cfg.rows[0].cards[0].icon)
        assertEquals("darkicons/darknuvio.png", cfg.rows[0].cards[0].dark)
        assertEquals("com.limelight.noir", cfg.rows[1].cards[0].id)
        assertEquals("folder", cfg.rows[2].cards[2].action)
        assertEquals(listOf("com.cybercat.adbappcontrol.tv", "moe.haruue.wadb", "org.liskovsoft.androidtv.rukeyboard"), cfg.rows[2].cards[2].ids)
        assertEquals("all_apps", cfg.rows[2].cards[3].action)
        assertNull(NativeHomeConfig.resolveForLaunch(cfg.rows[2].cards[3], emptyMap()))
    }

    @Test fun defaultsWhenOptionalKeysAbsent() {
        val cfg = NativeHomeConfig.parse("""{"rows":[{"apps":[{"name":"A","ids":["x","y"]}]}]}""")
        assertEquals("wallpaper.jpg", cfg.wallpaperLight)
        assertEquals("wallpaper2.jpg", cfg.wallpaperDark)
        assertEquals(true, cfg.soundEnabled)
        assertEquals(0.2f, cfg.soundVolume, 1e-6f)
        assertEquals(listOf("x", "y"), cfg.rows[0].cards[0].ids)
    }

    private val assets = File("src/main/assets")
    private fun shipped() = NativeHomeConfig.parse(File(assets, "nativeui/home.json").readText())

    /** Replaces tools/parity/nativeui-config-check.js: every artwork and wallpaper the config names is packaged. */
    @Test fun shippedArtworkAndWallpapersExist() {
        val cfg = shipped()
        val missing = ArrayList<String>()
        for (r in cfg.rows) for (c in r.cards) for (p in listOf(c.icon, c.dark)) {
            if (p.isNotEmpty() && !File(assets, p).isFile) missing.add("${c.name}: $p")
        }
        for (p in listOf(cfg.wallpaperLight, cfg.wallpaperDark)) if (!File(assets, p).isFile) missing.add(p)
        assertEquals(emptyList<String>(), missing)
    }

    /** apps.js was deleted in N6; these are the rows nativeui-config-check.js last verified against it. */
    @Test fun shippedRowsArePinned() {
        val cfg = shipped()
        assertEquals(listOf("top", "ent", "utilities"), cfg.rows.map { it.kind })
        assertEquals(listOf("", "Entertainment", "Utilities"), cfg.rows.map { it.title })
        assertEquals(listOf("Nuvio", "YouTube", "Netflix", "Prime Video", "Disney+", "Spotify"), cfg.rows[0].cards.map { it.name })
        assertEquals(listOf("Artemis", "Rhenium", "Glass Store", "VLC", "Kodi"), cfg.rows[1].cards.map { it.name })
        assertEquals(listOf("iMirror", "Downloader", "Utilities", "All Apps", ""), cfg.rows[2].cards.map { it.name })
        assertEquals("wallpaper.jpg", cfg.wallpaperLight)
        assertEquals("wallpaper2.jpg", cfg.wallpaperDark)
        assertEquals(true, cfg.soundEnabled)
        assertEquals(0.2f, cfg.soundVolume, 1e-6f)
        assertEquals(0.3f, cfg.keyVolume, 1e-6f)
    }

    @Test fun persistedLayoutRetainsFolderAndAccent() {
        val before = shipped()
        val after = NativeHomeConfig.parse(NativeHomeConfig.encode(before))
        assertEquals(before.rows.map { it.cards.map { c -> c.name to c.action } }, after.rows.map { it.cards.map { c -> c.name to c.action } })
        assertEquals(before.rows[0].cards[0].accent, after.rows[0].cards[0].accent)
        assertEquals(before.rows[2].cards[2].ids, after.rows[2].cards[2].ids)
    }

    @Test fun requestedFontsAreBundled() {
        val names = listOf("SF-Pro-Text-Regular.otf", "SF-Pro-Text-Medium.otf", "SF-Pro-Text-Semibold.otf", "SF-Pro-Text-Bold.otf")
        assertEquals(emptyList<String>(), names.filterNot { File(assets, "fonts/$it").isFile })
    }
}
