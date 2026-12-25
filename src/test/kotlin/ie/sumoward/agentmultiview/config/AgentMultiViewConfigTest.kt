package ie.sumoward.agentmultiview.config

import ie.sumoward.agentmultiview.git.GitWorktreeHelper
import ie.sumoward.agentmultiview.ui.QuadrantLayoutStructure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentMultiViewConfigTest {

    @Test
    fun `only structural quadrant changes invalidate the layout hierarchy`() {
        val base = AgentMultiViewConfig.default()
        val structure = QuadrantLayoutStructure.from(base)
        val cosmeticChange = base.withPane(1) { it.copy(label = "New title") }
            .copy(layout = base.layout.copy(rowRatio = 0.6), font = base.font.copy(globalSize = 14))
        assertEquals(structure, QuadrantLayoutStructure.from(cosmeticChange))

        val structuralChanges = listOf(
            base.copy(layout = base.layout.copy(activeCount = 2)),
            base.copy(layout = base.layout.copy(mode = LayoutConfig.MODE_FIXED)),
            base.copy(layout = base.layout.copy(twoPaneSplit = LayoutConfig.SPLIT_VERTICAL)),
            base.copy(window = base.window.copy(zoomedPane = 2)),
            base.copy(window = base.window.copy(anchor = WindowConfig.ANCHOR_LEFT)),
            base.copy(window = base.window.copy(mode = WindowConfig.MODE_WINDOWED))
        )
        structuralChanges.forEach { assertNotEquals(structure, QuadrantLayoutStructure.from(it)) }
    }

    @Test
    fun `defaults to GitHub Copilot with Claude, Pi Agent, and Herdr built in`() {
        val cfg = AgentMultiViewConfig.default()
        assertEquals(DefaultsConfig.PROVIDER_COPILOT, cfg.defaults.provider)
        assertTrue(cfg.defaults.providers.containsKey(DefaultsConfig.PROVIDER_COPILOT))
        assertTrue(cfg.defaults.providers.containsKey(DefaultsConfig.PROVIDER_CLAUDE))
        assertTrue(cfg.defaults.providers.containsKey(DefaultsConfig.PROVIDER_PI))
        assertTrue(cfg.defaults.providers.containsKey(DefaultsConfig.PROVIDER_HERDR))
        assertEquals(4, cfg.panes.size)
        assertTrue(cfg.panes.all { it.provider == DefaultsConfig.PROVIDER_COPILOT })
    }

    @Test
    fun `clamps proportional ratios and syncs crosshair when enabled`() {
        val cfg = AgentMultiViewConfig(
            layout = LayoutConfig(
                activeCount = 9,
                rowRatio = 0.02,
                topColRatio = 0.72,
                botColRatio = 0.30,
                syncCrosshair = true
            )
        ).normalized()

        assertEquals(4, cfg.layout.activeCount)
        assertEquals(LayoutConfig.MIN_RATIO, cfg.layout.rowRatio)
        assertEquals(0.72, cfg.layout.topColRatio)
        assertEquals(0.72, cfg.layout.botColRatio)
    }

    @Test
    fun `computes effective font size per pane within bounds`() {
        val cfg = AgentMultiViewConfig.default()
            .copy(font = FontConfig(globalSize = 14, minSize = 8, maxSize = 20))
            .withPane(1) { it.copy(fontDelta = -2) }
            .withPane(2) { it.copy(fontDelta = 10) }

        assertEquals(12, cfg.effectiveFontSize(1))
        assertEquals(20, cfg.effectiveFontSize(2))
        assertEquals(14, cfg.effectiveFontSize(3))
    }

    @Test
    fun `detects approval prompts even with ANSI escape sequences`() {
        val attention = AttentionConfig()
        assertTrue(attention.matchesApprovalPrompt("\u001B[33mRun ./gradlew test? [y/N]\u001B[0m"))
        assertTrue(attention.matchesApprovalPrompt("Do you want to proceed with editing 3 files?"))
        assertTrue(attention.matchesApprovalPrompt("Allow? (bash: git push)"))
        assertFalse(attention.matchesApprovalPrompt("Compiling QuadrantPaneComponent.kt..."))
        assertFalse(attention.copy(enabled = false).matchesApprovalPrompt("Allow?"))
    }

    @Test
    fun `slugifies idea labels cleanly for Git worktrees`() {
        assertEquals("auth-oauth-pkce", GitWorktreeHelper.slugify("Auth / OAuth PKCE!!"))
        assertEquals("idea-2", GitWorktreeHelper.slugify("idea-2"))
    }

    @Test
    fun `parses partial agent-edited JSON without losing defaults`() {
        val partial = """
            {
              "window": { "mode": "windowed", "zoomedPane": 2 },
              "layout": { "activeCount": 3, "rowRatio": 0.65 },
              "font": { "globalSize": 15 },
              "attention": { "approvePatterns": ["Confirm\\?"] }
            }
        """.trimIndent()

        val parsed = AgentMultiViewConfig.fromJson(partial)
        assertEquals(WindowConfig.MODE_WINDOWED, parsed.window.mode)
        assertEquals(2, parsed.window.zoomedPane)
        assertEquals(3, parsed.layout.activeCount)
        assertEquals(0.65, parsed.layout.rowRatio)
        assertEquals(15, parsed.font.globalSize)
        assertEquals(listOf("Confirm\\?"), parsed.attention.approvePatterns)
        assertEquals(DefaultsConfig.PROVIDER_COPILOT, parsed.defaults.provider)
        assertEquals(4, parsed.panes.size)
    }

    @Test
    fun `invalid zoomedPane outside activeCount resets to null`() {
        val cfg = AgentMultiViewConfig(
            window = WindowConfig(zoomedPane = 4),
            layout = LayoutConfig(activeCount = 2)
        ).normalized()

        assertNull(cfg.window.zoomedPane)
    }

    @Test
    fun `round-trips full JSON cleanly`() {
        val original = AgentMultiViewConfig.default()
            .withPane(2) { it.copy(provider = DefaultsConfig.PROVIDER_CLAUDE, label = "idea-2-claude", fontDelta = 1) }
            .withPane(3) { it.copy(provider = DefaultsConfig.PROVIDER_PI, label = "idea-3-pi") }
            .copy(layout = LayoutConfig(activeCount = 4, rowRatio = 0.6, topColRatio = 0.45, botColRatio = 0.45))
            .normalized()

        val decoded = AgentMultiViewConfig.fromJson(original.toJson())
        assertEquals(original, decoded)
    }
}
