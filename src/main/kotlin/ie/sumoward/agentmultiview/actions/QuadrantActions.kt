package ie.sumoward.agentmultiview.actions

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.KeyboardShortcut
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.keymap.KeymapManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.wm.ToolWindowManager
import com.jediterm.terminal.ui.TerminalAction
import com.jediterm.terminal.ui.TerminalActionPresentation
import ie.sumoward.agentmultiview.config.TrustGate
import ie.sumoward.agentmultiview.ui.AgentMultiViewPanel
import ie.sumoward.agentmultiview.ui.AgentMultiViewToolWindowFactory
import java.awt.event.KeyEvent
import javax.swing.JComponent

private val quadrantActionIds = listOf("FocusQ1", "FocusQ2", "FocusQ3", "FocusQ4", "ToggleZoom",
    "JumpToNextWaiting", "QuickApprove", "BroadcastPrompt").map { "ie.sumoward.agentmultiview.$it" }

internal fun registerQuadrantShortcuts(
    component: JComponent,
    parentDisposable: Disposable,
    findAction: (String) -> AnAction? = ActionManager.getInstance()::getAction
) {
    for (id in quadrantActionIds) {
        findAction(id)?.registerCustomShortcutSet(component, parentDisposable)
    }
}

internal fun terminalShortcutActions(project: Project): List<TerminalAction> {
    val keymap = KeymapManager.getInstance().activeKeymap
    return quadrantActionIds.mapNotNull { id ->
        shortcutTerminalAction(id, keymap.getShortcuts(id).filterIsInstance<KeyboardShortcut>()) { event ->
            ActionManager.getInstance().getAction(id)?.let { action ->
                ActionUtil.invokeAction(action, SimpleDataContext.getProjectContext(project), ActionPlaces.KEYBOARD_SHORTCUT, event, null)
            }
        }
    }
}

internal fun shortcutTerminalAction(
    actionId: String,
    shortcuts: List<KeyboardShortcut>,
    invoke: (KeyEvent) -> Unit
): TerminalAction? {
    val strokes = shortcuts.filter { it.secondKeyStroke == null }.map { it.firstKeyStroke }
    if (strokes.isEmpty()) return null
    return TerminalAction(TerminalActionPresentation(actionId, strokes)) { event ->
        invoke(event)
        true
    }.withHidden(true)
}

abstract class BaseAgentMultiViewAction : AnAction(), DumbAware {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null
    }

    protected fun withActivePanel(project: Project, block: (AgentMultiViewPanel) -> Unit) {
        val existing = AgentMultiViewToolWindowFactory.getPanel(project)
        val tw = ToolWindowManager.getInstance(project)
            .getToolWindow(AgentMultiViewToolWindowFactory.TOOL_WINDOW_ID)
        if (tw != null && !tw.isVisible) {
            tw.activate {
                AgentMultiViewToolWindowFactory.getPanel(project)?.let(block)
            }
        } else if (existing != null) {
            block(existing)
        } else {
            tw?.activate {
                AgentMultiViewToolWindowFactory.getPanel(project)?.let(block)
            }
        }
    }
}

abstract class FocusQuadrantAction(private val paneId: Int) : BaseAgentMultiViewAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        withActivePanel(project) { it.focusQuadrant(paneId) }
    }
}

class FocusQuadrant1Action : FocusQuadrantAction(1)
class FocusQuadrant2Action : FocusQuadrantAction(2)
class FocusQuadrant3Action : FocusQuadrantAction(3)
class FocusQuadrant4Action : FocusQuadrantAction(4)

class ToggleZoomQuadrantAction : BaseAgentMultiViewAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        withActivePanel(project) { it.toggleZoomFocused() }
    }
}

class JumpToNextWaitingAction : BaseAgentMultiViewAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        withActivePanel(project) { it.jumpToNextWaitingQuadrant() }
    }
}

class QuickApproveAction : BaseAgentMultiViewAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        withActivePanel(project) { it.quickApproveFocusedOrNext() }
    }
}

class BroadcastPromptAction : BaseAgentMultiViewAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        withActivePanel(project) { it.promptAndBroadcast() }
    }
}

class IncreaseFontSizeAction : BaseAgentMultiViewAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        withActivePanel(project) { it.adjustGlobalFont(+1) }
    }
}

class DecreaseFontSizeAction : BaseAgentMultiViewAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        withActivePanel(project) { it.adjustGlobalFont(-1) }
    }
}

class ResetProportionsAction : BaseAgentMultiViewAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        withActivePanel(project) { it.resetProportions() }
    }
}

class OpenAgentConfigAction : BaseAgentMultiViewAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        withActivePanel(project) { it.openConfigInEditor() }
    }
}

class RevokeTrustAction : BaseAgentMultiViewAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        TrustGate.revoke(project)
        Messages.showInfoMessage(
            project,
            "Cleared saved auto-start and custom provider trust for '${project.name}'.",
            "Agent Multi-View Trust Revoked"
        )
    }
}
