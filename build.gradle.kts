plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.1.0"
    id("org.jetbrains.intellij.platform") version "2.2.1"
}

group = "ie.sumoward"
version = "0.4.1"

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
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.11.3")
}

kotlin { jvmToolchain(21) }

intellijPlatform {
    pluginConfiguration {
        name = "Agent Multi-View"
        version = project.version.toString()
        ideaVersion {
            sinceBuild = "243"
            untilBuild = "253.*"
        }
        changeNotes = """
            <h3>0.4.1</h3>
            <ul>
              <li>JetBrains verifier compatibility: declared range capped at 2025.3 (253.*) because the classic embedded-terminal classes used for quadrants are internal/deprecated and reference APIs removed in 2026.2+; a 2026.x build needs the reworked Terminal API.</li>
              <li>Replaced deprecated <code>executeCommand</code> with supported <code>TerminalWidget.sendCommandToExecute</code>; command-running check uses <code>isCommandRunning</code> where available (2025.2+); EDT work already uses <code>Application.invokeLater</code>, never <code>ToolWindowManager.invokeLater</code>.</li>
              <li>Plugin Verifier now checks both 2024.3 and 2025.3 in CI.</li>
            </ul>
            <h3>0.4.0</h3>
            <ul>
              <li>Security &amp; reliability: TrustGate now verifies custom/overridden provider commands even on manual launch, confines Pi status files to project/cache roots, safely checks idle shell state before live <code>cd</code>, and writes/reloads JSON atomically without clobbering partial edits.</li>
              <li>Responsive UX: lazy PTY initialization, instant terminal bell (<code>\a</code>) attention hook, active-line prompt auto-clearing, off-EDT status/Git polling, and HiDPI font scaling.</li>
              <li>Ergonomics: native speed-search provider &amp; shell menu, inline double-click idea rename, Broadcast prompt action (<code>Alt+B</code>), live <code>window.anchor</code> sync, anchor-aware 2-pane split, and Fixed 2&times;2 activation cards.</li>
            </ul>
            <h3>0.3.0</h3>
            <ul>
              <li>Trust gate for repo-supplied auto-start commands.</li>
              <li>Shell quoting, worktree and regex hardening.</li>
              <li>Pi status-file contract with cost/tokens.</li>
            </ul>
            <h3>0.2.0</h3>
            <ul>
              <li>Automatic approval/permission prompt detection with inline Quick Approve (y) / Deny (n) bar and Alt+N jump to next waiting quadrant.</li>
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
            ide("IC", "2024.3")
            ide("IU", "2025.3")
        }
    }
}

tasks.test { useJUnitPlatform() }

tasks.withType<Test> {
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// Surface the root failure as a GitHub Actions annotation so CI failures are
// diagnosable from the checks UI/API without downloading full logs.
gradle.buildFinished {
    failure?.let { f ->
        var cause: Throwable = f
        while (cause.cause != null && cause.cause !== cause) cause = cause.cause!!
        val msg = (f.message ?: f.toString()) + " | root: " + (cause.message ?: cause.toString())
        println("::error title=Gradle build failed::" + msg.replace("\n", " ").take(900))
    }
}
