# Tools come from the flake dev shell (direnv).

set shell := ["bash", "-euo", "pipefail", "-c"]
set positional-arguments

_default:
    @{{ just_executable() }} --list

# The commit gate: every flake check (the hooks, the server and web packages and the NixOS module among them), then
# Gradle and the web app's checks
check: && gradle-check web-check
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

# Starts the "gebites" emulator (API 37, built once through nix) in the background and installs the debug APK on it;
# extra arguments go to the emulator, e.g. `just emulator -no-window` on a machine without a display
emulator *args:
    #!/usr/bin/env bash
    set -euo pipefail
    out="$(nix build .#emulator --no-link --print-out-paths)"
    sdk="$out/libexec/android-sdk"
    # The emulator's SDK only for these tools, the build keeps the dev shell's
    avd() { ANDROID_SDK_ROOT="$sdk" ANDROID_HOME="$sdk" "$@"; }
    if ! avd "$out/bin/avdmanager" list avd -c | grep -qx gebites; then
        echo no | avd "$out/bin/avdmanager" create avd -n gebites -d pixel_6 \
            -k "system-images;android-37.0;default;x86_64" > /dev/null
        printf 'hw.keyboard=yes\nhw.gpu.enabled=yes\nhw.gpu.mode=auto\n' >> "$HOME/.android/avd/gebites.avd/config.ini"
    fi
    serial=emulator-5554
    if ! adb devices | grep -q "^$serial"; then
        avd nohup "$out/bin/emulator" -avd gebites -port 5554 "$@" > /dev/null 2>&1 &
    fi
    adb -s "$serial" wait-for-device
    until [ "$(adb -s "$serial" shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 2; done
    # `just run-server` as http://127.0.0.1:8473 in the app (cleartext is allowed for localhost only)
    adb -s "$serial" reverse tcp:8473 tcp:8473 > /dev/null
    gradle -q assembleDebug
    adb -s "$serial" install -r app/build/outputs/apk/debug/app-debug.apk > /dev/null
    adb -s "$serial" shell monkey -p de.gebites.app -c android.intent.category.LAUNCHER 1 > /dev/null 2>&1
    echo "gebites runs on $serial"

# Server on 127.0.0.1:8473 with invite code "dev-invite" (the server wants at least 8 characters) and its database in .state/
run-server:
    mkdir -p .state
    GEBITES_INVITE_CODE=dev-invite GEBITES_DB={{ justfile_directory() }}/.state/gebites.db gradle :server:run

# Copies the feedback reports of the server on <host> (ssh, sudo) into feedback/<host>/; dir: its GEBITES_FEEDBACK_DIR
feedback host dir="/var/lib/gebites/feedback":
    mkdir -p "feedback/{{ host }}"
    rsync -a --exclude='.tmp-*' --rsync-path="sudo -n rsync" "{{ host }}:{{ dir }}/" "feedback/{{ host }}/"
    @echo "$(find "feedback/{{ host }}" -mindepth 1 -maxdepth 1 -type d | wc -l) reports in feedback/{{ host }}/"

# Regenerates nix/server-deps.json, the dependency lock of the server package; run after changing a core or server dependency
server-deps:
    "$(nix build .#server.mitmCache.updateScript --no-link --print-out-paths)"

# Installs the web app's npm dependencies (web/node_modules) as web/package-lock.json pins them, when missing
web-install:
    cd web && if [ ! -d node_modules ] || [ package-lock.json -nt node_modules/.package-lock.json ]; then npm ci; fi

# The web app's dev server; /api goes to `just run-server`. `just web-dev --mode mock` answers it from made-up data
web-dev *args: web-install
    cd web && npx vite "$@"

# The web app's static files in web/dist (the Nix package is `nix build .#web`)
web-build: web-install
    cd web && npm run build

# The web app's checks: types, ESLint, Prettier and the unit tests
web-check: web-install
    cd web && npx tsc --noEmit && npx eslint . && prettier --check . && npx vitest run
