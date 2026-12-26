package ie.sumoward.agentmultiview

import ie.sumoward.agentmultiview.config.AgentMultiViewConfig
import ie.sumoward.agentmultiview.ui.toggleZoomAndRestoreFocus
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ZoomFocusTest {
    @Test
    fun `zoom and restore defer focus until the active pane is reattached`() {
        SwingUtilities.invokeAndWait {
            val root = JPanel()
            val grid = JPanel()
            val activePane = JPanel()
            root.add(grid)
            grid.add(activePane)
            var config = AgentMultiViewConfig.default()
            val deferred = ArrayDeque<() -> Unit>()
            val focusRequests = mutableListOf<Int>()

            fun toggle() = toggleZoomAndRestoreFocus(
                paneId = 3,
                updateConfig = { update ->
                    config = update(config)
                    activePane.parent.remove(activePane)
                    val parent = if (config.window.zoomedPane == null) grid else root
                    parent.add(activePane)
                },
                invokeLater = { deferred.addLast(it) },
                focusTerminal = {
                    assertSame(if (config.window.zoomedPane == null) grid else root, activePane.parent)
                    focusRequests.add(it)
                }
            )

            toggle()
            assertEquals(3, config.window.zoomedPane)
            assertTrue(focusRequests.isEmpty())
            deferred.removeFirst().invoke()
            assertEquals(listOf(3), focusRequests)

            toggle()
            assertNull(config.window.zoomedPane)
            assertEquals(listOf(3), focusRequests)
            deferred.removeFirst().invoke()
            assertEquals(listOf(3, 3), focusRequests)
            assertTrue(deferred.isEmpty())
        }
    }
}
