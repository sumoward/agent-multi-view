package ie.sumoward.agentmultiview.settings

import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import ie.sumoward.agentmultiview.config.AgentMultiViewConfigService
import ie.sumoward.agentmultiview.config.DefaultsConfig
import ie.sumoward.agentmultiview.config.LayoutConfig
import ie.sumoward.agentmultiview.config.ProviderSpec
import ie.sumoward.agentmultiview.config.TrustGate
import ie.sumoward.agentmultiview.config.WindowConfig
import java.awt.FlowLayout
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JSpinner
import javax.swing.SpinnerNumberModel

/**
 * Settings > Tools > Agent Multi-View.
 * Syncs directly with `.idea/agent-multi-view.json` without clobbering custom
 * provider definitions or arguments edited by AI agents.
 */
class AgentMultiViewConfigurable(private val project: Project) : Configurable {

    private val configService = AgentMultiViewConfigService.getInstance(project)

    private val defaultProviderBox = JComboBox<String>()
    private val copilotCmdField = JBTextField()
    private val claudeCmdField = JBTextField()
    private val piCmdField = JBTextField()
    private val herdrCmdField = JBTextField()

    private val layoutModeBox = JComboBox(arrayOf(LayoutConfig.MODE_ADAPTIVE, LayoutConfig.MODE_FIXED))
    private val windowAnchorBox = JComboBox(
        arrayOf(
            WindowConfig.ANCHOR_BOTTOM,
            WindowConfig.ANCHOR_RIGHT,
            WindowConfig.ANCHOR_LEFT,
            WindowConfig.ANCHOR_TOP
        )
    )
    private val globalFontSpinner = JSpinner(SpinnerNumberModel(12, 8, 24, 1))
    private val activeCountSpinner = JSpinner(SpinnerNumberModel(4, 1, 4, 1))
    private val attentionEnabledBox = JBCheckBox("Highlight quadrants awaiting approval ([y/N], Allow?, Pi status)")
    private val bellAttentionBox = JBCheckBox("Trigger attention when an unfocused terminal rings bell (\\a)")

    override fun getDisplayName(): String = "Agent Multi-View"

    override fun createComponent(): JComponent {
        reset()

        val buttonRow = JPanel(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
            add(JButton("Open .idea/agent-multi-view.json").apply {
                addActionListener {
                    val path = configService.configPath ?: return@addActionListener
                    val vf = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path) ?: return@addActionListener
                    FileEditorManager.getInstance(project).openFile(vf, true)
                }
            })
            add(JButton("Copy AGENTS.md Snippet").apply {
                addActionListener {
                    val sel = StringSelection(AGENTS_MD_SNIPPET)
                    Toolkit.getDefaultToolkit().systemClipboard.setContents(sel, null)
                }
            })
            add(JButton("Revoke Auto-Start Trust").apply {
                addActionListener {
                    TrustGate.revoke(project)
                    Messages.showInfoMessage(
                        project,
                        "Cleared saved auto-start and custom command trust for '${project.name}'.",
                        "Agent Multi-View Trust Revoked"
                    )
                }
            })
        }

