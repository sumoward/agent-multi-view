# AGENTS.md — Agent Multi-View

This JetBrains plugin is designed to be **built by agents, run by agents, and configured by agents**.

## Configuring a Running IDE Instance
When asked to resize quadrants, change font size, switch agent providers, or dock/detach the Agent Multi-View tool window in a project, edit `.idea/agent-multi-view.json` (schema at `.idea/agent-multi-view.schema.json`). Changes hot-reload live without restarting running terminal sessions:

- `layout.activeCount`: `1`–`4`
- `layout.mode`: `"adaptive"` | `"fixed"`
- `layout.rowRatio`, `layout.topColRatio`, `layout.botColRatio`: `0.15`–`0.85` (preserved proportionally on window resize)
- `font.globalSize`: `8`–`24` (plus per-pane `panes[i].fontDelta`: `-6`–`10`)
- `defaults.provider`: `"copilot"` (default) | `"claude"`
- `window.mode`: `"docked"` | `"floating"` | `"windowed"`
- `window.zoomedPane`: `1`–`4` or `null`

## Development
- Run unit tests: `./gradlew test`
- Build plugin ZIP: `./gradlew buildPlugin`

- `panes[i].autoStart`: requires explicit per-project trust in the IDE; never assume it runs.
- `panes[i].statusFile`: Pi status JSON (`waiting_approval`/`done`/`failed`, prompt, costUsd, tokens), written atomically.
- Providers: `copilot` | `claude` | `pi` | `herdr` | custom key.
