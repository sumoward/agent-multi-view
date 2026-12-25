package ie.sumoward.agentmultiview.ui

import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.content.ContentFactory

class AgentMultiViewToolWindowFactory : ToolWindowFactory, DumbAware {

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = AgentMultiViewPanel(project, toolWindow)
        project.putUserData(PANEL_KEY, panel)
        Disposer.register(panel) {
            if (project.getUserData(PANEL_KEY) === panel) {
                project.putUserData(PANEL_KEY, null)
            }
        }

        val content = ContentFactory.getInstance().createContent(panel, "", false)
        content.setDisposer(panel)
        toolWindow.contentManager.addContent(content)
    }

    companion object {
        const val TOOL_WINDOW_ID = "Agent Multi-View"
        val PANEL_KEY: Key<AgentMultiViewPanel> = Key.create("ie.sumoward.agentmultiview.panel")

        fun getPanel(project: Project): AgentMultiViewPanel? = project.getUserData(PANEL_KEY)
    }
}
