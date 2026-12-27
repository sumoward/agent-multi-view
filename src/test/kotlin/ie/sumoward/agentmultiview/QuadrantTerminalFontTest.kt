package ie.sumoward.agentmultiview

import com.intellij.util.ui.JBUI
import ie.sumoward.agentmultiview.ui.QuadrantTerminalFont
import java.awt.Font
import kotlin.test.Test
import kotlin.test.assertEquals

class QuadrantTerminalFontTest {
    private val base = Font(Font.MONOSPACED, Font.BOLD, 11)

    @Test
    fun `derive applies updated size and family without changing style`() {
        val initial = QuadrantTerminalFont(12, null)
        val updated = initial.copy(size = 20, family = Font.SERIF)

        assertEquals(JBUI.scaleFontSize(12f).toFloat(), initial.deriveFrom(base).size2D)
        val font = updated.deriveFrom(base)
        assertEquals(JBUI.scaleFontSize(20f).toFloat(), font.size2D)
        assertEquals(Font.SERIF, font.family)
        assertEquals(base.style, font.style)
    }

    @Test
    fun `derive preserves the IDE font family when none is configured`() {
        for (family in listOf(null, "", " ")) {
            val font = QuadrantTerminalFont(16, family).deriveFrom(base)
            assertEquals(base.family, font.family)
            assertEquals(base.style, font.style)
        }
    }

    @Test
    fun `glyph font matches cell size and uses the configured family for supported text`() {
        val config = QuadrantTerminalFont(8, Font.SERIF)
        val text = "A".toCharArray()
        val font = config.deriveForGlyphs(base, text, 0, text.size)

        assertEquals(config.deriveFrom(base).size2D, font.size2D)
        assertEquals(Font.SERIF, font.family)
        assertEquals(base.style, font.style)
    }

    @Test
    fun `glyph font preserves IDE fallback at the configured size`() {
        val unsupported = "\uDBFF\uDFFF".toCharArray()
        for (family in listOf(null, "", Font.SERIF)) {
            val font = QuadrantTerminalFont(8, family).deriveForGlyphs(base, unsupported, 0, unsupported.size)
            assertEquals(base.family, font.family)
            assertEquals(base.style, font.style)
            assertEquals(JBUI.scaleFontSize(8f).toFloat(), font.size2D)
        }
    }
}
