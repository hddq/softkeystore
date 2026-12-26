# Changelog

All notable changes to SoftKeystore (module, `softkeystore` command and companion app) are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

A release is made by bumping `version.properties` and adding a section with the
same version below; the push to `master` tags and publishes it.

## [Unreleased]

## [0.2.0] - 2026-12-26

### Added
- **Include newly installed apps**: wildcard (`*`) and exclusion (`!`) package policy rules in the module and an "Include new apps" toggle in the companion app, with automatic app ID syncing as packages change and multi-profile app listing.
- **Per-app and bulk key export/import**: export and import software keys for individual apps or all apps from the companion app.
- **Identity fingerprint**: `softkeystore identity fingerprint` CLI command and fingerprint display in the companion app.
- **x86_64 support**: build, package, and install binaries for `x86_64` in addition to `arm64-v8a`.

### Changed
- Use consistent `SoftKeystore` capitalization across the companion app, module metadata, and documentation.

### Fixed
- Use adaptive wrap-content sizing for bottom sheets in the companion app.
- List third-party apps across all Android user profiles and retry SELinux relabeling when syncing app IDs.

## [0.1.0] - 2026-12-20

Initial release.
