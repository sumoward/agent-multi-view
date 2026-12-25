package ie.sumoward.agentmultiview.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.OnePixelSplitter
import com.intellij.util.ui.JBUI
import ie.sumoward.agentmultiview.config.AgentMultiViewConfig
import ie.sumoward.agentmultiview.config.LayoutConfig
import ie.sumoward.agentmultiview.config.WindowConfig
import java.awt.BorderLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import javax.swing.BorderFactory
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel

/**
 * Proportional 1-to-4 quadrant container backed by nested IntelliJ OnePixelSplitters.
 *
 * Preserves relative horizontal and vertical proportions across window resizes and
 * dock/detach transitions, adapts 2-pane orientation automatically to tall (left/right)
 * vs wide (bottom/top) anchors, and renders clean activation cards for inactive slots
 * in Fixed 2x2 mode.
 */
class ProportionalQuadPanel(
    private val panes: Map<Int, QuadrantPaneComponent>,
    private val onActivateSlot: (Int) -> Unit,
    private val onRatiosChanged: (rowRatio: Double, topColRatio: Double, botColRatio: Double) -> Unit
) : JPanel(BorderLayout()) {

    private var applying = false
    private var syncCrosshair = true

    private val rowSplitter = OnePixelSplitter(true, 0.5f).apply {
        setResizeEnabled(true)
        isShowDividerControls = false
    }
    private val topColSplitter = OnePixelSplitter(false, 0.5f).apply {
        setResizeEnabled(true)
        isShowDividerControls = false
    }
    private val botColSplitter = OnePixelSplitter(false, 0.5f).apply {
        setResizeEnabled(true)
        isShowDividerControls = false
    }

    private val placeholders: Map<Int, InactiveQuadrantCard> = (1..4).associateWith { id ->
        InactiveQuadrantCard(id) { onActivateSlot(id) }
    }

    init {
        isOpaque = false
        wireSplitterListeners()
    }

    private fun wireSplitterListeners() {
        rowSplitter.addPropertyChangeListener("proportion") {
            if (!applying) emitRatios()
        }
        topColSplitter.addPropertyChangeListener("proportion") {
            if (!applying) {
                if (syncCrosshair) {
                    applying = true
                    botColSplitter.proportion = topColSplitter.proportion
                    applying = false
                }
                emitRatios()
            }
        }
        botColSplitter.addPropertyChangeListener("proportion") {
            if (!applying) {
                if (syncCrosshair) {
                    applying = true
                    topColSplitter.proportion = botColSplitter.proportion
                    applying = false
                }
                emitRatios()
            }
        }
    }

    private fun emitRatios() {
        val r = rowSplitter.proportion.toDouble().coerceIn(LayoutConfig.MIN_RATIO, LayoutConfig.MAX_RATIO)
        val t = topColSplitter.proportion.toDouble().coerceIn(LayoutConfig.MIN_RATIO, LayoutConfig.MAX_RATIO)
        val b = if (syncCrosshair) t else botColSplitter.proportion.toDouble().coerceIn(LayoutConfig.MIN_RATIO, LayoutConfig.MAX_RATIO)
        onRatiosChanged(r, t, b)
    }

    private fun slotComponent(slotId: Int, activeCount: Int, config: AgentMultiViewConfig): JComponent {
        return if (slotId <= activeCount) {
            panes.getValue(slotId)
        } else {
            placeholders.getValue(slotId).apply { updateFromConfig(config) }
        }
    }

    fun refreshTheme() {
        placeholders.values.forEach { it.refreshTheme() }
    }

    fun applyConfig(config: AgentMultiViewConfig) {
        applying = true
        try {
            syncCrosshair = config.layout.syncCrosshair

            removeAll()
            rowSplitter.firstComponent = null
            rowSplitter.secondComponent = null
            topColSplitter.firstComponent = null
            topColSplitter.secondComponent = null
            botColSplitter.firstComponent = null
            botColSplitter.secondComponent = null

            val zoomed = config.window.zoomedPane
            val count = config.layout.activeCount

            if (zoomed != null && panes.containsKey(zoomed)) {
                add(panes.getValue(zoomed), BorderLayout.CENTER)
            } else if (config.layout.mode == LayoutConfig.MODE_FIXED || count == 4) {
                topColSplitter.firstComponent = slotComponent(1, count, config)
                topColSplitter.secondComponent = slotComponent(2, count, config)
                botColSplitter.firstComponent = slotComponent(3, count, config)
                botColSplitter.secondComponent = slotComponent(4, count, config)

                rowSplitter.firstComponent = topColSplitter
                rowSplitter.secondComponent = botColSplitter

                topColSplitter.proportion = config.layout.topColRatio.toFloat()
                botColSplitter.proportion = config.layout.botColRatio.toFloat()
                rowSplitter.proportion = config.layout.rowRatio.toFloat()

                add(rowSplitter, BorderLayout.CENTER)
            } else {
                when (count) {
                    1 -> {
                        add(panes.getValue(1), BorderLayout.CENTER)
                    }
                    2 -> {
                        val stackVertically = when (config.layout.twoPaneSplit) {
                            LayoutConfig.SPLIT_VERTICAL -> true
                            LayoutConfig.SPLIT_HORIZONTAL -> false
                            else -> config.window.mode == WindowConfig.MODE_DOCKED &&
                                (config.window.anchor == WindowConfig.ANCHOR_LEFT || config.window.anchor == WindowConfig.ANCHOR_RIGHT)
                        }
                        if (stackVertically) {
                            rowSplitter.firstComponent = panes.getValue(1)
                            rowSplitter.secondComponent = panes.getValue(2)
                            rowSplitter.proportion = config.layout.rowRatio.toFloat()
                            add(rowSplitter, BorderLayout.CENTER)
                        } else {
                            topColSplitter.firstComponent = panes.getValue(1)
                            topColSplitter.secondComponent = panes.getValue(2)
                            topColSplitter.proportion = config.layout.topColRatio.toFloat()
                            add(topColSplitter, BorderLayout.CENTER)
                        }
                    }
                    3 -> {
                        botColSplitter.firstComponent = panes.getValue(2)
                        botColSplitter.secondComponent = panes.getValue(3)
                        botColSplitter.proportion = config.layout.botColRatio.toFloat()

                        rowSplitter.firstComponent = panes.getValue(1)
                        rowSplitter.secondComponent = botColSplitter
                        rowSplitter.proportion = config.layout.rowRatio.toFloat()
                        add(rowSplitter, BorderLayout.CENTER)
                    }
                }
            }

            revalidate()
            repaint()
        } finally {
            applying = false
        }
    }
}

