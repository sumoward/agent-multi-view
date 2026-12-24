package ie.sumoward.agentmultiview.config

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.SerializedName

data class WindowConfig(
    val mode: String = MODE_DOCKED,
    val anchor: String = ANCHOR_BOTTOM,
    val zoomedPane: Int? = null
) {
    companion object {
        const val MODE_DOCKED = "docked"
        const val MODE_FLOATING = "floating"
        const val MODE_WINDOWED = "windowed"

        const val ANCHOR_BOTTOM = "bottom"
        const val ANCHOR_RIGHT = "right"
        const val ANCHOR_LEFT = "left"
        const val ANCHOR_TOP = "top"

        val VALID_MODES = setOf(MODE_DOCKED, MODE_FLOATING, MODE_WINDOWED)
        val VALID_ANCHORS = setOf(ANCHOR_BOTTOM, ANCHOR_RIGHT, ANCHOR_LEFT, ANCHOR_TOP)
    }
}

data class LayoutConfig(
    val activeCount: Int = 4,
    val mode: String = MODE_ADAPTIVE,
    val rowRatio: Double = 0.5,
    val topColRatio: Double = 0.5,
    val botColRatio: Double = 0.5,
    val syncCrosshair: Boolean = true
) {
    companion object {
        const val MODE_ADAPTIVE = "adaptive"
        const val MODE_FIXED = "fixed"
        const val MIN_RATIO = 0.15
        const val MAX_RATIO = 0.85
    }
}

data class FontConfig(
    val family: String? = null,
    val globalSize: Int = 12,
    val minSize: Int = 8,
    val maxSize: Int = 24
)

data class AttentionConfig(
    val enabled: Boolean = true,
    val bellTriggersAttention: Boolean = true,
    val approvePatterns: List<String> = defaultApprovePatterns()
) {
    fun compiledPatterns(): List<Regex> = approvePatterns.mapNotNull { raw ->
        if (raw.isBlank()) null
        else runCatching { Regex(raw, RegexOption.IGNORE_CASE) }.getOrNull()
    }

    fun matchesApprovalPrompt(rawLine: String): Boolean {
        if (!enabled || rawLine.isBlank()) return false
        val clean = ANSI_ESCAPE.replace(rawLine, "").trim()
        if (clean.isEmpty()) return false
        return compiledPatterns().any { it.containsMatchIn(clean) }
    }

    companion object {
        private val ANSI_ESCAPE = Regex("\u001B\\[[;\\d]*[ -/]*[@-~]")

        fun defaultApprovePatterns(): List<String> = listOf(
            "\\[y/N\\]",
            "\\[Y/n\\]",
            "Allow\\?",
            "Approve\\b",
            "Continue\\?",
            "Do you want to proceed",
            "Proceed\\?",
            "Press Enter"
        )
    }
}

data class WorktreeConfig(
    val branchPrefix: String = "agent",
    val siblingDirPattern: String = "{repo}-q{id}-{slug}"
)

data class ProviderSpec(
    val label: String = "GitHub Copilot",
    val command: String = "copilot",
    val args: List<String> = emptyList()
) {
    fun commandLine(): String {
        val parts = buildList {
            if (command.isNotBlank()) add(command.trim())
            addAll(args.filter { it.isNotBlank() })
        }
        return parts.joinToString(" ")
    }
}

data class DefaultsConfig(
    val provider: String = PROVIDER_COPILOT,
    val providers: Map<String, ProviderSpec> = defaultProviders()
) {
    companion object {
        const val PROVIDER_COPILOT = "copilot"
        const val PROVIDER_CLAUDE = "claude"
        const val PROVIDER_PI = "pi"
        const val PROVIDER_HERDR = "herdr"

        fun defaultProviders(): Map<String, ProviderSpec> = linkedMapOf(
            PROVIDER_COPILOT to ProviderSpec(label = "GitHub Copilot", command = "copilot"),
            PROVIDER_CLAUDE to ProviderSpec(label = "Claude", command = "claude"),
            PROVIDER_PI to ProviderSpec(label = "Pi Agent", command = "pi"),
            PROVIDER_HERDR to ProviderSpec(label = "Pi Swarm / Herdr", command = "herdr")
        )
    }
}

data class PaneConfig(
    val id: Int = 1,
    val label: String = "idea-1",
    val provider: String = DefaultsConfig.PROVIDER_COPILOT,
    val cwd: String = ".",
    val fontDelta: Int = 0,
    val autoStart: Boolean = false
)

