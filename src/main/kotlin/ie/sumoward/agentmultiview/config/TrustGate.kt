package ie.sumoward.agentmultiview.config

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import java.security.MessageDigest

/**
 * Repo-supplied `.idea/agent-multi-view.json` must never execute auto-start or
 * custom/overridden provider commands without explicit, per-project trust.
 *
 * Trust is stored in IDE application properties (outside the repository) and
 * bound to the SHA-256 [AgentMultiViewConfig.executionFingerprint]: changing
 * any auto-start command, custom provider command/args, or cwd invalidates
 * prior trust and re-prompts.
 */
object TrustGate {
    private const val KEY_PREFIX = "ie.sumoward.agentmultiview.trusted."

    private fun key(project: Project): String {
        val base = project.basePath ?: project.name
        val hash = MessageDigest.getInstance("SHA-256").digest(base.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return KEY_PREFIX + hash
    }

    fun isTrusted(project: Project, config: AgentMultiViewConfig): Boolean {
        val fingerprint = config.executionFingerprint()
        if (fingerprint.isEmpty()) return true
        return PropertiesComponent.getInstance().getValue(key(project)) == fingerprint
    }

    fun isPaneTrusted(project: Project, config: AgentMultiViewConfig, paneId: Int): Boolean {
        if (!config.paneRequiresTrust(paneId)) return true
        return isTrusted(project, config)
    }

    /** Prompt once; returns true only if the user explicitly trusts these exact commands. */
    fun requestTrust(project: Project, config: AgentMultiViewConfig): Boolean {
        if (isTrusted(project, config)) return true
        val summary = config.trustSummaryLines().joinToString("\n")
        val answer = Messages.showYesNoDialog(
            project,
            "This project's .idea/agent-multi-view.json defines custom or auto-start commands:\n\n" +
                summary + "\n\nTrust this project to run exactly these commands? " +
                "Trust is stored outside the repository and is revoked automatically if any command, argument, or directory changes.",
            "Trust Agent Multi-View Commands?",
            "Trust and Run",
            "Do Not Run",
            Messages.getWarningIcon()
        )
        if (answer != Messages.YES) return false
        PropertiesComponent.getInstance().setValue(key(project), config.executionFingerprint())
        return true
    }

    fun revoke(project: Project) {
        PropertiesComponent.getInstance().unsetValue(key(project))
    }
}
