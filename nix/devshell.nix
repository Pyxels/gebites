{
  pkgs,
  git-hooks,
  android-sdk,
  gradle,
}:
pkgs.mkShell {
  inherit (git-hooks) shellHook;
  packages =
    git-hooks.enabledPackages
    ++ [
      android-sdk
      gradle # no wrapper: nixpkgs Gradle, pinned by flake.lock
    ]
    ++ (with pkgs; [
      just # the JUSTFILE at the repo root
      nodejs # the web app in web/ (npm comes with it)
      jdk21 # JAVA_HOME for Gradle and AGP
      sqlite # inspect the server database
      rsync # just feedback: the server's reports
    ]);

  ANDROID_HOME = "${android-sdk}/libexec/android-sdk";
  ANDROID_SDK_ROOT = "${android-sdk}/libexec/android-sdk";
  JAVA_HOME = pkgs.jdk21.home;
  # On NixOS, AGP's aapt2 from Maven does not run; use the SDK's instead:
  # GRADLE_OPTS = "-Dorg.gradle.project.android.aapt2FromMavenOverride=${android-sdk}/libexec/android-sdk/build-tools/37.0.0/aapt2";
}
