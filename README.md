# Agent Multi-View (JetBrains Plugin)

**Built by agents, run by agents, configured by agents.**

Herdr / tmux-style 1-to-4 quadrant multi-agent view inside a dockable, detachable JetBrains Tool Window. Four live agent terminals, glanceable, with approval triage — not another chat GUI.

![Quadrants](docs/images/quadrants.svg)

## Why
AgentDock is ACP chat, AgentBridge gives agents IDE tools, Kilo manages worktrees. Agent Multi-View is the missing piece: **four live terminals side by side**, agent-configured by JSON, amber when one waits for you.

## Features
1. **1–4 quadrants**, proportional splits, zoom (`Alt+Z`), focus (`Alt+1`–`4`), detach to second monitor (the real mode — four terminals docked at the bottom is cramped).
2. **Approval triage**: prompt detection + Pi status files, amber quadrant, Quick Approve/Deny, `Alt+N` next waiting, `Alt+Y` approve.
3. **Providers**: GitHub Copilot default, Claude, Pi Agent, Pi Swarm/Herdr, plus custom commands. Provider button shows label; tooltip/footer show exact command.
4. **Worktree isolation**: per-quadrant branch badge, one-click sibling Git worktree, IDE diff glance.
5. **Agent-native JSON**: `.idea/agent-multi-view.json` + schema, hot-reload layout/provider/font/window without restarting agents.
6. **Pi status contract**: agents write `.idea/agent-multi-view-status-q{id}.json` (`waiting_approval`/`done`/`failed`, prompt, cost, tokens); plugin prefers it over regex scraping. See [docs/PI-SWARM-BRIDGE.md](docs/PI-SWARM-BRIDGE.md).
7. **Native theme tokens**, global/per-quadrant fonts.

## Security — read this
A cloned repo can carry `.idea/agent-multi-view.json`. **Auto-start never runs repo-supplied commands without explicit per-project trust.** Trust is stored outside the repo in IDE properties and bound to a SHA-256 fingerprint of the exact auto-start commands/args/cwd; changing them re-prompts. Args are shell-quoted, worktree names sanitised against traversal/option injection, approval regexes are length/count capped, ReDoS-screened and cached. See [SECURITY.md](SECURITY.md).

## Configuration
Edit `.idea/agent-multi-view.json` (schema alongside it): `layout.activeCount`, ratios, `font.globalSize`, `panes[i].provider/label/cwd/autoStart/statusFile`, `defaults.providers`, `attention.approvePatterns` (max 20, safe patterns only), `worktree.branchPrefix/siblingDirPattern`.

## Build & Test
```bash
./gradlew test buildPlugin
./gradlew verifyPlugin   # before Marketplace submission
```

## Known limits
No session restore after IDE restart, no cross-project view yet; terminal APIs are deprecated upstream and verifier-checked against current IDEs in CI.

## Licence
MIT — see [LICENSE](LICENSE).
