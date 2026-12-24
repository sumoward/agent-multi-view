# Agent Multi-View (JetBrains Plugin)

**Built by agents, run by agents, configured by agents.**

Herdr / tmux-style 1-to-4 quadrant multi-agent view inside a dockable, detachable JetBrains Tool Window. Run up to four simultaneous ideas side by side, glance across all of them in your IDE, and click straight in when one needs approval.

## Features
- **Dockable & Detachable Tool Window**: Keep it docked in the IDE or pop it out (`Detach ↗`) onto a second monitor.
- **GitHub Copilot default + Claude built in**: New quadrants always default to **GitHub Copilot** (`copilot`), with **Claude** (`claude`) one click away in every quadrant header.
- **Proportional Split Resizing**: Nested `OnePixelSplitter`s preserve your exact relative split ratios (`rowRatio`, `topColRatio`, `botColRatio`) when resizing or detaching the window, with a 1-click `50/50` reset.
- **Live Global & Per-Quadrant Font Sizing**: Scale font size globally (`Font − / +`) or per quadrant (`A− / A+`) without restarting running agents.
- **Agent-Native Live JSON Config**: Everything lives in `.idea/agent-multi-view.json` with a bundled JSON Schema (`.idea/agent-multi-view.schema.json`). Any AI agent (or human) editing that file hot-reloads the live IDE layout immediately — no restart required.

## Agent-Configurable JSON (`.idea/agent-multi-view.json`)
Ask Copilot, Claude, or any agent in your project to reconfigure your IDE:
- *"Make the top row 65% tall and bump font size to 14"* → edits `layout.rowRatio` and `font.globalSize`.
- *"Switch quadrant 2 to Claude and label it auth-refactor"* → edits `panes[1].provider` and `panes[1].label`.
- *"Detach the multi-view window and zoom quadrant 1"* → edits `window.mode` (`"windowed"`) and `window.zoomedPane` (`1`).

## Build & Test
```bash
./gradlew test buildPlugin
```

## Licence
MIT — see [LICENSE](LICENSE).
