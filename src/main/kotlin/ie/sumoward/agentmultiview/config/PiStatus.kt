package ie.sumoward.agentmultiview.config

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException

/**
 * Pi Swarm / Pi Agent status-file contract (see docs/PI-SWARM-BRIDGE.md).
 * Agents write JSON atomically (tmp + rename); the plugin polls it and
 * prefers it over regex-scraping terminal output.
 *
 * {"state":"waiting_approval","prompt":"Run tests? [y/N]",
 *  "updatedAt":"2026-12-24T23:00:00Z","costUsd":0.0,"tokens":1234,"label":"worker-1"}
 */
data class PiStatus(
    val state: String = STATE_RUNNING,
    val prompt: String? = null,
    val updatedAt: String? = null,
    val costUsd: Double? = null,
    val tokens: Long? = null,
    val label: String? = null
) {
    val isWaiting: Boolean get() = state == STATE_WAITING
    val isFinished: Boolean get() = state == STATE_DONE || state == STATE_FAILED

    fun footerSuffix(): String {
        val parts = mutableListOf<String>()
        if (state.isNotBlank()) parts += state
        costUsd?.let { parts += "$" + "%.4f".format(it) }
        tokens?.let { parts += "${it}tok" }
        return parts.joinToString(" · ")
    }

    companion object {
        const val STATE_RUNNING = "running"
        const val STATE_WAITING = "waiting_approval"
        const val STATE_DONE = "done"
        const val STATE_FAILED = "failed"
        private val VALID = setOf(STATE_RUNNING, STATE_WAITING, STATE_DONE, STATE_FAILED)
        private val GSON = Gson()

        fun defaultStatusFile(paneId: Int): String = ".idea/agent-multi-view-status-q$paneId.json"

        fun parse(raw: String): PiStatus? {
            if (raw.isBlank() || raw.length > 8192) return null
            return try {
                val parsed = GSON.fromJson(raw, PiStatus::class.java) ?: return null
                parsed.copy(
                    state = parsed.state?.lowercase()?.takeIf { it in VALID } ?: STATE_RUNNING,
                    prompt = parsed.prompt?.filter { it.code >= 32 }?.take(160),
                    label = parsed.label?.filter { it.code >= 32 }?.take(64),
                    costUsd = parsed.costUsd?.takeIf { it.isFinite() && it >= 0 },
                    tokens = parsed.tokens?.takeIf { it >= 0 }
                )
            } catch (_: JsonSyntaxException) {
                null
            }
        }
    }
}
