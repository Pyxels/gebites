# Tools come from the flake dev shell (direnv).

set shell := ["bash", "-euo", "pipefail", "-c"]
set positional-arguments

_default:
    @{{ just_executable() }} --list

# The commit gate: every flake check (the hooks, the server package and the NixOS module among them), then Gradle
check: && gradle-check
    nix flake check --keep-going

# The Gradle part of the gate: unit tests, Android lint and the debug APK
gradle-check:
    gradle check assembleDebug

# Debug APK (app/build/outputs/apk/debug) and the server distribution (server/build/install)
build:
    gradle assembleDebug :server:installDist

# JVM unit tests of core, server and app
test:
    gradle :core:test :server:test :app:testDebugUnitTest

# Release APK (signed with the release key when the four gebites.* properties are set, else the debug key): app/build/outputs/apk/release
apk *args:
    gradle assembleRelease "$@"

# Installs the debug APK on the phone connected through adb
install:
    gradle installDebug

# Server on 127.0.0.1:8473 with invite code "dev" and its database in .state/
run-server:
    mkdir -p .state
    GEBITES_INVITE_CODE=dev GEBITES_DB={{ justfile_directory() }}/.state/gebites.db gradle :server:run

# Regenerates nix/server-deps.json, the dependency lock of the server package; run after changing a core or server dependency
server-deps:
    "$(nix build .#server.mitmCache.updateScript --no-link --print-out-paths)"
