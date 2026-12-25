# AGENTS.md — Agent Multi-View

This JetBrains plugin is designed to be **built by agents, run by agents, and configured by agents**.

## Configuring a Running IDE Instance
When asked to resize quadrants, change font size, switch agent providers, or dock/detach/re-anchor the Agent Multi-View tool window in a project, edit `.idea/agent-multi-view.json` (schema at `.idea/agent-multi-view.schema.json`). Partial JSON edits and full-file atomic saves hot-reload live without restarting running terminal sessions:

- `layout.activeCount`: `1`–`4`
- `layout.mode`: `"adaptive"` | `"fixed"`
- `layout.twoPaneSplit`: `"auto"` (vertical on left/right docks, horizontal on bottom/top) | `"horizontal"` | `"vertical"`
- `layout.rowRatio`, `layout.topColRatio`, `layout.botColRatio`: `0.15`–`0.85` (preserved proportionally on window resize)
- `font.globalSize`: `8`–`24` by default (clamped to `minSize`/`maxSize`, configurable `6`–`36`; plus per-pane `panes[i].fontDelta`: `-6`–`10`)
- `defaults.provider`: `"copilot"` (default) | `"claude"` | `"pi"` | `"herdr"` | custom key
- `window.mode`: `"docked"` | `"floating"` | `"windowed"`
- `window.anchor`: `"bottom"` | `"right"` | `"left"` | `"top"`
- `window.zoomedPane`: `1`–`4` or `null`

## Development
- Run unit & integration tests: `./gradlew test`
- Build plugin ZIP: `./gradlew buildPlugin`
- Run JetBrains Plugin Verifier: `./gradlew verifyPlugin`