private class InactiveQuadrantCard(
    private val slotId: Int,
    onActivate: () -> Unit
) : JPanel(GridBagLayout()) {

    private val activateBtn = JetBrainsPillButton("Activate Q$slotId", AllIcons.General.Add)
    private val hintLabel = JLabel()

    init {
        isOpaque = true
        activateBtn.addActionListener { onActivate() }

        val stack = JPanel(GridBagLayout()).apply { isOpaque = false }
        val gbc = GridBagConstraints().apply {
            gridx = 0
            gridy = 0
            insets = JBUI.insets(2)
        }
        stack.add(activateBtn, gbc)
        gbc.gridy = 1
        stack.add(hintLabel, gbc)

        add(stack)
        refreshTheme()
    }

    fun updateFromConfig(config: AgentMultiViewConfig) {
        val spec = config.providerFor(slotId)
        val label = config.panes.firstOrNull { it.id == slotId }?.label ?: "idea-$slotId"
        hintLabel.text = "$label · ${spec.label}"
    }

    fun refreshTheme() {
        background = JetBrainsUiTokens.headerInactiveBg
        border = BorderFactory.createLineBorder(JetBrainsUiTokens.hairlineBorder, JBUI.scale(1))
        hintLabel.font = JetBrainsUiTokens.uiSmallFont()
        hintLabel.foreground = JetBrainsUiTokens.mutedForeground
        repaint()
    }
}
