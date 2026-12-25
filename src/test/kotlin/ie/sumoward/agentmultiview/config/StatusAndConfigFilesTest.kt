package ie.sumoward.agentmultiview.config

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StatusAndConfigFilesTest {
    private val now = Instant.parse("2026-12-25T12:00:00Z")

    @Test
    fun `Pi status freshness requires a valid timestamp no older than ten minutes`() {
        assertTrue(PiStatus(updatedAt = now.toString()).isFresh(now))
        assertTrue(PiStatus(updatedAt = now.minusSeconds(600).toString()).isFresh(now))
        assertFalse(PiStatus(updatedAt = now.minusSeconds(601).toString()).isFresh(now))
        assertFalse(PiStatus(updatedAt = now.plusSeconds(1).toString()).isFresh(now))
        assertFalse(PiStatus(updatedAt = "yesterday").isFresh(now))
        assertFalse(PiStatus().isFresh(now))
    }

    @Test
    fun `Pi status follows only paths within the real allowed root`() = withSandbox { sandbox ->
        val project = Files.createDirectory(sandbox.resolve("project"))
        val inside = Files.writeString(project.resolve("inside.json"), waitingJson)
        val outside = Files.writeString(sandbox.resolve("outside.json"), waitingJson)
        Files.createSymbolicLink(project.resolve("inside-link.json"), inside)
        Files.createSymbolicLink(project.resolve("outside-link.json"), outside)
        Files.createSymbolicLink(project.resolve("outside-dir"), sandbox)

        assertTrue(assertNotNull(PiStatus.readFresh(project.toString(), "inside-link.json", 1, now = now)).isWaiting)
        assertNull(PiStatus.readFresh(project.toString(), "outside-link.json", 1, now = now))
        assertNull(PiStatus.readFresh(project.toString(), "outside-dir/outside.json", 1, now = now))
        assertNull(PiStatus.readFresh(project.toString(), "missing.json", 1, now = now))
    }

    @Test
    fun `Pi status read bounds bytes and ignores stale or malformed content`() = withSandbox { project ->
        val file = project.resolve("status.json")
        fun read(now: Instant = this.now) = PiStatus.readFresh(project.toString(), file.toString(), 1, now = now)

        Files.writeString(file, waitingJson.padEnd(8192))
        assertNotNull(read())
        assertNull(read(now.plusSeconds(601)))
        Files.writeString(file, waitingJson.padEnd(8193))
        assertNull(read())
        Files.writeString(file, waitingJson.dropLast(1) + ",\"label\":\"${"é".repeat(4096)}\"}")
        assertNull(read())
        Files.writeString(file, "{")
        assertNull(read())
    }

    @Test
    fun `atomic writes replace target without touching a preexisting temp sibling`() = withSandbox { dir ->
        val target = Files.writeString(dir.resolve("config.json"), "old")
        val tempSibling = Files.writeString(dir.resolve("config.json.tmp"), "do not change")
        writeAtomically(target, "new".toByteArray())
        assertEquals("new", Files.readString(target))
        assertEquals("do not change", Files.readString(tempSibling))

        val directory = Files.createDirectory(dir.resolve("not-a-file"))
        Files.writeString(directory.resolve("entry"), "keep")
        assertFailsWith<IOException> { writeAtomically(directory, byteArrayOf(1)) }
        val children = Files.list(dir).use { it.toList().toSet() }
        assertEquals(setOf(target, tempSibling, directory), children)
    }

    @Test
    fun `external edit wins even before its watcher notification and a prior write can be restored`() = withSandbox { dir ->
        val path = dir.resolve("config.json")
        val file = AgentMultiViewConfigFile()
        val original = AgentMultiViewConfig.default()
        val pending = original.copy(layout = original.layout.copy(activeCount = 3))
        val external = original.copy(layout = original.layout.copy(activeCount = 2))

        assertNull(file.reload(path))
        assertTrue(file.writeIfUnchanged(path, original))
        assertNull(file.reload(path))
        Files.writeString(path, external.toJson())
        assertFalse(file.writeIfUnchanged(path, pending))
        assertEquals(external.toJson(), Files.readString(path))
        assertEquals(external, file.reload(path)?.getOrThrow())

        Files.writeString(path, original.toJson())
        assertEquals(original, file.reload(path)?.getOrThrow())
        Files.writeString(path, "{")
        assertTrue(file.reload(path)?.isFailure == true)
        assertFalse(file.writeIfUnchanged(path, pending))
    }

    @Test
    fun `saving recreates a deleted config with or without a watcher reload`() = withSandbox { sandbox ->
        val path = sandbox.resolve("agent-multi-view.json")
        val file = AgentMultiViewConfigFile()
        val original = AgentMultiViewConfig.default()
        val updated = original.copy(layout = original.layout.copy(activeCount = 2))

        assertTrue(file.writeIfUnchanged(path, original))
        Files.delete(path)
        assertNull(file.reload(path))
        assertTrue(file.writeIfUnchanged(path, updated))
        assertEquals(updated.toJson(), Files.readString(path))

        Files.delete(path)
        assertTrue(file.writeIfUnchanged(path, original))
        assertEquals(original.toJson(), Files.readString(path))
    }

    private val waitingJson = """{"state":"waiting_approval","updatedAt":"$now"}"""

    private inline fun withSandbox(block: (Path) -> Unit) {
        val sandbox = Files.createTempDirectory("amv-config-test")
        try {
            block(sandbox)
        } finally {
            sandbox.toFile().deleteRecursively()
        }
    }
}
