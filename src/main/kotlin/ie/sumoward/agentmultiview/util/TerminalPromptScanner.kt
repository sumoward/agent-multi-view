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

        val cleaned = rawLines
            .map { AttentionConfig.stripTerminalControlSequences(it).trim() }
            .filter { it.isNotEmpty() }

        if (cleaned.isEmpty()) {
            return ScanOutcome.Unchanged
        }

        val lastLine = cleaned.last()
        if (attention.matchesApprovalPrompt(lastLine)) {
            return ScanOutcome.NeedsApproval(lastLine.take(96))
        }

        if (cleaned.size >= 2 && lastLine.length <= 12) {
            val prevLine = cleaned[cleaned.size - 2]
            if (attention.matchesApprovalPrompt(prevLine)) {
                return ScanOutcome.NeedsApproval("$prevLine $lastLine".trim().take(96))
            }
        }

        return if (currentlyWaiting) ScanOutcome.Clear else ScanOutcome.Unchanged
    }
}
