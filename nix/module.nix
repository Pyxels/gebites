# NixOS module: the gebites server as a systemd service. Reverse proxy and TLS are the host's job; the proxy must
# accept run uploads of up to 16 MiB (nginx: client_max_body_size 16m), its default 1 MB cuts long runs off.
self: {
  config,
  lib,
  pkgs,
  ...
}: let
  cfg = config.services.gebites;
in {
  options.services.gebites = {
    enable = lib.mkEnableOption "the gebites game server";

    package = lib.mkOption {
      type = lib.types.package;
      default = self.packages.${pkgs.stdenv.hostPlatform.system}.server;
      defaultText = lib.literalExpression "gebites.packages.\${pkgs.stdenv.hostPlatform.system}.server";
      description = "The gebites server package.";
    };

    host = lib.mkOption {
      type = lib.types.str;
      default = "127.0.0.1";
      description = ''
        Address the server listens on. Put it behind a TLS reverse proxy that accepts request bodies of 16 MiB
        (nginx: `client_max_body_size 16m;`): run uploads can be that large.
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

    trustedProxies = lib.mkOption {
      type = lib.types.listOf lib.types.str;
      default = ["127.0.0.1" "::1"];
      description = ''
        Addresses of reverse proxies whose X-Forwarded-For is believed (for the invite code rate limit). Direct
        clients' headers are ignored. The default fits a proxy on the same host; empty trusts nobody.
      '';
    };

    openFirewall = lib.mkOption {
      type = lib.types.bool;
      default = false;
      description = "Open the port in the firewall.";
    };
  };

  config = lib.mkIf cfg.enable {
    systemd.services.gebites = {
      description = "gebites game server";
      wantedBy = ["multi-user.target"];
      after = ["network.target"];
      environment = {
        GEBITES_HOST = cfg.host;
        GEBITES_PORT = toString cfg.port;
        # Feedback reports go beside it, to /var/lib/gebites/feedback; a GEBITES_FEEDBACK_DIR set elsewhere must
        # stay inside the state directory (ProtectSystem)
        GEBITES_DB = "/var/lib/gebites/gebites.db";
        GEBITES_TRUSTED_PROXIES = lib.concatStringsSep "," cfg.trustedProxies;
      };
      serviceConfig = {
        ExecStart = lib.getExe cfg.package;
        DynamicUser = true;
        StateDirectory = "gebites";
        # The server reads $CREDENTIALS_DIRECTORY/invite-code
        LoadCredential = "invite-code:${cfg.inviteCodeFile}";
        Restart = "on-failure";
        NoNewPrivileges = true;
        ProtectSystem = "strict";
        ProtectHome = true;
        # sqlite-jdbc unpacks its native library to /tmp
        PrivateTmp = true;
        PrivateDevices = true;
        RestrictAddressFamilies = ["AF_INET" "AF_INET6" "AF_UNIX"];
        LockPersonality = true;
        # No MemoryDenyWriteExecute: the JVM's JIT needs writable and executable memory
      };
    };

    networking.firewall.allowedTCPPorts = lib.mkIf cfg.openFirewall [cfg.port];
  };
}
