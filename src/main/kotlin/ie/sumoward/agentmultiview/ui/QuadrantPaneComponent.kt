package ie.sumoward.agentmultiview.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.LightVirtualFile
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import ie.sumoward.agentmultiview.config.AgentMultiViewConfig
import ie.sumoward.agentmultiview.config.AttentionConfig
import ie.sumoward.agentmultiview.config.DefaultsConfig
import ie.sumoward.agentmultiview.config.PaneConfig
import ie.sumoward.agentmultiview.config.PiStatus
import ie.sumoward.agentmultiview.config.ProviderSpec
import ie.sumoward.agentmultiview.config.TrustGate
import ie.sumoward.agentmultiview.git.GitWorktreeHelper
import org.jetbrains.plugins.terminal.LocalTerminalDirectRunner
import org.jetbrains.plugins.terminal.ShellTerminalWidget
import java.awt.BorderLayout
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.BorderFactory
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingConstants
import javax.swing.Timer

/**
 * Single quadrant pane styled with native JetBrains New UI / Darcula / Light tokens.
 *
 * Features:
 * - Automatic approval/permission prompt detection (configurable regexes in agent-multi-view.json)
 * - Inline 1-click Quick Approval bar (Approve y / Deny n) with JetBrains Banner.WARNING tint
 * - Per-quadrant Git branch badge, 1-click isolated Git worktree creation, and IDE Diff Glance
 * - Live per-quadrant font sizing without restarting the running agent
 */
