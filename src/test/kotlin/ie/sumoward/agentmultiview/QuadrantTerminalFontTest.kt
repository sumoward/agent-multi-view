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
}
