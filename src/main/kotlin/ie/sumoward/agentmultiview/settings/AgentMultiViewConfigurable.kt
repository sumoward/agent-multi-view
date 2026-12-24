package ie.sumoward.agentmultiview.settings

import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import ie.sumoward.agentmultiview.config.AgentMultiViewConfigService
import ie.sumoward.agentmultiview.config.DefaultsConfig
import ie.sumoward.agentmultiview.config.ProviderSpec
import java.awt.FlowLayout
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JSpinner
import javax.swing.SpinnerNumberModel

/**
 * Settings > Tools > Agent Multi-View.
 * Syncs directly with `.idea/agent-multi-view.json` so both humans and AI agents
 * share a single source of truth.
 */
class AgentMultiViewConfigurable(private val project: Project) : Configurable {

    private val configService = AgentMultiViewConfigService.getInstance(project)

    private val defaultProviderBox = JComboBox(arrayOf(DefaultsConfig.PROVIDER_COPILOT, DefaultsConfig.PROVIDER_CLAUDE))
    private val copilotCmdField = JBTextField()
    private val claudeCmdField = JBTextField()
    private val globalFontSpinner = JSpinner(SpinnerNumberModel(12, 8, 24, 1))
    private val activeCountSpinner = JSpinner(SpinnerNumberModel(4, 1, 4, 1))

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
        }

        return FormBuilder.createFormBuilder()
            .addLabeledComponent("Default agent provider:", defaultProviderBox)
            .addLabeledComponent("GitHub Copilot command:", copilotCmdField)
            .addLabeledComponent("Claude command:", claudeCmdField)
            .addLabeledComponent("Global font size (pt):", globalFontSpinner)
            .addLabeledComponent("Active quadrants (1–4):", activeCountSpinner)
            .addSeparator()
            .addComponent(JLabel("Agent-native live config: edit .idea/agent-multi-view.json directly — changes apply immediately."))
            .addComponent(buttonRow)
            .addComponentFillVertically(JPanel(), 0)
            .panel
    }

    override fun isModified(): Boolean {
        val cfg = configService.getConfig()
        val copilotCmd = cfg.defaults.providers[DefaultsConfig.PROVIDER_COPILOT]?.command ?: "copilot"
        val claudeCmd = cfg.defaults.providers[DefaultsConfig.PROVIDER_CLAUDE]?.command ?: "claude"
        return defaultProviderBox.selectedItem != cfg.defaults.provider ||
            copilotCmdField.text.trim() != copilotCmd ||
            claudeCmdField.text.trim() != claudeCmd ||
            (globalFontSpinner.value as Int) != cfg.font.globalSize ||
            (activeCountSpinner.value as Int) != cfg.layout.activeCount
    }

    override fun apply() {
        configService.update(debounceMs = 0L) { cfg ->
            val updatedProviders = cfg.defaults.providers.toMutableMap()
            updatedProviders[DefaultsConfig.PROVIDER_COPILOT] = ProviderSpec(
                label = "GitHub Copilot",
                command = copilotCmdField.text.trim().ifBlank { "copilot" }
            )
            updatedProviders[DefaultsConfig.PROVIDER_CLAUDE] = ProviderSpec(
                label = "Claude",
                command = claudeCmdField.text.trim().ifBlank { "claude" }
            )
            cfg.copy(
                defaults = cfg.defaults.copy(
                    provider = defaultProviderBox.selectedItem?.toString() ?: DefaultsConfig.PROVIDER_COPILOT,
                    providers = updatedProviders
                ),
                font = cfg.font.copy(globalSize = globalFontSpinner.value as Int),
                layout = cfg.layout.copy(activeCount = activeCountSpinner.value as Int)
            )
        }
    }

    override fun reset() {
        val cfg = configService.getConfig()
        defaultProviderBox.selectedItem = cfg.defaults.provider
        copilotCmdField.text = cfg.defaults.providers[DefaultsConfig.PROVIDER_COPILOT]?.command ?: "copilot"
        claudeCmdField.text = cfg.defaults.providers[DefaultsConfig.PROVIDER_CLAUDE]?.command ?: "claude"
        globalFontSpinner.value = cfg.font.globalSize
        activeCountSpinner.value = cfg.layout.activeCount
    }

    companion object {
        val AGENTS_MD_SNIPPET = """
            ## Agent Multi-View (JetBrains Plugin)
            Live IDE layout and agent configuration lives in `.idea/agent-multi-view.json`
            (validated by `.idea/agent-multi-view.schema.json`). Edits hot-reload immediately
            without restarting running agents:
            - Resize quadrants proportionally: edit `layout.rowRatio`, `layout.topColRatio`, `layout.botColRatio` (0.15–0.85).
            - Change font size: edit `font.globalSize` (8–24) or per-pane `panes[i].fontDelta`.
            - Switch agents: set `panes[i].provider` to `"copilot"` (default) or `"claude"`.
            - Zoom or detach: set `window.zoomedPane` (`1`–`4` or `null`) or `window.mode` (`"docked"`, `"floating"`, `"windowed"`).
        """.trimIndent()
    }
}
