# Reusing Agent Multi-View Patterns in Pi Swarm & Pi Agent

Every v0.2 UX pattern built into **Agent Multi-View** translates directly to **Pi Swarm** (Herdr / tmux) and **Pi Agent** (CLI):

## 1. Shared Approval / Attention Contract (Kills the "40-Minute Silent Wait")
- **In Pi Agent**: Emit a terminal bell (`\a`) AND a consistent prompt suffix (e.g., `[y/N]` or `Approve?`) — or write a tiny state file `~/.cache/pi-agent/status/<pane-id>.json` (`{"state": "waiting_approval", "prompt": "...", "updatedAt": "..."}`) whenever Pi Agent blocks on a tool call.
- **In Pi Swarm (Herdr / tmux)**: Poll or watch those status files (plus tmux `monitor-bell on` + `capture-pane -p -S -4` against the same `approvePatterns` regex list). Show a `⚠ 2 waiting` pill in the Herdr status bar and bind a single tmux key (e.g. `prefix + n`) to jump straight to the next blocked worker pane!
- **Cross-surface bonus**: When you run `pi` or `herdr` inside a quadrant of **Agent Multi-View**, the JetBrains plugin automatically picks up those prompts, turns the quadrant amber, increments `Agent Multi-View (N)`, and lets you hit `Alt+N` → `Alt+Y`!

## 2. Worktree-Per-Worker Isolation (Kills File Collisions)
- **In Pi Swarm**: Before spawning each worker pane, create a sibling Git worktree using the same naming convention (`{repo}-q{id}-{slug}` on branch `agent/q{id}-{slug}`) and `cd` the worker into it.
- **In Pi Agent**: Add a `--worktree <slug>` flag so a single Pi Agent invocation automatically isolates itself and cleans up or prints a ready-to-merge diff summary on exit.

## 3. Agent-Configurable Layout & State JSON
- **In Pi Swarm**: Keep a live-reloaded `.herdr/layout.json` (same schema shape as `.idea/agent-multi-view.json`: `activeCount`, `rowRatio`, `topColRatio`, `panes[]`) so a coordinator Pi Agent can dynamically spawn, label, resize, or zoom tmux quadrants by editing JSON instead of shell-escaping raw `tmux` commands!

## 4. 1-Keystroke Triage & Diff Glance
- **In Pi Swarm**: Bind a tmux shortcut to send `y\n` to the highlighted waiting pane without full-attaching, and another to run `git -C <pane-cwd> diff --stat` in a popup (`tmux display-popup`).

## Implemented status contract (0.3.0+, hardened in 0.4.x)
Write atomically (tmp file + rename) to `.idea/agent-multi-view-status-q{id}.json` (or `panes[i].statusFile`):
```json
{"state":"waiting_approval","prompt":"Run tests? [y/N]","updatedAt":"2026-12-24T23:00:00Z","costUsd":0.0,"tokens":1234,"label":"worker-1"}
```
- **States**: `running`, `waiting_approval`, `done`, `failed`. The plugin polls this file off the EDT, prefers it over regex scraping, shows cost/tokens in the quadrant footer, and clears attention on `done`/`failed`.
- **Quick replies**: `prompt` must match text visible on the last lines of the terminal. If it does not, Approve and Deny send nothing.
- **Freshness**: `updatedAt` (ISO-8601 UTC timestamp) is required and must be no older than **10 minutes** (and not in the future). Stale or missing-timestamp files are ignored so they neither re-arm approvals nor suppress live terminal prompt detection.
- **Confinement & size cap**: `statusFile` paths are confined (after symlink resolution via `toRealPath()`) to the project root or `~/.cache/pi-agent/`, and reads are capped at **8 KB** (`8192` bytes).
- **Bell alerts**: Terminal bell (`\a`) notifications are tracked separately from actionable approval prompts and auto-clear when the pane gains focus or resumes non-whitespace output.
