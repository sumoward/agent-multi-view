# Agent Multi-View (JetBrains Plugin)

**Built by agents, run by agents, configured by agents.**

Herdr / tmux-style 1-to-4 quadrant multi-agent view inside a dockable, detachable JetBrains Tool Window. Four live agent terminals, glanceable, with approval triage — not another chat GUI.

![Quadrants](docs/images/quadrants.svg)

## Why
AgentDock is ACP chat, AgentBridge gives agents IDE tools, Kilo manages worktrees. Agent Multi-View is the missing piece: **four live terminals side by side**, agent-configured by JSON, amber when one waits for you.

## Features
1. **1–4 quadrants**, adaptive or fixed 2×2 layouts, proportional splits, anchor-aware 2-pane split, zoom (`Alt+Z`, exits zoom if you focus another pane), focus (`Alt+1`–`4`), Broadcast (`Alt+B`), re-anchor or detach to a second monitor (the real mode — four terminals docked at the bottom is cramped).
2. **Approval triage**: prompt detection + Pi status files + instant terminal bell (`\a`) hook (bell-only alerts stay distinct from actionable approval prompts and auto-clear on focus or resumed output), amber quadrant, Quick Approve/Deny, `Alt+N` next waiting, `Alt+Y` approve.
3. **Providers**: GitHub Copilot default, Claude, Pi Agent, Pi Swarm/Herdr, plus custom commands via native speed-search menu. Provider button shows label (`*` marks modified built-ins); tooltip/footer show exact command.
4. **Worktree isolation**: per-quadrant branch badge, one-click sibling Git worktree (verifying existing directories are registered worktrees on the expected branch), IDE diff glance.
5. **Agent-native JSON**: `.idea/agent-multi-view.json` + auto-refreshed schema, partial JSON overlay and atomic hot-reload for layout/provider/font/window without restarting running agents.
6. **Pi status contract**: agents write `.idea/agent-multi-view-status-q{id}.json` (`waiting_approval`/`done`/`failed`, prompt, `updatedAt`, cost, tokens); plugin prefers fresh status files (<= 10 min old, <= 8 KB, confined to project root or `~/.cache/pi-agent/`) over regex scraping. See [docs/PI-SWARM-BRIDGE.md](docs/PI-SWARM-BRIDGE.md).
7. **Native theme tokens**, HiDPI-scaled global/per-quadrant fonts, inline double-click rename.

## Security — read this
A cloned repo can carry `.idea/agent-multi-view.json`. **Auto-start and overridden/custom `defaults.providers` commands never run without explicit per-project trust** — even on manual launch, preventing repo-supplied provider spoofing. Trust is stored outside the repo in IDE properties and bound to a SHA-256 fingerprint of the exact commands/args/cwd; changing them re-prompts (and `Tools → Agent Multi-View → Revoke Trusted Commands` clears saved trust). Args are shell-quoted, live `cwd` changes require an idle shell and use `cd --` / `Set-Location -LiteralPath`, worktree names are sanitised against traversal/option injection, Pi status paths are confined via real-path checks to the project root or `~/.cache/pi-agent/`, and approval regexes are length/count capped, ReDoS-screened and cached. See [SECURITY.md](SECURITY.md).

## Configuration
Edit `.idea/agent-multi-view.json` (schema alongside it; partial edits and atomic saves hot-reload live): `layout.activeCount`/`mode`/`twoPaneSplit`/ratios, `window.mode`/`anchor`/`zoomedPane`, `font.globalSize`/`minSize`/`maxSize`, `panes[i].provider/label/cwd/fontDelta/autoStart/statusFile`, `defaults.provider`/`providers`, `attention.enabled`/`bellTriggersAttention`/`approvePatterns` (max 20, safe patterns only), `worktree.branchPrefix`/`siblingDirPattern`.

## Build & Test
Requires JetBrains IDE **2024.3–2025.3** (builds `243`–`253.*`) and **Java 21** to build from source.
```bash
./gradlew test buildPlugin
./gradlew verifyPlugin   # before Marketplace submission
```

## Known limits
No session restore after IDE restart, no cross-project view yet; compatibility is capped at 2025.3 (`253.*`) because the classic embedded-terminal APIs are deprecated upstream (verifier-checked against 2024.3 and 2025.3 in CI) and 2026.x requires an embeddable reworked Terminal API.

## Licence
MIT — see [LICENSE](LICENSE).
