# The web app (web/) as static files: index.html at the top of $out, for the server to serve at `/`. Its npm
# dependencies are pinned by npmDepsHash (from web/package-lock.json); after changing them, set it to lib.fakeHash and
# take the hash `nix build .#web` reports.
{
  lib,
  buildNpmPackage,
  nodejs,
}: let
  root = ../.;
  web = ../web;
  app = ../app/src/main;
  versionFile = ../version.txt;
in
  buildNpmPackage {
    pname = "gebites-web";
    version =
      if builtins.pathExists versionFile
      then lib.fileContents versionFile
      else "0.1.0";
    inherit nodejs;

    # web/ without what npm and Vite make, the few files of app/ it shares: whats-new.json (src/whatsNew.ts), and
    # (vite-app-assets.ts) the map style with its glyphs, and the Nunito fonts with the font licences, and version.txt (its version, sent with feedback)
    src = lib.fileset.toSource {
      inherit root;
      fileset = lib.fileset.unions [
        (lib.fileset.difference web (lib.fileset.unions [
          (lib.fileset.maybeMissing ../web/node_modules)
          (lib.fileset.maybeMissing ../web/dist)
          (lib.fileset.maybeMissing ../web/dev-dist)
        ]))
        (app + "/assets/board-style.json")
        (app + "/assets/whats-new.json")
        (app + "/assets/glyphs")
        (app + "/assets/licenses/nunito-OFL.txt")
        (app + "/assets/licenses/noto-OFL.txt")
        (app + "/res/font")
        (lib.fileset.maybeMissing versionFile)
      ];
    };
    sourceRoot = "source/web";

    npmDepsHash = "sha256-BhTgTrM7ZX3h6PlUtPhRdUC0Ha2i8RMIqTBuJbNQX1s=";

    # `npm run build`: type check, then Vite; the unit tests run as the check
    doCheck = true;
    checkPhase = ''
      runHook preCheck
      npm test
      runHook postCheck
    '';

    installPhase = ''
      runHook preInstall
      cp -r dist $out
      runHook postInstall
    '';
  }
