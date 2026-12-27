# gebites

## Docs

- `docs/concept.md` is the product concept: goals, rules, milestones. Read it before implementing.

## Conventions

- Tooling comes from the flake dev shell (direnv). A missing tool goes into `nix/devshell.nix`, never installed globally.
- `just` lists the recipes; `just check` is the commit gate.
- Commits are Conventional Commits with a scope and a body: `type(scope): summary`, a blank line, then a short body saying what changed and why. No one-liner commits in this repo. release-please turns them into versions and `CHANGELOG.md`.
- A change that breaks older apps (a request or response they cannot handle) raises `OLDEST_SUPPORTED_APP` in `server/src/main/kotlin/de/gebites/server/ServerConfig.kt` to the first app release that handles it, and its commit is marked breaking with `!` (`feat(api)!: ...`). Additive changes that older apps ignore change neither.
- A change players should hear about (a new feature they would look for, a changed game rule) adds an entry at the top of `app/src/main/assets/whats-new.json` in the commit that finishes it: the next `id`, the next minor as `version`, `rule: true` for a rule, one title and one sentence of at most 120 characters in the player's words. Highlights only: most changes and all fixes get none. The app and web tests check the file.
- After changing a dependency or plugin of core, server or the root build, run `just server-deps` (the server package's dependency lock `nix/server-deps.json`); a stale lock fails `nix flake check`.
- Pre-commit hooks (prek via git-hooks.nix) live in `nix/git-hooks.nix` and also run in `nix flake check`. Run all: `prek run --all-files`.
