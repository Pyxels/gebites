# NixOS module: the gebites server as a systemd service. Reverse proxy and TLS are the host's job; the proxy must
# accept bodies of up to 20 MiB (nginx: client_max_body_size 20m) for run uploads and the web app's GPX files; its
# default 1 MB cuts long runs off. With Polar it must also pass /api/v1/polar/webhook and /api/v1/polar/callback.
self: {
  config,
  lib,
  pkgs,
  ...
}: let
  cfg = config.services.gebites;
  db = "/var/lib/gebites/gebites.db";

  # Polar's three settings, then the public address it needs
  polarSettings = [cfg.polar.clientId cfg.polar.clientSecretFile cfg.polar.secretFile cfg.publicUrl];
  polarOn = cfg.polar.clientId != null;

  # The server's sandbox; the JVM runs within all of it
  hardening = {
    NoNewPrivileges = true;
    ProtectSystem = "strict";
    ProtectHome = true;
    # sqlite-jdbc unpacks its native library to /tmp
    PrivateTmp = true;
    PrivateDevices = true;
    PrivateUsers = true;
    ProtectKernelTunables = true;
    ProtectKernelModules = true;
    ProtectKernelLogs = true;
    ProtectControlGroups = true;
    ProtectClock = true;
    ProtectHostname = true;
    ProtectProc = "invisible";
    RestrictAddressFamilies = ["AF_INET" "AF_INET6" "AF_UNIX"];
    RestrictNamespaces = true;
    RestrictRealtime = true;
    RestrictSUIDSGID = true;
    RemoveIPC = true;
    LockPersonality = true;
    CapabilityBoundingSet = "";
    AmbientCapabilities = "";
    SystemCallArchitectures = "native";
    SystemCallFilter = ["@system-service" "~@privileged"];
    SystemCallErrorNumber = "EPERM";
    UMask = "0077";
    # No MemoryDenyWriteExecute: the JVM's JIT needs writable and executable memory
  };

  admin = pkgs.writeShellApplication {
    name = "gebites-admin";
    runtimeInputs = [pkgs.systemd];
    text = ''
      if systemctl is-active --quiet gebites.service; then
        echo "Stop the server first: systemctl stop gebites" >&2
        exit 1
      fi
      exec systemd-run --quiet --wait --pipe --collect --service-type=exec \
        -p DynamicUser=yes -p User=gebites -p Group=gebites -p StateDirectory=gebites \
        -E GEBITES_DB=${db} -E GEBITES_MAX_HEAP=${cfg.maxHeap} \
        ${lib.getExe cfg.package} admin "$@"
    '';
  };

  # As the server's user: a consistent copy of the live database (WAL included) beside it
  backupCopy = pkgs.writeShellScript "gebites-backup-copy" ''
    set -euo pipefail
    rm -f /var/lib/gebites/backup.db.tmp
    ${lib.getExe' pkgs.sqlite "sqlite3"} ${db} "VACUUM INTO '/var/lib/gebites/backup.db.tmp'"
  '';

  # As root: move the copy into the backup directory, keep the newest copies, copy new feedback reports
  backupStore = pkgs.writeShellScript "gebites-backup-store" ''
    set -euo pipefail
    PATH=${lib.makeBinPath [pkgs.coreutils pkgs.findutils]}
    dir=${lib.escapeShellArg cfg.backup.directory}
    install -d -m 0700 -o root -g root "$dir"
    tmp=/var/lib/gebites/backup.db.tmp
    # Written by the service's user: never follow a link it may have put there instead
    if [ -L "$tmp" ] || [ ! -f "$tmp" ]; then
      echo "$tmp is no regular file, refusing it" >&2
      exit 1
    fi
    target="$dir/gebites-$(date -u +%Y-%m-%dT%H%M%SZ).db"
    install -m 0600 -o root -g root "$tmp" "$target"
    rm -f "$tmp"
    find "$dir" -maxdepth 1 -name 'gebites-*.db' -printf '%f\n' | sort -r \
      | tail -n +${toString (cfg.backup.keep + 1)} | while read -r old; do rm -f -- "$dir/$old"; done
    if [ -d /var/lib/gebites/feedback ]; then
      install -d -m 0700 "$dir/feedback"
      # Reports only, not the .tmp-* directories of one still being written
      find /var/lib/gebites/feedback/ -mindepth 1 -maxdepth 1 ! -name '.tmp-*' \
        -exec cp -R --preserve=timestamps --update=none -t "$dir/feedback/" {} +
    fi
    echo "Copied the database to $target"
  '';
in {
  options.services.gebites = {
    enable = lib.mkEnableOption "the gebites game server";

    package = lib.mkOption {
      type = lib.types.package;
      default = self.packages.${pkgs.stdenv.hostPlatform.system}.server;
      defaultText = lib.literalExpression "gebites.packages.\${pkgs.stdenv.hostPlatform.system}.server";
      description = "The gebites server package.";
    };

    web = {
      enable =
        lib.mkEnableOption "the web app for iPhone players, served by the server at `/`"
        // {default = true;};

      package = lib.mkOption {
        type = lib.types.package;
        default = self.packages.${pkgs.stdenv.hostPlatform.system}.web;
        defaultText = lib.literalExpression "gebites.packages.\${pkgs.stdenv.hostPlatform.system}.web";
        description = "The gebites web app package: static files with index.html at the top.";
      };
    };

    host = lib.mkOption {
      type = lib.types.str;
      default = "127.0.0.1";
      description = ''
        Address the server listens on. Put it behind a TLS reverse proxy that accepts request bodies of 20 MiB
        (nginx: `client_max_body_size 20m;`): run uploads and the web app's GPX files can be that large.
      '';
    };

    port = lib.mkOption {
      type = lib.types.port;
      default = 8473;
      description = "Port the server listens on.";
    };

    inviteCodeFile = lib.mkOption {
      type = lib.types.externalPath;
      description = ''
        File holding the shared invite code; required, the server refuses to start without it. It is read
        through systemd credentials (LoadCredential), so it may be readable by root only, e.g. an agenix or
        sops secret.
      '';
    };

    garmin.secretFile = lib.mkOption {
      type = lib.types.nullOr lib.types.externalPath;
      default = null;
      example = "/run/secrets/gebites-garmin";
      description = ''
        File holding the secret that seals players' Garmin keys in the database (make one with
        `openssl rand -base64 32`, at least 32 characters). Set, the server fetches the Garmin runs of players
        without the Android app with their own Garmin Personal API key (concept rules 26 to 29); null, the default,
        keeps that off. It is read through systemd credentials (LoadCredential), so it may be readable by root only.
        Keep it, and apart from the backups: the database and its backups hold the keys only sealed with it, and
        with it lost or changed the stored keys no longer open and their players have to add them again.
      '';
    };

    publicUrl = lib.mkOption {
      type = lib.types.nullOr lib.types.str;
      default = null;
      example = "https://gebites.example.org";
      description = ''
        The address players reach the server at, without a trailing slash: https (http only for 127.0.0.1 or
        localhost). Polar sends players back to it; required with {option}`services.gebites.polar.clientId`. With an
        https one the server also pushes notifications to web apps that turned them on (Web Push).
      '';
    };

    polar = {
      clientId = lib.mkOption {
        type = lib.types.nullOr lib.types.str;
        default = null;
        description = ''
          The client id of this server's Polar AccessLink client. Set, together with
          {option}`services.gebites.polar.clientSecretFile`, {option}`services.gebites.polar.secretFile` and
          {option}`services.gebites.publicUrl`, players can connect their Polar account and the server fetches their
          runs (concept rules 34 to 37); null, the default, keeps that off. Register one client per gebites server at
          <https://admin.polaraccesslink.com> with the redirect URL `<publicUrl>/api/v1/polar/callback`. The reverse
          proxy must pass `/api/v1/polar/webhook` through, where Polar announces new exercises.
        '';
      };

      clientSecretFile = lib.mkOption {
        type = lib.types.nullOr lib.types.externalPath;
        default = null;
        example = "/run/secrets/gebites-polar-client";
        description = ''
          File holding the client secret of the Polar AccessLink client. It is read through systemd credentials
          (LoadCredential), so it may be readable by root only.
        '';
      };

      secretFile = lib.mkOption {
        type = lib.types.nullOr lib.types.externalPath;
        default = null;
        example = "/run/secrets/gebites-polar";
        description = ''
          File holding the secret that seals the access Polar grants in the database (make one with
          `openssl rand -base64 32`, at least 32 characters). It is read through systemd credentials (LoadCredential),
          so it may be readable by root only. Keep it, and apart from the backups: with it lost or changed the stored
          access no longer opens and players have to connect Polar again.
        '';
      };

      webhook = lib.mkOption {
        type = lib.types.bool;
        default = true;
        description = ''
          Whether the server registers a webhook at Polar, which then announces new exercises at once. Turn it off when
          Polar cannot reach the server (no public address); the server then only checks every hour and on "Check now".
        '';
      };
    };

    trustedProxies = lib.mkOption {
      type = lib.types.listOf lib.types.str;
      default = ["127.0.0.1" "::1"];
      description = ''
        Addresses of reverse proxies whose X-Forwarded-For is believed (for the invite code rate limit). Direct
        clients' headers are ignored. The default fits a proxy on the same host; empty trusts nobody.
      '';
    };

    minAppVersion = lib.mkOption {
      type = lib.types.nullOr (lib.types.strMatching "[0-9]+\\.[0-9]+\\.[0-9]+");
      default = null;
      example = "0.4.0";
      description = ''
        The oldest app version the server serves ("major.minor.patch"). Older apps show "Update required" and stop
        syncing until updated (a run being recorded is still saved and uploads after the update). Null keeps the
        server's own default, the oldest app its code still speaks with; set it to push everybody to a release, for
        example one that fixes a bug in what the app uploads.
      '';
    };

    specialAwards = lib.mkOption {
      type = lib.types.attrsOf (lib.types.submodule {
        options = {
          title = lib.mkOption {
            type = lib.types.nonEmptyStr;
            description = "The award's name; short, some 30 characters fit the phone well.";
          };
          text = lib.mkOption {
            type = lib.types.nonEmptyStr;
            description = "What it is for, a sentence or two.";
          };
          winner = lib.mkOption {
            type = lib.types.nonEmptyStr;
            description = ''
              The winner's name, or their id (`gebites-admin players`), which stays when they are renamed. An award
              whose winner is no player is left out, with a warning in the log.
            '';
          };
          runnersUp = lib.mkOption {
            type = lib.types.listOf lib.types.nonEmptyStr;
            default = [];
            description = "Names or ids of the runners-up, second place first.";
          };
        };
      });
      default = {};
      example = lib.literalExpression ''
        {
          "2026-12" = {
            title = "Mud king";
            text = "Ran the forest loop in the worst rain of the year.";
            winner = "Lena";
            runnersUp = ["Tom" "Mia"];
          };
        }
      '';
      description = ''
        Surprise awards given by hand, one per season ("year-month"), shown in that month's recap once it is final
        (concept rule 48). Set one before that, 48 hours after the month's end: the recap's story opens by itself only
        once. Keep old ones, or they go from their recaps. They are in the world-readable Nix store.
      '';
    };

    openFirewall = lib.mkOption {
      type = lib.types.bool;
      default = false;
      description = "Open the port in the firewall.";
    };

    maxHeap = lib.mkOption {
      type = lib.types.strMatching "[0-9]+[kKmMgG]?";
      default = "512m";
      example = "1g";
      description = ''
        The JVM's largest heap (`-Xmx`). The whole map lives in memory; 512m holds years of a group of friends.
        Keep {option}`services.gebites.memoryMax` some 512 MiB above it for the JVM's own memory.
      '';
    };

    memoryMax = lib.mkOption {
      type = lib.types.str;
      default = "1G";
      example = "2G";
      description = ''
        The systemd `MemoryMax` of the service: above it the kernel ends the server (and systemd restarts it).
        Heap ({option}`services.gebites.maxHeap`) plus about 512 MiB.
      '';
    };

    backup = {
      enable = lib.mkEnableOption "regular copies of the database (and the feedback reports)";

      directory = lib.mkOption {
        type = lib.types.str;
        default = "/var/backup/gebites";
        description = ''
          Where the copies go, readable by root only: `gebites-<time>.db`, a consistent SQLite copy taken while
          the server runs, and `feedback/`, the reports copied over (never removed there).
        '';
      };

      schedule = lib.mkOption {
        type = lib.types.str;
        default = "daily";
        example = "*-*-* 03:30:00";
        description = "When to copy, as a systemd calendar event (`OnCalendar`). A missed run is made up at boot.";
      };

      keep = lib.mkOption {
        type = lib.types.ints.positive;
        default = 14;
        description = "How many copies of the database to keep; older ones are removed after each copy.";
      };
    };
  };

  config = lib.mkIf cfg.enable {
    assertions = [
      {
        assertion = lib.length (lib.filter (v: v == null) polarSettings) == 0 || lib.all (v: v == null) (lib.take 3 polarSettings);
        message = "services.gebites: polar.clientId, polar.clientSecretFile, polar.secretFile and publicUrl are set together, or none of the three polar options";
      }
      {
        assertion = lib.all (s: builtins.match "[0-9]{4}-(0[1-9]|1[0-2])" s != null) (lib.attrNames cfg.specialAwards);
        message = "services.gebites: specialAwards are named by their season, like \"2026-12\"";
      }
      {
        assertion = lib.all (a: lib.allUnique ([a.winner] ++ a.runnersUp)) (lib.attrValues cfg.specialAwards);
        message = "services.gebites: a special award names the same player twice";
      }
    ];

    # `sudo gebites-admin <command>` with the server stopped: account chores as the service's own user
    environment.systemPackages = [admin];

    systemd = {
      services.gebites-backup = lib.mkIf cfg.backup.enable {
        description = "Copy the gebites database";
        after = ["gebites.service"];
        serviceConfig = {
          Type = "oneshot";
          # The server's user and state directory: the copy is taken as the owner of the database, so SQLite never
          # leaves files there that the server cannot open
          DynamicUser = true;
          User = "gebites";
          Group = "gebites";
          StateDirectory = "gebites";
          UMask = "0077";
          ExecStart = backupCopy;
          # As root, outside the sandbox: move the copy into the backup directory, rotate, copy the reports
          ExecStartPost = "+${backupStore}";
          inherit (hardening) NoNewPrivileges ProtectSystem ProtectHome PrivateTmp PrivateDevices;
        };
      };

      timers.gebites-backup = lib.mkIf cfg.backup.enable {
        wantedBy = ["timers.target"];
        timerConfig = {
          OnCalendar = cfg.backup.schedule;
          Persistent = true;
        };
      };

      services.gebites = {
        description = "gebites game server";
        wantedBy = ["multi-user.target"];
        after = ["network.target"];
        environment = {
          GEBITES_MAX_HEAP = cfg.maxHeap;
          GEBITES_HOST = cfg.host;
          GEBITES_PORT = toString cfg.port;
          # Feedback reports go beside it, to /var/lib/gebites/feedback; a GEBITES_FEEDBACK_DIR set elsewhere must
          # stay inside the state directory (ProtectSystem)
          GEBITES_DB = db;
          GEBITES_TRUSTED_PROXIES = lib.concatStringsSep "," cfg.trustedProxies;
          GEBITES_MIN_APP_VERSION = lib.mkIf (cfg.minAppVersion != null) cfg.minAppVersion;
          GEBITES_SPECIAL_AWARDS_FILE =
            lib.mkIf (cfg.specialAwards != {})
            "${pkgs.writeText "gebites-special-awards.json" (builtins.toJSON cfg.specialAwards)}";
          GEBITES_WEB_DIR = lib.mkIf cfg.web.enable "${cfg.web.package}";
          GEBITES_PUBLIC_URL = lib.mkIf (cfg.publicUrl != null) cfg.publicUrl;
          GEBITES_POLAR_CLIENT_ID = lib.mkIf polarOn cfg.polar.clientId;
          GEBITES_POLAR_WEBHOOK = lib.mkIf polarOn (lib.boolToString cfg.polar.webhook);
        };
        serviceConfig =
          hardening
          // {
            ExecStart = lib.getExe cfg.package;
            DynamicUser = true;
            # Named, so `gebites-admin` and the backup run as the same user
            User = "gebites";
            Group = "gebites";
            StateDirectory = "gebites";
            # The server reads $CREDENTIALS_DIRECTORY/invite-code (and garmin-secret, polar-client-secret, polar-secret)
            LoadCredential =
              ["invite-code:${cfg.inviteCodeFile}"]
              ++ lib.optional (cfg.garmin.secretFile != null) "garmin-secret:${cfg.garmin.secretFile}"
              ++ lib.optionals polarOn [
                "polar-client-secret:${cfg.polar.clientSecretFile}"
                "polar-secret:${cfg.polar.secretFile}"
              ];
            Restart = "on-failure";
            RestartSec = "5s";
            # A refused configuration (78) or a database row it cannot read (65, named in the log) stays refused;
            # an out-of-memory exit (the JVM's 3) restarts
            RestartPreventExitStatus = "65 78";
            MemoryMax = cfg.memoryMax;
          };
      };
    };

    networking.firewall.allowedTCPPorts = lib.mkIf cfg.openFirewall [cfg.port];
  };
}
