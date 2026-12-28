package ie.sumoward.agentmultiview.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageType
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.Balloon
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.PopupStep
import com.intellij.openapi.ui.popup.util.BaseListPopupStep
import com.intellij.openapi.util.Disposer
import com.intellij.terminal.JBTerminalPanel
import com.intellij.terminal.JBTerminalSystemSettingsProviderBase
import com.intellij.testFramework.LightVirtualFile
import com.intellij.ui.JBColor
import com.intellij.ui.awt.RelativePoint
import com.intellij.util.ui.JBUI
import com.jediterm.core.util.TermSize
import com.jediterm.terminal.TextStyle
import com.jediterm.terminal.TtyConnector
import com.jediterm.terminal.model.StyleState
import com.jediterm.terminal.model.TerminalTextBuffer
import com.jediterm.terminal.ui.settings.SettingsProvider
import ie.sumoward.agentmultiview.actions.registerQuadrantShortcuts
import ie.sumoward.agentmultiview.actions.terminalShortcutActions
import ie.sumoward.agentmultiview.config.AgentMultiViewConfig
import ie.sumoward.agentmultiview.config.AttentionConfig
import ie.sumoward.agentmultiview.config.DefaultsConfig
import ie.sumoward.agentmultiview.config.PaneConfig
import ie.sumoward.agentmultiview.config.PiStatus
import ie.sumoward.agentmultiview.config.ProviderSpec
import ie.sumoward.agentmultiview.config.TrustGate
import ie.sumoward.agentmultiview.git.GitWorktreeHelper
import ie.sumoward.agentmultiview.util.TerminalPromptScanner
import org.jetbrains.plugins.terminal.AbstractTerminalRunner
import org.jetbrains.plugins.terminal.JBTerminalSystemSettingsProvider
import org.jetbrains.plugins.terminal.LocalTerminalDirectRunner
import org.jetbrains.plugins.terminal.ShellStartupOptions
import org.jetbrains.plugins.terminal.ShellTerminalWidget
import java.awt.BorderLayout
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.BorderFactory
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingConstants
import javax.swing.Timer

internal class BellAlert(linesAtBell: List<String>?) {
    private var baseline = linesAtBell?.let(::normalize)

    fun shouldClear(focused: Boolean = false, lines: List<String>? = null): Boolean {
        if (focused) return true
        if (lines == null) return false
        val text = normalize(lines)
        val previous = baseline
        if (previous == null) baseline = text
        return previous != null && previous != text
    }

    private fun normalize(lines: List<String>): String = buildString {
        for (line in lines) {
            for (char in line) if (!char.isWhitespace()) append(char)
        }
    }
}

/**
 * Single quadrant pane styled with native JetBrains New UI / Darcula / Light tokens.
 *
 * Features:
 * - Lazy PTY terminal initialization (spawns only when the quadrant becomes active)
 * - Instantaneous terminal bell (`\a`) attention hook + active-line prompt scanner with auto-clear
 * - Off-EDT Pi status-file (`PiStatus`) & Git branch polling with path confinement
 * - Full `TrustGate` enforcement for both `autoStart` and custom/overridden provider commands
 * - Native JetBrains provider/action popup menu, inline double-click idea rename & header zoom
 */
