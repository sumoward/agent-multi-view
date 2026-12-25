package ie.sumoward.agentmultiview.ui

import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.Color
import java.awt.Font

/**
 * JetBrains New UI / Darcula / Light theme tokens.
 *
 * All colors and fonts derive dynamically from IntelliJ Platform UIManager /
 * JBUI.CurrentTheme keys so the plugin stays native across JetBrains Dark,
 * Darcula, Light, and custom themes, and updates live on Look & Feel switches.
 */
object JetBrainsUiTokens {

    val toolWindowBg: Color
        get() = JBUI.CurrentTheme.ToolWindow.background()

    val headerInactiveBg: Color
        get() = JBUI.CurrentTheme.ToolWindow.headerBackground(false)

    val headerActiveBg: Color
        get() = JBUI.CurrentTheme.ToolWindow.headerBackground(true)

    val hairlineBorder: Color
        get() = JBUI.CurrentTheme.ToolWindow.borderColor()

    val focusAccent: Color
        get() = JBUI.CurrentTheme.Focus.focusColor()

    val warningAccent: Color
        get() = JBUI.CurrentTheme.Banner.WARNING_BORDER_COLOR

    val warningTintBg: Color
        get() = JBUI.CurrentTheme.Banner.WARNING_BACKGROUND

    val readyDot: Color
        get() = JBColor.namedColor("RunWidget.runningIconColor", JBColor(Color(0x208A3C), Color(0x57965C)))

    val mutedForeground: Color
        get() = JBUI.CurrentTheme.Label.disabledForeground()

    val buttonHoverBg: Color
        get() = JBUI.CurrentTheme.ActionButton.hoverBackground()

    val buttonPressedBg: Color
        get() = JBUI.CurrentTheme.ActionButton.pressedBackground()

    val badgeInactiveBg: Color
        get() = JBColor.namedColor("ToolWindow.Button.hoverBackground", JBColor(Color(0xDFE1E5), Color(0x393B40)))

    val badgeActiveFg: Color
        get() = JBColor.namedColor("Button.default.foreground", Color.WHITE)

    fun uiLabelFont(bold: Boolean = false): Font =
        if (bold) JBUI.Fonts.label().asBold() else JBUI.Fonts.label()

    fun uiSmallFont(bold: Boolean = false): Font =
        if (bold) JBUI.Fonts.smallFont().asBold() else JBUI.Fonts.smallFont()

    fun consoleMonoFont(sizePt: Int = 11): Font {
        val family = runCatching { EditorColorsManager.getInstance().globalScheme.consoleFontName }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: Font.MONOSPACED
        val scaledPt = JBUI.scaleFontSize(sizePt.toFloat())
        return JBFont.create(Font(family, Font.PLAIN, scaledPt), true)
    }
}
