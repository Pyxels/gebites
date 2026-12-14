{
  git-hooks,
  system,
  pkgs,
}: let
  # Compose rules for ktlint (https://mrmans0n.github.io/compose-rules), built against the ktlint of nixpkgs
  compose-rules = pkgs.fetchurl {
    url = "https://github.com/mrmans0n/compose-rules/releases/download/v0.6.8/ktlint-compose-0.6.8-all.jar";
    hash = "sha256-olN47GFq3RHSsnmof1TM/+/qh5F9oTdz/3UzhtMMIuU=";
  };
in
  git-hooks.lib.${system}.run {
    src = ../.;
    # Generated: the changelog by release-please, the dependency lock by `just server-deps`
    excludes = ["^CHANGELOG\\.md$" "^nix/server-deps\\.json$"];
    hooks = {
      alejandra.enable = true;
      deadnix.enable = true;
      statix.enable = true;
      yamlfmt.enable = true;
      actionlint.enable = true;
      just-fmt = {
        enable = true;
        name = "just --fmt";
        entry = toString (pkgs.writeShellScript "just-fmt" ''
          for f in "$@"; do ${pkgs.just}/bin/just --unstable --fmt --justfile "$f"; done
        '');
        files = "(^|/)JUSTFILE$";
      };
      # Kotlin format and lint, configured in .editorconfig
      ktlint = {
        enable = true;
        name = "ktlint";
        package = pkgs.ktlint;
        entry = "${pkgs.ktlint}/bin/ktlint --format --relative --ruleset=${compose-rules}";
        files = "\\.kts?$";
      };
      # The web app's format, configured in web/.prettierrc.json; the same Prettier as `just web-check` (the dev
      # shell's), since web/node_modules is not there in the sandbox. ESLint runs in `just web-check` only: it needs
      # the TypeScript plugins from web/node_modules.
      prettier = {
        enable = true;
        package = pkgs.prettier;
        files = "^web/";
        excludes = ["^web/package-lock\\.json$" "^web/src/icons\\.gen\\.ts$"];
      };
      taplo.enable = true;
      check-xml.enable = true;
      trim-trailing-whitespace = {
        enable = true;
        # Licence texts stay as published upstream
        excludes = ["^app/src/main/assets/licenses/"];
      };
      end-of-file-fixer.enable = true;
      check-merge-conflicts.enable = true;
      # Conventional Commits, which release-please reads
      commitizen.enable = true;
    };
  }
