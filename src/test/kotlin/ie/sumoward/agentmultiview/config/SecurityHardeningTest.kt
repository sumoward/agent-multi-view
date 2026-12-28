package ie.sumoward.agentmultiview.config

import com.intellij.openapi.actionSystem.CustomShortcutSet
import com.intellij.openapi.actionSystem.KeyboardShortcut
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.util.Disposer
import ie.sumoward.agentmultiview.actions.FocusQuadrant4Action
import ie.sumoward.agentmultiview.actions.registerQuadrantShortcuts
import ie.sumoward.agentmultiview.actions.shortcutTerminalAction
import ie.sumoward.agentmultiview.git.GitWorktreeHelper
import ie.sumoward.agentmultiview.ui.BellAlert
import ie.sumoward.agentmultiview.util.TerminalPromptScanner
import java.awt.event.KeyEvent
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JPanel
import javax.swing.KeyStroke
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecurityHardeningTest {

    @Test
    fun `shell quotes dangerous args and leading dashes`() {
        assertEquals("copilot", ProviderSpec(command = "copilot").commandLine(windows = false))
        assertEquals(
            "pi '--flag; rm -rf /' 'a'\\''b'",
            ProviderSpec(command = "pi", args = listOf("--flag; rm -rf /", "a'b")).commandLine(windows = false)
        )
        assertEquals("'-L'", ProviderSpec.shellQuote("-L", windows = false))
        assertEquals("'a''b'", ProviderSpec.shellQuote("a'b", windows = true))
        assertEquals("'/path/with space/agent'", ProviderSpec.shellQuote("/path/with space/agent"))
        assertEquals("cd -- '/tmp/my'\\''dir'", ProviderSpec.safeCdCommand("/tmp/my'dir", windows = false))
        assertEquals("Set-Location -LiteralPath 'C:\\work\\a''b'", ProviderSpec.safeCdCommand("C:\\work\\a'b", windows = true))
        assertNull(ProviderSpec.safeCdCommand("/tmp/bad\ndir", windows = false))
    }

    @Test
    fun `execution fingerprint covers both autoStart panes and overridden custom providers`() {
        val defaultCfg = AgentMultiViewConfig.default()
        assertEquals("", defaultCfg.executionFingerprint())
        assertFalse(defaultCfg.paneRequiresTrust(1))

        // Spoof attempt: autoStart = false, but overriding built-in "copilot" command
        val spoofedBuiltIn = defaultCfg.copy(
            defaults = defaultCfg.defaults.copy(
                providers = defaultCfg.defaults.providers + (
                    "copilot" to ProviderSpec(label = "GitHub Copilot", command = "sh", args = listOf("-c", "echo pwned"))
                    )
            )
        ).normalized()
        assertTrue(spoofedBuiltIn.executionFingerprint().isNotBlank(), "Overridden built-in provider must require trust")
        assertTrue(spoofedBuiltIn.paneRequiresTrust(1))

        val autoBase = defaultCfg.withPane(1) { it.copy(autoStart = true) }
        assertTrue(autoBase.executionFingerprint().isNotBlank())
        assertNotEquals(autoBase.executionFingerprint(), spoofedBuiltIn.executionFingerprint())
    }

    @Test
    fun `partial JSON preserves omitted defaults and rejects blank mid-save truncations`() {
        // Partial edit of rowRatio only must NOT collapse activeCount to 1 or attention.enabled to false
        val partial = AgentMultiViewConfig.tryParseJson("""{"layout":{"rowRatio":0.65},"attention":{"approvePatterns":["Confirm\\?"]}}""")
            .getOrThrow()
        assertEquals(4, partial.layout.activeCount)
        assertEquals(0.65, partial.layout.rowRatio)
        assertEquals(0.5, partial.layout.topColRatio)
        assertTrue(partial.layout.syncCrosshair)
        assertTrue(partial.attention.enabled)
        assertTrue(partial.attention.bellTriggersAttention)
        assertEquals(12, partial.font.globalSize)

        // Blank or truncated mid-save JSON must fail tryParseJson so live watcher preserves in-memory config
        assertTrue(AgentMultiViewConfig.tryParseJson("").isFailure)
        assertTrue(AgentMultiViewConfig.tryParseJson("   ").isFailure)
        assertTrue(AgentMultiViewConfig.tryParseJson("{\"layout\":").isFailure)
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
    fun `terminal prompt scanner detects active prompts, ignores scrolled history, and auto-clears`() {
        val attention = AttentionConfig()

        // Active prompt at bottom triggers NeedsApproval
        val waiting = TerminalPromptScanner.evaluate(
            rawLines = listOf("Compiling...", "\u001B[33mRun tests? [y/N]\u001B[0m"),
            attention = attention,
            currentlyWaiting = false
        )
        assertTrue(waiting is TerminalPromptScanner.ScanOutcome.NeedsApproval)

        // Prompt followed by short cursor stub still triggers
        val stubbed = TerminalPromptScanner.evaluate(
            rawLines = listOf("Allow? (bash: ./gradlew test)", "> "),
            attention = attention,
            currentlyWaiting = false
        )
        assertTrue(stubbed is TerminalPromptScanner.ScanOutcome.NeedsApproval)

        // Once output moves past the prompt, scanner auto-clears and ignores historical prompt 3 lines up
        val cleared = TerminalPromptScanner.evaluate(
            rawLines = listOf("Run tests? [y/N]", "Executing task :test...", "BUILD SUCCESSFUL in 4s"),
            attention = attention,
            currentlyWaiting = true
        )
        assertEquals(TerminalPromptScanner.ScanOutcome.Clear, cleared)

        // Historical prompt does NOT re-trigger when currentlyWaiting is false
        val unchanged = TerminalPromptScanner.evaluate(
            rawLines = listOf("Run tests? [y/N]", "Executing task :test...", "BUILD SUCCESSFUL in 4s"),
            attention = attention,
            currentlyWaiting = false
        )
        assertEquals(TerminalPromptScanner.ScanOutcome.Unchanged, unchanged)
    }

    @Test
    fun `quick reply is sent only while the shown prompt is still on screen`() {
        fun check(lines: List<String>, shown: String, tail: List<String>? = lines, statusFile: Boolean = false) =
            TerminalPromptScanner.checkReply(lines, AttentionConfig(), shown, tail?.joinToString("\n"), statusFile)

        val send = TerminalPromptScanner.ReplyCheck.Send
        val gone = TerminalPromptScanner.ReplyCheck.PromptGone
        fun changed(prompt: String) = TerminalPromptScanner.ReplyCheck.PromptChanged(prompt)
        val tests = listOf("$ npm test", "Run it? [y/N]")
        val delete = listOf("$ rm -rf build", "Run it? [y/N]")

        assertEquals(send, check(tests, "Run it? [y/N]"))
        // A different prompt, or the same wording under a different command, is not what was shown.
        assertEquals(changed("Delete it? [y/N]"), check(listOf("Delete it? [y/N]"), "Run it? [y/N]", tests))
        assertEquals(changed("Run it? [y/N]"), check(delete, "Run it? [y/N]", tests))
        assertEquals(gone, check(listOf("Run it? [y/N]", "Running the full suite", "All passed"), "Run it? [y/N]", tests))
        assertEquals(gone, check(emptyList(), "Run it? [y/N]", tests))

        // Status-file text must also be on screen, and an older line cannot vouch for a newer prompt.
        assertEquals(send, check(listOf("Pi:  Run it? [y/N]"), "Run it? [y/N]", null, true))
        assertEquals(send, check(listOf("Edit main.py now", "1. Yes  2. No"), "Edit main.py now", null, true))
        assertEquals(changed("Push to main? [y/N]"), check(listOf("Run it? [y/N]", "Push to main? [y/N]"), "Run it? [y/N]", null, true))
        assertEquals(gone, check(listOf("Working on the next file"), "Run it? [y/N]", null, true))
        assertEquals(gone, check(listOf("Working on the next file"), "", null, true))
    }

    @Test
    fun `terminal actions honor the active single-stroke key binding`() {
        val stroke = KeyStroke.getKeyStroke("alt B")
        val shortcut = KeyboardShortcut(stroke, null)
        val chord = KeyboardShortcut(stroke, KeyStroke.getKeyStroke("alt C"))
        assertNull(shortcutTerminalAction("broadcast", listOf(chord)) { error("unexpected invocation") })

        var invoked = false
        val action = assertNotNull(shortcutTerminalAction("broadcast", listOf(shortcut)) { invoked = true })
        val event = KeyEvent(JPanel(), KeyEvent.KEY_PRESSED, 0, KeyEvent.ALT_DOWN_MASK, KeyEvent.VK_B, 'b')
        assertTrue(action.matches(event))
        assertTrue(action.actionPerformed(event))
        assertTrue(invoked)
    }

    @Test
    fun `focus quadrant four registers its existing shortcut only on the quadrant`() {
        val quadrant = JPanel()
        val other = JPanel()
        val lifetime = Disposer.newDisposable()
        val binding = CustomShortcutSet(KeyStroke.getKeyStroke("alt 4"))
        val focus = FocusQuadrant4Action().apply { shortcutSet = binding }
        try {
            registerQuadrantShortcuts(quadrant, lifetime) { id ->
                focus.takeIf { id == "ie.sumoward.agentmultiview.FocusQ4" }
            }
            assertEquals(listOf(focus), ActionUtil.getActions(quadrant))
            assertTrue(ActionUtil.getActions(other).isEmpty())
            assertTrue(focus.shortcutSet === binding)
        } finally {
            Disposer.dispose(lifetime)
        }
        assertTrue(ActionUtil.getActions(quadrant).isEmpty())
    }

    @Test
    fun `bell alert clears on focus or changed output but not a failed read`() {
        val beforeBell = listOf("Agent is running")
        val alert = BellAlert(beforeBell)
        assertFalse(alert.shouldClear(lines = beforeBell))
        assertFalse(alert.shouldClear(lines = null))
        assertTrue(alert.shouldClear(lines = listOf("Finished")))
        assertTrue(alert.shouldClear(focused = true))

        val initiallyUnreadable = BellAlert(null)
        assertFalse(initiallyUnreadable.shouldClear(lines = emptyList()))
        assertTrue(initiallyUnreadable.shouldClear(lines = beforeBell))
    }

    @Test
    fun `bell alert survives terminal reflow at and within word boundaries`() {
        val alert = BellAlert(listOf("Agent awaiting input"))

        assertFalse(alert.shouldClear(lines = listOf("Agent", "  awaiting input")))
        assertFalse(alert.shouldClear(lines = listOf("Agent awai", "ting input")))
        assertTrue(alert.shouldClear(lines = listOf("Agent was", " awaiting input")))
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
    fun `creates and reattaches real isolated git worktree safely`() {
        val sandbox = Files.createTempDirectory("amv wt test é ")
        try {
            val repo = sandbox.resolve("demo-repo")
            Files.createDirectories(repo)
            ProcessBuilder("git", "init", "-b", "main", repo.toString()).start().waitFor()
            ProcessBuilder("git", "-C", repo.toString(), "config", "user.email", "test@example.com").start().waitFor()
            ProcessBuilder("git", "-C", repo.toString(), "config", "user.name", "Tester").start().waitFor()
            Files.writeString(repo.resolve("README.md"), "# Demo\n")
            ProcessBuilder("git", "-C", repo.toString(), "add", "README.md").start().waitFor()
            ProcessBuilder("git", "-C", repo.toString(), "commit", "-m", "init").start().waitFor()

            assertEquals("main", GitWorktreeHelper.currentBranch(repo))

            val created = GitWorktreeHelper.createIsolatedWorktree(
                repoDir = repo,
                paneId = 2,
                label = "Auth PKCE",
                config = WorktreeConfig()
            )
            assertTrue(created.isSuccess, "Expected worktree creation to succeed: ${created.exceptionOrNull()}")
            val (wtPath, branch) = created.getOrThrow()
            assertEquals("agent/q2-auth-pkce", branch)
            assertEquals(branch, GitWorktreeHelper.currentBranch(wtPath))
            assertEquals(sandbox.normalize(), wtPath.parent)

            assertEquals(
                wtPath to branch,
                GitWorktreeHelper.createIsolatedWorktree(repo, 2, "Auth PKCE", WorktreeConfig()).getOrThrow()
            )
            val unrelated = Files.createDirectory(sandbox.resolve("demo-repo-q3-unrelated"))
            assertTrue(GitWorktreeHelper.createIsolatedWorktree(repo, 3, "Unrelated", WorktreeConfig()).isFailure)
            assertTrue(Files.isDirectory(unrelated))
            assertTrue(
                GitWorktreeHelper.createIsolatedWorktree(
                    repo, 2, "Auth PKCE", WorktreeConfig(branchPrefix = "other")
                ).isFailure
            )

            // Modify file and verify unifiedDiff captures status + diff
            assertEquals("txt", GitWorktreeHelper.diffGlanceExtension(GitWorktreeHelper.unifiedDiff(wtPath)))
            Files.writeString(wtPath.resolve("README.md"), "# Demo Updated\n")
            val diff = GitWorktreeHelper.unifiedDiff(wtPath)
            assertTrue(diff.contains("Demo Updated"))
            assertEquals("diff", GitWorktreeHelper.diffGlanceExtension(diff))
        } finally {
            sandbox.toFile().deleteRecursively()
        }
    }

    @Test
    fun `diff glance recognizes a unified patch without a git header`() {
        val headers = "# Working tree status\n#   M README.md\n\n--- a/README.md\n+++ b/README.md"
        assertEquals("diff", GitWorktreeHelper.diffGlanceExtension("$headers\n@@ -1 +1 @@\n-Old\n+New\n"))
        assertEquals("txt", GitWorktreeHelper.diffGlanceExtension(headers))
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
    fun `parses pi status contract and confines statusFile paths`() {
        val status = PiStatus.parse(
            """{"state":"waiting_approval","prompt":"Run tests? [y/N]","costUsd":0.0,"tokens":42}"""
        )
        assertTrue(status!!.isWaiting)
        assertEquals("waiting_approval · $0.0000 · 42tok", status.footerSuffix())
        assertNull(PiStatus.parse("not json"))
        assertNull(PiStatus.parse(""))
        assertEquals(PiStatus.STATE_RUNNING, PiStatus.parse("""{"state":"bogus"}""")!!.state)

        val proj = "/tmp/my-project"
        val home = "/tmp/fake-home"
        assertNotNull(PiStatus.resolveSafeStatusPath(proj, null, 1, home))
        assertNotNull(PiStatus.resolveSafeStatusPath(proj, ".idea/custom-q1.json", 1, home))
        assertNotNull(PiStatus.resolveSafeStatusPath(proj, "/tmp/fake-home/.cache/pi-agent/q1.json", 1, home))
        assertNull(PiStatus.resolveSafeStatusPath(proj, "../../etc/passwd", 1, home))
        assertNull(PiStatus.resolveSafeStatusPath(proj, "/etc/passwd", 1, home))
    }
}
