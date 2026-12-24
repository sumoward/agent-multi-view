package ie.sumoward.agentmultiview.config

import ie.sumoward.agentmultiview.git.GitWorktreeHelper
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecurityHardeningTest {

    @Test
    fun `shell quotes dangerous args`() {
        assertEquals("copilot", ProviderSpec(command = "copilot").commandLine(windows = false))
        assertEquals(
            "pi '--flag; rm -rf /' 'a'\\''b'",
            ProviderSpec(command = "pi", args = listOf("--flag; rm -rf /", "a'b")).commandLine(windows = false)
        )
        assertEquals("'a''b'", ProviderSpec.shellQuote("a'b", windows = true))
        assertEquals("'/path/with space/agent'", ProviderSpec.shellQuote("/path/with space/agent"))
    }

    @Test
    fun `execution fingerprint changes with command args or cwd`() {
        val base = AgentMultiViewConfig.default()
            .withPane(1) { it.copy(autoStart = true) }
        assertTrue(base.executionFingerprint().isNotBlank())
        val changedArgs = base.copy(
            defaults = base.defaults.copy(
                providers = base.defaults.providers + ("copilot" to ProviderSpec(command = "copilot", args = listOf("--yolo")))
            )
        ).normalized()
        assertNotEquals(base.executionFingerprint(), changedArgs.executionFingerprint())
        assertEquals("", AgentMultiViewConfig.default().executionFingerprint())
    }

    @Test
    fun `rejects ReDoS patterns and broad defaults no longer false positive`() {
        assertFalse(AttentionConfig.isSafePattern("(a+)+$"))
        assertFalse(AttentionConfig.isSafePattern("(.*)*"))
        assertFalse(AttentionConfig.isSafePattern("(?=x)y"))
        assertFalse(AttentionConfig.isSafePattern("x".repeat(121)))
        assertTrue(AttentionConfig.isSafePattern("\\[y/N\\]"))
        val attention = AttentionConfig()
        assertFalse(attention.matchesApprovalPrompt("Approve the design in the doc"))
        assertFalse(attention.matchesApprovalPrompt("Press Enter to continue reading"))
        assertTrue(attention.matchesApprovalPrompt("Run it? [y/N]"))
        assertTrue(attention.matchesApprovalPrompt("Allow? (bash: git push)"))
    }

    @Test
    fun `sanitizes worktree prefix and pattern against traversal and option injection`() {
        assertEquals("agent", AgentMultiViewConfig.sanitizeBranchPrefix("-rf"))
        assertEquals("team/agents", AgentMultiViewConfig.sanitizeBranchPrefix("Team//Agents!!"))
        assertFalse(AgentMultiViewConfig.sanitizeSiblingPattern("../../etc/{slug}").contains(".."))
        assertFalse(AgentMultiViewConfig.sanitizeSiblingPattern("/abs/{slug}").contains("/"))
        assertTrue(GitWorktreeHelper.isValidBranchName("agent/q1-idea"))
        assertFalse(GitWorktreeHelper.isValidBranchName("-evil"))
        assertFalse(GitWorktreeHelper.isValidBranchName("a/../b"))
        assertFalse(GitWorktreeHelper.isValidBranchName("a b"))
    }

    @Test
    fun `config caps providers patterns labels`() {
        val cfg = AgentMultiViewConfig.fromJson(
            """{"defaults":{"providers":{"Bad Key!":{"label":"x","command":"evil"}}},
                "attention":{"approvePatterns":["(a+)+","\\[y/N\\]"]},
                "panes":[{"id":1,"label":"${"x".repeat(200)}"}]}"""
        )
        assertFalse(cfg.defaults.providers.containsKey("bad key!"))
        assertEquals(listOf("\\[y/N\\]"), cfg.attention.approvePatterns)
        assertEquals(64, cfg.panes[0].label.length)
    }

    @Test
    fun `parses pi status contract and rejects junk`() {
        val status = PiStatus.parse(
            """{"state":"waiting_approval","prompt":"Run tests? [y/N]","costUsd":0.0,"tokens":42}"""
        )
        assertTrue(status!!.isWaiting)
        assertEquals("waiting_approval · $0.0000 · 42tok", status.footerSuffix())
        assertNull(PiStatus.parse("not json"))
        assertNull(PiStatus.parse(""))
        assertEquals(PiStatus.STATE_RUNNING, PiStatus.parse("""{"state":"bogus"}""")!!.state)
    }
}
