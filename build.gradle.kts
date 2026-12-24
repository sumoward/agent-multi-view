plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.1.0"
    id("org.jetbrains.intellij.platform") version "2.2.1"
}

group = "ie.sumoward"
version = "0.3.0"

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}

dependencies {
    intellijPlatform {
        intellijIdeaCommunity("2024.3")
        bundledPlugin("org.jetbrains.plugins.terminal")
    }
    testImplementation(kotlin("test"))
}

kotlin { jvmToolchain(21) }

intellijPlatform {
    pluginConfiguration {
        name = "Agent Multi-View"
        version = project.version.toString()
        ideaVersion {
            sinceBuild = "243"
            untilBuild = provider { null }
        }
        changeNotes = """
            <h3>0.3.0</h3><ul><li>Trust gate for repo-supplied auto-start commands.</li><li>Shell quoting, worktree and regex hardening.</li><li>Pi status-file contract with cost/tokens.</li></ul><h3>0.2.0</h3>
            <ul>
              <li>Automatic approval/permission prompt detection (configurable regexes + terminal bell) with inline Quick Approve (y) / Deny (n) bar and Alt+N jump to next waiting quadrant.</li>
              <li>Per-quadrant Git branch badge, 1-click isolated Git worktree creation, and native IDE Diff Glance.</li>
              <li>Native JetBrains New UI / Darcula / Light theme tokens with live Look &amp; Feel switching.</li>
              <li>Built-in Pi Agent and Pi Swarm / Herdr provider presets alongside GitHub Copilot (default) and Claude.</li>
            </ul>
        """.trimIndent()
    }
    signing {
        certificateChain = providers.environmentVariable("CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("PRIVATE_KEY")
        password = providers.environmentVariable("PRIVATE_KEY_PASSWORD")
    }
    publishing {
        token = providers.environmentVariable("PUBLISH_TOKEN")
    }
    pluginVerification {
        ides {
            recommended()
        }
    }
}

tasks.test { useJUnitPlatform() }
