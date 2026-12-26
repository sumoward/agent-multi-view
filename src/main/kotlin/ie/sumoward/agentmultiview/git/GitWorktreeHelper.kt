package ie.sumoward.agentmultiview.git

import ie.sumoward.agentmultiview.config.AgentMultiViewConfig
import ie.sumoward.agentmultiview.config.WorktreeConfig
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Zero-dependency Git helper for per-quadrant branch badges, isolated worktree
 * creation, and instant IDE diff glances with non-blocking stream draining and
 * strict path/branch sanitization.
 */
object GitWorktreeHelper {

    fun currentBranch(dir: Path): String? {
        if (!Files.isDirectory(dir)) return null
        val res = runGit(dir, timeoutSeconds = 3, "rev-parse", "--abbrev-ref", "HEAD") ?: return null
        return if (res.exitCode == 0) res.stdout.trim().takeIf { it.isNotEmpty() } else null
    }

    fun diffSummary(dir: Path): String {
        if (!Files.isDirectory(dir)) return ""
        val res = runGit(dir, timeoutSeconds = 3, "status", "--short") ?: return ""
        return if (res.exitCode == 0) res.stdout.trim() else ""
    }

    fun unifiedDiff(dir: Path): String {
        if (!Files.isDirectory(dir)) return ""
        val trackedRes = runGit(dir, timeoutSeconds = 5, "diff", "HEAD")
            ?.takeIf { it.exitCode == 0 }
            ?: runGit(dir, timeoutSeconds = 5, "diff")
        val tracked = trackedRes?.takeIf { it.exitCode == 0 }?.stdout.orEmpty()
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

    internal fun diffGlanceExtension(diff: String): String {
        val hasPatch = diff.lineSequence().windowed(size = 3, partialWindows = true) { lines ->
            lines[0].startsWith("diff --git ") ||
                (lines.size == 3 && lines[0].startsWith("--- ") &&
                    lines[1].startsWith("+++ ") && lines[2].startsWith("@@ "))
        }.any { it }
        return if (hasPatch) "diff" else "txt"
    }

    fun createIsolatedWorktree(
        repoDir: Path,
        paneId: Int,
        label: String,
        config: WorktreeConfig
    ): Result<Pair<Path, String>> {
        if (!Files.isDirectory(repoDir)) {
            return Result.failure(IllegalArgumentException("Repository directory does not exist: $repoDir"))
        }
        val normalizedRepo = repoDir.toAbsolutePath().normalize()
        val repoName = slugify(normalizedRepo.fileName?.toString().orEmpty()).ifBlank { "repo" }
        val slug = slugify(label).ifBlank { "idea-$paneId" }
        val prefix = AgentMultiViewConfig.sanitizeBranchPrefix(config.branchPrefix)
        val branch = "$prefix/q$paneId-$slug"
        if (!isValidBranchName(branch)) {
            return Result.failure(IllegalArgumentException("Invalid branch name: $branch"))
        }

        val dirName = AgentMultiViewConfig.sanitizeSiblingPattern(config.siblingDirPattern)
            .replace("{repo}", repoName)
            .replace("{id}", paneId.toString())
            .replace("{slug}", slug)
            .replace(Regex("[^A-Za-z0-9._-]+"), "-")
            .trim('-', '.')
        if (dirName.isBlank() || dirName == "." || dirName == "..") {
            return Result.failure(IllegalArgumentException("Invalid worktree directory pattern"))
        }

        val parent = normalizedRepo.parent
            ?: return Result.failure(IllegalStateException("No parent directory for $normalizedRepo"))
        val targetPath = parent.resolve(dirName).normalize()
        // Defence in depth: target must be a direct sibling, never traversal.
        if (targetPath.parent != parent || targetPath == normalizedRepo) {
            return Result.failure(IllegalArgumentException("Worktree path escapes sibling directory: $targetPath"))
        }

        if (Files.exists(targetPath, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isDirectory(targetPath, LinkOption.NOFOLLOW_LINKS) &&
                isRegisteredWorktree(normalizedRepo, targetPath, branch)
            ) {
                return Result.success(targetPath to branch)
            }
            return Result.failure(IllegalStateException("Path exists but is not a registered worktree for $branch: $targetPath"))
        }

        // Reuse existing branch if a previous worktree directory was removed
        val branchExists = runGit(normalizedRepo, 3, "show-ref", "--verify", "--quiet", "refs/heads/$branch")
            ?.exitCode == 0

        val addRes = if (branchExists) {
            runGit(normalizedRepo, 15, "worktree", "add", "--", targetPath.toString(), branch)
        } else {
            runGit(normalizedRepo, 15, "worktree", "add", "-b", branch, "--", targetPath.toString())
        } ?: return Result.failure(IllegalStateException("Timed out running git worktree add"))

        return if (addRes.exitCode == 0) {
            Result.success(targetPath to branch)
        } else {
            val detail = (addRes.stderr.ifBlank { addRes.stdout }).trim().ifBlank { "git worktree add failed" }
            Result.failure(IllegalStateException(detail))
        }
    }

    private fun isRegisteredWorktree(repo: Path, target: Path, branch: String): Boolean {
        val listing = runGit(repo, 3, "worktree", "list", "--porcelain")
            ?.takeIf { it.exitCode == 0 }?.stdout ?: return false
        val targetRealPath = runCatching { target.toRealPath() }.getOrNull() ?: return false
        var matchesPath = false
        for (line in listing.lineSequence()) {
            when {
                line.isEmpty() -> matchesPath = false
                line.startsWith("worktree ") -> {
                    val path = line.removePrefix("worktree ")
                    matchesPath = runCatching { Path.of(path).toRealPath() == targetRealPath }.getOrDefault(false)
                }
                matchesPath && line == "branch refs/heads/$branch" -> return true
            }
        }
        return false
    }

    internal fun isValidBranchName(branch: String): Boolean =
        branch.isNotBlank() && !branch.startsWith("-") && !branch.startsWith("/") &&
            !branch.endsWith("/") && !branch.endsWith(".lock") && ".." !in branch &&
            "//" !in branch && branch.none { it.code < 32 || it in " ~^:?*[\\" }

    internal fun slugify(raw: String): String =
        raw.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(28)

    private data class GitResult(val exitCode: Int, val stdout: String, val stderr: String)

    private fun runGit(dir: Path, timeoutSeconds: Long, vararg args: String): GitResult? {
        var proc: Process? = null
        return try {
            val cmd = listOf("git", "-C", dir.toString()) + args
            val started = ProcessBuilder(cmd).start()
            proc = started
            started.outputStream.close()

            val outFuture = CompletableFuture.supplyAsync {
                runCatching { started.inputStream.readBytes().toString(StandardCharsets.UTF_8) }.getOrDefault("")
            }
            val errFuture = CompletableFuture.supplyAsync {
                runCatching { started.errorStream.readBytes().toString(StandardCharsets.UTF_8) }.getOrDefault("")
            }

            val ok = started.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!ok) {
                started.destroyForcibly()
                return null
            }
            val stdout = runCatching { outFuture.get(1, TimeUnit.SECONDS) }.getOrDefault("")
            val stderr = runCatching { errFuture.get(1, TimeUnit.SECONDS) }.getOrDefault("")
            GitResult(started.exitValue(), stdout, stderr)
        } catch (_: Throwable) {
            proc?.destroyForcibly()
            null
        }
    }
}
