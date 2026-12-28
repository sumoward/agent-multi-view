package ie.sumoward.agentmultiview.util

import ie.sumoward.agentmultiview.config.AttentionConfig

/**
 * Evaluates recent visible terminal lines to detect active approval/permission prompts
 * without false-triggering on historical prompts that have already scrolled upward.
 */
object TerminalPromptScanner {

    sealed interface ScanOutcome {
        data class NeedsApproval(val promptLine: String) : ScanOutcome
        data object Clear : ScanOutcome
        data object Unchanged : ScanOutcome
    }

    /** Whether a quick reply still answers the prompt the user was shown. */
    sealed interface ReplyCheck {
        data object Send : ReplyCheck
        data class PromptChanged(val promptLine: String) : ReplyCheck
        data object PromptGone : ReplyCheck
    }

    /**
     * Inspects the visible bottom lines of a terminal screen buffer:
     * 1. Strips ANSI CSI, OSC, and BEL sequences.
     * 2. Matches only the active bottom non-blank line (plus the preceding line if the
     *    bottom line is a short cursor/prompt stub like `> `), avoiding stale matches 3–4 rows up.
     * 3. Returns [ScanOutcome.Clear] when output moves past an active prompt so typing `y`
     *    directly inside the terminal automatically clears the warning banner.
     */
    fun evaluate(
        rawLines: List<String>,
        attention: AttentionConfig,
        currentlyWaiting: Boolean
    ): ScanOutcome {
        if (!attention.enabled) {
            return if (currentlyWaiting) ScanOutcome.Clear else ScanOutcome.Unchanged
        }

        val cleaned = cleanLines(rawLines)
        if (cleaned.isEmpty()) {
            return ScanOutcome.Unchanged
        }

        activePrompt(cleaned, attention)?.let { return ScanOutcome.NeedsApproval(it.take(PROMPT_LENGTH)) }

        return if (currentlyWaiting) ScanOutcome.Clear else ScanOutcome.Unchanged
    }

    /**
     * Re-reads the screen at the moment of a quick reply. The approval bar can lag the terminal by a
     * scan interval, or show text from a status file, so a reply is sent only if the prompt on screen
     * is still the one in the bar.
     *
     * [scannedTail] is the screen text behind the shown prompt, or null when the prompt came from a
     * status file. Comparing it catches a new request that reuses the same prompt wording.
     */
    fun checkReply(
        rawLines: List<String>,
        attention: AttentionConfig,
        shownPrompt: String,
        scannedTail: String?,
        fromStatusFile: Boolean
    ): ReplyCheck {
        val cleaned = cleanLines(rawLines)
        val active = activePrompt(cleaned, attention)
        val shown = collapseSpaces(shownPrompt)

        if (fromStatusFile) {
            val matches = shown.isNotEmpty() &&
                if (active != null) shown in collapseSpaces(active) else cleaned.any { shown in collapseSpaces(it) }
            if (matches) return ReplyCheck.Send
        } else if (active != null && active.take(PROMPT_LENGTH) == shownPrompt &&
            rawLines.joinToString("\n") == scannedTail
        ) {
            return ReplyCheck.Send
        }
        return if (active != null) ReplyCheck.PromptChanged(active.take(PROMPT_LENGTH)) else ReplyCheck.PromptGone
    }

    private const val PROMPT_LENGTH = 96

    private fun cleanLines(rawLines: List<String>): List<String> = rawLines
        .map { AttentionConfig.stripTerminalControlSequences(it).trim() }
        .filter { it.isNotEmpty() }

    private fun activePrompt(cleaned: List<String>, attention: AttentionConfig): String? {
        val lastLine = cleaned.lastOrNull() ?: return null
        if (attention.matchesApprovalPrompt(lastLine)) return lastLine
        if (cleaned.size >= 2 && lastLine.length <= 12) {
            val prevLine = cleaned[cleaned.size - 2]
            if (attention.matchesApprovalPrompt(prevLine)) return "$prevLine $lastLine".trim()
        }
        return null
    }

    private fun collapseSpaces(text: String): String = text.trim().replace(Regex("\\s+"), " ")
}
