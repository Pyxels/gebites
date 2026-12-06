# gebites

## Docs

- `docs/concept.md` is the product concept: goals, rules, milestones. Read it before implementing.

## Conventions

- Tooling comes from the flake dev shell (direnv). A missing tool goes into `nix/devshell.nix`, never installed globally.
- `just` lists the recipes; `just check` is the commit gate.
- Commits are Conventional Commits with a scope and a body: `type(scope): summary`, a blank line, then a short body saying what changed and why. No one-liner commits in this repo. release-please turns them into versions and `CHANGELOG.md`.
- After changing a dependency or plugin of core, server or the root build, run `just server-deps` (the server package's dependency lock `nix/server-deps.json`); a stale lock fails `nix flake check`.
- Pre-commit hooks (prek via git-hooks.nix) live in `nix/git-hooks.nix` and also run in `nix flake check`. Run all: `prek run --all-files`.