class QuadrantPaneComponent(
    private val project: Project,
    val paneId: Int,
    initialConfig: AgentMultiViewConfig,
    private val onFocusRequested: (Int) -> Unit,
    private val onSelectProvider: (Int, String) -> Unit,
    private val onRenameLabel: (Int, String) -> Unit,
    private val onFontDelta: (Int, Int) -> Unit,
    private val onToggleZoom: (Int) -> Unit,
    private val onAttentionChanged: () -> Unit,
    private val onWorktreeCreated: (Int, Path) -> Unit
) : JPanel(BorderLayout()), Disposable {

    private val logger = Logger.getInstance(QuadrantPaneComponent::class.java)
    private val disposed = AtomicBoolean(false)

    private var terminalFont = QuadrantTerminalFont(initialConfig.effectiveFontSize(paneId), initialConfig.font.family)

    @Volatile
    private var terminalWidget: ShellTerminalWidget? = null
    private val terminalStartup = TerminalStartup<ShellTerminalWidget>()
    private val terminalHost = JPanel(BorderLayout())

    private val headerPanel = JPanel(BorderLayout(JBUI.scale(6), 0))
    private val bottomStack = JPanel(BorderLayout())
    private val approvalBar = JPanel(BorderLayout(JBUI.scale(8), 0))
    private val approvalPromptLabel = JLabel()
    private val approveBtn = JetBrainsPillButton("Approve (y)", AllIcons.Actions.Checked)
    private val denyBtn = JetBrainsPillButton("Deny (n)", AllIcons.Actions.Cancel)
    private val footerPanel = JPanel(BorderLayout())

    private val badgeLabel = RoundedBadgeLabel("Q$paneId")
    private val statusDot = JLabel("●")
    private val titleLabel = JLabel()
    private val providerBtn = JetBrainsPillButton("")
    private val launchBtn = JetBrainsPillButton("", AllIcons.Actions.Execute)
    private val worktreeBtn = JetBrainsPillButton("", AllIcons.Vcs.Branch)
    private val diffBtn = JetBrainsPillButton("", AllIcons.Actions.Diff)
    private val fontMinusBtn = JetBrainsPillButton("A−")
    private val fontPlusBtn = JetBrainsPillButton("A+")
    private val zoomBtn = JetBrainsPillButton("", AllIcons.General.FitContent)
    private val footerLeftLabel = JLabel()
    private val footerRightLabel = JLabel()

    private var isFocusedPane = false
    private var needsAttention = false
    private var bellAlert: BellAlert? = null
    private val bellOnly: Boolean get() = bellAlert != null
    private var lastMatchedPrompt: String = ""
    private var lastScannedTail: String? = null
    private var gitBranch: String? = null
    private var piStatus: PiStatus? = null
    private var hasPiStatusOverride = false
    private var autoStartBlocked: Boolean = false
    private var bgTickCount = 0

    @Volatile
    private var currentConfig: AgentMultiViewConfig = initialConfig

    @Volatile
    private var currentPaneConfig: PaneConfig = initialConfig.panes.first { it.id == paneId }
    private var currentProviderSpec: ProviderSpec = initialConfig.providerFor(paneId)
    private var activeWorkingDir: String = ""

    private val edtBufferTimer = Timer(800) { scanTerminalBufferOnEdt() }
    private val bgPoller = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "AgentMultiView-Q$paneId-Poll").apply { isDaemon = true }
    }

    init {
        isOpaque = true
        minimumSize = Dimension(JBUI.scale(190), JBUI.scale(130))

        add(buildHeader(), BorderLayout.NORTH)
        add(terminalHost, BorderLayout.CENTER)
        add(buildBottomStack(), BorderLayout.SOUTH)
        registerQuadrantShortcuts(this, this)

        refreshTheme()

        edtBufferTimer.start()
        bgPoller.scheduleWithFixedDelay({ pollFilesOffEdt() }, 400L, 1000L, TimeUnit.MILLISECONDS)
    }

    private fun buildHeader(): JPanel {
        headerPanel.isOpaque = true

        val left = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply { isOpaque = false }
        statusDot.font = JetBrainsUiTokens.uiSmallFont()
        titleLabel.font = JetBrainsUiTokens.uiLabelFont(bold = true)
        titleLabel.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        titleLabel.toolTipText = "Double-click to rename idea label"
        titleLabel.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                onFocusRequested(paneId)
                if (e.clickCount == 2) {
                    promptRenameLabel()
                }
            }
        })

        left.add(badgeLabel)
        left.add(statusDot)
        left.add(titleLabel)

        val right = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(2), 0)).apply { isOpaque = false }
        providerBtn.addActionListener {
            onFocusRequested(paneId)
            showProviderAndPaneMenu(providerBtn)
        }

        launchBtn.toolTipText = "Launch selected agent command in Q$paneId"
        launchBtn.addActionListener {
            onFocusRequested(paneId)
            launchSelectedAgent()
        }

        worktreeBtn.toolTipText = "Isolate Q$paneId into its own sibling Git worktree"
        worktreeBtn.addActionListener {
            onFocusRequested(paneId)
            isolateIntoWorktree()
        }

        diffBtn.toolTipText = "Open native IDE diff glance for Q$paneId working directory"
        diffBtn.addActionListener {
            onFocusRequested(paneId)
            openDiffGlance()
        }

        fontMinusBtn.toolTipText = "Decrease font size in Q$paneId"
        fontMinusBtn.addActionListener { onFontDelta(paneId, -1) }

        fontPlusBtn.toolTipText = "Increase font size in Q$paneId"
        fontPlusBtn.addActionListener { onFontDelta(paneId, +1) }

        zoomBtn.toolTipText = "Zoom / Restore Q$paneId (Alt+Z)"
        zoomBtn.addActionListener {
            onFocusRequested(paneId)
            onToggleZoom(paneId)
        }

        right.add(providerBtn)
        right.add(launchBtn)
        right.add(worktreeBtn)
        right.add(diffBtn)
        right.add(fontMinusBtn)
        right.add(fontPlusBtn)
        right.add(zoomBtn)

        headerPanel.add(left, BorderLayout.WEST)
        headerPanel.add(right, BorderLayout.EAST)

        headerPanel.addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                focusTerminal()
            }

            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2) {
                    onToggleZoom(paneId)
                }
            }
        })

        return headerPanel
    }

    private fun buildBottomStack(): JPanel {
        approvalBar.isOpaque = true
        approvalBar.isVisible = false
        approvalPromptLabel.font = JetBrainsUiTokens.consoleMonoFont(11)

        approveBtn.toolTipText = "Approve waiting prompt or review trust (Alt+Y)"
        approveBtn.addActionListener { handleApproveAction() }

        denyBtn.toolTipText = "Deny waiting prompt or dismiss blocked auto-start"
        denyBtn.addActionListener { handleDenyAction() }

        val actions = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(4), 0)).apply { isOpaque = false }
        actions.add(approveBtn)
        actions.add(denyBtn)

        approvalBar.add(approvalPromptLabel, BorderLayout.CENTER)
        approvalBar.add(actions, BorderLayout.EAST)

        footerPanel.isOpaque = true
        footerLeftLabel.font = JetBrainsUiTokens.consoleMonoFont(11)
        footerRightLabel.font = JetBrainsUiTokens.consoleMonoFont(11)
        footerPanel.add(footerLeftLabel, BorderLayout.WEST)
        footerPanel.add(footerRightLabel, BorderLayout.EAST)

        bottomStack.add(approvalBar, BorderLayout.NORTH)
        bottomStack.add(footerPanel, BorderLayout.SOUTH)
        return bottomStack
    }

    private fun withTerminal(allowAutoStart: Boolean = true, action: (ShellTerminalWidget) -> Unit) {
        if (disposed.get() || project.isDisposed) return
        val widget = terminalWidget
        if (widget != null) {
            action(widget)
        } else {
            val pending = terminalStartup.pending ?: spawnTerminal(allowAutoStart)
            if (!allowAutoStart) pending?.allowAutoStart = false
            pending?.onReady?.add(action)
        }
    }

    fun restartTerminal() {
        if (disposed.get() || project.isDisposed) return
        spawnTerminal()
    }

    fun clearTerminalBuffer() {
        runCatching { terminalWidget?.terminalPanel?.clearBuffer() }
        lastScannedTail = null
        if (!autoStartBlocked) {
            clearAttention()
        }
    }

    // The reworked Terminal API is only available in the Terminal tool window.
    @Suppress("DEPRECATION")
    private fun spawnTerminal(allowAutoStart: Boolean = true): TerminalStartup.Request<ShellTerminalWidget>? {
        terminalHost.removeAll()
        terminalWidget?.let { Disposer.dispose(it) }
        terminalWidget = null
        terminalStartup.cancel()
        resetSessionAttention()

        return try {
            val workingDir = resolveWorkingDir(currentPaneConfig.cwd)
            val options = ShellStartupOptions.Builder()
                .workingDirectory(workingDir)
                .initialTermSize(TermSize(80, 24))
                .build()
            val request = terminalStartup.begin(workingDir, allowAutoStart)
            val app = ApplicationManager.getApplication()
            app.executeOnPooledThread {
                if (disposed.get() || project.isDisposed) return@executeOnPooledThread
                val result = runCatching { createTerminalConnector(LocalTerminalDirectRunner(project), options) }
                app.invokeLater {
                    if (disposed.get() || project.isDisposed || !terminalStartup.finish(request)) {
                        result.getOrNull()?.let { connector -> app.executeOnPooledThread { closeUnusedConnector(connector) } }
                    } else {
                        result.fold(
                            onSuccess = { startTerminalWidget(request, it) },
                            onFailure = ::showTerminalStartupFailure
                        )
                    }
                }
            }
            request
        } catch (t: Throwable) {
            terminalStartup.cancel()
            showTerminalStartupFailure(t)
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun startTerminalWidget(request: TerminalStartup.Request<ShellTerminalWidget>, connector: TtyConnector) {
        var newWidget: ShellTerminalWidget? = null
        try {
            val widget = object : ShellTerminalWidget(project, JBTerminalSystemSettingsProvider(), this) {
                override fun createTerminalPanel(
                    settingsProvider: SettingsProvider,
                    styleState: StyleState,
                    textBuffer: TerminalTextBuffer
                ): JBTerminalPanel {
                    return object : JBTerminalPanel(
                        settingsProvider as JBTerminalSystemSettingsProviderBase,
                        textBuffer,
                        styleState
                    ) {
                        override fun createFont(): Font = terminalFont.deriveFrom(super.createFont())

                        override fun getFontToDisplay(chars: CharArray, start: Int, end: Int, style: TextStyle): Font =
                            terminalFont.deriveForGlyphs(super.getFontToDisplay(chars, start, end, style), chars, start, end)

                        override fun getActions() = terminalShortcutActions(project) + super.getActions()

                        override fun beep() {
                            super.beep()
                            val att = currentConfig.attention
                            if (att.enabled && att.bellTriggersAttention) {
                                runOnEdtIfAlive {
                                    val activeWidget = terminalWidget
                                    if (activeWidget != null && activeWidget.terminalPanel === this && !isFocusedPane &&
                                        !needsAttention && currentConfig.attention.enabled &&
                                        currentConfig.attention.bellTriggersAttention
                                    ) {
                                        markAttention(
                                            "Terminal bell — agent awaiting input",
                                            BellAlert(readRecentTerminalLines(activeWidget, maxLines = 4))
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            newWidget = widget
            widget.start(connector)

            widget.terminalPanel.addMouseListener(object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) {
                    onFocusRequested(paneId)
                }
            })

            terminalWidget = widget
            activeWorkingDir = request.workingDir
            terminalHost.add(widget.component, BorderLayout.CENTER)
            terminalHost.revalidate()
            terminalHost.repaint()

            if (request.allowAutoStart && currentPaneConfig.autoStart) {
                if (TrustGate.isPaneTrusted(project, currentConfig, paneId)) {
                    launchSelectedAgent()
                } else {
                    autoStartBlocked = true
                    updateApprovalButtons()
                    markAttention("Auto-start blocked — click Review & Trust to run")
                }
            }
            request.onReady.forEach { it(widget) }
        } catch (t: Throwable) {
            terminalWidget = null
            if (newWidget?.ttyConnector !== connector) {
                ApplicationManager.getApplication().executeOnPooledThread { closeUnusedConnector(connector) }
            }
            newWidget?.let { Disposer.dispose(it) }
            showTerminalStartupFailure(t)
        }
    }

    private fun showTerminalStartupFailure(t: Throwable) {
        logger.warn("Could not start embedded terminal for Q$paneId", t)
        terminalHost.removeAll()
        val fallback = JLabel(
            "Terminal unavailable in Q$paneId (${t.message ?: "check shell configuration"})",
            SwingConstants.CENTER
        ).apply {
            foreground = JetBrainsUiTokens.mutedForeground
            border = JBUI.Borders.empty(16)
        }
        terminalHost.add(fallback, BorderLayout.CENTER)
        terminalHost.revalidate()
        terminalHost.repaint()
    }

    private fun closeUnusedConnector(connector: TtyConnector) {
        runCatching { connector.close() }.onFailure { logger.warn("Could not close unused terminal for Q$paneId", it) }
    }

    private fun <T : Process> createTerminalConnector(runner: AbstractTerminalRunner<T>, options: ShellStartupOptions): TtyConnector {
        val process = runner.createProcess(runner.configureStartupOptions(options))
        return try {
            runner.createTtyConnector(process)
        } catch (t: Throwable) {
            runCatching { process.destroy() }.onFailure(t::addSuppressed)
            throw t
        }
    }

    private fun resetSessionAttention() {
        autoStartBlocked = false
        hasPiStatusOverride = false
        piStatus = null
        lastScannedTail = null
        clearAttention()
    }

    private fun scanTerminalBufferOnEdt() {
        if (disposed.get() || project.isDisposed || paneId > currentConfig.layout.activeCount ||
            (hasPiStatusOverride && !bellOnly)
        ) return
        val widget = terminalWidget ?: return
        val lines = readRecentTerminalLines(widget, maxLines = PROMPT_SCAN_LINES) ?: return
        if (bellAlert?.shouldClear(lines = lines) == true) clearAttention()
        if (hasPiStatusOverride) return
        val attention: AttentionConfig = currentConfig.attention
        val joined = lines.joinToString("\n")
        if (joined == lastScannedTail) return
        lastScannedTail = joined

        when (val outcome = TerminalPromptScanner.evaluate(lines, attention, needsAttention && !autoStartBlocked && !bellOnly)) {
            is TerminalPromptScanner.ScanOutcome.NeedsApproval -> {
                if (!autoStartBlocked) {
                    updateApprovalButtons()
                    markAttention(outcome.promptLine)
                }
            }
            is TerminalPromptScanner.ScanOutcome.Clear -> {
                if (!autoStartBlocked) {
                    clearAttention()
                }
            }
            is TerminalPromptScanner.ScanOutcome.Unchanged -> Unit
        }
    }

    /**
     * `TerminalWidget.isCommandRunning` is the supported replacement for the
     * deprecated `hasRunningCommands`, but it only exists from 2025.2 while
     * the compile target is 2024.3 — call it reflectively where present.
     */
    @Suppress("DEPRECATION")
    private fun isShellBusy(widget: ShellTerminalWidget): Boolean {
        for (name in listOf("isCommandRunning", "hasRunningCommands")) {
            val result = runCatching {
                widget.javaClass.methods.firstOrNull { it.name == name && it.parameterCount == 0 }
                    ?.invoke(widget) as? Boolean
            }.getOrNull()
            if (result != null) return result
        }
        return false
    }


    /** Supported send API from 2025.2; classic executeCommand before that. Both reflective: compile target is 2024.3. */
    private fun sendToShell(widget: ShellTerminalWidget, command: String) {
        for (name in listOf("sendCommandToExecute", "executeCommand")) {
            val method = widget.javaClass.methods.firstOrNull {
                it.name == name && it.parameterCount == 1 && it.parameterTypes[0] == String::class.java
            } ?: continue
            method.invoke(widget, command)
            return
        }
        widget.ttyConnector?.write("$command\n")
    }

    private fun readRecentTerminalLines(widget: ShellTerminalWidget, maxLines: Int): List<String>? {
        return try {
            val buffer = widget.terminalTextBuffer
            val screenLines = buffer.screenLinesCount
            val start = (screenLines - maxLines).coerceAtLeast(0)
            buildList {
                for (row in start until screenLines) {
                    val line = buffer.getLine(row).text.trimEnd()
                    if (line.isNotEmpty()) {
                        add(line)
                    }
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Runs entirely off the Swing EDT so filesystem reads and `git rev-parse` never block UI rendering.
     */
    private fun pollFilesOffEdt() {
        if (disposed.get() || project.isDisposed) return
        val config = currentConfig
        val pane = currentPaneConfig
        val widget = terminalWidget
        val parsedStatus = if (widget != null && config.attention.enabled && paneId <= config.layout.activeCount &&
            (pane.statusFile != null || pane.provider == DefaultsConfig.PROVIDER_PI ||
                pane.provider == DefaultsConfig.PROVIDER_HERDR)
        ) PiStatus.readFresh(project.basePath, pane.statusFile, paneId) else null

        bgTickCount = (bgTickCount + 1) % 8
        val refreshedBranch = if (bgTickCount == 1) {
            val dir = Path.of(resolveWorkingDir(pane.cwd))
            GitWorktreeHelper.currentBranch(dir)
        } else {
            null
        }
        val didCheckBranch = bgTickCount == 1

        runOnEdtIfAlive {
            var footerDirty = false
            if (widget === terminalWidget && pane == currentPaneConfig &&
                config.attention.enabled == currentConfig.attention.enabled &&
                (paneId <= config.layout.activeCount) == (paneId <= currentConfig.layout.activeCount)
            ) {
                if (parsedStatus != piStatus) {
                    piStatus = parsedStatus
                    hasPiStatusOverride = parsedStatus != null
                    footerDirty = true
                    if (!autoStartBlocked) {
                        if (parsedStatus?.isWaiting == true) {
                            markAttention(parsedStatus.prompt ?: "Waiting for approval")
                        } else {
                            if (!bellOnly) clearAttention()
                            if (parsedStatus == null) lastScannedTail = null
                        }
                    }
                }
            }

            if (didCheckBranch && pane.cwd == currentPaneConfig.cwd && refreshedBranch != gitBranch) {
                gitBranch = refreshedBranch
                footerDirty = true
            }
            if (footerDirty) {
                updateFooterText()
            }
        }
    }

    fun handleApproveAction() {
        if (!hasActionableAttention()) return
        if (autoStartBlocked) {
            launchSelectedAgent()
        } else {
            sendQuickReply("y")
        }
    }

    private fun handleDenyAction() {
        if (autoStartBlocked) {
            autoStartBlocked = false
            updateApprovalButtons()
            clearAttention()
        } else {
            sendQuickReply("n")
        }
    }

    private fun sendQuickReply(reply: String) {
        if (!hasActionableAttention() || autoStartBlocked) return
        val widget = terminalWidget ?: return
        val connector = widget.ttyConnector ?: return
        if (!promptStillOnScreen(widget)) return
        try {
            if (!connector.isConnected) return
            connector.write("$reply\n")
            clearAttention()
        } catch (t: Throwable) {
            logger.warn("Failed to send quick reply '$reply' to Q$paneId", t)
        }
    }

    /** Replies only to the prompt in the approval bar; otherwise updates the bar and sends nothing. */
    private fun promptStillOnScreen(widget: ShellTerminalWidget): Boolean {
        val lines = readRecentTerminalLines(widget, maxLines = PROMPT_SCAN_LINES).orEmpty()
        val check = TerminalPromptScanner.checkReply(
            rawLines = lines,
            attention = currentConfig.attention,
            shownPrompt = lastMatchedPrompt,
            scannedTail = lastScannedTail,
            fromStatusFile = hasPiStatusOverride
        )
        when (check) {
            TerminalPromptScanner.ReplyCheck.Send -> return true
            is TerminalPromptScanner.ReplyCheck.PromptChanged -> {
                lastScannedTail = lines.joinToString("\n")
                markAttention(check.promptLine)
                showHeaderBalloon("The prompt changed. Nothing was sent; check it and reply again.", MessageType.WARNING)
            }
            TerminalPromptScanner.ReplyCheck.PromptGone -> {
                if (!hasPiStatusOverride) {
                    lastScannedTail = null
                    clearAttention()
                }
                showHeaderBalloon("That prompt is not on screen. Nothing was sent; reply in the terminal.", MessageType.WARNING)
            }
        }
        return false
    }

    fun sendCommandOrPrompt(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        withTerminal { widget ->
            try {
                if (runCatching { isShellBusy(widget) }.getOrDefault(false)) {
                    widget.ttyConnector?.write("$trimmed\n")
                } else {
                    sendToShell(widget, trimmed)
                }
            } catch (t: Throwable) {
                logger.warn("Failed to send command to Q$paneId", t)
            }
        }
    }

    fun launchSelectedAgent() {
        val config = currentConfig
        if (!TrustGate.isPaneTrusted(project, config, paneId)) {
            if (!TrustGate.requestTrust(project, config)) return
        }
        if (disposed.get() || project.isDisposed || config !== currentConfig) return
        val cmd = config.providerFor(paneId).commandLine()
        if (cmd.isBlank()) return
        withTerminal(allowAutoStart = false) { widget ->
            if (config !== currentConfig || !TrustGate.isPaneTrusted(project, config, paneId)) return@withTerminal
            try {
                sendToShell(widget, cmd)
                autoStartBlocked = false
                clearAttention()
            } catch (t: Throwable) {
                logger.warn("Failed to launch the selected agent in Q$paneId", t)
            }
        }
    }

    private fun showProviderAndPaneMenu(anchor: JComponent) {
        val providers = currentConfig.defaults.providers
        val items = mutableListOf<PaneMenuAction>()
        providers.forEach { (key, spec) ->
            val modifiedSuffix = if (DefaultsConfig.defaultProviders().containsKey(key) &&
                !DefaultsConfig.isBuiltInUnmodified(key, spec)
            ) " (custom cmd)" else ""
            items += PaneMenuAction.SelectProvider(
                key = key,
                title = "${spec.label}$modifiedSuffix  —  ${spec.commandLine()}",
                selected = key == currentPaneConfig.provider
            )
        }
        items += PaneMenuAction.RenameIdea
        items += PaneMenuAction.IsolateWorktree
        items += PaneMenuAction.DiffGlance
        items += PaneMenuAction.ClearBuffer
        items += PaneMenuAction.RestartShell

        val step = object : BaseListPopupStep<PaneMenuAction>("Q$paneId · ${currentPaneConfig.label}", items) {
            override fun getTextFor(value: PaneMenuAction): String = value.title

            override fun getIconFor(value: PaneMenuAction): Icon? = when (value) {
                is PaneMenuAction.SelectProvider -> if (value.selected) AllIcons.Actions.Checked else AllIcons.Nodes.Console
                PaneMenuAction.RenameIdea -> AllIcons.Actions.Edit
                PaneMenuAction.IsolateWorktree -> AllIcons.Vcs.Branch
                PaneMenuAction.DiffGlance -> AllIcons.Actions.Diff
                PaneMenuAction.ClearBuffer -> AllIcons.Actions.GC
                PaneMenuAction.RestartShell -> AllIcons.Actions.Restart
            }

            override fun isSpeedSearchEnabled(): Boolean = true

            override fun onChosen(selectedValue: PaneMenuAction, finalChoice: Boolean): PopupStep<*>? {
                ApplicationManager.getApplication().invokeLater {
                    if (disposed.get() || project.isDisposed) return@invokeLater
                    when (selectedValue) {
                        is PaneMenuAction.SelectProvider -> onSelectProvider(paneId, selectedValue.key)
                        PaneMenuAction.RenameIdea -> promptRenameLabel()
                        PaneMenuAction.IsolateWorktree -> isolateIntoWorktree()
                        PaneMenuAction.DiffGlance -> openDiffGlance()
                        PaneMenuAction.ClearBuffer -> clearTerminalBuffer()
                        PaneMenuAction.RestartShell -> restartTerminal()
                    }
                }
                return FINAL_CHOICE
            }
        }

        JBPopupFactory.getInstance()
            .createListPopup(step)
            .showUnderneathOf(anchor)
    }

    private fun promptRenameLabel() {
        val next = Messages.showInputDialog(
            project,
            "Idea / task label for Quadrant $paneId (saved to .idea/agent-multi-view.json):",
            "Rename Quadrant $paneId",
            null,
            currentPaneConfig.label,
            null
        )?.trim()
        if (!next.isNullOrBlank() && next != currentPaneConfig.label) {
            onRenameLabel(paneId, next)
        }
    }

    private fun isolateIntoWorktree() {
        val basePath = project.basePath?.let { Path.of(it) } ?: return
        val worktreeCfg = currentConfig.worktree
        val label = currentPaneConfig.label
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = GitWorktreeHelper.createIsolatedWorktree(basePath, paneId, label, worktreeCfg)
            runOnEdtIfAlive {
                result.onSuccess { (wtPath, branch) ->
                    gitBranch = branch
                    onWorktreeCreated(paneId, wtPath)
                    updateFooterText()
                    showHeaderBalloon("Isolated Q$paneId in worktree <b>${wtPath.fileName}</b> (<code>$branch</code>)", MessageType.INFO)
                }.onFailure { err ->
                    logger.warn("Worktree creation failed for Q$paneId", err)
                    showHeaderBalloon("Worktree failed: ${err.message ?: "check Git repository status"}", MessageType.WARNING)
                }
            }
        }
    }

    private fun openDiffGlance() {
        val dir = Path.of(resolveWorkingDir(currentPaneConfig.cwd))
        ApplicationManager.getApplication().executeOnPooledThread {
            val branch = GitWorktreeHelper.currentBranch(dir) ?: "working-tree"
            val diff = GitWorktreeHelper.unifiedDiff(dir)
            runOnEdtIfAlive {
                val safeBranch = GitWorktreeHelper.slugify(branch).ifBlank { "diff" }
                val extension = GitWorktreeHelper.diffGlanceExtension(diff)
                val vFile = LightVirtualFile("Q$paneId-$safeBranch.$extension", diff)
                FileEditorManager.getInstance(project).openFile(vFile, true)
            }
        }
    }

    private fun refreshGitBranchAsync() {
        val dir = Path.of(resolveWorkingDir(currentPaneConfig.cwd))
        ApplicationManager.getApplication().executeOnPooledThread {
            val branch = GitWorktreeHelper.currentBranch(dir)
            runOnEdtIfAlive {
                gitBranch = branch
                updateFooterText()
            }
        }
    }

    fun applyConfig(config: AgentMultiViewConfig) {
        val previousConfig = currentConfig
        val previousPane = currentPaneConfig
        currentConfig = config
        val pane = config.panes.firstOrNull { it.id == paneId } ?: return
        val provider = config.providerFor(paneId)
        val effFont = config.effectiveFontSize(paneId)
        val isZoomed = config.window.zoomedPane == paneId
        val shouldBeSpawned = paneId <= config.layout.activeCount || isZoomed

        val newWorkingDir = resolveWorkingDir(pane.cwd)
        val cwdChanged = activeWorkingDir.isNotEmpty() && newWorkingDir != activeWorkingDir

        currentPaneConfig = pane
        currentProviderSpec = provider

        if (previousConfig.attention != config.attention || previousPane.provider != pane.provider ||
            previousConfig.providerFor(paneId) != provider || previousPane.autoStart != pane.autoStart ||
            previousPane.statusFile != pane.statusFile || previousPane.cwd != pane.cwd ||
            (paneId <= previousConfig.layout.activeCount) != (paneId <= config.layout.activeCount)
        ) {
            lastScannedTail = null
            hasPiStatusOverride = false
            piStatus = null
            if (!autoStartBlocked) clearAttention()
        }
        if (autoStartBlocked && (!pane.autoStart || TrustGate.isPaneTrusted(project, config, paneId))) {
            autoStartBlocked = false
            lastScannedTail = null
            clearAttention()
        }

        titleLabel.text = pane.label
        providerBtn.text = "${shortProviderName(pane.provider, provider)} ▾"
        zoomBtn.icon = if (isZoomed) AllIcons.General.ActualZoom else AllIcons.General.FitContent

        val nextFont = QuadrantTerminalFont(effFont, config.font.family)
        if (nextFont != terminalFont) {
            terminalFont = nextFont
            terminalWidget?.terminalPanel?.fontChanged()
        }

        val pending = terminalStartup.pending
        if (pending != null && pending.workingDir != newWorkingDir) {
            spawnTerminal(pending.allowAutoStart)
            refreshGitBranchAsync()
        } else if (shouldBeSpawned && terminalWidget == null && pending == null) {
            spawnTerminal()
            refreshGitBranchAsync()
        }

        if (cwdChanged) {
            activeWorkingDir = newWorkingDir
            val targetPath = runCatching { Path.of(newWorkingDir) }.getOrNull()
            val widget = terminalWidget
            val shellIdle = widget != null && !runCatching { isShellBusy(widget) }.getOrDefault(false)
            if (widget != null && shellIdle && targetPath != null && Files.isDirectory(targetPath)) {
                ProviderSpec.safeCdCommand(targetPath.toString())?.let { cdCmd ->
                    runCatching { sendToShell(widget, cdCmd) }
                }
            }
            refreshGitBranchAsync()
        }

        updateFooterText()
        refreshTheme()
    }

    private fun updateApprovalButtons() {
        approveBtn.isVisible = !bellOnly
        denyBtn.isVisible = !bellOnly
        if (autoStartBlocked) {
            approveBtn.text = "Review & Trust…"
            denyBtn.text = "Skip"
        } else {
            approveBtn.text = "Approve (y)"
            denyBtn.text = "Deny (n)"
        }
    }

    private fun updateFooterText() {
        val branchPart = gitBranch?.let { "⎇ $it  ·  " } ?: ""
        footerLeftLabel.text = "$branchPart${currentProviderSpec.commandLine()}  ·  ${currentPaneConfig.cwd}"
        val statusPart = piStatus?.footerSuffix()?.takeIf { it.isNotBlank() }?.let { "$it  ·  " } ?: ""
        footerRightLabel.text = "$statusPart${terminalFont.size}pt"
        providerBtn.toolTipText = "Provider: ${currentProviderSpec.label} — ${currentProviderSpec.commandLine()} (click for menu)"
    }

    fun setFocusedState(focused: Boolean) {
        isFocusedPane = focused
        if (bellAlert?.shouldClear(focused = focused) == true) clearAttention() else refreshTheme()
    }

    private fun markAttention(promptText: String, bell: BellAlert? = null) {
        val changed = !needsAttention || lastMatchedPrompt != promptText || bellOnly != (bell != null)
        needsAttention = true
        bellAlert = bell
        updateApprovalButtons()
        lastMatchedPrompt = promptText
        approvalPromptLabel.text = "⚠ $promptText"
        approvalBar.isVisible = true
        if (changed) {
            refreshTheme()
            onAttentionChanged()
        }
    }

    fun clearAttention() {
        if (!needsAttention) return
        needsAttention = false
        bellAlert = null
        lastMatchedPrompt = ""
        approvalBar.isVisible = false
        refreshTheme()
        onAttentionChanged()
    }

    fun isAwaitingAttention(): Boolean = needsAttention

    fun hasActionableAttention(): Boolean = needsAttention && !bellOnly &&
        paneId <= currentConfig.layout.activeCount && terminalWidget != null &&
        (autoStartBlocked || piStatus?.isFresh() != false)

    fun focusTerminal() {
        onFocusRequested(paneId)
        withTerminal { widget ->
            if (isFocusedPane && isShowing) widget.requestFocusInWindow()
        }
    }

    fun refreshTheme() {
        background = JetBrainsUiTokens.toolWindowBg
        terminalHost.background = JetBrainsUiTokens.toolWindowBg

        statusDot.font = JetBrainsUiTokens.uiSmallFont()
        titleLabel.font = JetBrainsUiTokens.uiLabelFont(bold = true)
        approvalPromptLabel.font = JetBrainsUiTokens.consoleMonoFont(11)
        footerLeftLabel.font = JetBrainsUiTokens.consoleMonoFont(11)
        footerRightLabel.font = JetBrainsUiTokens.consoleMonoFont(11)

        val borderColor = when {
            needsAttention -> JetBrainsUiTokens.warningAccent
            isFocusedPane -> JetBrainsUiTokens.focusAccent
            else -> JetBrainsUiTokens.hairlineBorder
        }
        val thickness = if (isFocusedPane || needsAttention) JBUI.scale(2) else JBUI.scale(1)
        border = BorderFactory.createLineBorder(borderColor, thickness)

        headerPanel.background = when {
            needsAttention -> JetBrainsUiTokens.warningTintBg
            isFocusedPane -> JetBrainsUiTokens.headerActiveBg
            else -> JetBrainsUiTokens.headerInactiveBg
        }
        headerPanel.border = BorderFactory.createCompoundBorder(
            JBUI.Borders.customLineBottom(JetBrainsUiTokens.hairlineBorder),
            JBUI.Borders.empty(4, 8)
        )

        approvalBar.background = JetBrainsUiTokens.warningTintBg
        approvalBar.border = BorderFactory.createCompoundBorder(
            JBUI.Borders.customLineTop(JetBrainsUiTokens.warningAccent),
            JBUI.Borders.empty(3, 8)
        )
        approvalPromptLabel.foreground = JBColor.foreground()

        footerPanel.background = JetBrainsUiTokens.headerInactiveBg
        footerPanel.border = BorderFactory.createCompoundBorder(
            JBUI.Borders.customLineTop(JetBrainsUiTokens.hairlineBorder),
            JBUI.Borders.empty(2, 8)
        )

        badgeLabel.pillBackground = when {
            needsAttention -> JetBrainsUiTokens.warningAccent
            isFocusedPane -> JetBrainsUiTokens.focusAccent
            else -> JetBrainsUiTokens.badgeInactiveBg
        }
        badgeLabel.foreground = if (isFocusedPane || needsAttention) JetBrainsUiTokens.badgeActiveFg else JBColor.foreground()

        statusDot.foreground = when {
            needsAttention -> JetBrainsUiTokens.warningAccent
            isFocusedPane -> JetBrainsUiTokens.focusAccent
            else -> JetBrainsUiTokens.readyDot
        }

        titleLabel.foreground = JBColor.foreground()
        footerLeftLabel.foreground = JetBrainsUiTokens.mutedForeground
        footerRightLabel.foreground = JetBrainsUiTokens.mutedForeground

        terminalWidget?.terminalPanel?.repaint()
        repaint()
    }

    private fun showHeaderBalloon(html: String, type: MessageType) {
        runCatching {
            JBPopupFactory.getInstance()
                .createHtmlTextBalloonBuilder(html, type, null)
                .setFadeoutTime(3500)
                .createBalloon()
                .show(RelativePoint.getSouthOf(worktreeBtn), Balloon.Position.below)
        }
    }

    private inline fun runOnEdtIfAlive(crossinline block: () -> Unit) {
        val app = ApplicationManager.getApplication()
        if (app == null) return
        if (app.isDispatchThread) {
            if (!disposed.get() && !project.isDisposed) block()
        } else {
            app.invokeLater {
                if (!disposed.get() && !project.isDisposed) block()
            }
        }
    }

    private fun resolveWorkingDir(cwd: String): String {
        val base = project.basePath ?: System.getProperty("user.home")
        if (cwd.isBlank() || cwd == ".") return base
        val candidate = Path.of(cwd)
        return if (candidate.isAbsolute) candidate.toString() else Path.of(base, cwd).normalize().toString()
    }

    private fun shortProviderName(key: String, spec: ProviderSpec): String {
        val baseName = when (key) {
            DefaultsConfig.PROVIDER_COPILOT -> "Copilot"
            DefaultsConfig.PROVIDER_CLAUDE -> "Claude"
            DefaultsConfig.PROVIDER_PI -> "Pi Agent"
            DefaultsConfig.PROVIDER_HERDR -> "Herdr"
            else -> spec.label
        }
        val modifiedBuiltIn = DefaultsConfig.defaultProviders().containsKey(key) &&
            !DefaultsConfig.isBuiltInUnmodified(key, spec)
        return if (modifiedBuiltIn) "$baseName*" else baseName
    }

    override fun dispose() {
        disposed.set(true)
        terminalStartup.cancel()
        edtBufferTimer.stop()
        bgPoller.shutdownNow()
        terminalWidget?.let { Disposer.dispose(it) }
        terminalWidget = null
    }

    private sealed class PaneMenuAction(val title: String) {
        class SelectProvider(val key: String, title: String, val selected: Boolean) : PaneMenuAction(title)
        data object RenameIdea : PaneMenuAction("Rename Idea Label…")
        data object IsolateWorktree : PaneMenuAction("Isolate in Git Worktree")
        data object DiffGlance : PaneMenuAction("Open Git Diff Glance")
        data object ClearBuffer : PaneMenuAction("Clear Terminal Buffer")
        data object RestartShell : PaneMenuAction("Restart Quadrant Shell")
    }
}

private const val PROMPT_SCAN_LINES = 4

internal class RoundedBadgeLabel(text: String) : JLabel(text, SwingConstants.CENTER) {
    var pillBackground: java.awt.Color = JetBrainsUiTokens.badgeInactiveBg

    init {
        isOpaque = false
        font = JetBrainsUiTokens.uiSmallFont(bold = true)
        border = JBUI.Borders.empty(1, 6)
    }

    override fun paintComponent(g: Graphics) {
        font = JetBrainsUiTokens.uiSmallFont(bold = true)
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.color = pillBackground
            val arc = JBUI.scale(6)
            g2.fillRoundRect(0, 0, width, height, arc, arc)
        } finally {
            g2.dispose()
        }
        super.paintComponent(g)
    }
}

internal class JetBrainsPillButton(
    text: String = "",
    icon: Icon? = null
) : JButton(text, icon) {
    var selectedPill: Boolean = false

    init {
        isFocusable = false
        isContentAreaFilled = false
        isBorderPainted = false
        isOpaque = false
        font = JetBrainsUiTokens.uiSmallFont()
        border = JBUI.Borders.empty(3, 6)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    }

    override fun paintComponent(g: Graphics) {
        val bg = when {
            model.isPressed -> JetBrainsUiTokens.buttonPressedBg
            model.isRollover -> JetBrainsUiTokens.buttonHoverBg
            selectedPill -> JetBrainsUiTokens.badgeInactiveBg
            else -> null
        }
        if (bg != null) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g2.color = bg
                val arc = JBUI.scale(6)
                g2.fillRoundRect(0, 0, width, height, arc, arc)
            } finally {
                g2.dispose()
            }
        }
        super.paintComponent(g)
    }
}
