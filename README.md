# gebites

A running game for friends. Every loop you run becomes land on a shared map,
taken from whoever held it before. Land earns points for as long as you hold
it, and each month is a season with its own leaderboard. Play with the Android
app, or with the web app on an iPhone or a computer.

> [!NOTE]
> gebites is a personal project for a small group of friends. Some things are
> fixed in code and may not fit your group:
>
> - Seasons are calendar months in German time (Europe/Berlin).
> - The apps are in English only.
> - Map tiles come from [OpenFreeMap](https://openfreemap.org). With nothing
>   to show yet, the map starts over Germany.
> - The release APK is built for arm64-v8a and armeabi-v7a only.
> - The update notice links to the GitHub releases of this repository.
> - The game rules (loop distance, import window, scoring, aging and bonuses)
>   are constants in the code.
>
> Forks are welcome to change any of them.

<p align="center">
  <img src="docs/screenshots/map.png" width="200" alt="The map: land of three players in their colours, with badges, striped land shared by Bob and Cleo, a dashed outline of land you lost, and the standings strip on top">
  <img src="docs/screenshots/land-story.png" width="200" alt="Tapped land with its story: Bob holds it since December 4 with a run of 34.9 ha, you held it before">
  <img src="docs/screenshots/history.png" width="200" alt="History: the map and standings as they were on December 3, with the time slider">
  <img src="docs/screenshots/standings.png" width="200" alt="Standings of December 2026: points and land per player">
  <img src="docs/screenshots/run.png" width="200" alt="Recording a run: distance, time, and a closed loop with the message Loop closed +9.57 ha">
  <img src="docs/screenshots/run-detail.png" width="200" alt="Detail of a run: 9.57 ha claimed, 2.36 km, pace, and 2.69 ha taken from Cleo">
  <img src="docs/screenshots/legend.png" width="200" alt="How it works: the legend of the map, explaining badges, shared land, lost land, tapped land and land waiting to upload">
</p>

- [Playing](#playing)
- [Hosting a server](#hosting-a-server)
- [Development](#development)

## Playing

The rules and every screen are described in the [concept](docs/concept.md):
[core rules](docs/concept.md#core-rules),
[running together](docs/concept.md#running-together),
[landmarks](docs/concept.md#landmarks),
[aging and bonuses](docs/concept.md#aging-and-bonuses) and
[screens](docs/concept.md#screens). In the app, **How it works** (in the
settings) explains them in short.

### Install

- **Android** (10 or newer): download `gebites-<version>.apk` from the GitHub
  releases of this repository and open it. Allow "install unknown apps" for
  the browser or file manager once. Updates install the same way over the old
  version; runs and account stay. The app tells you when a newer release is
  out, and blocks syncing when the server no longer serves your version
  ([versions](docs/concept.md#versions)).
- **Web app** (iPhone, iPad, computer): open the server's address in a
  browser. On an iPhone or iPad, first add it to the home screen in Safari
  (Share, Add to Home Screen) and join from there. The web app imports GPX
  files and records nothing itself ([web app](docs/concept.md#web-app)).

### First start

1. Enter the server address from your host, like `gebites.example.org`
   (`https://` is added when missing).
2. Pick a name (1 to 16 characters, unique on the server) and a colour.
3. Enter the invite code from your host.

There is no password: the account lives on your devices. To add another
device, tap your badge on the map, then Devices, **Add a device** on a
signed-in one. It shows a one-time code and a QR code. On the new device
choose **I already play** and enter the code
([devices](docs/concept.md#devices)). Lost every device? Ask your host for a
handover code (see [Admin](#admin)).

### Garmin Connect

Runs, walks and hikes can come in from Garmin Connect with your own Garmin
Personal API key. Create one in Garmin Connect on the web under Settings,
Personal API Key (<https://connect.garmin.com/app/settings/personalApiToken>).
Garmin shows it once and lets it expire after 30 to 365 days.

- **Android**: Run on the map, **Connect Garmin**, **Add key**. The key stays on the
  phone and goes only to Garmin.
- **Web app**: only if your host switched on
  [Garmin on the server](#garmin-on-the-server). The key then goes to the
  server, which shares it with your host. Garmin's terms do not allow that,
  and Garmin may revoke the key
  ([rules 26 to 29](docs/concept.md#garmin-on-the-server)).

### Not supported

Runs near the poles (beyond 85°), across the antimeridian, or spanning more
than about 100 km.

## Hosting a server

The server is a small Kotlin (Ktor) service with an SQLite database. It is the
one place that decides who owns what, and it serves the web app at `/`. The
flake exports it as a package and a NixOS module (Linux, x86_64 and aarch64).

### NixOS

Pin the flake to a release tag, not master: master may hold changes no app
release speaks yet.

```nix
{
  inputs.gebites.url = "github:<owner>/gebites/v<version>";

  outputs = {nixpkgs, gebites, ...}: {
    nixosConfigurations.myhost = nixpkgs.lib.nixosSystem {
      modules = [gebites.nixosModules.default ./configuration.nix];
    };
  };
}
```

```nix
# configuration.nix
services.gebites = {
  enable = true;
  # Required. Read through systemd credentials, so it may be readable by root only (agenix, sops)
  inviteCodeFile = "/run/secrets/gebites-invite";
};
```

| Option | Default | What it does |
| --- | --- | --- |
| `inviteCodeFile` | (required) | File with the invite code, at least 8 characters |
| `host` | `"127.0.0.1"` | Listen address |
| `port` | `8473` | Listen port |
| `openFirewall` | `false` | Opens `port` in the firewall |
| `trustedProxies` | `["127.0.0.1" "::1"]` | Proxies whose X-Forwarded-For is believed; empty trusts none |
| `web.enable` | `true` | Serves the web app at `/` |
| `web.package` | the flake's `web` | The web app's static files |
| `package` | the flake's `server` | The server package |
| `garmin.secretFile` | `null` | Switches on [Garmin on the server](#garmin-on-the-server) |
| `publicUrl` | `null` | The address players reach the server at; needed for Polar and for notifications in the web app (Web Push) |
| `polar.*` | off | See [Polar on the server](#polar-on-the-server) |
| `minAppVersion` | `null` | Oldest app version served, see [App updates](#app-updates) |
| `specialAwards` | `{}` | Surprise awards by season, see [Special awards](#special-awards) |
| `maxHeap` | `"512m"` | JVM heap (`-Xmx`) |
| `memoryMax` | `"1G"` | systemd `MemoryMax`; keep it about 512 MiB above `maxHeap` |
| `backup.*` | off | See [Backups](#backups) |

To update, move the tag to the next release (read its changelog) and run
`nix flake update gebites`. Update the server together with or before the
apps.

Invite code:

- Make a long random one: `openssl rand -base64 24`. The server refuses to
  start with fewer than 8 characters.
- Wrong codes are limited per client (an IPv4 address or an IPv6 /64) to 10 in
  10 minutes. After 100 wrong codes in an hour from anywhere, nobody can join
  until the hour has passed. Behind a proxy on another host, add
  it to `trustedProxies`, else all clients share one limit.
- Each wrong code is logged with the client address, never the code:
  `journalctl -u gebites | grep 'Wrong invite'`.

The service runs as a dynamic user in a systemd sandbox. Out of memory it
exits and systemd restarts it. The system call filter is tested on x86_64. On
a first aarch64 deploy, log instead of filtering for a while and check
`journalctl -k`:

```nix
systemd.services.gebites.serviceConfig = {
  SystemCallFilter = lib.mkForce [];
  SystemCallLog = "~@system-service";
};
```

### Reverse proxy and TLS

Release apps only talk https, so put a TLS reverse proxy in front. Run uploads
can be up to 16 MiB and the web app's GPX files up to 20 MiB: raise the
proxy's body limit to 20 MiB (nginx defaults to 1 MB, which cuts long runs
off). Open ports 80 and 443:

```nix
networking.firewall.allowedTCPPorts = [80 443];
```

Caddy (certificates by itself, no body limit by default, sets
X-Forwarded-For):

```nix
services.caddy = {
  enable = true;
  virtualHosts."gebites.example.org".extraConfig = ''
    reverse_proxy 127.0.0.1:8473
  '';
};
```

nginx:

```nix
security.acme = {
  acceptTerms = true;
  defaults.email = "you@example.org";
};
services.nginx = {
  enable = true;
  virtualHosts."gebites.example.org" = {
    enableACME = true;
    forceSSL = true;
    extraConfig = "client_max_body_size 20m;";
    locations."/" = {
      proxyPass = "http://127.0.0.1:8473";
      recommendedProxySettings = true; # sends X-Forwarded-For
    };
  };
};
```

Players then use `https://gebites.example.org`, in the app or in a browser.
Check it with `curl https://gebites.example.org/health`.

### Garmin on the server

Players without the Android app can let the server fetch their Garmin runs
with their own key ([rules 26 to 29](docs/concept.md#garmin-on-the-server)).
It is off unless the server has a secret that seals the keys in the database:

```sh
openssl rand -base64 32 > /run/secrets/gebites-garmin # or an agenix or sops secret
```

```nix
services.gebites.garmin.secretFile = "/run/secrets/gebites-garmin";
```

- The secret needs at least 32 characters. It is read through systemd
  credentials, so it may be readable by root only.
- Each key is sealed with AES-256-GCM under a key derived from the secret and
  bound to its player. Garmin's token lives only in memory. Neither is logged
  or sent back to a device.
- Keep the secret, and keep it apart from the backups. Lost or changed, the
  stored keys no longer open and their players must add them again.
- A key goes when its player removes it or is removed
  (`gebites-admin remove`). `revoke-tokens` leaves it.
- Keys kept on Android phones never reach the server.
- Logs: `journalctl -u gebites | grep Garmin`.

### Polar on the server

Players can connect their Polar account in either app, and the server then
fetches their runs ([rules 34 to 37](docs/concept.md#polar-on-the-server)).
Register one client per gebites server at <https://admin.polaraccesslink.com>
with the redirect URL `https://gebites.example.org/api/v1/polar/callback`,
then give the server its id, its secret and a secret that seals the access
Polar grants:

```sh
openssl rand -base64 32 > /run/secrets/gebites-polar # or an agenix or sops secret
```

```nix
services.gebites = {
  publicUrl = "https://gebites.example.org";
  polar = {
    clientId = "...";
    clientSecretFile = "/run/secrets/gebites-polar-client";
    secretFile = "/run/secrets/gebites-polar";
    webhook = true; # default: Polar announces new exercises at once
  };
};
```

- The reverse proxy must pass `/api/v1/polar/webhook` through. When Polar
  cannot reach the server, set `webhook = false`: it then checks every hour
  and on "Check now" only.
- The secrets are read through systemd credentials and never logged. Keep the
  seal secret, and apart from the backups, as for Garmin.
- Logs: `journalctl -u gebites | grep Polar`.

### State and backups

Everything lives in `/var/lib/gebites/gebites.db` (SQLite, WAL mode). With the
dynamic user, that directory is a link into `/var/lib/private/gebites`. The
claims and link events are append-only; the map and scores are replayed from
them at start.

`gebites.db.world` beside it is only a shortcut: the map as it was some claims
ago, so a start replays the claims since and not all of them. It needs no
backup and can be deleted at any time; one that does not fit the database (a
backup restored, a row fixed by hand) is ignored and written anew.

- Server updates migrate the database by themselves. Before a migration the
  server keeps a copy, `gebites.db.before-v<new>-from-v<old>`, with `-2`, `-3`
  and so on at the end when copies of that name are there already. Remove them
  once the new version runs well.
- A migration needs twice the size of the database in free room. When there is
  less, or the copy is not sound, the server does not migrate and does not
  start (the log says `not migrated`): free some room and start it again. With
  the NixOS module it tries again every few seconds by itself.
- An older server refuses a database written by a newer one. To go back past
  a migration, restore the newest of those copies like a backup.
- A row the server cannot read stops it at start, with the row in the log
  (`Cannot start: Claim seq 42 ...`). Fix the row with `sqlite3` (server
  stopped, database copied first) or restore a backup.
- `sudo sqlite3 -readonly /var/lib/gebites/gebites.db` is safe while the
  server runs. Never write to it then: the server would overwrite or ignore
  the change.

### Backups

```nix
services.gebites.backup = {
  enable = true;
  directory = "/var/backup/gebites"; # default, readable by root only
  schedule = "daily"; # default, a systemd OnCalendar event; missed runs are made up at boot
  keep = 14; # default: the newest copies kept
};
```

The `gebites-backup` timer (`systemctl start gebites-backup` for one now)
writes `gebites-<time>.db`, a consistent copy made with `VACUUM INTO` while
the server runs. It also copies new feedback reports to `feedback/`, where
they stay after removal on the server. Copy the directory off the machine
with your usual backup tool. Garmin keys and Polar access in the copies are
sealed and useless without their secrets.

Without the module, run `sqlite3 gebites.db "VACUUM INTO '/path/to/copy.db'"`
as the server's user, so SQLite leaves no files the server cannot open.

Restore:

```sh
sudo systemctl stop gebites
d=/var/lib/private/gebites
sudo mkdir -p /root/gebites-replaced
sudo mv "$d/gebites.db" /root/gebites-replaced/
# A stopped server leaves no -wal and -shm; any left belong to the replaced database
sudo rm -f "$d/gebites.db-wal" "$d/gebites.db-shm"
sudo install -m 0600 /var/backup/gebites/gebites-<time>.db "$d/gebites.db"
sudo chown --reference="$d" "$d/gebites.db"
sudo systemctl start gebites
```

Everything after the copy is lost. Phones that synced since then do not
reload the map: they show stale land until their app data is cleared and the
player joins again with a handover.

### Admin

`gebites-admin` (installed by the module) works only while the server is
stopped. A player is given by id or name.

```sh
sudo systemctl stop gebites
sudo gebites-admin players                 # id, name, colour, tokens, runs, feedback admin
sudo gebites-admin devices Ann             # id, name, joined, last seen
sudo gebites-admin rename Ann Anna         # same rules as in the app
sudo gebites-admin revoke-tokens Ann       # signs every device out, deletes open pairing codes
sudo gebites-admin handover Ann 2          # one-time code for a new device, valid 2 hours
sudo gebites-admin remove Ann              # signs out, deletes all runs, proposals, votes and Garmin key
sudo gebites-admin feedback-admin Ann on   # told of others' feedback reports from the next start (off: no longer)
sudo systemctl start gebites
```

- Players add and sign out devices themselves. The admin is needed for a
  player with no signed-in device, or to sign out every device at once.
- Tokens and handover codes are stored as SHA-256 hashes only.
- `handover`: valid 1 hour by default, at most 72, once. Give it to the
  player privately. They join with their old name and the code in the invite
  code field, and get their land, points and colour back. A wrong code counts
  as a wrong invite code. For a lost phone run `revoke-tokens` first. Runs the
  old phone never synced stay there.
- `remove`: works as if each run was deleted in the app, from the start, past
  and final months included (the one exception to finality). The player stays
  listed with 0 points and the name stays taken.

Without NixOS: stop the server and run
`GEBITES_DB=/path/to/gebites.db gebites-server admin <command>` as the
server's user.

### Feedback reports

Reports ([feedback](docs/concept.md#feedback)) go to
`/var/lib/gebites/feedback/<yyyy-mm-dd>-<id>/` (date in Europe/Berlin):
`report.json`, and when sent `screen.png`, `marked.png` and `run.json`. A
report is at most 4 MiB. They are not in the database. Read them with `sudo`.
Removing them is safe while the server runs:

```sh
sudo find /var/lib/gebites/feedback -mindepth 1 -maxdepth 1 -mtime +90 -exec rm -r {} +
```

`GEBITES_FEEDBACK_DIR` puts them elsewhere; under NixOS it must stay inside
the state directory.

`just feedback <host>` copies them over ssh into `feedback/<host>/` (not in
git); it needs sudo without a password on the server. A second argument is
the server's report directory, when not the default.

A feedback admin (`gebites-admin feedback-admin`, see [Admin](#admin)) is
told about every report another player sends, with a short preview (rule
16): in the Android app with its sync (an app version that has it), in the
web app as a push.

### App updates

The server tells apps its own version and the oldest app version it serves
([versions](docs/concept.md#versions)). By default that is the oldest app the
server code works with. Raise it to make everybody update, for example after a
release that fixes what apps upload:

```nix
services.gebites.minAppVersion = "0.5.0";
```

Lowering it again unblocks older apps with their next sync. The web app
always comes from the server, so it is never out of date.

### Special awards

A season can get one surprise award by hand, on top of the seven the server
works out. Nothing tells of it until the season is final; then it has its own
page in the recap's story and a card in the overview.

```nix
services.gebites.specialAwards."2026-12" = {
  title = "Mud king";
  text = "Ran the forest loop in the worst rain of the year.";
  winner = "Lena";
  runnersUp = ["Tom" "Mia"]; # optional, second place first
};
```

- Set it before the season is final (48 hours after the month ends, German
  time): the story opens by itself only once. Leave old ones in place, else
  they go from their recaps.
- Players are names, or ids (`gebites-admin players`), which stay when somebody
  is renamed. The log warns of one the server does not know; without a known
  winner the award is left out.
- Android apps from before special awards do not show it.
- It is readable in the Nix store and in your configuration, also before the
  season is final.

### Without NixOS

`nix build .#server` gives `result/bin/gebites-server`, and `nix build .#web`
the web app. The server reads its settings from the environment:

| Variable | Default | What it does |
| --- | --- | --- |
| `GEBITES_HOST` | `127.0.0.1` | Listen address |
| `GEBITES_PORT` | `8473` | Listen port |
| `GEBITES_DB` | `./gebites.db` | Database file |
| `GEBITES_INVITE_CODE_FILE` | | Invite code file; else the systemd credential `invite-code`, else `GEBITES_INVITE_CODE` |
| `GEBITES_TRUSTED_PROXIES` | `127.0.0.1,::1` | Comma or space separated IP addresses; empty trusts none |
| `GEBITES_WEB_DIR` | | Built web app (`index.html`, `assets`), served at `/`; unset serves the API only |
| `GEBITES_GARMIN_SECRET_FILE` | | Garmin secret file; else the systemd credential `garmin-secret`; neither keeps Garmin off |
| `GEBITES_PUBLIC_URL` | | The server's public address (https; http only for 127.0.0.1 or localhost); an https one switches Web Push for the web app on |
| `GEBITES_POLAR_CLIENT_ID` | | Polar client id; with both Polar secret files and `GEBITES_PUBLIC_URL` switches Polar on |
| `GEBITES_POLAR_CLIENT_SECRET_FILE` | | Polar client secret file; else the systemd credential `polar-client-secret` |
| `GEBITES_POLAR_SECRET_FILE` | | Polar seal secret file (32 characters or more); else the systemd credential `polar-secret` |
| `GEBITES_POLAR_WEBHOOK` | `true` | Whether the server sets up Polar's webhook |
| `GEBITES_FEEDBACK_DIR` | `feedback` beside the database | Feedback reports |
| `GEBITES_MIN_APP_VERSION` | the server's own | Oldest app version served, `major.minor.patch` |
| `GEBITES_SPECIAL_AWARDS_FILE` | | JSON file of [special awards](#special-awards): `{"2026-12": {"title", "text", "winner", "runnersUp"}}` |
| `GEBITES_MAX_HEAP` | `512m` | JVM heap (`-Xmx`) |

Exit statuses: 78 is a refused setting and 65 a database row the server cannot
read (both named in the log); restarting does not help. 3 is out of memory:
run the server under a supervisor that restarts it.

## Development

### Layout

- `core/`: Kotlin logic shared by app and server: GPS filter, loop detection,
  territory, scoring, GPX and FIT reading, the wire types.
- `app/`: the Android app (Jetpack Compose, MapLibre, no Google Play
  services). `MainViewModel` only wires one controller per feature; the
  controllers are plain classes, unit tested on the JVM.
- `server/`: the Ktor server.
- `web/`: the web app (Preact, MapLibre GL, Vite).
- `nix/`: dev shell, packages, NixOS module, pre-commit hooks.

### Tools

Everything comes from the flake's dev shell (`direnv allow`, or prefix
commands with `nix develop -c`). There is no Gradle wrapper; in Android
Studio use "Gradle from local installation". `just` lists the recipes:

| Recipe | What it does |
| --- | --- |
| `just check` | The commit gate: `nix flake check` (hooks, packages, NixOS module), then `gradle-check` and `web-check` |
| `just test` | JVM unit tests of core, server and app |
| `just build` | Debug APK and the server distribution |
| `just install` | Installs the debug APK over adb |
| `just emulator` | Starts the `gebites` emulator and installs the debug APK |
| `just apk` | Release APK (`app/build/outputs/apk/release`) |
| `just run-server` | Server on `127.0.0.1:8473`, invite code `dev-invite`, database in `.state/` |
| `just web-dev` | Web dev server, `/api` to `just run-server`; `--mode mock` uses made-up data |
| `just web-build` | Web app in `web/dist` |
| `just web-check` | Types, ESLint, Prettier and unit tests of the web app |
| `just server-deps` | Regenerates `nix/server-deps.json` after a core, server or root build dependency change |

Pre-commit hooks: `prek run --all-files`. Commits are Conventional Commits
with a scope; release-please turns them into versions, the changelog and
GitHub releases.

### Against a local server

Debug builds allow plain http to localhost. Use `http://127.0.0.1:8473` with
invite code `dev-invite`:

```sh
just run-server
adb reverse tcp:8473 tcp:8473 # `just emulator` does this itself
just install
```

`-Pgebites.serverUrl=https://...` (or `gebites.serverUrl` in
`~/.gradle/gradle.properties`) prefills the server address on first start.

### Release signing

Phones only install an update signed with the same key, so keep the release
key safe. Create it once:

```sh
keytool -genkeypair -keystore gebites-release.jks -alias gebites \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=gebites"
```

For local release builds, put these into `~/.gradle/gradle.properties`, never
into the repository:

```properties
gebites.keystore=/path/to/gebites-release.jks
gebites.keystore.password=...
gebites.key.alias=gebites
gebites.key.password=...
```

With none set, `just apk` signs with the debug key and says so; with only
some set, or a key that does not open, it fails.
`-Pgebites.requireReleaseKey=true` makes a missing key fail too (CI sets it).

CI builds the release APK when release-please makes a release and attaches it
as `gebites-<tag>.apk`. It needs the repository secrets
`GEBITES_KEYSTORE_BASE64` (`base64 -w0 gebites-release.jks`),
`GEBITES_KEYSTORE_PASSWORD`, `GEBITES_KEY_ALIAS` and `GEBITES_KEY_PASSWORD`,
and optionally the variable `GEBITES_SERVER_URL` to prefill the server
address. The release build is not minified (R8 off).

## License

gebites is free software under the GNU General Public License, version 3 or (at your option) any later version; see
[LICENSE](LICENSE). The parts the app ships keep their own licenses: MapLibre Native for Android and MapLibre Android
Gestures (BSD 2-Clause); AndroidX, the Kotlin standard library, kotlinx.coroutines, kotlinx.serialization, MapLibre
GeoJSON and Turf, OkHttp, Okio, Gson, Guava, Timber and a few annotation libraries (Apache License 2.0); the Checker
Framework qualifiers (MIT); most landmark icons, from Google's Material Symbols (Apache License 2.0); Protocol Buffers
inside the Health Connect client (BSD 3-Clause); the Public Suffix List inside OkHttp (Mozilla Public License 2.0);
the libraries built into MapLibre Native's map library (kdbush, Boost, RapidJSON, FreeType, HarfBuzz and others, under
ISC, BSD, MIT, Boost, FreeType and Apache 2.0 licenses, as MapLibre Native lists them); JTS (dual EPL 2.0 and EDL 1.0,
used under the EDL); the Nunito font and the Noto Sans glyphs of the map labels (both SIL Open Font License 1.1).
Their texts ship in `app/src/main/assets/licenses/` and show in the app under You, About, Open-source licences. Map data
© OpenStreetMap contributors under the ODbL, vector tiles by OpenFreeMap in the OpenMapTiles schema. The server uses
Ktor and SQLite JDBC (Apache License 2.0) and SLF4J (MIT) besides kotlinx and JTS. The web app ships MapLibre GL JS (BSD 3-Clause), Preact and uqr (MIT).
