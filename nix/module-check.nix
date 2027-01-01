# Evaluates the NixOS module in a minimal system and returns the rendered systemd unit; fails when the unit lacks the
# Polar settings or when a Polar configuration in part passes the module's assertions
{
  self,
  nixpkgs,
  system,
  pkgs,
}: let
  inherit (nixpkgs) lib;
  systemWith = gebites:
    lib.nixosSystem {
      inherit system;
      modules = [
        self.nixosModules.default
        {
          boot.isContainer = true;
          system.stateVersion = lib.trivial.release;
          services.gebites =
            {
              enable = true;
              inviteCodeFile = "/run/secrets/gebites-invite";
            }
            // gebites;
        }
      ];
    };
  failed = sys: map (a: a.message) (lib.filter (a: !a.assertion) sys.config.assertions);
  sys = systemWith {
    minAppVersion = "0.1.0";
    garmin.secretFile = "/run/secrets/gebites-garmin";
    publicUrl = "https://gebites.example.org";
    polar = {
      clientId = "gebites-client";
      clientSecretFile = "/run/secrets/gebites-polar-client";
      secretFile = "/run/secrets/gebites-polar";
      webhook = false;
    };
    specialAwards."2026-12" = mudKing;
  };
  mudKing = {
    title = "Mud king";
    text = "Ran 100 % in the \"rain\".";
    winner = "Lena";
    runnersUp = ["Tom"];
  };
  noSeason = systemWith {specialAwards."2026-13" = mudKing;};
  twice = systemWith {specialAwards."2026-12" = mudKing // {runnersUp = ["Lena"];};};
  # Polar without its seal secret and public address
  partial = systemWith {polar.clientId = "gebites-client";};
  unit = pkgs.writeText "gebites-service" sys.config.systemd.units."gebites.service".text;
in
  assert lib.assertMsg (failed sys == []) "the module refuses a whole configuration: ${toString (failed sys)}";
  assert lib.assertMsg (failed partial != []) "the module takes Polar configured in part";
  assert lib.assertMsg (failed noSeason != []) "the module takes a special award of no season";
  assert lib.assertMsg (failed twice != []) "the module takes a special award with a player twice";
    pkgs.runCommand "gebites-service-check" {} ''
      grep -q 'GEBITES_PUBLIC_URL=https://gebites.example.org' ${unit}
      grep -q 'GEBITES_POLAR_CLIENT_ID=gebites-client' ${unit}
      grep -q 'GEBITES_POLAR_WEBHOOK=false' ${unit}
      grep -q 'LoadCredential=polar-client-secret:/run/secrets/gebites-polar-client' ${unit}
      grep -q 'LoadCredential=polar-secret:/run/secrets/gebites-polar' ${unit}
      awards=$(sed -n 's/.*GEBITES_SPECIAL_AWARDS_FILE=\([^"]*\).*/\1/p' ${unit})
      grep -qF '"2026-12":{"runnersUp":["Tom"],"text":"Ran 100 % in the \"rain\".","title":"Mud king","winner":"Lena"}' "$awards"
      cp ${unit} $out
    ''
