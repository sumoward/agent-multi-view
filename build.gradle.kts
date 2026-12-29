import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.1.0"
    id("org.jetbrains.intellij.platform") version "2.2.1"
}

group = "ie.sumoward"
version = "0.4.4"

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}

dependencies {
    intellijPlatform {
        intellijIdeaCommunity("2023.3")
        bundledPlugin("org.jetbrains.plugins.terminal")
    }
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.11.3")
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xjdk-release=17")
    }
}

tasks.withType<JavaCompile>().configureEach { options.release.set(17) }

intellijPlatform {
    pluginConfiguration {
        name = "Agent Multi-View"
        version = project.version.toString()
        ideaVersion {
            sinceBuild = "233"
            untilBuild = "263.*"
        }
        changeNotes = """
            <h3>0.4.4</h3>
            <ul>
              <li>Quick replies: Approve and Deny re-read the terminal when clicked and reply only if the prompt in the approval bar is still on screen. If it has changed, the bar shows the new prompt and nothing is sent.</li>
              <li>Prompts from a status file must also be visible in the terminal.</li>
            </ul>
            <h3>0.4.3</h3>
            <ul>
              <li>Expanded IntelliJ IDEA and PyCharm compatibility to 2023.3–2026.3 (233–263.*), with Plugin Verifier coverage at both endpoints.</li>
              <li>Targeted Java 17 for older IDEs and adapted embedded terminal startup and live font updates for newer IDEs.</li>
            </ul>
            <h3>0.4.2</h3>
            <ul>
              <li>Marketplace release packaging all verified 0.4.x fixes for IntelliJ 2024.3–2025.3 (<code>243</code>–<code>253.*</code>).</li>
              <li>Terminal UX: restore terminal focus after quadrant zoom/restore, keep quadrant shortcuts active inside terminals, and support clean-worktree diff glance.</li>
              <li>2024.3 PTY startup &amp; lifecycle hardening: use <code>configureStartupOptions</code> + <code>createProcess(ShellStartupOptions)</code>, prevent double dispatch, and reset scanner/blocked state on transitions.</li>
              <li>Reliability &amp; security: Pi status freshness window + containment + 8 KB cap, atomic temp-file config saves, and clean <code>WatchService</code> teardown.</li>
            </ul>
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
        val verifierTarget = providers.gradleProperty("verifierTarget").orNull
        val endpoints = listOf("IU" to "2023.3", "IU" to "2026.3.2", "PY" to "2023.3", "PY" to "2026.3.2")
        val targets = endpoints.filter { (product, release) -> verifierTarget == null || verifierTarget == "$product:$release" }
        require(targets.isNotEmpty()) { "Unknown verifierTarget: $verifierTarget" }
        ides {
            targets.forEach { (product, release) -> ide(product, release) }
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
