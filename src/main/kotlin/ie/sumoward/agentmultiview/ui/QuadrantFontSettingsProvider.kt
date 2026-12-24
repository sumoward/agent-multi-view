package ie.sumoward.agentmultiview.ui

import com.intellij.terminal.JBTerminalSystemSettingsProviderBase
import java.awt.Font

/**
 * Per-quadrant terminal settings provider that allows live font size and family
 * updates without restarting the underlying agent PTY.
 */
class QuadrantFontSettingsProvider(
    initialSize: Int,
    initialFamily: String? = null
) : JBTerminalSystemSettingsProviderBase() {

    @Volatile
    var customFontSize: Float = initialSize.toFloat()

    @Volatile
    var customFontFamily: String? = initialFamily

    override fun getTerminalFontSize(): Float = customFontSize

    override fun getTerminalFont(): Font {
        val base = super.getTerminalFont()
        val family = customFontFamily?.takeIf { it.isNotBlank() } ?: base.family
        return Font(family, base.style, customFontSize.toInt())
    }
}
