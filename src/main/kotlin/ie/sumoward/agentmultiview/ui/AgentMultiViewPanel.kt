package ie.sumoward.agentmultiview.ui

import com.intellij.icons.AllIcons
import com.intellij.ide.ui.LafManagerListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowAnchor
import com.intellij.openapi.wm.ToolWindowType
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import ie.sumoward.agentmultiview.config.AgentMultiViewConfig
import ie.sumoward.agentmultiview.config.AgentMultiViewConfigService
import ie.sumoward.agentmultiview.config.DefaultsConfig
import ie.sumoward.agentmultiview.config.LayoutConfig
import ie.sumoward.agentmultiview.config.WindowConfig
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.KeyboardFocusManager
import javax.swing.BorderFactory
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingUtilities

/**
 * Main UI root for the dockable, detachable Agent Multi-View Tool Window.
 */
class AgentMultiViewPanel(
    private val project: Project,
    private val toolWindow: ToolWindow
) : JPanel(BorderLayout()), Disposable {

    private val configService = AgentMultiViewConfigService.getInstance(project)
    private var focusedPaneId: Int = 1

    private val toolbarPanel = JPanel(BorderLayout())
    private val statusStripPanel = JPanel(BorderLayout())
    private val countButtons = mutableMapOf<Int, JetBrainsPillButton>()
    private val ideasLabel = JLabel("Ideas")
    private val modeButton = JetBrainsPillButton("Adaptive")
    private val waitingJumpButton = JetBrainsPillButton("", AllIcons.General.BalloonWarning)
    private val broadcastButton = JetBrainsPillButton("Broadcast", AllIcons.Actions.RunAll)
    private val fontLabel = JLabel("Font")
    private val fontReadout = JLabel("12pt")
    private val fontDecButton = JetBrainsPillButton("", AllIcons.General.ZoomOut)
    private val fontIncButton = JetBrainsPillButton("", AllIcons.General.ZoomIn)
    private val resetSplitButton = JetBrainsPillButton("50/50", AllIcons.Actions.Rollback)
    private val zoomButton = JetBrainsPillButton("Zoom", AllIcons.General.FitContent)
    private val detachButton = JetBrainsPillButton("Detach", AllIcons.Actions.MoveToWindow)
    private val jsonButton = JetBrainsPillButton("JSON", AllIcons.FileTypes.Json)
    private val herdrStripLabel = JLabel()
    private val ratioLabel = JLabel()

    private val panes: Map<Int, QuadrantPaneComponent>
    private val quadPanel: ProportionalQuadPanel

    init {
        val initial = configService.getConfig()

        panes = (1..4).associateWith { id ->
            QuadrantPaneComponent(
                project = project,
                paneId = id,
                initialConfig = initial,
                onFocusRequested = { setFocusedPane(it) },
                onSelectProvider = { paneId, providerKey ->
                    configService.update { cfg ->
                        cfg.withPane(paneId) { it.copy(provider = providerKey) }
                    }
                },
                onRenameLabel = { paneId, newLabel ->
                    configService.update { cfg ->
                        cfg.withPane(paneId) { it.copy(label = newLabel) }
                    }
                },
                onFontDelta = { paneId, delta -> adjustPaneFont(paneId, delta) },
                onToggleZoom = { toggleZoom(it) },
                onAttentionChanged = { updateAttentionIndicators() },
                onWorktreeCreated = { paneId, wtPath ->
                    configService.update { cfg ->
                        cfg.withPane(paneId) { it.copy(cwd = wtPath.toString()) }
                    }
                }
            ).also { Disposer.register(this, it) }
        }

        quadPanel = ProportionalQuadPanel(
            panes = panes,
            onActivateSlot = { slotId ->
                configService.update { cfg ->
                    cfg.copy(
                        layout = cfg.layout.copy(activeCount = slotId.coerceIn(1, 4)),
                        window = cfg.window.copy(zoomedPane = null)
                    )
                }
                focusQuadrant(slotId)
            },
            onRatiosChanged = { row, topCol, botCol ->
                configService.update(debounceMs = 200L) { cfg ->
                    cfg.copy(
                        layout = cfg.layout.copy(
                            rowRatio = row,
                            topColRatio = topCol,
                            botColRatio = botCol
                        )
                    )
                }
            }
        )

        add(buildToolbar(), BorderLayout.NORTH)
        add(quadPanel, BorderLayout.CENTER)
        add(buildStatusStrip(), BorderLayout.SOUTH)

        val listenerDisposable = configService.addListener { cfg -> applyConfig(cfg) }
        Disposer.register(this, listenerDisposable)

        ApplicationManager.getApplication().messageBus.connect(this).subscribe(
            LafManagerListener.TOPIC,
            LafManagerListener { refreshTheme() }
        )

        applyConfig(initial)
        setFocusedPane(1)
        refreshTheme()
    }

    private fun buildToolbar(): JPanel {
        toolbarPanel.isOpaque = true

        val left = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(3), 0)).apply { isOpaque = false }
        ideasLabel.font = JetBrainsUiTokens.uiSmallFont()
        left.add(ideasLabel)

        for (n in 1..4) {
            val btn = JetBrainsPillButton(n.toString()).apply {
                toolTipText = "Show $n active agent quadrant(s)"
                addActionListener {
                    configService.update { cfg ->
                        cfg.copy(
                            layout = cfg.layout.copy(activeCount = n),
                            window = cfg.window.copy(zoomedPane = null)
                        )
                    }
                }
            }
            countButtons[n] = btn
            left.add(btn)
        }

        modeButton.toolTipText = "Toggle Adaptive layout vs Fixed 2x2 grid"
        modeButton.addActionListener {
            configService.update { cfg ->
                val nextMode = if (cfg.layout.mode == LayoutConfig.MODE_ADAPTIVE) {
                    LayoutConfig.MODE_FIXED
                } else {
                    LayoutConfig.MODE_ADAPTIVE
                }
                cfg.copy(layout = cfg.layout.copy(mode = nextMode))
            }
        }
        left.add(modeButton)

        waitingJumpButton.isVisible = false
        waitingJumpButton.toolTipText = "Jump to next quadrant awaiting approval (Alt+N)"
        waitingJumpButton.addActionListener { jumpToNextWaitingQuadrant() }
        left.add(waitingJumpButton)

        val right = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(3), 0)).apply { isOpaque = false }
        fontLabel.font = JetBrainsUiTokens.uiSmallFont()
        fontReadout.font = JetBrainsUiTokens.consoleMonoFont(11)

        broadcastButton.toolTipText = "Broadcast a prompt or command to all active quadrants (Alt+B)"
        broadcastButton.addActionListener { promptAndBroadcast() }

        fontDecButton.toolTipText = "Decrease global font size across all quadrants"
        fontDecButton.addActionListener { adjustGlobalFont(-1) }

        fontIncButton.toolTipText = "Increase global font size across all quadrants"
        fontIncButton.addActionListener { adjustGlobalFont(+1) }

        resetSplitButton.toolTipText = "Reset relative horizontal and vertical proportions to 50/50"
        resetSplitButton.addActionListener { resetProportions() }

        zoomButton.toolTipText = "Zoom / Restore focused quadrant (Alt+Z)"
        zoomButton.addActionListener { toggleZoom(focusedPaneId) }

        detachButton.toolTipText = "Detach to a separate OS window or dock back into the IDE"
        detachButton.addActionListener { toggleDetach() }

        jsonButton.toolTipText = "Open .idea/agent-multi-view.json (live-reloaded agent config)"
        jsonButton.addActionListener { openConfigInEditor() }

        right.add(broadcastButton)
        right.add(fontLabel)
        right.add(fontDecButton)
        right.add(fontReadout)
        right.add(fontIncButton)
        right.add(resetSplitButton)
        right.add(zoomButton)
        right.add(detachButton)
        right.add(jsonButton)

        toolbarPanel.add(left, BorderLayout.WEST)
        toolbarPanel.add(right, BorderLayout.EAST)
        return toolbarPanel
    }

    private fun buildStatusStrip(): JPanel {
        statusStripPanel.isOpaque = true
        herdrStripLabel.font = JetBrainsUiTokens.consoleMonoFont(11)
        ratioLabel.font = JetBrainsUiTokens.consoleMonoFont(11)
        statusStripPanel.add(herdrStripLabel, BorderLayout.WEST)
        statusStripPanel.add(ratioLabel, BorderLayout.EAST)
        return statusStripPanel
    }

    fun refreshTheme() {
        background = JetBrainsUiTokens.toolWindowBg

        toolbarPanel.background = JetBrainsUiTokens.headerInactiveBg
        toolbarPanel.border = BorderFactory.createCompoundBorder(
            JBUI.Borders.customLineBottom(JetBrainsUiTokens.hairlineBorder),
            JBUI.Borders.empty(4, 8)
        )

        statusStripPanel.background = JetBrainsUiTokens.headerInactiveBg
        statusStripPanel.border = BorderFactory.createCompoundBorder(
            JBUI.Borders.customLineTop(JetBrainsUiTokens.hairlineBorder),
            JBUI.Borders.empty(3, 8)
        )

        ideasLabel.font = JetBrainsUiTokens.uiSmallFont()
        fontLabel.font = JetBrainsUiTokens.uiSmallFont()
        fontReadout.font = JetBrainsUiTokens.consoleMonoFont(11)
        herdrStripLabel.font = JetBrainsUiTokens.consoleMonoFont(11)
        ratioLabel.font = JetBrainsUiTokens.consoleMonoFont(11)

        ideasLabel.foreground = JetBrainsUiTokens.mutedForeground
        fontLabel.foreground = JetBrainsUiTokens.mutedForeground
        fontReadout.foreground = JBColor.foreground()
        waitingJumpButton.foreground = JetBrainsUiTokens.warningAccent
        herdrStripLabel.foreground = JBColor.foreground()
        ratioLabel.foreground = JetBrainsUiTokens.mutedForeground

        quadPanel.refreshTheme()
        panes.values.forEach { it.refreshTheme() }
        repaint()
    }

    fun focusQuadrant(paneId: Int) {
        val config = configService.getConfig()
        if (paneId in 1..config.layout.activeCount) {
            if (config.window.zoomedPane != null && config.window.zoomedPane != paneId) {
                configService.update { it.copy(window = it.window.copy(zoomedPane = null)) }
            }
            panes.getValue(paneId).focusTerminal()
        }
    }

    fun jumpToNextWaitingQuadrant() {
        val activeCount = configService.getConfig().layout.activeCount
        val orderedIds = ((focusedPaneId + 1)..activeCount).toList() + (1..focusedPaneId).toList()
        val nextWaiting = orderedIds.firstOrNull { panes[it]?.isAwaitingAttention() == true } ?: return
        focusQuadrant(nextWaiting)
    }

    fun quickApproveFocusedOrNext() {
        val focused = panes[focusedPaneId]
        if (focused != null && focused.hasActionableAttention()) {
            focused.handleApproveAction()
            return
        }
        val activeCount = configService.getConfig().layout.activeCount
        val waiting = (1..activeCount).mapNotNull { panes[it] }.firstOrNull { it.hasActionableAttention() }
        waiting?.handleApproveAction()
    }

    fun promptAndBroadcast() {
        val count = configService.getConfig().layout.activeCount
        val text = Messages.showInputDialog(
            project,
            "Send prompt or command simultaneously to all $count active quadrant(s):",
            "Broadcast to Active Quadrants",
            null
        )?.trim()
        if (!text.isNullOrEmpty()) {
            (1..count).forEach { id -> panes[id]?.sendCommandOrPrompt(text) }
        }
    }

    fun toggleZoomFocused() {
        toggleZoom(focusedPaneId)
    }

    fun adjustGlobalFont(delta: Int) {
        configService.update { cfg ->
            cfg.copy(font = cfg.font.copy(globalSize = cfg.font.globalSize + delta))
        }
    }

    fun resetProportions() {
        configService.update { cfg ->
            cfg.copy(layout = cfg.layout.copy(rowRatio = 0.5, topColRatio = 0.5, botColRatio = 0.5))
        }
    }

    fun openConfigInEditor() {
        val path = configService.configPath ?: return
        val vFile = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path) ?: return
        FileEditorManager.getInstance(project).openFile(vFile, true)
    }

    private fun updateAttentionIndicators() {
        val activeCount = configService.getConfig().layout.activeCount
        val waitingCount = (1..activeCount).count { panes[it]?.isAwaitingAttention() == true }
        waitingJumpButton.isVisible = waitingCount > 0
        waitingJumpButton.text = "$waitingCount awaiting (Alt+N)"
        toolWindow.stripeTitle = if (waitingCount > 0) {
            "${AgentMultiViewToolWindowFactory.TOOL_WINDOW_ID} ($waitingCount)"
        } else {
            AgentMultiViewToolWindowFactory.TOOL_WINDOW_ID
        }
        updateHerdrStrip(configService.getConfig())
    }

    private fun setFocusedPane(paneId: Int) {
        focusedPaneId = paneId
        panes.forEach { (id, comp) -> comp.setFocusedState(id == paneId) }
        updateHerdrStrip(configService.getConfig())
    }

    private fun adjustPaneFont(paneId: Int, delta: Int) {
        configService.update { cfg ->
            cfg.withPane(paneId) { it.copy(fontDelta = it.fontDelta + delta) }
        }
    }

    private fun toggleZoom(paneId: Int) {
        val focusOwner = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner
        val shouldRestoreFocus = focusOwner != null && SwingUtilities.isDescendingFrom(focusOwner, this)
        toggleZoomAndRestoreFocus(
            paneId,
            shouldRestoreFocus = shouldRestoreFocus,
            updateConfig = { configService.update(transform = it) },
            invokeLater = { request -> ApplicationManager.getApplication().invokeLater { request() } }
        ) { id ->
            val pane = panes.getValue(id)
            if (!project.isDisposed && focusedPaneId == id && pane.isShowing) {
                pane.focusTerminal()
            }
        }
    }

    private fun toggleDetach() {
        val nextMode = if (toolWindow.type == ToolWindowType.WINDOWED || toolWindow.type == ToolWindowType.FLOATING) {
            WindowConfig.MODE_DOCKED
        } else {
            WindowConfig.MODE_WINDOWED
        }
        configService.update { cfg ->
            cfg.copy(window = cfg.window.copy(mode = nextMode))
        }
    }

    private fun applyConfig(config: AgentMultiViewConfig) {
        if (focusedPaneId > config.layout.activeCount) {
            focusedPaneId = config.layout.activeCount
        }

        panes.values.forEach { it.applyConfig(config) }
        quadPanel.applyConfig(config)

        countButtons.forEach { (n, btn) ->
            val active = n == config.layout.activeCount
            btn.selectedPill = active
            btn.font = JetBrainsUiTokens.uiSmallFont(bold = active)
            btn.foreground = if (active) JetBrainsUiTokens.focusAccent else JBColor.foreground()
        }

        modeButton.text = if (config.layout.mode == LayoutConfig.MODE_FIXED) "2×2" else "Adaptive"
        fontReadout.text = "${config.font.globalSize}pt"
        val isZoomed = config.window.zoomedPane != null
        zoomButton.text = if (isZoomed) "Restore" else "Zoom"
        zoomButton.icon = if (isZoomed) AllIcons.General.ActualZoom else AllIcons.General.FitContent

        val desiredAnchor = when (config.window.anchor) {
            WindowConfig.ANCHOR_RIGHT -> ToolWindowAnchor.RIGHT
            WindowConfig.ANCHOR_LEFT -> ToolWindowAnchor.LEFT
            WindowConfig.ANCHOR_TOP -> ToolWindowAnchor.TOP
            else -> ToolWindowAnchor.BOTTOM
        }
        if (toolWindow.anchor != desiredAnchor) {
            runCatching { toolWindow.setAnchor(desiredAnchor, null) }
        }

        val desiredType = when (config.window.mode) {
            WindowConfig.MODE_WINDOWED -> ToolWindowType.WINDOWED
            WindowConfig.MODE_FLOATING -> ToolWindowType.FLOATING
            else -> ToolWindowType.DOCKED
        }
        if (toolWindow.type != desiredType) {
            runCatching { toolWindow.setType(desiredType, null) }
        }
        detachButton.text = if (desiredType == ToolWindowType.DOCKED) "Detach" else "Dock"

        panes.forEach { (id, comp) -> comp.setFocusedState(id == focusedPaneId) }
        updateAttentionIndicators()
    }

    private fun updateHerdrStrip(config: AgentMultiViewConfig) {
        val active = config.panes.take(config.layout.activeCount)
        val summary = active.joinToString("   ") { pane ->
            val waiting = panes[pane.id]?.isAwaitingAttention() == true
            val mark = when {
                waiting -> "⚠"
                pane.id == focusedPaneId -> "▸"
                else -> "·"
            }
            val shortProv = when (pane.provider) {
                DefaultsConfig.PROVIDER_COPILOT -> "Copilot"
                DefaultsConfig.PROVIDER_CLAUDE -> "Claude"
                DefaultsConfig.PROVIDER_PI -> "Pi"
                DefaultsConfig.PROVIDER_HERDR -> "Herdr"
                else -> config.providerFor(pane.id).label
            }
            "$mark [Q${pane.id}] ${pane.label} ($shortProv)"
        }
        herdrStripLabel.text = summary

        val colPct = (config.layout.topColRatio * 100).toInt()
        val rowPct = (config.layout.rowRatio * 100).toInt()
        ratioLabel.text = "Split ${colPct}/${100 - colPct} H · ${rowPct}/${100 - rowPct} V  ·  .idea/agent-multi-view.json"
    }

    override fun dispose() {
        // Child QuadrantPaneComponents, config listener, and LafManagerListener are disposed via Disposer
    }
}

internal fun toggleZoomAndRestoreFocus(
    paneId: Int,
    shouldRestoreFocus: Boolean,
    updateConfig: ((AgentMultiViewConfig) -> AgentMultiViewConfig) -> Unit,
    invokeLater: (() -> Unit) -> Unit,
    focusTerminal: (Int) -> Unit
) {
    updateConfig { cfg ->
        val nextZoom = if (cfg.window.zoomedPane == paneId) null else paneId
        cfg.copy(window = cfg.window.copy(zoomedPane = nextZoom))
    }
    if (shouldRestoreFocus) {
        invokeLater { focusTerminal(paneId) }
    }
}
