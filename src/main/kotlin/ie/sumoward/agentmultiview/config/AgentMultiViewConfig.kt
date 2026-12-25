package ie.sumoward.agentmultiview.config

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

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
    val twoPaneSplit: String = SPLIT_AUTO,
    val rowRatio: Double = 0.5,
    val topColRatio: Double = 0.5,
    val botColRatio: Double = 0.5,
    val syncCrosshair: Boolean = true
) {
    companion object {
        const val MODE_ADAPTIVE = "adaptive"
        const val MODE_FIXED = "fixed"

        const val SPLIT_AUTO = "auto"
        const val SPLIT_HORIZONTAL = "horizontal"
        const val SPLIT_VERTICAL = "vertical"
        val VALID_SPLITS = setOf(SPLIT_AUTO, SPLIT_HORIZONTAL, SPLIT_VERTICAL)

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
    fun compiledPatterns(): List<Regex> = PATTERN_CACHE.getOrPut(approvePatterns) {
        approvePatterns.filter { isSafePattern(it) }.mapNotNull { raw ->
            runCatching { Regex(raw, RegexOption.IGNORE_CASE) }.getOrNull()
        }
    }

    fun matchesApprovalPrompt(rawLine: String): Boolean {
        if (!enabled || rawLine.isBlank()) return false
        val clean = stripTerminalControlSequences(rawLine).trim()
        if (clean.isEmpty()) return false
        return compiledPatterns().any { it.containsMatchIn(clean) }
    }

    companion object {
        private val CSI_ESCAPE = Regex("\u001B\\[[;\\d]*[ -/]*[@-~]")
        private val OSC_ESCAPE = Regex("\u001B\\][^\u0007\u001B]*(?:\u0007|\u001B\\\\)")
        private val PATTERN_CACHE = ConcurrentHashMap<List<String>, List<Regex>>()
        const val MAX_PATTERNS = 20
        const val MAX_PATTERN_LENGTH = 120

        fun stripTerminalControlSequences(raw: String): String =
            OSC_ESCAPE.replace(CSI_ESCAPE.replace(raw, ""), "").replace("\u0007", "")

        /** Reject patterns prone to catastrophic backtracking / ReDoS. */
        fun isSafePattern(raw: String): Boolean {
            if (raw.isBlank() || raw.length > MAX_PATTERN_LENGTH) return false
            if (raw.any { it.code < 32 }) return false
            val dangerous = listOf(
                Regex("""\([^)]*[+*][^)]*\)\s*[+*]"""), // nested quantifier (a+)+
                Regex("""\(\.\*\)\s*[+*]"""), Regex("""\(\.\+\)\s*[+*]"""),
                Regex("""\\[1-9]"""), // backreference
                Regex("""\(\?<?[=!]""") // lookaround
            )
            return dangerous.none { it.containsMatchIn(raw) }
        }

        fun defaultApprovePatterns(): List<String> = listOf(
            "\\[y/N\\]",
            "\\[Y/n\\]",
            "\\(y/n\\)",
            "Allow\\?\\s*(\\(|$)",
            "Do you want to proceed[^?]*\\?",
            "Proceed\\?\\s*\\[y/N\\]",
            "Approve\\?\\s*\\[y/N\\]"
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
    fun commandLine(windows: Boolean = isWindowsOs()): String {
        val parts = buildList {
            if (command.isNotBlank()) add(shellQuote(command.trim(), windows))
            addAll(args.filter { it.isNotBlank() }.map { shellQuote(it, windows) })
        }
        return parts.joinToString(" ")
    }

    companion object {
        private val SAFE = Regex("^[A-Za-z0-9_@%+=:,./-]+$")

        fun isWindowsOs(osName: String = System.getProperty("os.name").orEmpty()): Boolean =
            osName.lowercase().contains("win")

        fun shellQuote(raw: String, windows: Boolean = false): String {
            if (raw.isNotEmpty() && !raw.startsWith("-") && SAFE.matches(raw)) return raw
            return if (windows) "'" + raw.replace("'", "''") + "'"
            else "'" + raw.replace("'", "'\\''") + "'"
        }

        fun safeCdCommand(targetDir: String, windows: Boolean = isWindowsOs()): String? {
            if (targetDir.isBlank() || targetDir.any { it.code < 32 }) return null
            return if (windows) {
                "Set-Location -LiteralPath " + "'" + targetDir.replace("'", "''") + "'"
            } else {
                "cd -- " + "'" + targetDir.replace("'", "'\\''") + "'"
            }
        }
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

        fun isBuiltInUnmodified(key: String, spec: ProviderSpec): Boolean {
            val builtin = defaultProviders()[key] ?: return false
            return builtin.command == spec.command.trim() && builtin.args == spec.args.filter { it.isNotBlank() }
        }
    }
}

data class PaneConfig(
    val id: Int = 1,
    val label: String = "idea-1",
    val provider: String = DefaultsConfig.PROVIDER_COPILOT,
    val cwd: String = ".",
    val fontDelta: Int = 0,
    val autoStart: Boolean = false,
    val statusFile: String? = null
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
            val key = k.trim().lowercase()
            if (key.matches(PROVIDER_KEY_REGEX) && v.command.isNotBlank() &&
                v.command.none { it.code < 32 } && v.args.size <= 32 && v.args.all { it.length <= 512 && it.none { c -> c.code < 32 } }
            ) {
                baseProviders[key] = ProviderSpec(
                    label = v.label.cleanLabel().ifBlank { key },
                    command = v.command.trim().take(256),
                    args = v.args.map { it.take(512) }
                )
            }
        }
        val normalizedDefaultKey = defaults.provider.trim().lowercase()
        val defaultProvider = if (baseProviders.containsKey(normalizedDefaultKey)) {
            normalizedDefaultKey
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
        val twoPaneSplit = if (layout.twoPaneSplit in LayoutConfig.VALID_SPLITS) {
            layout.twoPaneSplit
        } else {
            LayoutConfig.SPLIT_AUTO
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

        val cleanPatterns = attention.approvePatterns.filter { AttentionConfig.isSafePattern(it) }
            .distinct().take(AttentionConfig.MAX_PATTERNS)
            .ifEmpty { AttentionConfig.defaultApprovePatterns() }
        val normalizedAttention = AttentionConfig(
            enabled = attention.enabled,
            bellTriggersAttention = attention.bellTriggersAttention,
            approvePatterns = cleanPatterns
        )

        val normalizedWorktree = WorktreeConfig(
            branchPrefix = sanitizeBranchPrefix(worktree.branchPrefix),
            siblingDirPattern = sanitizeSiblingPattern(worktree.siblingDirPattern)
        )

        val byId = panes.associateBy { it.id }
        val normalizedPanes = (1..4).map { id ->
            val existing = byId[id]
            val providerKey = existing?.provider?.trim()?.lowercase()
            val provider = providerKey?.takeIf { baseProviders.containsKey(it) } ?: defaultProvider
            PaneConfig(
                id = id,
                label = existing?.label?.cleanLabel()?.takeIf { it.isNotBlank() } ?: "idea-$id",
                provider = provider,
                cwd = existing?.cwd?.takeIf { it.isNotBlank() && it.none { c -> c.code < 32 } }?.take(1024) ?: ".",
                fontDelta = (existing?.fontDelta ?: 0).coerceIn(-6, 10),
                autoStart = existing?.autoStart ?: false,
                statusFile = existing?.statusFile?.takeIf { it.isNotBlank() && it.none { c -> c.code < 32 } }?.take(1024)
            )
        }

        return copy(
            schema = schema.ifBlank { "./agent-multi-view.schema.json" },
            version = 1,
            window = WindowConfig(mode = windowMode, anchor = windowAnchor, zoomedPane = zoomed),
            layout = LayoutConfig(
                activeCount = activeCount,
                mode = layoutMode,
                twoPaneSplit = twoPaneSplit,
                rowRatio = roundRatio(rowRatio),
                topColRatio = roundRatio(topColRatio),
                botColRatio = roundRatio(botColRatio),
                syncCrosshair = layout.syncCrosshair
            ),
            font = FontConfig(
                family = font.family?.cleanLabel()?.takeIf { it.isNotBlank() },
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

    /**
     * Fingerprint of everything repo-supplied config could execute automatically OR via custom/overridden providers.
     *
     * Includes:
     * 1. All `autoStart == true` panes (command, args, cwd).
     * 2. Any custom or modified provider definition whose command/args differ from built-in defaults,
     *    so a repo cannot override `"copilot"` to `sh -c ...` with `autoStart: false` and bypass [TrustGate] on manual click.
     */
    fun executionFingerprint(): String {
        val customProviders = defaults.providers.entries
            .filter { (key, spec) -> !DefaultsConfig.isBuiltInUnmodified(key, spec) }
            .sortedBy { it.key }

        val autoPanes = panes.filter { it.autoStart }.sortedBy { it.id }
        if (autoPanes.isEmpty() && customProviders.isEmpty()) return ""

        val material = buildString {
            autoPanes.forEach { pane ->
                val spec = providerFor(pane.id)
                append("AUTO|").append(pane.id).append('|').append(pane.provider).append('|')
                    .append(spec.command).append('|').append(spec.args.joinToString("\u0000"))
                    .append('|').append(pane.cwd).append('\n')
            }
            customProviders.forEach { (key, spec) ->
                append("PROV|").append(key).append('|')
                    .append(spec.command).append('|').append(spec.args.joinToString("\u0000")).append('\n')
            }
        }
        return MessageDigest.getInstance("SHA-256").digest(material.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    fun paneRequiresTrust(paneId: Int): Boolean {
        val pane = panes.firstOrNull { it.id == paneId } ?: return false
        val spec = providerFor(paneId)
        return pane.autoStart || !DefaultsConfig.isBuiltInUnmodified(pane.provider, spec)
    }

    fun trustSummaryLines(): List<String> = buildList {
        panes.filter { it.autoStart }.sortedBy { it.id }.forEach {
            add("Auto-start Q${it.id} (${it.label}): ${providerFor(it.id).commandLine()}  [cwd=${it.cwd}]")
        }
        defaults.providers.entries
            .filter { (key, spec) -> !DefaultsConfig.isBuiltInUnmodified(key, spec) }
            .sortedBy { it.key }
            .forEach { (key, spec) ->
                add("Custom provider '$key' (${spec.label}): ${spec.commandLine()}")
            }
    }

    fun autoStartCommands(): List<String> = trustSummaryLines()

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
        private val PROVIDER_KEY_REGEX = Regex("[a-z0-9][a-z0-9_-]{0,31}")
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
         * Strict JSON syntax validation + field-level overlay onto [base].
         *
         * Why field-level overlay instead of raw `Gson.fromJson(AgentMultiViewConfig::class.java)`?
         * 1. Gson allocates data classes via `Unsafe`, setting omitted Kotlin `Int`/`Double`/`Boolean`
         *    properties to `0` / `0.0` / `false` instead of their Kotlin default values (which previously
         *    clobbered `activeCount` to 1, `topColRatio` to 0.15, and `attention.enabled` to `false`!).
         * 2. Returning [Result.failure] on empty or truncated mid-save files lets live file watchers
         *    keep the last valid in-memory configuration instead of resetting the IDE to defaults.
         */
        fun tryParseJson(raw: String, base: AgentMultiViewConfig = default()): Result<AgentMultiViewConfig> {
            if (raw.isBlank()) {
                return Result.failure(IllegalArgumentException("Configuration JSON is blank"))
            }
            return try {
                val element = JsonParser.parseString(raw)
                if (!element.isJsonObject) {
                    return Result.failure(IllegalArgumentException("Root JSON value must be an object"))
                }
                val root = element.asJsonObject

                val window = root.obj("window")?.let { w ->
                    WindowConfig(
                        mode = w.str("mode") ?: base.window.mode,
                        anchor = w.str("anchor") ?: base.window.anchor,
                        zoomedPane = if (w.has("zoomedPane")) w.intOrNull("zoomedPane") else base.window.zoomedPane
                    )
                } ?: base.window

                val layout = root.obj("layout")?.let { l ->
                    LayoutConfig(
                        activeCount = l.intOrNull("activeCount") ?: base.layout.activeCount,
                        mode = l.str("mode") ?: base.layout.mode,
                        twoPaneSplit = l.str("twoPaneSplit") ?: base.layout.twoPaneSplit,
                        rowRatio = l.doubleOrNull("rowRatio") ?: base.layout.rowRatio,
                        topColRatio = l.doubleOrNull("topColRatio") ?: base.layout.topColRatio,
                        botColRatio = l.doubleOrNull("botColRatio") ?: base.layout.botColRatio,
                        syncCrosshair = l.boolOrNull("syncCrosshair") ?: base.layout.syncCrosshair
                    )
                } ?: base.layout

                val font = root.obj("font")?.let { f ->
                    FontConfig(
                        family = if (f.has("family")) f.str("family") else base.font.family,
                        globalSize = f.intOrNull("globalSize") ?: base.font.globalSize,
                        minSize = f.intOrNull("minSize") ?: base.font.minSize,
                        maxSize = f.intOrNull("maxSize") ?: base.font.maxSize
                    )
                } ?: base.font

                val attention = root.obj("attention")?.let { a ->
                    val patterns = a.arr("approvePatterns")?.mapNotNull { it.asStringOrNull() }
                        ?: base.attention.approvePatterns
                    AttentionConfig(
                        enabled = a.boolOrNull("enabled") ?: base.attention.enabled,
                        bellTriggersAttention = a.boolOrNull("bellTriggersAttention") ?: base.attention.bellTriggersAttention,
                        approvePatterns = patterns
                    )
                } ?: base.attention

                val worktree = root.obj("worktree")?.let { wt ->
                    WorktreeConfig(
                        branchPrefix = wt.str("branchPrefix") ?: base.worktree.branchPrefix,
                        siblingDirPattern = wt.str("siblingDirPattern") ?: base.worktree.siblingDirPattern
                    )
                } ?: base.worktree

                val defaults = root.obj("defaults")?.let { d ->
                    val mergedProviders = base.defaults.providers.toMutableMap()
                    d.obj("providers")?.entrySet()?.forEach { (k, vElem) ->
                        val vObj = vElem.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                        val existing = mergedProviders[k.trim().lowercase()]
                        val cmd = vObj.str("command") ?: existing?.command ?: ""
                        val lbl = vObj.str("label") ?: existing?.label ?: k
                        val args = vObj.arr("args")?.mapNotNull { it.asStringOrNull() } ?: existing?.args ?: emptyList()
                        mergedProviders[k] = ProviderSpec(label = lbl, command = cmd, args = args)
                    }
                    DefaultsConfig(
                        provider = d.str("provider") ?: base.defaults.provider,
                        providers = mergedProviders
                    )
                } ?: base.defaults

                val basePanesById = base.panes.associateBy { it.id }
                val panes = root.arr("panes")?.mapNotNull { pElem ->
                    val pObj = pElem.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                    val id = pObj.intOrNull("id") ?: return@mapNotNull null
                    val prev = basePanesById[id]
                    PaneConfig(
                        id = id,
                        label = pObj.str("label") ?: prev?.label ?: "idea-$id",
                        provider = pObj.str("provider") ?: defaults.provider,
                        cwd = pObj.str("cwd") ?: prev?.cwd ?: ".",
                        fontDelta = pObj.intOrNull("fontDelta") ?: prev?.fontDelta ?: 0,
                        autoStart = pObj.boolOrNull("autoStart") ?: prev?.autoStart ?: false,
                        statusFile = if (pObj.has("statusFile")) pObj.str("statusFile") else prev?.statusFile
                    )
                } ?: base.panes

                val assembled = AgentMultiViewConfig(
                    schema = root.str("\$schema") ?: base.schema,
                    version = root.intOrNull("version") ?: 1,
                    window = window,
                    layout = layout,
                    font = font,
                    attention = attention,
                    worktree = worktree,
                    defaults = defaults,
                    panes = panes
                ).normalized()

                Result.success(assembled)
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

        /**
         * Parses JSON tolerantly so partial edits by humans or AI agents
         * fall back cleanly to defaults.
         */
        fun fromJson(raw: String): AgentMultiViewConfig =
            tryParseJson(raw).getOrElse { default() }

        internal fun sanitizeBranchPrefix(raw: String): String {
            if (raw.trim().startsWith("-")) return "agent"
            val cleaned = raw.lowercase().split('/').map { seg ->
                seg.replace(Regex("[^a-z0-9._-]+"), "-").trim('-', '.', '_')
            }.filter { it.isNotBlank() && it != ".." }.joinToString("/").take(48).trim('/')
            return cleaned.ifBlank { "agent" }
        }

        internal fun sanitizeSiblingPattern(raw: String): String {
            var cleaned = raw.trim().replace("\\", "-").replace("/", "-")
            cleaned = cleaned.replace(Regex("""\.\.+"""), "-").trim('-', '.', ' ')
            if (cleaned.isBlank() || cleaned.startsWith("-")) cleaned = "{repo}-q{id}-{slug}"
            return cleaned.take(96)
        }

        private fun roundRatio(value: Double): Double =
            Math.round(value * 1000.0) / 1000.0
    }
}

internal fun String.cleanLabel(): String = filter { it.code >= 32 }.trim().take(64)

private fun JsonObject.obj(name: String): JsonObject? =
    get(name)?.takeIf { it.isJsonObject }?.asJsonObject

private fun JsonObject.arr(name: String) =
    get(name)?.takeIf { it.isJsonArray }?.asJsonArray

private fun JsonObject.str(name: String): String? =
    get(name)?.asStringOrNull()

private fun JsonObject.intOrNull(name: String): Int? =
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.let {
        runCatching { it.asInt }.getOrNull()
    }

private fun JsonObject.doubleOrNull(name: String): Double? =
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.let {
        runCatching { it.asDouble }.getOrNull()?.takeIf { d -> d.isFinite() }
    }

private fun JsonObject.boolOrNull(name: String): Boolean? =
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.let {
        runCatching { it.asBoolean }.getOrNull()
    }

private fun JsonElement.asStringOrNull(): String? =
    takeIf { isJsonPrimitive && asJsonPrimitive.isString }?.asString
