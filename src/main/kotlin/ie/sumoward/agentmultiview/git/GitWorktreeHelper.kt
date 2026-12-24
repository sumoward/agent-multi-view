package ie.sumoward.agentmultiview.git

import ie.sumoward.agentmultiview.config.WorktreeConfig
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * Lightweight, zero-dependency Git helper for per-quadrant branch badges,
 * isolated worktree creation, and instant IDE diff glances.
 */
object GitWorktreeHelper {

    fun currentBranch(dir: Path): String? {
        if (!Files.isDirectory(dir)) return null
        val out = runGit(dir, "rev-parse", "--abbrev-ref", "HEAD") ?: return null
        return out.trim().takeIf { it.isNotEmpty() }
    }

    fun diffSummary(dir: Path): String {
        if (!Files.isDirectory(dir)) return ""
        return runGit(dir, "status", "--short")?.trim().orEmpty()
    }

    fun unifiedDiff(dir: Path): String {
        if (!Files.isDirectory(dir)) return ""
        val tracked = runGit(dir, "diff", "HEAD") ?: runGit(dir, "diff").orEmpty()
        val status = diffSummary(dir)
        return buildString {
            if (status.isNotBlank()) {
                appendLine("# Working tree status ($dir)")
                status.lines().forEach { appendLine("#   $it") }
                appendLine()
            }
            if (tracked.isNotBlank()) {
                append(tracked)
            } else {
                appendLine("# No tracked changes yet.")
            }
        }
    }

    fun createIsolatedWorktree(
        repoDir: Path,
        paneId: Int,
        label: String,
        config: WorktreeConfig
    ): Result<Pair<Path, String>> {
        val repoName = repoDir.fileName?.toString()?.ifBlank { "repo" } ?: "repo"
        val slug = slugify(label).ifBlank { "idea-$paneId" }
        val branch = "${config.branchPrefix}/q$paneId-$slug"
        val dirName = config.siblingDirPattern
            .replace("{repo}", repoName)
            .replace("{id}", paneId.toString())
            .replace("{slug}", slug)
        val parent = repoDir.parent ?: return Result.failure(IllegalStateException("No parent directory for $repoDir"))
        val targetPath = parent.resolve(dirName).normalize()

        if (Files.exists(targetPath)) {
            return Result.success(targetPath to (currentBranch(targetPath) ?: branch))
        }

        val pb = ProcessBuilder("git", "-C", repoDir.toString(), "worktree", "add", "-b", branch, targetPath.toString())
            .redirectErrorStream(true)
        return try {
            val proc = pb.start()
            val output = proc.inputStream.bufferedReader().readText().trim()
            val finished = proc.waitFor(15, TimeUnit.SECONDS)
            if (finished && proc.exitValue() == 0) {
                Result.success(targetPath to branch)
            } else {
                Result.failure(IllegalStateException(output.ifBlank { "git worktree add failed" }))
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    internal fun slugify(raw: String): String =
        raw.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(28)

    private fun runGit(dir: Path, vararg args: String): String? {
        return try {
            val cmd = listOf("git", "-C", dir.toString()) + args
            val proc = ProcessBuilder(cmd).redirectErrorStream(false).start()
            val out = proc.inputStream.bufferedReader().readText()
            val ok = proc.waitFor(3, TimeUnit.SECONDS)
            if (ok && proc.exitValue() == 0) out else null
        } catch (_: Throwable) {
            null
        }
    }
}
