# Evaluates the NixOS module in a minimal system and returns the rendered systemd unit
{
  self,
  nixpkgs,
  system,
  pkgs,
}: let
  sys = nixpkgs.lib.nixosSystem {
    inherit system;
    modules = [
      self.nixosModules.default
      {
        boot.isContainer = true;
        system.stateVersion = nixpkgs.lib.trivial.release;
        services.gebites = {
          enable = true;
          inviteCodeFile = "/run/secrets/gebites-invite";
          minAppVersion = "0.1.0";
          garmin.secretFile = "/run/secrets/gebites-garmin";
        };
      }
    ];
  };
in
  pkgs.writeText "gebites-service" sys.config.systemd.units."gebites.service".text
