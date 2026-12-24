package ie.sumoward.agentmultiview.actions

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAware
import ie.sumoward.agentmultiview.ui.AgentMultiViewToolWindowFactory

abstract class FocusQuadrantAction(private val paneId: Int) : AnAction(), DumbAware {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        AgentMultiViewToolWindowFactory.getPanel(project)?.focusQuadrant(paneId)
    }
}

class FocusQuadrant1Action : FocusQuadrantAction(1)
class FocusQuadrant2Action : FocusQuadrantAction(2)
class FocusQuadrant3Action : FocusQuadrantAction(3)
class FocusQuadrant4Action : FocusQuadrantAction(4)

class ToggleZoomQuadrantAction : AnAction(), DumbAware {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        AgentMultiViewToolWindowFactory.getPanel(project)?.toggleZoomFocused()
    }
}

class JumpToNextWaitingAction : AnAction(), DumbAware {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        AgentMultiViewToolWindowFactory.getPanel(project)?.jumpToNextWaitingQuadrant()
    }
}

class QuickApproveAction : AnAction(), DumbAware {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        AgentMultiViewToolWindowFactory.getPanel(project)?.quickApproveFocusedOrNext()
    }
}

class IncreaseFontSizeAction : AnAction(), DumbAware {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        AgentMultiViewToolWindowFactory.getPanel(project)?.adjustGlobalFont(+1)
    }
}

class DecreaseFontSizeAction : AnAction(), DumbAware {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        AgentMultiViewToolWindowFactory.getPanel(project)?.adjustGlobalFont(-1)
    }
}

class ResetProportionsAction : AnAction(), DumbAware {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        AgentMultiViewToolWindowFactory.getPanel(project)?.resetProportions()
    }
}

class OpenAgentConfigAction : AnAction(), DumbAware {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        AgentMultiViewToolWindowFactory.getPanel(project)?.openConfigInEditor()
    }
}