        return FormBuilder.createFormBuilder()
            .addLabeledComponent("Default agent provider:", defaultProviderBox)
            .addLabeledComponent("GitHub Copilot command:", copilotCmdField)
            .addLabeledComponent("Claude command:", claudeCmdField)
            .addLabeledComponent("Pi Agent command:", piCmdField)
            .addLabeledComponent("Pi Swarm / Herdr command:", herdrCmdField)
            .addSeparator()
            .addLabeledComponent("Active quadrants (1–4):", activeCountSpinner)
            .addLabeledComponent("Grid layout mode:", layoutModeBox)
            .addLabeledComponent("Docked tool window edge:", windowAnchorBox)
            .addLabeledComponent("Global font size (pt):", globalFontSpinner)
            .addComponent(attentionEnabledBox)
            .addComponent(bellAttentionBox)
            .addSeparator()
            .addComponent(JLabel("Agent-native live config: edit .idea/agent-multi-view.json directly — changes hot-reload immediately."))
            .addComponent(buttonRow)
            .addComponentFillVertically(JPanel(), 0)
            .panel
    }

    override fun isModified(): Boolean {
        val cfg = configService.getConfig()
        val copilotCmd = cfg.defaults.providers[DefaultsConfig.PROVIDER_COPILOT]?.command ?: "copilot"
        val claudeCmd = cfg.defaults.providers[DefaultsConfig.PROVIDER_CLAUDE]?.command ?: "claude"
        val piCmd = cfg.defaults.providers[DefaultsConfig.PROVIDER_PI]?.command ?: "pi"
        val herdrCmd = cfg.defaults.providers[DefaultsConfig.PROVIDER_HERDR]?.command ?: "herdr"
        return defaultProviderBox.selectedItem != cfg.defaults.provider ||
            copilotCmdField.text.trim() != copilotCmd ||
            claudeCmdField.text.trim() != claudeCmd ||
            piCmdField.text.trim() != piCmd ||
            herdrCmdField.text.trim() != herdrCmd ||
            layoutModeBox.selectedItem != cfg.layout.mode ||
            windowAnchorBox.selectedItem != cfg.window.anchor ||
            (globalFontSpinner.value as Int) != cfg.font.globalSize ||
            (activeCountSpinner.value as Int) != cfg.layout.activeCount ||
            attentionEnabledBox.isSelected != cfg.attention.enabled ||
            bellAttentionBox.isSelected != cfg.attention.bellTriggersAttention
    }

    override fun apply() {
        configService.update(debounceMs = 0L) { cfg ->
            val updatedProviders = cfg.defaults.providers.toMutableMap()

            fun updateBuiltIn(key: String, defaultLabel: String, fieldText: String, fallbackCmd: String) {
                val existing = updatedProviders[key]
                updatedProviders[key] = ProviderSpec(
                    label = existing?.label ?: defaultLabel,
                    command = fieldText.trim().ifBlank { fallbackCmd },
                    args = existing?.args ?: emptyList()
                )
            }

            updateBuiltIn(DefaultsConfig.PROVIDER_COPILOT, "GitHub Copilot", copilotCmdField.text, "copilot")
            updateBuiltIn(DefaultsConfig.PROVIDER_CLAUDE, "Claude", claudeCmdField.text, "claude")
            updateBuiltIn(DefaultsConfig.PROVIDER_PI, "Pi Agent", piCmdField.text, "pi")
            updateBuiltIn(DefaultsConfig.PROVIDER_HERDR, "Pi Swarm / Herdr", herdrCmdField.text, "herdr")

            cfg.copy(
                defaults = cfg.defaults.copy(
                    provider = defaultProviderBox.selectedItem?.toString() ?: DefaultsConfig.PROVIDER_COPILOT,
                    providers = updatedProviders
                ),
                font = cfg.font.copy(globalSize = globalFontSpinner.value as Int),
                layout = cfg.layout.copy(
                    activeCount = activeCountSpinner.value as Int,
                    mode = layoutModeBox.selectedItem?.toString() ?: LayoutConfig.MODE_ADAPTIVE
                ),
                window = cfg.window.copy(
                    anchor = windowAnchorBox.selectedItem?.toString() ?: WindowConfig.ANCHOR_BOTTOM
                ),
                attention = cfg.attention.copy(
                    enabled = attentionEnabledBox.isSelected,
                    bellTriggersAttention = bellAttentionBox.isSelected
                )
            )
        }
    }

    override fun reset() {
        val cfg = configService.getConfig()
        val providerKeys = cfg.defaults.providers.keys.toTypedArray()
        defaultProviderBox.model = DefaultComboBoxModel(providerKeys)
        defaultProviderBox.selectedItem = cfg.defaults.provider

        copilotCmdField.text = cfg.defaults.providers[DefaultsConfig.PROVIDER_COPILOT]?.command ?: "copilot"
        claudeCmdField.text = cfg.defaults.providers[DefaultsConfig.PROVIDER_CLAUDE]?.command ?: "claude"
        piCmdField.text = cfg.defaults.providers[DefaultsConfig.PROVIDER_PI]?.command ?: "pi"
        herdrCmdField.text = cfg.defaults.providers[DefaultsConfig.PROVIDER_HERDR]?.command ?: "herdr"

        layoutModeBox.selectedItem = cfg.layout.mode
        windowAnchorBox.selectedItem = cfg.window.anchor
        globalFontSpinner.value = cfg.font.globalSize
        activeCountSpinner.value = cfg.layout.activeCount
        attentionEnabledBox.isSelected = cfg.attention.enabled
        bellAttentionBox.isSelected = cfg.attention.bellTriggersAttention
    }

    companion object {
        val AGENTS_MD_SNIPPET = """
            ## Agent Multi-View (JetBrains Plugin)
            Live IDE layout and agent configuration lives in `.idea/agent-multi-view.json`
            (validated by `.idea/agent-multi-view.schema.json`). Edits hot-reload immediately
            without restarting running agents:
            - Resize quadrants proportionally: edit `layout.rowRatio`, `layout.topColRatio`, `layout.botColRatio` (0.15–0.85), or `layout.twoPaneSplit` (`"auto"`, `"horizontal"`, `"vertical"`).
            - Change font size: edit `font.globalSize` (8–24) or per-pane `panes[i].fontDelta`.
            - Switch agents: set `panes[i].provider` to `"copilot"` (default), `"claude"`, `"pi"`, `"herdr"`, or a custom key in `defaults.providers`.
            - Zoom, re-anchor, or detach: set `window.zoomedPane` (`1`–`4` or `null`), `window.anchor` (`"bottom"`, `"right"`, `"left"`, `"top"`), or `window.mode` (`"docked"`, `"floating"`, `"windowed"`).
        """.trimIndent()
    }
}
