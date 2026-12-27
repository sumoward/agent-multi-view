package ie.sumoward.agentmultiview.ui

import com.intellij.util.ui.JBUI
import java.awt.Font

internal data class QuadrantTerminalFont(val size: Int, val family: String?) {
    fun deriveFrom(base: Font): Font {
        return atConfiguredSize(configuredFont(base.style) ?: base)
    }

    fun deriveForGlyphs(fallback: Font, chars: CharArray, start: Int, end: Int): Font {
        val font = configuredFont(fallback.style)?.takeIf { it.canDisplayUpTo(chars, start, end) == -1 }
        return atConfiguredSize(font ?: fallback)
    }

    private fun configuredFont(style: Int): Font? =
        family?.takeUnless { it.isBlank() }?.let { Font(it, style, 1) }

    private fun atConfiguredSize(font: Font): Font = font.deriveFont(JBUI.scaleFontSize(size.toFloat()).toFloat())
}
