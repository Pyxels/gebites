{
  description = "gebites";

  inputs = {
    nixpkgs.url = "https://channels.nixos.org/nixos-unstable/nixexprs.tar.zst";
    git-hooks = {
      url = "github:cachix/git-hooks.nix";
      inputs.nixpkgs.follows = "nixpkgs";
    };
  };

  outputs = {
    self,
    nixpkgs,
    git-hooks,
    ...
  }: let
    systems = ["x86_64-linux" "aarch64-linux" "aarch64-darwin"];
    # The JVM server is packaged for Linux only
    linux = ["x86_64-linux" "aarch64-linux"];
    forSystems = ss: f: nixpkgs.lib.genAttrs ss (system: f system nixpkgs.legacyPackages.${system});
    forAllSystems = forSystems systems;
    # One Gradle for the dev shell and the server package, pinned by flake.lock
    gradleFor = pkgs: pkgs.gradle_9.override {java = pkgs.jdk21;};
  in {
    checks = forAllSystems (system: pkgs:
      {
        git-hooks = import ./nix/git-hooks.nix {inherit git-hooks system pkgs;};
      }
      // nixpkgs.lib.optionalAttrs (builtins.elem system linux) {
        # Gradle build plus the core and server tests in the sandbox; the web app's type check, build and unit tests
        inherit (self.packages.${system}) server web;
        nixos-module = import ./nix/module-check.nix {inherit self nixpkgs system pkgs;};
        # Boots the module in a VM: sandbox, invite limit log, backup, admin command
        nixos-vm = import ./nix/vm-test.nix {inherit self pkgs;};
      });

    packages =
      nixpkgs.lib.recursiveUpdate
      (forSystems linux (_: pkgs: rec {
        server = pkgs.callPackage ./nix/server.nix {gradle = gradleFor pkgs;};
        # The web app's static files (web/), for iPhone players
        web = pkgs.callPackage ./nix/web.nix {};
        default = server;
      }))
      {
        # Only for `just emulator`; built on demand, never by `nix flake check`
        x86_64-linux.emulator = import ./nix/emulator.nix {
          inherit nixpkgs;
          system = "x86_64-linux";
        };
      };

    nixosModules.default = import ./nix/module.nix self;

    devShells = forAllSystems (system: pkgs: {
      default = import ./nix/devshell.nix {
        inherit pkgs;
        git-hooks = self.checks.${system}.git-hooks;
        android-sdk = import ./nix/android.nix {inherit nixpkgs system;};
        gradle = gradleFor pkgs;
      };
    });

    formatter = forAllSystems (_: pkgs: pkgs.alejandra);
  };
}