data class AgentMultiViewConfig(
    @SerializedName("\$schema")
    val schema: String = "./agent-multi-view.schema.json",
    val version: Int = 1,
    val window: WindowConfig = WindowConfig(),
    val layout: LayoutConfig = LayoutConfig(),
    val font: FontConfig = FontConfig(),
    val attention: AttentionConfig = AttentionConfig(),
    val worktree: WorktreeConfig = WorktreeConfig(),
    val defaults: DefaultsConfig = DefaultsConfig(),
    val panes: List<PaneConfig> = defaultPanes()
) {
    fun normalized(): AgentMultiViewConfig {
        val baseProviders = DefaultsConfig.defaultProviders().toMutableMap()
        defaults.providers.forEach { (k, v) ->
            if (k.isNotBlank() && v.command.isNotBlank()) {
                baseProviders[k] = v
            }
        }
        val defaultProvider = if (baseProviders.containsKey(defaults.provider)) {
            defaults.provider
        } else {
            DefaultsConfig.PROVIDER_COPILOT
        }

        val minFont = font.minSize.coerceIn(6, 14)
        val maxFont = font.maxSize.coerceIn(16, 36).coerceAtLeast(minFont + 2)
        val globalFont = font.globalSize.coerceIn(minFont, maxFont)

        val activeCount = layout.activeCount.coerceIn(1, 4)
        val layoutMode = if (layout.mode == LayoutConfig.MODE_FIXED) {
            LayoutConfig.MODE_FIXED
        } else {
            LayoutConfig.MODE_ADAPTIVE
        }
        val rowRatio = layout.rowRatio.coerceIn(LayoutConfig.MIN_RATIO, LayoutConfig.MAX_RATIO)
        val topColRatio = layout.topColRatio.coerceIn(LayoutConfig.MIN_RATIO, LayoutConfig.MAX_RATIO)
        val botColRatio = if (layout.syncCrosshair) {
            topColRatio
        } else {
            layout.botColRatio.coerceIn(LayoutConfig.MIN_RATIO, LayoutConfig.MAX_RATIO)
        }

        val windowMode = if (window.mode in WindowConfig.VALID_MODES) window.mode else WindowConfig.MODE_DOCKED
        val windowAnchor = if (window.anchor in WindowConfig.VALID_ANCHORS) window.anchor else WindowConfig.ANCHOR_BOTTOM
        val zoomed = window.zoomedPane?.takeIf { it in 1..activeCount }

        val cleanPatterns = attention.approvePatterns.filter { it.isNotBlank() }
            .ifEmpty { AttentionConfig.defaultApprovePatterns() }
        val normalizedAttention = AttentionConfig(
            enabled = attention.enabled,
            bellTriggersAttention = attention.bellTriggersAttention,
            approvePatterns = cleanPatterns
        )

        val normalizedWorktree = WorktreeConfig(
            branchPrefix = worktree.branchPrefix.trim().ifBlank { "agent" },
            siblingDirPattern = worktree.siblingDirPattern.trim().ifBlank { "{repo}-q{id}-{slug}" }
        )

        val byId = panes.associateBy { it.id }
        val normalizedPanes = (1..4).map { id ->
            val existing = byId[id]
            val provider = existing?.provider?.takeIf { baseProviders.containsKey(it) } ?: defaultProvider
            PaneConfig(
                id = id,
                label = existing?.label?.takeIf { it.isNotBlank() } ?: "idea-$id",
                provider = provider,
                cwd = existing?.cwd?.takeIf { it.isNotBlank() } ?: ".",
                fontDelta = (existing?.fontDelta ?: 0).coerceIn(-6, 10),
                autoStart = existing?.autoStart ?: false
            )
        }

        return copy(
            schema = schema.ifBlank { "./agent-multi-view.schema.json" },
            version = 1,
            window = WindowConfig(mode = windowMode, anchor = windowAnchor, zoomedPane = zoomed),
            layout = LayoutConfig(
                activeCount = activeCount,
                mode = layoutMode,
                rowRatio = roundRatio(rowRatio),
                topColRatio = roundRatio(topColRatio),
                botColRatio = roundRatio(botColRatio),
                syncCrosshair = layout.syncCrosshair
            ),
            font = FontConfig(
                family = font.family?.takeIf { it.isNotBlank() },
                globalSize = globalFont,
                minSize = minFont,
                maxSize = maxFont
            ),
            attention = normalizedAttention,
            worktree = normalizedWorktree,
            defaults = DefaultsConfig(provider = defaultProvider, providers = baseProviders),
            panes = normalizedPanes
        )
    }

    fun effectiveFontSize(paneId: Int): Int {
        val pane = panes.find { it.id == paneId } ?: return font.globalSize
        return (font.globalSize + pane.fontDelta).coerceIn(font.minSize, font.maxSize)
    }

    fun providerFor(paneId: Int): ProviderSpec {
        val pane = panes.find { it.id == paneId }
        val key = pane?.provider ?: defaults.provider
        return defaults.providers[key]
            ?: defaults.providers[defaults.provider]
            ?: ProviderSpec()
    }

    fun withPane(paneId: Int, transform: (PaneConfig) -> PaneConfig): AgentMultiViewConfig {
        val updated = panes.map { if (it.id == paneId) transform(it) else it }
        return copy(panes = updated).normalized()
    }

    fun toJson(): String = GSON.toJson(this) + "\n"

    companion object {
        private val GSON: Gson = GsonBuilder()
            .setPrettyPrinting()
            .serializeNulls()
            .create()

        fun defaultPanes(): List<PaneConfig> = (1..4).map { id ->
            PaneConfig(
                id = id,
                label = "idea-$id",
                provider = DefaultsConfig.PROVIDER_COPILOT
            )
        }

        fun default(): AgentMultiViewConfig = AgentMultiViewConfig().normalized()

        /**
         * Parses JSON tolerantly so partial edits by humans or AI agents
         * (e.g. omitting optional blocks) fall back cleanly to defaults.
         */
        fun fromJson(raw: String): AgentMultiViewConfig {
            if (raw.isBlank()) return default()
            return try {
                val parsed = GSON.fromJson(raw, AgentMultiViewConfig::class.java)
                if (parsed == null) {
                    default()
                } else {
                    AgentMultiViewConfig(
                        schema = parsed.schema ?: "./agent-multi-view.schema.json",
                        version = if (parsed.version == 0) 1 else parsed.version,
                        window = parsed.window ?: WindowConfig(),
                        layout = parsed.layout ?: LayoutConfig(),
                        font = parsed.font ?: FontConfig(),
                        attention = parsed.attention ?: AttentionConfig(),
                        worktree = parsed.worktree ?: WorktreeConfig(),
                        defaults = parsed.defaults ?: DefaultsConfig(),
                        panes = parsed.panes ?: defaultPanes()
                    ).normalized()
                }
            } catch (_: JsonSyntaxException) {
                default()
            }
        }

        private fun roundRatio(value: Double): Double =
            Math.round(value * 1000.0) / 1000.0
    }
}
