package ie.sumoward.agentmultiview.ui

import com.intellij.ui.OnePixelSplitter
import ie.sumoward.agentmultiview.config.AgentMultiViewConfig
import ie.sumoward.agentmultiview.config.LayoutConfig
import java.awt.BorderLayout
import javax.swing.JPanel

/**
 * Proportional 1-to-4 quadrant container backed by nested IntelliJ OnePixelSplitters.
 *
 * Preserves relative horizontal and vertical proportions across window resizes and
 * dock/detach transitions, and reparents existing QuadrantPaneComponents without
 * restarting running agent sessions.
 */
class ProportionalQuadPanel(
    private val panes: Map<Int, QuadrantPaneComponent>,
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

    fun applyConfig(config: AgentMultiViewConfig) {
        applying = true
        try {
            syncCrosshair = config.layout.syncCrosshair

            // Detach all current children safely before re-attaching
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
                topColSplitter.firstComponent = panes.getValue(1)
                topColSplitter.secondComponent = panes.getValue(2)
                botColSplitter.firstComponent = panes.getValue(3)
                botColSplitter.secondComponent = panes.getValue(4)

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
                        topColSplitter.firstComponent = panes.getValue(1)
                        topColSplitter.secondComponent = panes.getValue(2)
                        topColSplitter.proportion = config.layout.topColRatio.toFloat()
                        add(topColSplitter, BorderLayout.CENTER)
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
