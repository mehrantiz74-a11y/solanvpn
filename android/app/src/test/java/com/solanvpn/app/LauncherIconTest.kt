package com.solanvpn.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LauncherIconTest {
    private val aliases = listOf(
        "ic_launcher",
        "ic_launcher_shield",
        "ic_launcher_rocket",
        "ic_launcher_hooded",
        "ic_launcher_globe",
        "ic_launcher_bolt",
        "ic_launcher_mountain",
        "ic_launcher_s_ribbon",
        "ic_launcher_lock",
        "ic_launcher_cat",
        "ic_launcher_paper_plane",
    )

    @Test
    fun adaptiveLauncherIconsUseDarkFullBleedBackground() {
        val res = resourceRoot()
        val background = File(res, "drawable/ic_launcher_background.xml").readText()
        assertTrue(background.contains("#FF050B1E"))
        assertTrue(background.contains("#FF0B1E4A"))
        assertFalse(background.contains("#FFFFFF") || background.contains("#ffffff"))
        aliases.forEach { name ->
            val xml = File(res, "mipmap-anydpi-v26/$name.xml").readText()
            val round = File(res, "mipmap-anydpi-v26/${name}_round.xml").readText()
            assertTrue(xml.contains("@drawable/ic_launcher_background"))
            assertTrue(xml.contains("@mipmap/${name}_foreground"))
            assertTrue(round.contains("@drawable/ic_launcher_background"))
            assertFalse(xml.contains("@color/ic_launcher_background"))
            assertTrue(File(res, "mipmap-xxxhdpi/${name}_foreground.png").isFile)
        }
    }

    @Test
    fun legacyLauncherIconsAreOpaqueRgbWithoutAlphaCorners() {
        val res = resourceRoot()
        aliases.forEach { name ->
            listOf("$name.png", "${name}_round.png").forEach { filename ->
                val file = File(res, "mipmap-xxxhdpi/$filename")
                assertTrue(file.isFile)
                // PNG IHDR color type 2 is truecolor RGB with no alpha channel,
                // so the launcher cannot show transparent corners as a white plate.
                assertEquals("$filename must be opaque RGB", 2, pngColorType(file))
            }
        }
    }

    private fun pngColorType(file: File): Int {
        val header = file.readBytes()
        assertTrue(header.size > 25)
        assertEquals(0x89, header[0].toInt() and 0xFF)
        return header[25].toInt() and 0xFF
    }

    private fun resourceRoot(): File {
        val roots = listOf(File("src/main/res"), File("app/src/main/res"))
        return roots.firstOrNull { it.isDirectory } ?: error("android resources not found")
    }
}
