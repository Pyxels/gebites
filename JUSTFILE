# Tools come from the flake dev shell (direnv).

set shell := ["bash", "-euo", "pipefail", "-c"]
set positional-arguments

_default:
    @{{ just_executable() }} --list

# The commit gate: every flake check (the hooks among them)
check:
    nix flake check --keep-going
