# Changelog

## Unreleased
- **Quick replies**: Approve and Deny now re-read the terminal when clicked and reply only if the prompt in the approval bar is still on screen. If it has changed, the bar shows the new prompt and nothing is sent. Prompts from a status file must also be visible in the terminal.

## 0.4.3
- Expanded IntelliJ IDEA and PyCharm compatibility to 2023.3–2026.3 (`233`–`263.*`). CI verifies both products at 2023.3 and 2026.3.2.
- Targeted Java 17 for 2023.3 and 2024.1 while retaining JDK 21 for the build. Updated embedded terminal startup and live font changes to avoid APIs removed in 2026.x.

## 0.4.2
- **Terminal focus & shortcuts**: restored terminal focus after quadrant zoom/restore (#6), kept quadrant shortcuts active inside terminal panes, and supported clean-worktree diff glance (#5).
- **2024.3 PTY startup & lifecycle**: replaced `LocalTerminalDirectRunner.createProcess(String)` with `configureStartupOptions` + `createProcess(ShellStartupOptions)` for IntelliJ 2024.3 compatibility; initialized `panes` before starting sessions; unified manual launch and terminal spawn to prevent double dispatch; reset blocked/scanner state on session and config transitions.
- **Pi status freshness & bell separation**: `PiStatus` now enforces a 10-minute `updatedAt` freshness window, `toRealPath()` containment under the project root or `~/.cache/pi-agent/`, and an 8 KB read cap. Bell-only alerts are separated from actionable approval prompts (auto-clearing on focus or resumed non-whitespace output) and quick replies require an active session.
- **Config hot-reload & atomic writes**: replaced predictable `.tmp` sibling writes with `Files.createTempFile` + atomic move, recreated deleted config files on save, closed `WatchService` on registration failure or invalidation, cancelled pending debounced writes on external reload, and allowed external reverts back to previously-written JSON.
- **Worktree, layout & schema**: verified existing sibling directories are registered git worktrees on the expected branch (without requiring Git 2.36), exited zoom when focusing a hidden pane via shortcut, preserved terminal components on non-structural layout updates, and aligned `agent-multi-view.schema.json` bounds with runtime `AgentMultiViewConfig`.

## 0.4.1
- **JetBrains verifier criticals**: compatibility range capped at `253.*` (2025.3). The classic embedded-terminal classes behind the quadrants (`ShellTerminalWidget`/`JBTerminalWidget`) are internal/deprecated and reference `ToolWindowManager.invokeLater`, removed in 2026.2+, so claiming 2026.x compatibility was false. Supporting 2026.x requires migrating quadrants to the reworked Terminal API, which currently only lives in the Terminal tool window and is not embeddable in a custom tool window.
- Replaced deprecated `executeCommand` with supported `TerminalWidget.sendCommandToExecute`; command-running check uses `isCommandRunning` where available (2025.2+, reflective because compile target is 2024.3) with classic fallback. All EDT scheduling already uses `Application.invokeLater`.
- Plugin Verifier in CI now checks IC 2024.3 and IU 2025.3 (the full declared range ends).

## 0.4.0
- **Security & TrustGate hardening**:
  - `TrustGate` and `executionFingerprint()` now cover overridden/custom `defaults.providers` commands even when `autoStart` is `false`, preventing repo-supplied provider spoofing on manual launch.
  - Modified built-in provider pills display an explicit `*` indicator (`Copilot*`).
  - `PiStatus.resolveSafeStatusPath` confines status files strictly inside the project root or `~/.cache/pi-agent/`.
  - Live `cwd` changes verify directory existence, check whether a command is running so `cd` is never injected into a running TUI prompt, and use `cd -- '...'` / `Set-Location -LiteralPath '...'`.
- **Reliable partial-JSON & atomic hot-reload**:
  - Field-level `JsonObject` overlay preserves omitted defaults (`activeCount = 4`, `topColRatio = 0.5`, `attention.enabled = true`) instead of zeroing Kotlin primitives under Gson `Unsafe`.
  - `tryParseJson` ignores blank/truncated mid-save files on reload, writes atomically via temp file + rename, and auto-refreshes `.idea/agent-multi-view.schema.json`.
- **UX, performance & CI**:
  - Lazy PTY terminal spawning, instant terminal bell (`\a`) attention hook, active-line prompt scanner with auto-clear on manual reply, off-EDT `PiStatus` & Git polling, and `JBUI.scaleFontSize` HiDPI scaling.
  - Native `JBPopupFactory` provider & shell menu, double-click title rename & header zoom, multi-quadrant Broadcast (`Alt+B`), live `window.anchor` sync, anchor-aware `twoPaneSplit`, Fixed `2×2` activation cards, `Tools → Agent Multi-View` menu, `pluginIcon_dark.svg`, and verified `2024.3` + `2025.3` CI targets.

## 0.3.0
- Trust gate: repo config auto-start requires explicit per-project trust bound to command fingerprint.
- Shell quoting, worktree traversal/option-injection hardening, ReDoS-safe cached approval patterns, narrower defaults.
- Pi status-file contract (waiting/done/failed, cost, tokens) preferred over regex scraping.
- CI, community files, icon, docs/Pages, expanded tests.

## 0.2.0
- Approval detection, worktrees, Pi/Herdr presets, theme tokens.