class QuadrantPaneComponent(
    private val project: Project,
    val paneId: Int,
    initialConfig: AgentMultiViewConfig,
    private val onFocusRequested: (Int) -> Unit,
    private val onSwitchProvider: (Int) -> Unit,
    private val onFontDelta: (Int, Int) -> Unit,
    private val onToggleZoom: (Int) -> Unit,
    private val onAttentionChanged: () -> Unit,
    private val onWorktreeCreated: (Int, Path) -> Unit
) : JPanel(BorderLayout()), Disposable {

    private val logger = Logger.getInstance(QuadrantPaneComponent::class.java)

    private val fontSettings = QuadrantFontSettingsProvider(
        initialSize = initialConfig.effectiveFontSize(paneId),
        initialFamily = initialConfig.font.family
    )

    private var terminalWidget: ShellTerminalWidget? = null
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
    private var lastMatchedPrompt: String = ""
    private var lastScannedTail: String = ""
    private var gitBranch: String? = null
    private var piStatus: PiStatus? = null
    private var autoStartBlocked: Boolean = false

    private var currentConfig: AgentMultiViewConfig = initialConfig
    private var currentPaneConfig: PaneConfig = initialConfig.panes.first { it.id == paneId }
    private var currentProviderSpec: ProviderSpec = initialConfig.providerFor(paneId)
    private var currentFontSize: Int = initialConfig.effectiveFontSize(paneId)
    private var activeWorkingDir: String = ""

    private val pollTimer = Timer(800) { scanTerminalForApprovalPrompt() }

    init {
        isOpaque = true
        minimumSize = Dimension(JBUI.scale(190), JBUI.scale(130))

        add(buildHeader(), BorderLayout.NORTH)
        add(terminalHost, BorderLayout.CENTER)
        add(buildBottomStack(), BorderLayout.SOUTH)

        applyConfig(initialConfig)
        spawnTerminal()
        refreshGitBranchAsync()
        refreshTheme()
        pollTimer.start()
    }

    private fun buildHeader(): JPanel {
        headerPanel.isOpaque = true

        val left = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply { isOpaque = false }
        statusDot.font = JetBrainsUiTokens.uiSmallFont()
        titleLabel.font = JetBrainsUiTokens.uiLabelFont(bold = true)

        left.add(badgeLabel)
        left.add(statusDot)
        left.add(titleLabel)

        val right = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(2), 0)).apply { isOpaque = false }
        providerBtn.toolTipText = "Cycle agent provider (Copilot default / Claude / Pi / Herdr)"
        providerBtn.addActionListener {
            onFocusRequested(paneId)
            onSwitchProvider(paneId)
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
        })

        return headerPanel
    }

    private fun buildBottomStack(): JPanel {
        approvalBar.isOpaque = true
        approvalBar.isVisible = false
        approvalPromptLabel.font = JetBrainsUiTokens.consoleMonoFont(11)

        approveBtn.toolTipText = "Send 'y' + Enter to Q$paneId (Alt+Y)"
        approveBtn.addActionListener { sendQuickReply("y") }

        denyBtn.toolTipText = "Send 'n' + Enter to Q$paneId"
        denyBtn.addActionListener { sendQuickReply("n") }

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

    @Suppress("DEPRECATION")
    private fun spawnTerminal() {
        terminalHost.removeAll()
        terminalWidget?.let { Disposer.dispose(it) }
        terminalWidget = null

        val workingDir = resolveWorkingDir(currentPaneConfig.cwd)
        activeWorkingDir = workingDir
        try {
            val runner = object : LocalTerminalDirectRunner(project) {
                fun openConnector(dir: String) = createTtyConnector(createProcess(dir))
            }
            val widget = ShellTerminalWidget(project, fontSettings, this)
            val connector = runner.openConnector(workingDir)
            widget.start(connector)

            widget.terminalPanel.addMouseListener(object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) {
                    onFocusRequested(paneId)
                }
            })

            terminalWidget = widget
            terminalHost.add(widget.component, BorderLayout.CENTER)
            terminalHost.revalidate()
            terminalHost.repaint()

            if (currentPaneConfig.autoStart) {
                if (TrustGate.isTrusted(project, currentConfig)) {
                    launchSelectedAgent()
                } else {
                    // Never execute repo-supplied commands without explicit trust.
                    autoStartBlocked = true
                    markAttention("Auto-start blocked — click Launch to review & trust")
                }
            }
        } catch (t: Throwable) {
            logger.warn("Could not start embedded terminal for Q$paneId", t)
            val fallback = JLabel(
                "Terminal unavailable in Q$paneId (${t.message ?: "check shell configuration"})",
                SwingConstants.CENTER
            ).apply {
                foreground = JetBrainsUiTokens.mutedForeground
                border = JBUI.Borders.empty(16)
            }
            terminalHost.add(fallback, BorderLayout.CENTER)
            terminalHost.revalidate()
        }
    }

    private fun scanTerminalForApprovalPrompt() {
        if (pollPiStatusFile()) return
        val attention: AttentionConfig = currentConfig.attention
        if (!attention.enabled) return
        val widget = terminalWidget ?: return
        val tail = readRecentTerminalLines(widget, maxLines = 4)
        if (tail.isBlank() || tail == lastScannedTail) return
        lastScannedTail = tail

        val matched = tail.lines().lastOrNull { attention.matchesApprovalPrompt(it) }
        if (matched != null) {
            markAttention(matched.trim().take(90))
        }
    }

    private fun readRecentTerminalLines(widget: ShellTerminalWidget, maxLines: Int): String {
        return try {
            val buffer = widget.terminalTextBuffer
            val screenLines = buffer.screenLinesCount
            val start = (screenLines - maxLines).coerceAtLeast(0)
            buildString {
                for (row in start until screenLines) {
                    val line = buffer.getLine(row).text.trimEnd()
                    if (line.isNotEmpty()) {
                        appendLine(line)
                    }
                }
            }.trim()
        } catch (_: Throwable) {
            ""
        }
    }

    /** Status-file contract wins over regex scraping. Returns true if a status file exists. */
    private fun pollPiStatusFile(): Boolean {
        val rel = currentPaneConfig.statusFile ?: PiStatus.defaultStatusFile(paneId)
        val base = project.basePath ?: return false
        val path = if (Path.of(rel).isAbsolute) Path.of(rel) else Path.of(base, rel).normalize()
        if (!Files.isRegularFile(path)) return false
        val status = runCatching { PiStatus.parse(Files.readString(path)) }.getOrNull() ?: return false
        val changed = status != piStatus
        piStatus = status
        when {
            status.isWaiting -> markAttention(status.prompt ?: "Waiting for approval")
            status.isFinished -> { clearAttention(); if (changed) updateFooterText() }
            else -> if (!autoStartBlocked) clearAttention()
        }
        if (changed) updateFooterText()
        return true
    }

    fun sendQuickReply(reply: String) {
        try {
            terminalWidget?.ttyConnector?.write("$reply\n")
            clearAttention()
        } catch (t: Throwable) {
            logger.warn("Failed to send quick reply '$reply' to Q$paneId", t)
        }
    }

    fun launchSelectedAgent() {
        // Manual launch of an auto-start pane doubles as the trust prompt.
        if (autoStartBlocked && !TrustGate.requestTrust(project, currentConfig)) return
        autoStartBlocked = false
        val cmd = currentProviderSpec.commandLine()
        if (cmd.isBlank()) return
        try {
            terminalWidget?.executeCommand(cmd)
            clearAttention()
        } catch (t: Throwable) {
            logger.warn("Failed to run '$cmd' in Q$paneId", t)
        }
    }

    private fun isolateIntoWorktree() {
        val basePath = project.basePath?.let { Path.of(it) } ?: return
        val worktreeCfg = currentConfig.worktree
        val label = currentPaneConfig.label
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = GitWorktreeHelper.createIsolatedWorktree(basePath, paneId, label, worktreeCfg)
            ApplicationManager.getApplication().invokeLater {
                result.onSuccess { (wtPath, branch) ->
                    gitBranch = branch
                    onWorktreeCreated(paneId, wtPath)
                    updateFooterText()
                }.onFailure { err ->
                    logger.warn("Worktree creation failed for Q$paneId", err)
                }
            }
        }
    }

    private fun openDiffGlance() {
        val dir = Path.of(resolveWorkingDir(currentPaneConfig.cwd))
        ApplicationManager.getApplication().executeOnPooledThread {
            val branch = GitWorktreeHelper.currentBranch(dir) ?: "working-tree"
            val diff = GitWorktreeHelper.unifiedDiff(dir)
            ApplicationManager.getApplication().invokeLater {
                val safeBranch = GitWorktreeHelper.slugify(branch).ifBlank { "diff" }
                val vFile = LightVirtualFile("Q$paneId-$safeBranch.diff", diff)
                FileEditorManager.getInstance(project).openFile(vFile, true)
            }
        }
    }

    private fun refreshGitBranchAsync() {
        val dir = Path.of(resolveWorkingDir(currentPaneConfig.cwd))
        ApplicationManager.getApplication().executeOnPooledThread {
            val branch = GitWorktreeHelper.currentBranch(dir)
            ApplicationManager.getApplication().invokeLater {
                gitBranch = branch
                updateFooterText()
            }
        }
    }

    fun applyConfig(config: AgentMultiViewConfig) {
        currentConfig = config
        val pane = config.panes.firstOrNull { it.id == paneId } ?: return
        val provider = config.providerFor(paneId)
        val effFont = config.effectiveFontSize(paneId)
        val isZoomed = config.window.zoomedPane == paneId

        val newWorkingDir = resolveWorkingDir(pane.cwd)
        val cwdChanged = activeWorkingDir.isNotEmpty() && newWorkingDir != activeWorkingDir

        currentPaneConfig = pane
        currentProviderSpec = provider

        titleLabel.text = pane.label
        providerBtn.text = shortProviderName(pane.provider, provider)
        zoomBtn.icon = if (isZoomed) AllIcons.General.ActualZoom else AllIcons.General.FitContent

        if (effFont != currentFontSize || fontSettings.customFontFamily != config.font.family) {
            currentFontSize = effFont
            fontSettings.customFontSize = effFont.toFloat()
            fontSettings.customFontFamily = config.font.family
            terminalWidget?.terminalPanel?.fontChanged()
        }

        if (cwdChanged) {
            activeWorkingDir = newWorkingDir
            try {
                terminalWidget?.executeCommand("cd " + ProviderSpec.shellQuote(newWorkingDir))
            } catch (_: Throwable) {
            }
            refreshGitBranchAsync()
        }

        updateFooterText()
        refreshTheme()
    }

    private fun updateFooterText() {
        val branchPart = gitBranch?.let { "⎇ $it  ·  " } ?: ""
        footerLeftLabel.text = "$branchPart${currentProviderSpec.commandLine()}  ·  ${currentPaneConfig.cwd}"
        val statusPart = piStatus?.footerSuffix()?.takeIf { it.isNotBlank() }?.let { "$it  ·  " } ?: ""
        footerRightLabel.text = "$statusPart${currentFontSize}pt"
        providerBtn.toolTipText = "Provider: ${currentProviderSpec.label} — ${currentProviderSpec.commandLine()} (click to cycle)"
    }

    fun setFocusedState(focused: Boolean) {
        isFocusedPane = focused
        if (focused && needsAttention) {
            // Keep approval bar visible if an active prompt is waiting, but clear border flash once user interacts
            refreshTheme()
        } else {
            refreshTheme()
        }
    }

    fun markAttention(promptText: String = "Approval required") {
        val changed = !needsAttention || lastMatchedPrompt != promptText
        needsAttention = true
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
        lastMatchedPrompt = ""
        approvalBar.isVisible = false
        refreshTheme()
        onAttentionChanged()
    }

    fun isAwaitingAttention(): Boolean = needsAttention

    fun focusTerminal() {
        onFocusRequested(paneId)
        terminalWidget?.requestFocusInWindow()
    }

    fun refreshTheme() {
        background = JetBrainsUiTokens.toolWindowBg
        terminalHost.background = JetBrainsUiTokens.toolWindowBg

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

    private fun resolveWorkingDir(cwd: String): String {
        val base = project.basePath ?: System.getProperty("user.home")
        if (cwd.isBlank() || cwd == ".") return base
        val candidate = Path.of(cwd)
        return if (candidate.isAbsolute) candidate.toString() else Path.of(base, cwd).normalize().toString()
    }

    private fun shortProviderName(key: String, spec: ProviderSpec): String = when (key) {
        DefaultsConfig.PROVIDER_COPILOT -> "Copilot"
        DefaultsConfig.PROVIDER_CLAUDE -> "Claude"
        DefaultsConfig.PROVIDER_PI -> "Pi Agent"
        DefaultsConfig.PROVIDER_HERDR -> "Herdr"
        else -> spec.label
    }

    override fun dispose() {
        pollTimer.stop()
        terminalWidget?.let { Disposer.dispose(it) }
        terminalWidget = null
    }
}

internal class RoundedBadgeLabel(text: String) : JLabel(text, SwingConstants.CENTER) {
    var pillBackground: java.awt.Color = JetBrainsUiTokens.badgeInactiveBg

    init {
        isOpaque = false
        font = JetBrainsUiTokens.uiSmallFont(bold = true)
        border = JBUI.Borders.empty(1, 6)
    }

    override fun paintComponent(g: Graphics) {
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
