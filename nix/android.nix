# Android SDK for the dev shell. Its own nixpkgs instance, so the licence and the unfree
# allowance cover only the SDK packages and not the rest of the flake.
{
  nixpkgs,
  system,
}: let
  pkgs = import nixpkgs {
    inherit system;
    config = {
      android_sdk.accept_license = true;
      allowUnfreePredicate = pkg: let
        name = pkgs.lib.getName pkg;
      in
        pkgs.lib.hasPrefix "android-sdk-" name
        || builtins.elem name ["build-tools" "cmdline-tools" "platforms" "platform-tools"];
    };
  };
in
  (pkgs.androidenv.composeAndroidPackages {
    # Keep in sync with compileSdk and buildToolsVersion in app/build.gradle.kts
    platformVersions = ["37.0"];
    buildToolsVersions = ["37.0.0"];
    toolsVersion = null;
    includeCmake = false;
    includeNDK = false;
    includeEmulator = false;
  }).androidsdk
