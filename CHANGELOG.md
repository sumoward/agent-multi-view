# Changelog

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
