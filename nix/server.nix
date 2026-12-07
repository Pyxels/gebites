# The Ktor server as a Nix package. Gradle runs offline in the sandbox from the dependency lock
# nix/server-deps.json (mitm-cache); regenerate it with `just server-deps` after a dependency change.
{
  lib,
  stdenv,
  gradle,
  jdk21_headless,
  makeWrapper,
}: let
  root = ../.;
  versionFile = ../version.txt;
in
  stdenv.mkDerivation (finalAttrs: {
    pname = "gebites-server";
    version =
      if builtins.pathExists versionFile
      then lib.fileContents versionFile
      else "0.1.0";

    # No app/: settings.gradle.kts includes :app only when the directory exists, so no AGP and no SDK here
    src = lib.fileset.toSource {
      inherit root;
      fileset = lib.fileset.unions [
        ../settings.gradle.kts
        ../build.gradle.kts
        ../gradle.properties
        ../gradle
        ../core
        ../server
        (lib.fileset.maybeMissing versionFile)
      ];
    };

    nativeBuildInputs = [gradle makeWrapper];

    mitmCache = gradle.fetchDeps {
      pkg = finalAttrs.finalPackage;
      data = ./server-deps.json;
    };

    gradleFlags = [
      "-Dfile.encoding=utf-8"
      "--no-configuration-cache"
      "-Pkotlin.compiler.execution.strategy=in-process"
    ];
    gradleBuildTask = ":server:installDist";
    # gradleCheckTask defaults to "test": runs :core:test and :server:test
    doCheck = true;

    installPhase = ''
      runHook preInstall
      mkdir -p $out/share/gebites-server
      cp -r server/build/install/gebites-server/lib $out/share/gebites-server/
      # The heap is GEBITES_MAX_HEAP (an -Xmx size, default 512m), expanded when the wrapper runs. On running out of
      # memory the JVM exits with status 3 (and systemd restarts it) instead of limping on with half-failed requests;
      # the server's own exit codes that stop restarts (65, 78) stay clear of it
      makeWrapper ${jdk21_headless}/bin/java $out/bin/gebites-server \
        --add-flags '-XX:+ExitOnOutOfMemoryError -Xmx''${GEBITES_MAX_HEAP:-512m}' \
        --add-flags "-cp '$out/share/gebites-server/lib/*' de.gebites.server.MainKt"
      runHook postInstall
    '';

    meta = {
      description = "gebites game server";
      mainProgram = "gebites-server";
      platforms = lib.platforms.linux;
      # sqlite-jdbc ships its native library as .so files in the jar
      sourceProvenance = with lib.sourceTypes; [fromSource binaryBytecode binaryNativeCode];
    };
  })
