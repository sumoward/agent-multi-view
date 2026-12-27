package ie.sumoward.agentmultiview

import ie.sumoward.agentmultiview.ui.TerminalStartup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TerminalStartupTest {
    @Test
    fun `current startup completes once and delivers queued actions in order`() {
        val startup = TerminalStartup<String>()
        val request = startup.begin("/project", allowAutoStart = true)
        val calls = mutableListOf<String>()
        request.onReady += { calls += "first: $it" }
        request.onReady += { calls += "second: $it" }

        assertTrue(startup.finish(request))
        request.onReady.forEach { it("shell") }
        assertEquals(listOf("first: shell", "second: shell"), calls)
        assertNull(startup.pending)
        assertFalse(startup.finish(request))
    }

    @Test
    fun `restart ignores the stale connector without clearing its replacement`() {
        val startup = TerminalStartup<String>()
        val original = startup.begin("/old", allowAutoStart = true)
        val replacement = startup.begin("/new", allowAutoStart = false)

        assertFalse(startup.finish(original))
        assertSame(replacement, startup.pending)
        assertTrue(startup.finish(replacement))
    }

    @Test
    fun `changing worktree during startup discards queued actions`() {
        val startup = TerminalStartup<String>()
        val original = startup.begin("/old", allowAutoStart = true)
        val calls = mutableListOf<String>()
        original.onReady += { calls += it }

        startup.cancel()
        val replacement = startup.begin("/new", allowAutoStart = true)

        assertTrue(original.onReady.isEmpty())
        assertFalse(startup.finish(original))
        assertTrue(startup.finish(replacement))
        replacement.onReady.forEach { it("new shell") }
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `cancellation rejects a late completion`() {
        val startup = TerminalStartup<String>()
        val request = startup.begin("/project", allowAutoStart = true)

        startup.cancel()

        assertNull(startup.pending)
        assertFalse(startup.finish(request))
    }
}
