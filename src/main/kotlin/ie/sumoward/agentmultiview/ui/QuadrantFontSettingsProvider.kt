package ie.sumoward.agentmultiview.ui

import com.intellij.terminal.JBTerminalSystemSettingsProviderBase
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.Font

/**
 * Per-quadrant terminal settings provider that allows live font size and family
 * updates with full JetBrains HiDPI scaling without restarting the agent PTY.
 */
class QuadrantFontSettingsProvider(
    initialSize: Int,
    initialFamily: String? = null
) : JBTerminalSystemSettingsProviderBase() {

    @Volatile
    var customFontSize: Float = initialSize.toFloat()

    @Volatile
    var customFontFamily: String? = initialFamily

    override fun getTerminalFontSize(): Float = JBUI.scaleFontSize(customFontSize).toFloat()

    override fun getTerminalFont(): Font {
        val base = super.getTerminalFont()
        val family = customFontFamily?.takeIf { it.isNotBlank() } ?: base.family
        val scaledPt = JBUI.scaleFontSize(customFontSize)
        return JBFont.create(Font(family, base.style, scaledPt), true)
    }
}
