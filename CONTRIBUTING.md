# Contributing
1. Fork, branch, keep changes small.
2. `./gradlew test buildPlugin` must pass; run `verifyPlugin` before Marketplace-facing changes.
3. Never weaken the trust gate, shell quoting, or worktree sanitisation without tests.
4. Update README/docs/schema together.
