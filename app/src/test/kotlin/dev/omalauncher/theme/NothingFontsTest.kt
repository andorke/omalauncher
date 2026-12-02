package dev.omalauncher.theme

import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Font
import java.io.File

class NothingFontsTest {
    private val dir = File("src/main/res/font")

    @Test fun bundledNothingFontsExistAndCoverCyrillicAndDigits() {
        val doto = File(dir, "doto_bold.ttf")
        val matrix = File(dir, "matrix_sans_print.ttf")
        val inter = File(dir, "inter_var.ttf")

        for (f in listOf(doto, matrix, inter)) {
            assertTrue("${f.name} must exist", f.isFile)
            assertTrue("${f.name} must be non-empty", f.length() > 10_000)
        }

        val dotoFont = Font.createFont(Font.TRUETYPE_FONT, doto)
        for (ch in listOf('0', '9', 'A', 'Z', ':')) {
            assertTrue("doto must display $ch", dotoFont.canDisplay(ch))
        }

        for ((label, file) in listOf("matrix_sans_print" to matrix, "inter_var" to inter)) {
            val font = Font.createFont(Font.TRUETYPE_FONT, file)
            for (ch in listOf('А', 'Я', 'а', 'я', 'Ё', 'ё', 'Ж', 'Щ', '0', '9')) {
                assertTrue("$label must display $ch", font.canDisplay(ch))
            }
        }
    }
}
