{
  description = "SoftKeystore: backupable software KeyMint for Android apps";

  inputs = {
    nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";
    rust-overlay = {
      url = "github:oxalica/rust-overlay";
      inputs.nixpkgs.follows = "nixpkgs";
    };
  };

  outputs = { self, nixpkgs, rust-overlay }:
    let
      system = "x86_64-linux";
      pkgs = import nixpkgs {
        inherit system;
        overlays = [ rust-overlay.overlays.default ];
        config = {
          allowUnfree = true;
          android_sdk.accept_license = true;
        };
      };
      rust = pkgs.rust-bin.fromRustupToolchainFile ./rust-toolchain.toml;
      android = pkgs.androidenv.composeAndroidPackages {
        platformVersions = [ "37.1" ];
        buildToolsVersions = [ "37.0.0" ];
        abiVersions = [ "arm64-v8a" "x86_64" ];
        includeNDK = true;
        includeCmake = false;
        ndkVersions = [ "30.0.16248370" ];
        includeEmulator = false;
        includeSystemImages = false;
      };
      sdk = "${android.androidsdk}/libexec/android-sdk";
    in {
      devShells.${system}.default = pkgs.mkShell {
        packages = [
          rust
          pkgs.cargo-ndk
          pkgs.android-tools
          android.androidsdk
          pkgs.llvmPackages.libclang
          pkgs.git
          pkgs.zip
          pkgs.jdk21
        ];
        ANDROID_HOME = sdk;
        ANDROID_NDK_HOME = "${sdk}/ndk/30.0.16248370";
        LIBCLANG_PATH = "${pkgs.llvmPackages.libclang.lib}/lib";
        AIDL = "${sdk}/build-tools/37.0.0/aidl";
        JAVA_HOME = pkgs.jdk21;
        # The aapt2 Gradle downloads from Maven does not run on NixOS; use the SDK's.
        GRADLE_OPTS = "-Dorg.gradle.project.android.aapt2FromMavenOverride=${sdk}/build-tools/37.0.0/aapt2";
        shellHook = ''
          echo "sdk.dir=$ANDROID_HOME" > local.properties
        '';
      };
    };
}
