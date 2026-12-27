package ie.sumoward.agentmultiview.ui

import com.intellij.util.ui.JBUI
import java.awt.Font

internal data class QuadrantTerminalFont(val size: Int, val family: String?) {
    fun deriveFrom(base: Font): Font {
        val font = family?.takeUnless { it.isBlank() }?.let { Font(it, base.style, 1) } ?: base
        return font.deriveFont(JBUI.scaleFontSize(size.toFloat()).toFloat())
    }
}
